package com.lynkco.carlink.protocol

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin head-unit implementation of Xiaomi CarWith 4.0.25+ (`carVersion >= 1.94`)
 * BLE GATT `ble-wrap-v1` bootstrap encryption (`ConnectInfoCrypto.java` + `a0.java` + `q.java`).
 *
 * Wire protocol verified from CarWith 4.0.25 decompilation:
 * - Envelope JSON (`a0.java`):
 *   `{"ver":1,"msg":"clientInfo"|"serverInfo","mode":"pin"|"history","phoneId":"...","Na":"b64","Nb":"b64?","iv":"b64","ct":"b64"}`
 * - Error envelope (`w.java:450-458`):
 *   `{"ver":1,"msg":"error","code":<int>,"message":"need pin"|"pin mismatch"}`
 * - KDF (`ConnectInfoCrypto.f`):
 *   - `salt = SHA-256(Na || Nb)` where `Nb` defaults to 32 zero bytes when omitted (clientInfo)
 *   - `info = "ble-wrap-v1|<phoneId>|<carIdLowerHex>"` (UTF-8)
 *   - `mode == "pin"`: `ikm = PBKDF2WithHmacSHA256(pin, carIdLowerHex.utf8, 10000, 128)` (16B)
 *   - `mode == "history"`: `ikm = bleLinkKey` (32B derived from prior ECDH via [deriveBleLinkKey])
 *   - `aesKey = HKDF-SHA256(ikm, salt, info, 16)`
 * - AEAD: `AES/GCM/NoPadding` (12B IV, 128-bit tag), `AAD = "<ver>|<msg>|<mode>|<phoneId>"` (UTF-8)
 * - `carIdLowerHex`: 12-char lowercase hex of the 6-byte BLE advertised `carId`
 *   (matches Guava `BaseEncoding.base16().lowerCase().encode(adv, 3, 6)` in `ScanResultParser.a()`).
 */
object BleBootstrapCrypto {

    const val PROTOCOL_LABEL = "ble-wrap-v1"
    const val LINK_KEY_INFO = "ble-link-key-v1"
    const val MODE_PIN = "pin"
    const val MODE_HISTORY = "history"
    const val MSG_CLIENT_INFO = "clientInfo"
    const val MSG_SERVER_INFO = "serverInfo"
    const val MSG_ERROR = "error"
    const val ERR_MSG_NEED_PIN = "need pin"
    const val ERR_MSG_PIN_MISMATCH = "pin mismatch"

    private const val PBKDF2_ITERATIONS = 10_000
    private const val PBKDF2_KEY_BITS = 128
    private const val AES_KEY_LEN = 16
    private const val LINK_KEY_LEN = 32
    private const val NONCE_LEN = 32
    private const val IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()

    data class BleEnvelopeSession(
        val version: Int,
        val mode: String,
        val phoneId: String,
        val na: ByteArray,
        val ikm: ByteArray,
    )

    sealed class DecryptResult {
        data class Success(
            val plainJson: String,
            val session: BleEnvelopeSession,
        ) : DecryptResult()

        data class NeedPin(val phoneId: String, val reason: String) : DecryptResult()
        data class PinMismatch(val phoneId: String, val reason: String) : DecryptResult()
        data class Invalid(val reason: String) : DecryptResult()
    }

