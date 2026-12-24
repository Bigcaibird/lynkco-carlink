package com.lynkco.carlink.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * Protocol verification tests derived directly from Xiaomi CarWith 4.0.25 decompilation
 * (`ConnectInfoCrypto.java`, `a0.java`, `q.java`, `w.java`, `P2pController.java`,
 * `ControlChannel.java`, `UibcChannel.java`, `CarAuthClient.java`).
 */
class CarWith4025CompatTest {

    @Test
    fun bleWrapV1PinModeRoundTripMatchesCarWith() {
        val carIdBytes = byteArrayOf(0x28, 0x0F, 0xEB.toByte(), 0x02, 0x01, 0x81.toByte())
        val carIdLowerHex = BleBootstrapCrypto.formatCarIdLowerHex(carIdBytes)
        assertEquals("280feb020181", carIdLowerHex)

        val pin = "833720"
        val phoneId = "dcbdec"
        val na = ByteArray(32) { (it + 1).toByte() }
        val clientIv = ByteArray(12) { (it + 0x10).toByte() }
        val plainClientInfo = """{"id":"dcbdec","name":"Xiaomi 17 Pro","model":"Xiaomi 17 Pro","pinCodeOrAuthentication":"833720","band":1,"mac":"b2:5b:a0:08:db:e2","type":1002,"manufactures":"Xiaomi","channel":149}"""

        val clientEnvelope = BleBootstrapCrypto.encryptClientInfoForTest(
            plainClientInfoJson = plainClientInfo,
            carIdLowerHex = carIdLowerHex,
            phoneId = phoneId,
            mode = BleBootstrapCrypto.MODE_PIN,
            rawIkm = pin.toByteArray(StandardCharsets.UTF_8),
            na = na,
            iv = clientIv,
        )
        assertTrue(BleBootstrapCrypto.isEncryptedEnvelope(clientEnvelope))
        assertEquals(phoneId, BleBootstrapCrypto.peekPhoneId(clientEnvelope))

        val decrypted = BleBootstrapCrypto.decryptClientInfo(
            envelopeJson = clientEnvelope,
            carIdLowerHex = carIdLowerHex,
            pin = pin,
        )
        assertTrue("Expected Success, got $decrypted", decrypted is BleBootstrapCrypto.DecryptResult.Success)
        val success = decrypted as BleBootstrapCrypto.DecryptResult.Success
        assertEquals(plainClientInfo, success.plainJson)

        val plainServerInfo = """{"name":"Lynk&Co 820A","ssid":"Lynk&Co_7454","psk":"88888888","mac":"28:0f:eb:02:01:82","freq":5745,"port":0,"type":1002}"""
        val serverEnvelope = BleBootstrapCrypto.encryptServerInfo(
            plainServerInfoJson = plainServerInfo,
            carIdLowerHex = carIdLowerHex,
            session = success.session,
        )
        val phoneDecryptedServerInfo = BleBootstrapCrypto.decryptServerInfoForTest(
            envelopeJson = serverEnvelope,
            carIdLowerHex = carIdLowerHex,
            expectedMode = BleBootstrapCrypto.MODE_PIN,
            expectedNa = na,
            rawIkm = pin.toByteArray(StandardCharsets.UTF_8),
        )
        assertEquals(plainServerInfo, phoneDecryptedServerInfo)
    }

