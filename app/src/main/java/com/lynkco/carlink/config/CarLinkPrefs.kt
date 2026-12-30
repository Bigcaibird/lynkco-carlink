package com.lynkco.carlink.config

import android.content.Context
import android.content.SharedPreferences

enum class ClusterMapMode(val label: String) {
    /** 模式 A：切到地图或一键上仪表时，将视频流直投到仪表副屏（全屏实时地图） */
    VIDEO_MAP("地图画面直投仪表"),

    /** 模式 B：中控保留完整 CarLink 画面，仪表副屏渲染导航卡片 + TBT 同步 */
    NAVI_CARD("双屏协同（仪表导航卡）");

    companion object {
        fun fromName(name: String?): ClusterMapMode =
            values().firstOrNull { it.name == name } ?: VIDEO_MAP
    }
}

enum class ClusterTheme(val label: String, val accentColor: Int) {
    FIGHTER_HUD("战斗机 HUD", 0xFF4ADE80.toInt()),
    NORDIC_ZEN("北欧极简", 0xFF38BDF8.toInt()),
    CYBER_MECHA("赛博霓虹", 0xFF00F0FF.toInt()),
    GT_TWIN_DIAL("经典 GT 双表", 0xFFDAB45C.toInt()),
    WTCR_RACING("领克赛道 WTCR", 0xFFFF661A.toInt()),
    SYNTHWAVE_VINYL("复古合成波", 0xFFF43FB4.toInt()),
    EVA_MECHA("机甲战术舱", 0xFFF59E0B.toInt()),
    ORIENTAL_INK("青绿夜山水", 0xFF2DD4BF.toInt()),
    LIQUID_NEBULA("流体星云玻璃", 0xFFA855F7.toInt());

    companion object {
        fun fromName(name: String?): ClusterTheme =
            values().firstOrNull { it.name == name } ?: FIGHTER_HUD
    }
}

enum class WirelessMode(val label: String) {
    SOFTAP_ONLY("仅车机热点"),
    SOFTAP_AND_P2P("车机热点 + P2P 兜底（推荐）"),
    P2P_ONLY("仅 Wi-Fi P2P（253 IP）");

    companion object {
        fun fromName(name: String?): WirelessMode =
            values().firstOrNull { it.name == name } ?: SOFTAP_AND_P2P
    }
}

enum class VivoDesktopMode(val label: String) {
    /** 方案 2：中控跑完整横屏车载桌面 (vivo ch=7246 / OPPO ch=7236)，仪表显示领克导航卡（锁屏/切微信常显） */
    CAR_LAUNCHER_NAVI_CARD("智能车载桌面 + 仪表导航卡"),

    /** 方案 3：中控提供真图标融合应用面板 (ch=7236)，仪表独占真虚拟屏高德地图 (vivo ch=7246 / OPPO ch=7237) */
    FUSION_APPS_CLUSTER_MAP("融合应用桌面 + 仪表独立高德"),

    /** 方案 4：仅 OPPO/一加 Car+ —— 中控原生 Car+ 桌面 (7236) + 仪表独立地图 (7237)；vivo 因 Jovi 内嵌屏独占高德单实例自动回退方案 2 */
    CAR_LAUNCHER_CLUSTER_MAP("车载桌面 + 仪表独立地图（仅 OPPO/一加）");

    companion object {
        fun fromName(name: String?): VivoDesktopMode =
            values().firstOrNull { it.name == name } ?: CAR_LAUNCHER_NAVI_CARD
    }
}

enum class ClusterAutoTrigger(val label: String) {
    /** 仅手机发起路线导航时自动开启仪表投屏，导航结束自动收起 */
    NAVI_ONLY("仅导航时"),

    /** CarLink 2.0 双流连接成功后即常显仪表高德地图（支持全时巡航），导航结束也不收起 */
    ON_CONNECT("连接即常显（全时巡航）"),

    /** 依托 820A 实时车速（speedKmh >= 1）自动开启仪表高德地图巡航，发起导航同样触发 */
    ON_DRIVING("车速 > 0（行车巡航）");

    companion object {
        fun fromName(name: String?): ClusterAutoTrigger =
            values().firstOrNull { it.name == name } ?: NAVI_ONLY
    }
}

enum class ClusterQualityMode(val label: String) {
    /** 自动：5GHz 下使用仪表原生 1920×720@30fps（240dpi），2.4GHz 自动降为 1280×480@30fps（160dpi）防花屏 */
    AUTO("自动（推荐）"),

