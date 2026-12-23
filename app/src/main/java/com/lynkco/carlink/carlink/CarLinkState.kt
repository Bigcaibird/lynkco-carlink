package com.lynkco.carlink.carlink

enum class LinkPhase(val label: String) {
    IDLE("未启动"),
    INITIALIZING("正在初始化 SDK…"),
    ADVERTISING("等待手机连接（BLE 广播中）"),
    CONNECTING("正在建立 2.4G 无线通道…"),
    CONNECTED("已连接"),
    CASTING("投屏进行中"),
    ERROR("初始化/连接异常")
}

enum class VideoTarget(val label: String) {
    CENTER("中控屏"),
    CLUSTER("仪表副屏（地图专用）")
}

data class NaviSnapshot(
    val navigating: Boolean = false,
    val directionIcon: ByteArray? = null,
    val distance: String = "",
    val distanceUnit: String = "",
    val operation: String = "",
    val where: String = "",
    val title1: String = "",
    val title2: String = "",
    val updatedAtMs: Long = 0L,
) {
    /**
     * Vivo Jovi InCar frequently emits NOTIFY_NAVIGATION_INFO in pairs: a full TBT packet
     * immediately followed (2–100ms later) by a `nav=true` status/ETA-only packet whose
     * distance/operation/where/icon fields are empty. Preserve previous TBT fields while
     * navigating instead of wiping the cluster TBT card back to the standby placeholder.
     */
    fun mergeWith(incoming: NaviSnapshot): NaviSnapshot {
        if (!incoming.navigating) return incoming
        if (!navigating) return incoming
        val incomingHasTurn = incoming.distance.isNotBlank() ||
            incoming.operation.isNotBlank() ||
            incoming.where.isNotBlank()
        val incomingIcon = incoming.directionIcon?.takeIf { it.isNotEmpty() }
        return if (incomingHasTurn) {
            incoming.copy(
                directionIcon = incomingIcon ?: directionIcon,
                title1 = incoming.title1.ifBlank { title1 },
                title2 = incoming.title2.ifBlank { title2 },
            )
        } else {
            copy(
                navigating = true,
                directionIcon = incomingIcon ?: directionIcon,
                title1 = incoming.title1.ifBlank { title1 },
                title2 = incoming.title2.ifBlank { title2 },
                updatedAtMs = incoming.updatedAtMs,
            )
        }
    }
}

data class CarLinkState(
    val phase: LinkPhase = LinkPhase.IDLE,
    val pinCode: String = "------",
    val deviceName: String = "Lynk&Co 820A",
    val peerDeviceId: String = "",
    val progress: Int = 0,
    val videoTarget: VideoTarget = VideoTarget.CENTER,
    val activeMapApp: Boolean = false,
    val activeAppName: String = "",
    val clusterDisplayLabel: String = "未检测到副屏",
    val clusterDimActive: Boolean = false,
    val navi: NaviSnapshot = NaviSnapshot(),
    val statusDetail: String = "点击下方或自动开始广播",
    val centerVideoRotation: Int = 0,
    val centerVideoW: Int = 0,
    val centerVideoH: Int = 0,
    val centerAppPkg: String = "",
    val scheme3Active: Boolean = false,
)