    /** Formats 6-byte BLE `carId` as 12-char lowercase hex (matches CarWith `ScanResultParser.a()`). */
    fun formatCarIdLowerHex(carIdBytes: ByteArray): String =
        carIdBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Fast detector for CarWith `ble-wrap-v1` encrypted GATT envelopes vs plaintext ClientInfo JSON. */
    fun isEncryptedEnvelope(rawJson: String): Boolean {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"msg\"") &&
            trimmed.contains("\"clientInfo\"") &&
            trimmed.contains("\"ct\"") &&
            trimmed.contains("\"Na\"") &&
            trimmed.contains("\"iv\"")
    }

    /** Extracts `phoneId` from an encrypted envelope before key lookup. */
    fun peekPhoneId(envelopeJson: String): String {
        val match = Regex("\"phoneId\"\\s*:\\s*\"([^\"]*)\"").find(envelopeJson)
        return match?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    /**
     * Decrypts a phone-sent `ble-wrap-v1` `clientInfo` envelope.
     *
     * Note: Uses pure-Kotlin field extraction instead of Android `JSONObject` so this code
     * runs identically on Android runtime and pure JVM unit tests.
     */
    fun decryptClientInfo(
        envelopeJson: String,
        carIdLowerHex: String,
        pin: String,
        bleLinkKey: ByteArray? = null,
    ): DecryptResult {
        val ver = extractIntField(envelopeJson, "ver") ?: return DecryptResult.Invalid("missing ver")
        val msg = extractStringField(envelopeJson, "msg") ?: return DecryptResult.Invalid("missing msg")
        val mode = extractStringField(envelopeJson, "mode") ?: return DecryptResult.Invalid("missing mode")
        val phoneId = extractStringField(envelopeJson, "phoneId") ?: return DecryptResult.Invalid("missing phoneId")
        val naB64 = extractStringField(envelopeJson, "Na") ?: return DecryptResult.Invalid("missing Na")
        val nbB64 = extractStringField(envelopeJson, "Nb")
        val ivB64 = extractStringField(envelopeJson, "iv") ?: return DecryptResult.Invalid("missing iv")
        val ctB64 = extractStringField(envelopeJson, "ct") ?: return DecryptResult.Invalid("missing ct")

        if (ver < 1 || msg != MSG_CLIENT_INFO || phoneId.isEmpty()) {
            return DecryptResult.Invalid("invalid header ver=$ver msg=$msg")
        }
        val na = decodeBase64(naB64) ?: return DecryptResult.Invalid("invalid Na base64")
        val nb = if (nbB64.isNullOrEmpty()) ByteArray(NONCE_LEN) else decodeBase64(nbB64)
            ?: return DecryptResult.Invalid("invalid Nb base64")
        val iv = decodeBase64(ivB64) ?: return DecryptResult.Invalid("invalid iv base64")
        val ct = decodeBase64(ctB64) ?: return DecryptResult.Invalid("invalid ct base64")
        if (na.size != NONCE_LEN || nb.size != NONCE_LEN || iv.size != IV_LEN || ct.size <= 16) {
            return DecryptResult.Invalid("invalid field lengths na=${na.size} nb=${nb.size} iv=${iv.size} ct=${ct.size}")
        }

        val normalizedCarId = carIdLowerHex.trim().lowercase()
        val rawIkm = when (mode) {
            MODE_HISTORY -> {
                if (bleLinkKey == null || bleLinkKey.size != LINK_KEY_LEN) {
                    return DecryptResult.NeedPin(phoneId, "no stored bleLinkKey for history mode")
                }
                bleLinkKey.copyOf()
            }
            MODE_PIN -> {
                if (pin.isEmpty()) {
                    return DecryptResult.PinMismatch(phoneId, "empty pin")
                }
                pin.toByteArray(StandardCharsets.UTF_8)
            }
            else -> return DecryptResult.Invalid("unsupported mode=$mode")
        }

        val aesKey = deriveWrapAesKey(
            rawIkm = rawIkm,
            na = na,
            nb = nb,
            label = PROTOCOL_LABEL,
            mode = mode,
            phoneId = phoneId,
            carIdLowerHex = normalizedCarId,
        )
        return try {
            val aad = buildAad(ver, msg, mode, phoneId)
            val plain = aesGcmDecrypt(aesKey, iv, aad, ct)
            val plainJson = String(plain, StandardCharsets.UTF_8)
            DecryptResult.Success(
                plainJson = plainJson,
                session = BleEnvelopeSession(
                    version = ver,
                    mode = mode,
                    phoneId = phoneId,
                    na = na.copyOf(),
                    ikm = rawIkm.copyOf(),
                ),
            )
        } catch (t: Throwable) {
            if (mode == MODE_HISTORY) {
                DecryptResult.NeedPin(phoneId, "history GCM decrypt failed: ${t.javaClass.simpleName}")
            } else {
                DecryptResult.PinMismatch(phoneId, "pin GCM decrypt failed: ${t.javaClass.simpleName}")
            }
        } finally {
            aesKey.fill(0)
        }
    }

    /**
     * Encrypts the head-unit `ServerConnectionInfo` JSON into a CarWith 4.0.25 `ble-wrap-v1`
     * `"serverInfo"` envelope, echoing the phone's `Na` and attaching a fresh 32-byte `Nb`.
     */
    fun encryptServerInfo(
        plainServerInfoJson: String,
        carIdLowerHex: String,
        session: BleEnvelopeSession,
        nbOverride: ByteArray? = null,
        ivOverride: ByteArray? = null,
    ): String {
        val nb = nbOverride?.copyOf() ?: ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
        val iv = ivOverride?.copyOf() ?: ByteArray(IV_LEN).also { secureRandom.nextBytes(it) }
        val normalizedCarId = carIdLowerHex.trim().lowercase()
        val aesKey = deriveWrapAesKey(
            rawIkm = session.ikm,
            na = session.na,
            nb = nb,
            label = PROTOCOL_LABEL,
            mode = session.mode,
            phoneId = session.phoneId,
            carIdLowerHex = normalizedCarId,
        )
        return try {
            val aad = buildAad(1, MSG_SERVER_INFO, session.mode, session.phoneId)
            val ct = aesGcmEncrypt(aesKey, iv, aad, plainServerInfoJson.toByteArray(StandardCharsets.UTF_8))
            buildString {
                append('{')
                append("\"ver\":1,")
                append("\"msg\":\"").append(MSG_SERVER_INFO).append("\",")
                append("\"mode\":\"").append(escapeJson(session.mode)).append("\",")
                append("\"phoneId\":\"").append(escapeJson(session.phoneId)).append("\",")
                append("\"Na\":\"").append(encodeBase64(session.na)).append("\",")
                append("\"Nb\":\"").append(encodeBase64(nb)).append("\",")
                append("\"iv\":\"").append(encodeBase64(iv)).append("\",")
                append("\"ct\":\"").append(encodeBase64(ct)).append("\",")
                append("\"expectDisconnect\":false")
                append('}')
            }
        } finally {
            aesKey.fill(0)
        }
    }

    /**
     * Builds the CarWith 4.0.25 / OPPO Car+ 17.34+ BLE error envelope:
     * returning `"need pin"` or `"pin mismatch"` makes the phone immediately exit the stalled
     * BLE wait and re-prompt the user for PIN instead of hanging until the 10s timeout.
     * Includes `"expectDisconnect":false` because OPPO Car+ 17.34.1 `ConnectInfoUtil.java:199`
     * unboxes `Boolean expectDisconnect` without a null check even on error envelopes.
     */
    fun buildErrorEnvelope(code: Int, message: String): String =
        "{\"ver\":1,\"msg\":\"$MSG_ERROR\",\"code\":$code,\"message\":\"${escapeJson(message)}\",\"expectDisconnect\":false}"

    /**
     * Derives the 32-byte persistent BLE link key from the verified ECDH shared secret.
     * Exact mirror of CarWith `BleLinkKeyStore.c()` (`q.java:14-35`):
     * `ordered = (carId <= phoneId) ? (carId + phoneId) : (phoneId + carId)`
     * `HKDF-SHA256(ikm = sharedSecret, salt = SHA-256(ordered), info = "ble-link-key-v1", len = 32)`.
     */
    fun deriveBleLinkKey(
        ecdhSharedSecret: ByteArray,
        phoneId: String,
        carIdLowerHex: String,
    ): ByteArray {
        val normalizedCarId = carIdLowerHex.trim().lowercase()
        val ordered = if (normalizedCarId <= phoneId) {
            normalizedCarId + phoneId
        } else {
            phoneId + normalizedCarId
        }
        val salt = sha256(ordered.toByteArray(StandardCharsets.UTF_8))
        return hkdfSha256(
            ikm = ecdhSharedSecret,
            salt = salt,
            info = LINK_KEY_INFO.toByteArray(StandardCharsets.UTF_8),
            length = LINK_KEY_LEN,
        )
    }

    /** Helper used by JVM round-trip tests to simulate CarWith `ConnectInfoCrypto.g()` (`clientInfo`). */
    internal fun encryptClientInfoForTest(
        plainClientInfoJson: String,
        carIdLowerHex: String,
        phoneId: String,
        mode: String,
        rawIkm: ByteArray,
        na: ByteArray,
        iv: ByteArray,
    ): String {
        val normalizedCarId = carIdLowerHex.trim().lowercase()
        val aesKey = deriveWrapAesKey(
            rawIkm = rawIkm,
            na = na,
            nb = ByteArray(NONCE_LEN),
            label = PROTOCOL_LABEL,
            mode = mode,
            phoneId = phoneId,
            carIdLowerHex = normalizedCarId,
        )
        return try {
            val aad = buildAad(1, MSG_CLIENT_INFO, mode, phoneId)
            val ct = aesGcmEncrypt(aesKey, iv, aad, plainClientInfoJson.toByteArray(StandardCharsets.UTF_8))
            buildString {
                append('{')
                append("\"ver\":1,")
                append("\"msg\":\"").append(MSG_CLIENT_INFO).append("\",")
                append("\"mode\":\"").append(escapeJson(mode)).append("\",")
                append("\"phoneId\":\"").append(escapeJson(phoneId)).append("\",")
                append("\"Na\":\"").append(encodeBase64(na)).append("\",")
                append("\"iv\":\"").append(encodeBase64(iv)).append("\",")
                append("\"ct\":\"").append(encodeBase64(ct)).append("\",")
                append("\"expectDisconnect\":false")
                append('}')
            }
        } finally {
            aesKey.fill(0)
        }
    }

    /** Helper used by JVM round-trip tests to simulate CarWith `BleBootstrapCrypto.a()` (`serverInfo`). */
    internal fun decryptServerInfoForTest(
        envelopeJson: String,
        carIdLowerHex: String,
        expectedMode: String,
        expectedNa: ByteArray,
        rawIkm: ByteArray,
    ): String? {
        val ver = extractIntField(envelopeJson, "ver") ?: return null
        val msg = extractStringField(envelopeJson, "msg") ?: return null
        val mode = extractStringField(envelopeJson, "mode") ?: return null
        val phoneId = extractStringField(envelopeJson, "phoneId") ?: return null
        if (msg != MSG_SERVER_INFO || mode != expectedMode) return null
        val na = decodeBase64(extractStringField(envelopeJson, "Na") ?: return null) ?: return null
        if (!na.contentEquals(expectedNa)) return null
        val nbB64 = extractStringField(envelopeJson, "Nb")
        val nb = if (nbB64.isNullOrEmpty()) ByteArray(NONCE_LEN) else decodeBase64(nbB64) ?: return null
        val iv = decodeBase64(extractStringField(envelopeJson, "iv") ?: return null) ?: return null
        val ct = decodeBase64(extractStringField(envelopeJson, "ct") ?: return null) ?: return null
        val aesKey = deriveWrapAesKey(
            rawIkm = rawIkm,
            na = na,
            nb = nb,
            label = PROTOCOL_LABEL,
            mode = mode,
            phoneId = phoneId,
            carIdLowerHex = carIdLowerHex.trim().lowercase(),
        )
        return try {
            val aad = buildAad(ver, msg, mode, phoneId)
            String(aesGcmDecrypt(aesKey, iv, aad, ct), StandardCharsets.UTF_8)
        } finally {
            aesKey.fill(0)
        }
    }

    private fun deriveWrapAesKey(
        rawIkm: ByteArray,
        na: ByteArray,
        nb: ByteArray,
        label: String,
        mode: String,
        phoneId: String,
        carIdLowerHex: String,
    ): ByteArray {
        val salt = sha256(na + nb)
        val info = "$label|$phoneId|$carIdLowerHex".toByteArray(StandardCharsets.UTF_8)
        if (mode != MODE_PIN) {
            return hkdfSha256(rawIkm, salt, info, AES_KEY_LEN)
        }
        val pinStr = String(rawIkm, StandardCharsets.UTF_8)
        val derivedPin = pbkdf2HmacSha256(pinStr, carIdLowerHex, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        return try {
            hkdfSha256(derivedPin, salt, info, AES_KEY_LEN)
        } finally {
            derivedPin.fill(0)
        }
    }

    private fun buildAad(ver: Int, msg: String, mode: String, phoneId: String): ByteArray =
        "$ver|$msg|$mode|$phoneId".toByteArray(StandardCharsets.UTF_8)

    private fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain)
    }

    private fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, aad: ByteArray, ct: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ct)
    }

    private fun pbkdf2HmacSha256(password: String, salt: String, iterations: Int, keyBits: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt.toByteArray(StandardCharsets.UTF_8), iterations, keyBits)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, copy)
            offset += copy
            counter++
        }
        prk.fill(0)
        return okm
    }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decodeBase64(b64: String): ByteArray? = try {
        Base64.getDecoder().decode(b64.trim())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun extractStringField(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)
            ?: return null
        return VendorCompatPolicy.unescapeJsonString(m.groupValues[1])
    }

    private fun extractIntField(json: String, key: String): Int? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)").find(json) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun escapeJson(value: String): String = buildString(value.length) {
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }
}