    /** 手动：用户自行指定副屏分辨率与帧率 */
    MANUAL("手动自定义");

    companion object {
        fun fromName(name: String?): ClusterQualityMode =
            values().firstOrNull { it.name == name } ?: AUTO
    }
}

enum class ClusterResolution(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val label: String,
) {
    HD_1920x720(1920, 720, 240, "1920×720（原生超清）"),
    SD_1280x480(1280, 480, 160, "1280×480（流畅省带宽）");

    companion object {
        fun fromName(name: String?): ClusterResolution =
            values().firstOrNull { it.name == name } ?: HD_1920x720
    }
}

data class ClusterStreamSpec(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val fps: Int,
) {
    companion object {
        fun resolve(
            is5Ghz: Boolean,
            mode: ClusterQualityMode,
            manualResolution: ClusterResolution,
            manualFps: Int,
        ): ClusterStreamSpec = when (mode) {
            ClusterQualityMode.AUTO -> if (is5Ghz) {
                ClusterStreamSpec(
                    width = ClusterResolution.HD_1920x720.width,
                    height = ClusterResolution.HD_1920x720.height,
                    dpi = ClusterResolution.HD_1920x720.dpi,
                    fps = 30,
                )
            } else {
                ClusterStreamSpec(
                    width = ClusterResolution.SD_1280x480.width,
                    height = ClusterResolution.SD_1280x480.height,
                    dpi = ClusterResolution.SD_1280x480.dpi,
                    fps = 30,
                )
            }
            ClusterQualityMode.MANUAL -> ClusterStreamSpec(
                width = manualResolution.width,
                height = manualResolution.height,
                dpi = manualResolution.dpi,
                fps = if (manualFps >= 60) 60 else 30,
            )
        }
    }
}