    @Test
    fun bleWrapV1HistoryModeDerivesLinkKeyAndRoundTripsBothSortOrders() {
        val sharedSecret = ByteArray(32) { (0xA0 + it).toByte() }
        // Case 1: carId ("280feb020181") < phoneId ("dcbdec")
        val linkKeyA = BleBootstrapCrypto.deriveBleLinkKey(sharedSecret, "dcbdec", "280feb020181")
        assertEquals(32, linkKeyA.size)
        // Case 2: phoneId ("001122") < carId ("ffeeddccbbaa") -> lexicographical sort order flips
        val linkKeyB = BleBootstrapCrypto.deriveBleLinkKey(sharedSecret, "001122", "ffeeddccbbaa")
        val linkKeyBSame = BleBootstrapCrypto.deriveBleLinkKey(sharedSecret, "ffeeddccbbaa", "001122")
        assertArrayEquals(linkKeyB, linkKeyBSame)

        val na = ByteArray(32) { (0x30 + it).toByte() }
        val iv = ByteArray(12) { (0x50 + it).toByte() }
        val plainClientInfo = """{"id":"dcbdec","manufactures":"Xiaomi","type":1002,"band":1,"channel":36}"""
        val envelope = BleBootstrapCrypto.encryptClientInfoForTest(
            plainClientInfoJson = plainClientInfo,
            carIdLowerHex = "280feb020181",
            phoneId = "dcbdec",
            mode = BleBootstrapCrypto.MODE_HISTORY,
            rawIkm = linkKeyA,
            na = na,
            iv = iv,
        )

        // Missing link key -> NeedPin so CarWith immediately prompts for PIN
        val noKeyRes = BleBootstrapCrypto.decryptClientInfo(
            envelopeJson = envelope,
            carIdLowerHex = "280feb020181",
            pin = "833720",
            bleLinkKey = null,
        )
        assertTrue(noKeyRes is BleBootstrapCrypto.DecryptResult.NeedPin)

        // Valid link key -> Success + serverInfo round-trip
        val okRes = BleBootstrapCrypto.decryptClientInfo(
            envelopeJson = envelope,
            carIdLowerHex = "280feb020181",
            pin = "833720",
            bleLinkKey = linkKeyA,
        )
        assertTrue(okRes is BleBootstrapCrypto.DecryptResult.Success)
        val success = okRes as BleBootstrapCrypto.DecryptResult.Success
        assertEquals(plainClientInfo, success.plainJson)

        val serverJson = """{"ssid":"Lynk&Co_7454","psk":"88888888","mac":"28:0f:eb:02:01:82","freq":5745,"type":1002}"""
        val wrappedServer = BleBootstrapCrypto.encryptServerInfo(serverJson, "280feb020181", success.session)
        val phonePlain = BleBootstrapCrypto.decryptServerInfoForTest(
            envelopeJson = wrappedServer,
            carIdLowerHex = "280feb020181",
            expectedMode = BleBootstrapCrypto.MODE_HISTORY,
            expectedNa = na,
            rawIkm = linkKeyA,
        )
        assertEquals(serverJson, phonePlain)
    }

    @Test
    fun bleWrapV1WrongPinReturnsPinMismatchAndErrorEnvelopeMatchesCarWith() {
        val na = ByteArray(32) { 7 }
        val iv = ByteArray(12) { 9 }
        val envelope = BleBootstrapCrypto.encryptClientInfoForTest(
            plainClientInfoJson = """{"id":"dcbdec","manufactures":"Xiaomi"}""",
            carIdLowerHex = "280feb020181",
            phoneId = "dcbdec",
            mode = BleBootstrapCrypto.MODE_PIN,
            rawIkm = "123456".toByteArray(StandardCharsets.UTF_8),
            na = na,
            iv = iv,
        )
        val mismatch = BleBootstrapCrypto.decryptClientInfo(
            envelopeJson = envelope,
            carIdLowerHex = "280feb020181",
            pin = "654321",
        )
        assertTrue(mismatch is BleBootstrapCrypto.DecryptResult.PinMismatch)
        assertFalse(BleBootstrapCrypto.isEncryptedEnvelope("""{"id":"dcbdec","manufactures":"Xiaomi"}"""))

        val errNeedPin = BleBootstrapCrypto.buildErrorEnvelope(1001, BleBootstrapCrypto.ERR_MSG_NEED_PIN)
        assertTrue(errNeedPin.contains("\"msg\":\"error\""))
        assertTrue(errNeedPin.contains("\"message\":\"need pin\""))
        val errPinMismatch = BleBootstrapCrypto.buildErrorEnvelope(1002, BleBootstrapCrypto.ERR_MSG_PIN_MISMATCH)
        assertTrue(errPinMismatch.contains("\"message\":\"pin mismatch\""))
    }

