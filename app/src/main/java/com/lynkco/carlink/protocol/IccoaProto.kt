package com.lynkco.carlink.protocol

import com.lynkco.carlink.carlink.NaviSnapshot

/**
 * ICCOA 2.0 / 3.0 Proto3 message codecs derived directly from app/src/main/proto/ucar.proto.
 */
object IccoaProto {

    // ControlIndex field numbers (from ucar.proto)
    object ControlMethod {
        const val HEARTBEAT = 1
        const val GET_PORT_REQUEST = 2
        const val GET_PORT_RESPONSE = 3
        const val NOTIFY_CAR_TO_FOREGROUND = 4
        const val NOTIFY_CAR_TO_BACKGROUND = 5
        const val NOTIFY_MIRROR_STATE = 7
        const val NOTIFY_AUDIO_PLAYER_STATE = 8
        const val NOTIFY_MUSIC_INFO = 10
        const val NOTIFY_NAVIGATION_INFO = 11
        const val CUSTOM_KEY_EVENT = 12
        const val DISCONNECT = 23
        const val GET_UCAR_CONFIG_REQUEST = 24
        const val GET_UCAR_CONFIG_RESPONSE = 25
        const val GET_APP_LIST_REQUEST = 26
        const val GET_APP_LIST_RESPONSE = 27
        const val GET_APP_DETAIL_INFO_REQUEST = 28
        const val GET_APP_DETAIL_INFO_RESPONSE = 29
        const val INVOKE_APP = 30
        const val APP_STATE_CHANGED = 31
        const val APP_LIST_CHANGED = 32
        const val POI_ADDRESS = 33
        const val PAUSE_CAST = 41
        const val EXTRA_CHANNEL_START_REQUEST = 44
        const val EXTRA_CHANNEL_START_RESPONSE = 45
        const val START_NEW_CAST_CHANNEL_REQUEST = 55
        const val START_NEW_CAST_CHANNEL_RESPONSE = 56
    }

    object AuthMethod {
        const val AUTH_REQUEST = 1
        const val AUTH_RESPONSE = 2
        const val AUTH_CONFIRM = 3
        const val GET_ATTRIBUTES_REQUEST = 4
        const val GET_ATTRIBUTES_RESPONSE = 5
    }

    object CertMethod {
        const val CAR_CERTIFICATE = 1
    }

    // ChannelType ports (verified from vivo Jovi InCar 7.0.0.9 ChannelType.java)
    object Ports {
        const val UIBC = 4321
        const val RTSP_PRIMARY = 7236
        const val RTSP_SECONDARY_CLUSTER = 7246
        const val RTP_PRIMARY = 15550
        const val RTP_SECONDARY_CLUSTER = 15560
        const val AUTH = 57209
        const val CONTROL = 57219
        const val MEDIA = 57229
        const val SENSOR = 57239
        const val CERT = 57249
    }

    // InvokeApp.invokeState (ucar.proto AppInvokeCategory)
    object AppInvokeCategory {
        const val START = 0
        const val STOP = 1
        const val PAUSE = 2
        const val RESUME = 3
        const val UPDATE = 4
    }

    // AppStateChanged.state (ucar.proto AppStateCategory)
    object AppStateCategory {
        const val STARTED = 0
        const val STOPPED = 1
        const val PAUSED = 2
        const val RESUMED = 3
        const val DESTROYED = 4
    }

    // WorkMode capability bitmask (verified from vivo ModeUtil.java)
    object WorkModes {
        const val NORMAL_CAST = 1
        const val APP_FULLSCREEN_CAST = 4
        const val APP_WINDOW_CAST = 8
        const val FUSION_DESKTOP_2_0_A = 256     // 0x100: ICCOA 2.0 Fusion Desktop
        const val FUSION_DESKTOP_2_0_B = 512     // 0x200: ICCOA 2.0 Fusion Desktop
        const val MULTI_SCREEN_FUSION_2_0 = 2048 // 0x800: unlocks StartNewCastChannel (7246/15560)
        // 0xB0D = NORMAL_CAST | APP_FULLSCREEN_CAST | APP_WINDOW_CAST | FUSION_DESKTOP_2_0 | MULTI_SCREEN_FUSION_2_0
        const val LYNKCO_DUAL_STREAM_DEFAULT =
            NORMAL_CAST or APP_FULLSCREEN_CAST or APP_WINDOW_CAST or
                FUSION_DESKTOP_2_0_A or FUSION_DESKTOP_2_0_B or MULTI_SCREEN_FUSION_2_0
    }

    data class CarConfigSpec(
        val carBrMac: ByteArray,
        val screenWidth: Int,
        val screenHeight: Int,
        val dpi: Int,
        val videoWidth: Int,
        val videoHeight: Int,
        val fps: Int,
        val supportP2p: Boolean,
        val supportSoftAp: Boolean,
        val defaultChannel: Int,
        val sdkVersion: String = "2.0.0-lynkco-820a",
        val workModes: Int = WorkModes.LYNKCO_DUAL_STREAM_DEFAULT,
        val supportLowLatencyDecodingMode: Boolean = true,
        val realDpi: Int = dpi,
    )