class CarLinkPrefs(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val sp: SharedPreferences =
        appContext.getSharedPreferences("lynkco_carlink_prefs", Context.MODE_PRIVATE)

    var carName: String
        get() = sp.getString(KEY_CAR_NAME, "Lynk&Co 820A").orEmpty().ifBlank { "Lynk&Co 820A" }
        set(value) {
            val v = value.trim().ifEmpty { "Lynk&Co 820A" }
            sp.edit().putString(KEY_CAR_NAME, v).apply()
        }

    var wirelessMode: WirelessMode
        get() = WirelessMode.fromName(sp.getString(KEY_WIRELESS_MODE, WirelessMode.SOFTAP_AND_P2P.name))
        set(value) = sp.edit().putString(KEY_WIRELESS_MODE, value.name).apply()

    /** 优先 5GHz 信道 149（5745 MHz，零蓝牙同频干扰、无花屏）；如需 2.4GHz 可选 1 / 6 / 11 */
    var wifi24gChannel: Int
        get() = sp.getInt(KEY_WIFI_24G_CHANNEL, 149)
        set(value) = sp.edit().putInt(KEY_WIFI_24G_CHANNEL, value).apply()

    var fps: Int
        get() = sp.getInt(KEY_FPS, 60)
        set(value) = sp.edit().putInt(KEY_FPS, value.coerceIn(30, 60)).apply()

    var dpi: Int
        get() = sp.getInt(KEY_DPI, 240)
        set(value) = sp.edit().putInt(KEY_DPI, value.coerceIn(120, 480)).apply()

    var clusterEnabled: Boolean
        get() = sp.getBoolean(KEY_CLUSTER_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_CLUSTER_ENABLED, value).apply()

    var clusterMapMode: ClusterMapMode
        get() = ClusterMapMode.fromName(sp.getString(KEY_CLUSTER_MODE, ClusterMapMode.VIDEO_MAP.name))
        set(value) = sp.edit().putString(KEY_CLUSTER_MODE, value.name).apply()

    /** 仪表副屏视觉主题：极简全景 / 战斗机 HUD / 赛博霓虹机甲 / 超跑双翼圆表 */
    var clusterTheme: ClusterTheme
        get() = ClusterTheme.fromName(sp.getString(KEY_CLUSTER_THEME, ClusterTheme.FIGHTER_HUD.name))
        set(value) = sp.edit().putString(KEY_CLUSTER_THEME, value.name).apply()

    var autoRouteMapToCluster: Boolean
        get() = sp.getBoolean(KEY_AUTO_MAP_CLUSTER, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_MAP_CLUSTER, value).apply()

    var sendAmapFirstFrameCompat: Boolean
        get() = sp.getBoolean(KEY_AMAP_COMPAT, true)
        set(value) = sp.edit().putBoolean(KEY_AMAP_COMPAT, value).apply()

    /** 副屏地图缩放百分比：80..220（默认 116%） */
    var clusterZoomPercent: Int
        get() = sp.getInt(KEY_CLUSTER_ZOOM, DEFAULT_CLUSTER_ZOOM).coerceIn(80, 220)
        set(value) = sp.edit().putInt(KEY_CLUSTER_ZOOM, value.coerceIn(80, 220)).apply()

    /** 副屏地图水平偏移 X（px）：-450..450（默认 +40，让地图车标落在 D/E/F 右侧中央黄金区） */
    var clusterOffsetX: Int
        get() = sp.getInt(KEY_CLUSTER_OFFSET_X, DEFAULT_CLUSTER_OFFSET_X).coerceIn(-450, 450)
        set(value) = sp.edit().putInt(KEY_CLUSTER_OFFSET_X, value.coerceIn(-450, 450)).apply()

    /** 副屏地图垂直偏移 Y（px）：-300..300（默认 +20） */
    var clusterOffsetY: Int
        get() = sp.getInt(KEY_CLUSTER_OFFSET_Y, DEFAULT_CLUSTER_OFFSET_Y).coerceIn(-300, 300)
        set(value) = sp.edit().putInt(KEY_CLUSTER_OFFSET_Y, value.coerceIn(-300, 300)).apply()

    /** 副屏左右领克暗角渐变遮罩开关 */
    var clusterVignetteEnabled: Boolean
        get() = sp.getBoolean(KEY_CLUSTER_VIGNETTE, true)
        set(value) = sp.edit().putBoolean(KEY_CLUSTER_VIGNETTE, value).apply()

    var parallelCarWith: Boolean
        get() = sp.getBoolean("parallel_carwith", false)
        set(value) = sp.edit().putBoolean("parallel_carwith", value).apply()

    /** 常用导航目的地（含家/公司快捷槽位及收藏列表，供投屏菜单一键发送） */
    fun getSavedDestinations(): List<com.lynkco.carlink.protocol.SavedPoiDestination> {
        val raw = sp.getString(KEY_SAVED_POIS_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<com.lynkco.carlink.protocol.SavedPoiDestination>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (!com.lynkco.carlink.protocol.PoiDestinationParser.isValidLatLng(lat, lng)) continue
                val name = obj.optString("name", "").trim().ifBlank { "导航目的地" }
                val id = obj.optString("id", "").ifBlank { "${name}_$i" }
                val addr = obj.optString("address", "").trim()
                val slot = obj.optString("slot", "").trim()
                out += com.lynkco.carlink.protocol.SavedPoiDestination(id, name, addr, lat, lng, slot)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun upsertSavedDestination(poi: com.lynkco.carlink.protocol.SavedPoiDestination) {
        val list = getSavedDestinations().toMutableList()
        if (poi.slot.isNotBlank()) {
            list.removeAll { it.slot == poi.slot }
        }
        list.removeAll { it.id == poi.id }
        list.add(0, poi)
        val trimmed = list.sortedBy {
            when (it.slot) {
                com.lynkco.carlink.protocol.PoiDestinationParser.SLOT_HOME -> 0
                com.lynkco.carlink.protocol.PoiDestinationParser.SLOT_COMPANY -> 1
                else -> 2
            }
        }.take(MAX_SAVED_POIS)
        saveDestinationList(trimmed)
    }

    fun removeSavedDestination(id: String) {
        val filtered = getSavedDestinations().filterNot { it.id == id }
        saveDestinationList(filtered)
    }

    private fun saveDestinationList(list: List<com.lynkco.carlink.protocol.SavedPoiDestination>) {
        val arr = org.json.JSONArray()
        for (p in list) {
            arr.put(
                org.json.JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("address", p.address)
                    put("lat", p.latitude)
                    put("lng", p.longitude)
                    put("slot", p.slot)
                },
            )
        }
        sp.edit().putString(KEY_SAVED_POIS_JSON, arr.toString()).apply()
    }

    /** 低版本手机兼容模式：开启后 BLE 广播 1.0 且不声明 2.0 融合双流位（默认关闭，走 ICCOA 2.0/3.0） */
    var protocolCompat10: Boolean
        get() = sp.getBoolean(KEY_PROTOCOL_COMPAT_10, false)
        set(value) = sp.edit().putBoolean(KEY_PROTOCOL_COMPAT_10, value).apply()

    /** 开机自启：车机上电/启动完成自动拉起服务与界面（双写 DE 设备保护存储，兼容 FBE 加密车机） */
    var autoStartOnBoot: Boolean
        get() = sp.getBoolean(KEY_AUTO_START_ON_BOOT, false)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_START_ON_BOOT, value).commit()
            try {
                appContext.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_BOOT, value)
                    .commit()
            } catch (_: Throwable) {
            }
        }

    /** vivo 2.0/3.0 双流布局模式（支持运行时即时切换） */
    var vivoDesktopMode: VivoDesktopMode
        get() = VivoDesktopMode.fromName(sp.getString(KEY_VIVO_DESKTOP_MODE, VivoDesktopMode.CAR_LAUNCHER_NAVI_CARD.name))
        set(value) = sp.edit().putString(KEY_VIVO_DESKTOP_MODE, value.name).apply()

    /** 日夜模式持久化（AppCompatDelegate.MODE_NIGHT_*） */
    var nightMode: Int
        get() = sp.getInt(KEY_NIGHT_MODE, -1) // -1 = MODE_NIGHT_FOLLOW_SYSTEM
        set(value) = sp.edit().putInt(KEY_NIGHT_MODE, value).apply()

    /** 真全屏沉浸模式（隐藏顶部状态栏与底部 Dock 栏，默认开启） */
    var immersiveFullscreen: Boolean
        get() = sp.getBoolean(KEY_IMMERSIVE_FULLSCREEN, true)
        set(value) = sp.edit().putBoolean(KEY_IMMERSIVE_FULLSCREEN, value).apply()

    /** 检测到 820A 热点 13 IP DHCP 地址池耗尽时，优先自动重启热点释放内存租约（默认开启） */
    var autoResetSoftApOnDhcpFull: Boolean
        get() = sp.getBoolean(KEY_AUTO_RESET_SOFTAP_DHCP, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_RESET_SOFTAP_DHCP, value).apply()

    /** 副屏画质模式：自动（5G 原生 1920×720@30 / 2.4G 1280×480@30）或手动 */
    var clusterQualityMode: ClusterQualityMode
        get() = ClusterQualityMode.fromName(sp.getString(KEY_CLUSTER_QUALITY_MODE, ClusterQualityMode.AUTO.name))
        set(value) = sp.edit().putString(KEY_CLUSTER_QUALITY_MODE, value.name).apply()

    /** 手动模式下的副屏分辨率 */
    var clusterManualResolution: ClusterResolution
        get() = ClusterResolution.fromName(sp.getString(KEY_CLUSTER_MANUAL_RES, ClusterResolution.HD_1920x720.name))
        set(value) = sp.edit().putString(KEY_CLUSTER_MANUAL_RES, value.name).apply()

    /** 手动模式下的副屏帧率（30 / 60） */
    var clusterManualFps: Int
        get() = sp.getInt(KEY_CLUSTER_MANUAL_FPS, 30).let { if (it >= 60) 60 else 30 }
        set(value) = sp.edit().putInt(KEY_CLUSTER_MANUAL_FPS, if (value >= 60) 60 else 30).apply()

    var clusterAutoTrigger: ClusterAutoTrigger
        get() = ClusterAutoTrigger.fromName(sp.getString(KEY_CLUSTER_AUTO_TRIGGER, ClusterAutoTrigger.NAVI_ONLY.name))
        set(value) = sp.edit().putString(KEY_CLUSTER_AUTO_TRIGGER, value.name).apply()

    fun resetClusterViewport() {
        clusterZoomPercent = DEFAULT_CLUSTER_ZOOM
        clusterOffsetX = DEFAULT_CLUSTER_OFFSET_X
        clusterOffsetY = DEFAULT_CLUSTER_OFFSET_Y
        clusterVignetteEnabled = true
    }

    fun diagnosticDump(): String = buildString {
        appendLine("carName=$carName")
        appendLine("wirelessMode=$wirelessMode")
        appendLine("wifi24gChannel=$wifi24gChannel")
        appendLine("fps=$fps")
        appendLine("dpi=$dpi")
        appendLine("clusterEnabled=$clusterEnabled")
        appendLine("clusterMapMode=$clusterMapMode")
        appendLine("clusterTheme=$clusterTheme")
        appendLine("autoRouteMapToCluster=$autoRouteMapToCluster")
        appendLine("sendAmapFirstFrameCompat=$sendAmapFirstFrameCompat")
        appendLine("vivoDesktopMode=$vivoDesktopMode")
        appendLine("clusterZoomPercent=$clusterZoomPercent")
        appendLine("clusterOffsetX=$clusterOffsetX")
        appendLine("clusterOffsetY=$clusterOffsetY")
        appendLine("clusterVignetteEnabled=$clusterVignetteEnabled")
        appendLine("clusterQualityMode=$clusterQualityMode")
        appendLine("clusterManualResolution=$clusterManualResolution")
        appendLine("clusterManualFps=$clusterManualFps")
        appendLine("clusterAutoTrigger=$clusterAutoTrigger")
        appendLine("protocolCompat10=$protocolCompat10")
        appendLine("autoStartOnBoot=$autoStartOnBoot")
        appendLine("autoResetSoftApOnDhcpFull=$autoResetSoftApOnDhcpFull")
        appendLine("nightMode=$nightMode")
    }

    companion object {
        const val DEFAULT_CLUSTER_ZOOM = 116
        const val DEFAULT_CLUSTER_OFFSET_X = 40
        const val DEFAULT_CLUSTER_OFFSET_Y = 20

        private const val KEY_CAR_NAME = "car_name"
        private const val KEY_WIRELESS_MODE = "wireless_mode"
        private const val KEY_WIFI_24G_CHANNEL = "wifi_24g_channel"
        private const val KEY_FPS = "fps"
        private const val KEY_DPI = "dpi"
        private const val KEY_CLUSTER_ENABLED = "cluster_enabled"
        private const val KEY_CLUSTER_MODE = "cluster_mode"
        private const val KEY_CLUSTER_THEME = "cluster_theme"
        private const val KEY_AUTO_MAP_CLUSTER = "auto_map_cluster"
        private const val KEY_AMAP_COMPAT = "amap_compat"
        private const val KEY_VIVO_DESKTOP_MODE = "vivo_desktop_mode"
        private const val KEY_CLUSTER_ZOOM = "cluster_zoom_pct"
        private const val KEY_CLUSTER_OFFSET_X = "cluster_offset_x"
        private const val KEY_CLUSTER_OFFSET_Y = "cluster_offset_y"
        private const val KEY_CLUSTER_VIGNETTE = "cluster_vignette"
        private const val KEY_PROTOCOL_COMPAT_10 = "protocol_compat_10"
        private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
        private const val KEY_NIGHT_MODE = "night_mode"
        private const val KEY_IMMERSIVE_FULLSCREEN = "immersive_fullscreen"
        private const val KEY_AUTO_RESET_SOFTAP_DHCP = "auto_reset_softap_on_dhcp_full"
        private const val KEY_CLUSTER_QUALITY_MODE = "cluster_quality_mode"
        private const val KEY_CLUSTER_MANUAL_RES = "cluster_manual_res"
        private const val KEY_CLUSTER_MANUAL_FPS = "cluster_manual_fps"
        private const val KEY_CLUSTER_AUTO_TRIGGER = "cluster_auto_trigger"
        private const val KEY_SAVED_POIS_JSON = "saved_pois_json"
        private const val MAX_SAVED_POIS = 12
        private const val DE_PREFS_NAME = "lynkco_carlink_boot_de"

        /**
         * Read auto-start flag safely from Device Protected Storage (available during LOCKED_BOOT_COMPLETED)
         * or fall back to Credential Encrypted SharedPreferences once unlocked.
         */
        fun readAutoStartSafely(context: Context): Boolean {
            try {
                val deSp = context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
                if (deSp.contains(KEY_AUTO_START_ON_BOOT)) {
                    return deSp.getBoolean(KEY_AUTO_START_ON_BOOT, false)
                }
            } catch (_: Throwable) {
            }
            return try {
                context.getSharedPreferences("lynkco_carlink_prefs", Context.MODE_PRIVATE)
                    .getBoolean(KEY_AUTO_START_ON_BOOT, false)
            } catch (_: Throwable) {
                false
            }
        }
    }
}