    @Test
    fun xiaomiNeverReceivesZeroFrequencyOnApi28P2pFallback() {
        // Real channel reported -> exact MHz
        assertEquals(
            5745,
            VendorCompatPolicy.resolveReportedFrequencyMhz(
                reportedChannel = 149,
                vendor = PhoneVendor.XIAOMI,
                preferredChannel = 149,
                phoneBand = 1,
            ),
        )
        // API 28 unrestricted P2P GO (reportedChannel = 0): Xiaomi MUST get non-zero safe 5G MHz (avoiding CH 36!)
        assertEquals(
            5745,
            VendorCompatPolicy.resolveReportedFrequencyMhz(
                reportedChannel = 0,
                vendor = PhoneVendor.XIAOMI,
                preferredChannel = 36,
                phoneBand = 1,
            ),
        )
        // Xiaomi 2.4GHz fallback -> CH 6 (2437 MHz)
        assertEquals(
            2437,
            VendorCompatPolicy.resolveReportedFrequencyMhz(
                reportedChannel = 0,
                vendor = PhoneVendor.XIAOMI,
                preferredChannel = 149,
                phoneBand = 0,
            ),
        )
        // Non-Xiaomi keeps wildcard 0 when operating channel is truly unknown
        assertEquals(
            0,
            VendorCompatPolicy.resolveReportedFrequencyMhz(
                reportedChannel = 0,
                vendor = PhoneVendor.VIVO,
                preferredChannel = 149,
                phoneBand = 1,
            ),
        )
    }

    @Test
    fun pauseCastEnabledForCarWith17AndSkippedForLegacy15() {
        assertTrue(IccoaSessionServer.supportsPauseCast(sessionCompat1x = true, phoneProtoVersion = 1793))
        assertFalse(IccoaSessionServer.supportsPauseCast(sessionCompat1x = true, phoneProtoVersion = 1281))
        assertFalse(IccoaSessionServer.supportsPauseCast(sessionCompat1x = true, phoneProtoVersion = 0))
        assertTrue(IccoaSessionServer.supportsPauseCast(sessionCompat1x = false, phoneProtoVersion = 1281))
    }

    @Test
    fun authRequestDecodesCarWithPhoneIdAnd1805WorkModes() {
        val raw = ProtoWire.Writer().apply {
            writeInt32Force(1, 1793)
            writeBytes(6, ByteArray(32) { 1 })
            writeString(7, "dcbdec")
            writeString(8, "Xiaomi 17 Pro")
            writeBool(9, true)
            writeInt32Force(10, 1805) // 1 | 4 | 8 | 256 | 512 | 1024
            writeString(11, "CarWith")
        }.toByteArray()

        val msg = IccoaProto.decodeAuthRequest(raw)
        assertEquals(1793, msg.version)
        assertEquals("dcbdec", msg.phoneId)
        assertEquals(1805, msg.workModes)
        assertTrue(msg.userConfirmed)
        // Still lacks 0x800 (2048), so autoCompat1x = true and auth workMode is single-bit NORMAL_CAST (1)
        assertTrue(IccoaSessionServer.resolveSessionCompat1x(msg.workModes, protocolCompat10Override = false))
        assertTrue(IccoaSessionServer.supportsCenterFusionApps(msg.workModes))
        assertEquals(
            IccoaProto.WorkModes.NORMAL_CAST,
            IccoaSessionServer.selectAuthWorkMode(msg.workModes, IccoaProto.WorkModes.NORMAL_CAST, protocolCompat10 = true),
        )
    }

    @Test
    fun uibcKeyEventJsonMatchesCarWithUibcChannel() {
        val backDown = UibcInputClient.buildKeyEventJson(action = 0, keyCode = UibcInputClient.KEY_BACK, metaState = 0)
        assertEquals("""{"type":0,"action":0,"keycode":4,"metaState":0}""", backDown)
        val homeUp = UibcInputClient.buildKeyEventJson(action = 1, keyCode = UibcInputClient.KEY_CARWITH_HOME, metaState = 0)
        assertEquals("""{"type":0,"action":1,"keycode":8103,"metaState":0}""", homeUp)
        assertNotNull(homeUp)
    }

    @Test
    fun vivoQuotedTypeStringParsesExpectConnectType1002() {
        val vivoJson = """{"id":"b795ca","model":"老大的vivo X Fold6","name":"ConTest_9d4","pinCodeOrAuthentication":"000000","band":1,"mac":"1e:ba:b8:5b:6d:17","type":"1002","channel":149,"manufactures":"vivo"}"""
        val info = VendorCompatPolicy.parseBleClientInfo(vivoJson)
        assertEquals(PhoneVendor.VIVO, info.vendor)
        assertEquals(VendorCompatPolicy.CONNECT_TYPE_SOFTAP, info.expectConnectType)
        assertEquals(149, info.channel)
        assertTrue(info.isReconnectZeroPin)
    }
}