    fun encodeGetUCarConfigResponse(cfg: CarConfigSpec): ByteArray {
        return ProtoWire.Writer().apply {
            writeBytes(1, cfg.carBrMac)
            writeInt32(2, cfg.screenWidth)
            writeInt32(3, cfg.screenHeight)
            writeInt32(4, cfg.dpi)
            writeInt32(5, cfg.videoWidth)
            writeInt32(6, cfg.videoHeight)
            writeInt32(7, cfg.fps)
            writeBool(8, cfg.supportP2p)
            writeBool(9, cfg.supportSoftAp)
            writeInt32(11, cfg.defaultChannel)
            writeBool(13, true) // isSupportMic
            writeBool(14, cfg.supportLowLatencyDecodingMode)
            writeString(17, cfg.sdkVersion)
            writeInt32Force(18, cfg.workModes)
            writeBool(19, true) // isSupportPOINav
            writeBool(21, true) // isSupportHomeKey
            writeBool(22, true) // isSupportBackKey
            writeInt32(24, cfg.realDpi)
        }.toByteArray()
    }

    /** ICCOA 2.0/3.0: request phone to open second independent VirtualDisplay + WFD/RTSP channel. */
    fun encodeStartNewCastChannelRequest(port: Int = Ports.RTSP_SECONDARY_CLUSTER): ByteArray {
        return ProtoWire.Writer().apply {
            writeInt32Force(1, port)
        }.toByteArray()
    }

    fun decodeStartNewCastChannelResponse(bytes: ByteArray): Int {
        return ProtoWire.readFields(bytes).firstOrNull { it.number == 1 }?.varint?.toInt() ?: 0
    }

    /** ICCOA 2.0/3.0: invoke a specific phone app (e.g. AMap/BaiduMap) onto castChannelId (7236 or 7246). */
    fun encodeInvokeApp(
        appId: Int,
        packageName: String,
        invokeState: Int = 0, // AppInvokeCategory.START = 0
        displayMode: Int = 3, // LANDSCAPE_FULLSCREEN
        displayWidth: Int = 1920,
        displayHeight: Int = 720,
        rotation: Int = 1,    // 1 = LANDSCAPE (verified from Jovi InCar SpecialAppHandler.java:77)
        windowType: Int = 1,  // 1 = FULLSCREEN (verified from Jovi InCar SpecialAppHandler.java:78)
        castChannelId: Int = Ports.RTSP_SECONDARY_CLUSTER,
    ): ByteArray {
        val displayInfo = ProtoWire.Writer().apply {
            writeInt32(1, rotation)
            writeInt32(2, displayWidth)
            writeInt32(3, displayHeight)
            writeInt32(4, windowType)
        }.toByteArray()
        return ProtoWire.Writer().apply {
            writeInt32Force(1, appId)
            writeString(2, packageName)
            writeInt32Force(3, invokeState)
            writeInt32Force(4, displayMode)
            writeMessage(5, displayInfo)
            writeInt32Force(6, castChannelId)
        }.toByteArray()
    }

    fun encodeHeartbeat(timestampMs: Long = System.currentTimeMillis()): ByteArray {
        return ProtoWire.Writer().apply {
            writeVarintField(1, timestampMs)
        }.toByteArray()
    }

    fun encodeCarCertificate(certBytes: ByteArray): ByteArray {
        return ProtoWire.Writer().apply {
            writeBytes(1, certBytes)
        }.toByteArray()
    }

    data class AuthRequestMsg(
        val version: Int = 0,
        val authPk: ByteArray = ByteArray(0),
        val authPkHmac: ByteArray = ByteArray(0),
        val agreementPk: ByteArray = ByteArray(0),
        val agreementPkSig: ByteArray = ByteArray(0),
        val randomNa: ByteArray = ByteArray(0),
        val userConfirmed: Boolean = false,
        val productName: String = "",
        val workModes: Int = 0,
    )

    fun decodeAuthRequest(bytes: ByteArray): AuthRequestMsg {
        var ver = 0
        var authPk = ByteArray(0)
        var hmac = ByteArray(0)
        var agPk = ByteArray(0)
        var agSig = ByteArray(0)
        var na = ByteArray(0)
        var confirmed = false
        var name = ""
        var modes = 0
        for (f in ProtoWire.readFields(bytes)) {
            when (f.number) {
                1 -> ver = f.varint.toInt()
                2 -> authPk = f.bytes
                3 -> hmac = f.bytes
                4 -> agPk = f.bytes
                5 -> agSig = f.bytes
                6 -> na = f.bytes
                9 -> confirmed = f.varint != 0L
                10 -> modes = f.varint.toInt()
                8, 11 -> if (name.isEmpty()) name = f.bytes.toString(Charsets.UTF_8)
            }
        }
        return AuthRequestMsg(ver, authPk, hmac, agPk, agSig, na, confirmed, name, modes)
    }

    fun encodeAuthResponse(
        version: Int,
        authPk: ByteArray,
        authPkHmac: ByteArray,
        agreementPk: ByteArray,
        agreementPkSig: ByteArray,
        randomNb: ByteArray,
        resultCode: Int = 0,
        workModes: Int = WorkModes.LYNKCO_DUAL_STREAM_DEFAULT,
        dayOrNightMode: Int = 2,
        screenInfo: String = "1920_1080_240_1920_1080",
    ): ByteArray {
        return ProtoWire.Writer().apply {
            writeInt32Force(1, version)
            writeBytes(2, authPk)
            writeBytes(3, authPkHmac)
            writeBytes(4, agreementPk)
            writeBytes(5, agreementPkSig)
            writeBytes(6, randomNb)
            writeInt32Force(7, resultCode)
            writeInt32Force(8, workModes)
            writeInt32Force(9, dayOrNightMode)
            writeString(10, screenInfo)
        }.toByteArray()
    }

    fun decodeAuthConfirmCipher(bytes: ByteArray): ByteArray {
        return ProtoWire.readFields(bytes).firstOrNull { it.number == 1 }?.bytes ?: ByteArray(0)
    }

    fun decodeGetAttributesRequest(bytes: ByteArray): String {
        return ProtoWire.readFields(bytes).firstOrNull { it.number == 1 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
    }

    fun encodeGetAttributesResponse(jsonValues: String = "{}"): ByteArray {
        return ProtoWire.Writer().apply {
            writeString(1, jsonValues)
        }.toByteArray()
    }

    fun decodeNavigationInfo(bytes: ByteArray): NaviSnapshot {
        var navigating = false
        var icon: ByteArray? = null
        var dist = ""
        var unit = ""
        var op = ""
        var where = ""
        var t1 = ""
        var t2 = ""
        for (f in ProtoWire.readFields(bytes)) {
            when (f.number) {
                1 -> navigating = f.varint != 0L
                2 -> icon = f.bytes
                3 -> dist = f.bytes.toString(Charsets.UTF_8)
                4 -> unit = f.bytes.toString(Charsets.UTF_8)
                5 -> op = f.bytes.toString(Charsets.UTF_8)
                6 -> where = f.bytes.toString(Charsets.UTF_8)
                7 -> t1 = f.bytes.toString(Charsets.UTF_8)
                8 -> t2 = f.bytes.toString(Charsets.UTF_8)
            }
        }
        return NaviSnapshot(navigating, icon, dist, unit, op, where, t1, t2, System.currentTimeMillis())
    }

    data class PhoneAppInfo(
        val appId: Int,
        val category: Int,
        val label: String,
        val packageName: String = "",
        val iconBytes: ByteArray? = null,
    )

    fun decodeAppListResponse(bytes: ByteArray): List<PhoneAppInfo> {
        val result = ArrayList<PhoneAppInfo>()
        for (f in ProtoWire.readFields(bytes)) {
            if (f.number == 2) {
                var id = 0
                var label = ""
                var cat = 17
                for (sub in ProtoWire.readFields(f.bytes)) {
                    when (sub.number) {
                        1 -> id = sub.varint.toInt()
                        2 -> label = sub.bytes.toString(Charsets.UTF_8)
                        3 -> cat = sub.varint.toInt()
                    }
                }
                result += PhoneAppInfo(id, cat, label)
            }
        }
        return result
    }

    fun encodeGetAppDetailInfoRequest(appIds: List<Int>): ByteArray {
        return ProtoWire.Writer().apply {
            writeInt32Force(1, appIds.size)
            for (id in appIds) {
                writeInt32Force(2, id)
            }
        }.toByteArray()
    }

    fun decodeAppDetailInfoResponse(bytes: ByteArray): List<PhoneAppInfo> {
        val result = ArrayList<PhoneAppInfo>()
        for (f in ProtoWire.readFields(bytes)) {
            if (f.number == 2) {
                var id = 0
                var label = ""
                var cat = 17
                var pkg = ""
                var icon: ByteArray? = null
                for (sub in ProtoWire.readFields(f.bytes)) {
                    when (sub.number) {
                        1 -> id = sub.varint.toInt()
                        2 -> label = sub.bytes.toString(Charsets.UTF_8)
                        3 -> cat = sub.varint.toInt()
                        4 -> pkg = sub.bytes.toString(Charsets.UTF_8)
                        5 -> if (sub.bytes.isNotEmpty()) icon = sub.bytes
                    }
                }
                if (id != 0) {
                    result += PhoneAppInfo(id, cat, label, pkg, icon)
                }
            }
        }
        return result
    }

    fun encodeCustomKeyEvent(action: Int, keyCode: Int, castChannelId: Int = 1): ByteArray {
        return ProtoWire.Writer().apply {
            writeInt32Force(1, action)
            writeInt32Force(2, keyCode)
            writeInt32Force(3, castChannelId)
        }.toByteArray()
    }
}
