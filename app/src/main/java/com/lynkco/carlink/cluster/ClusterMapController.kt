package com.lynkco.carlink.cluster

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import com.lynkco.carlink.carlink.CarLinkManager
import com.lynkco.carlink.carlink.MusicSnapshot
import com.lynkco.carlink.carlink.NaviSnapshot
import com.lynkco.carlink.carlink.VideoTarget
import com.lynkco.carlink.config.CarLinkPrefs
import com.lynkco.carlink.config.ClusterAutoTrigger
import com.lynkco.carlink.config.ClusterMapMode
import com.lynkco.carlink.config.ClusterTheme
import java.lang.ref.WeakReference

/**
 * Pure-Kotlin decision policy for cruise-mode instrument cluster map auto-triggering.
 * Because ICCOA `NotifyNavigationInfo` has no cruise field and 820A cannot read gear state,
 * cruise projection uses either connection-ready (`ON_CONNECT`) or real CAN speed (`ON_DRIVING`).
 */
object ClusterCruisePolicy {
    const val DRIVING_SPEED_THRESHOLD_KMH = 1.0f

    fun shouldAutoOpenForCruise(
        trigger: ClusterAutoTrigger,
        clusterEnabled: Boolean,
        autoRoute: Boolean,
        isDualStream: Boolean,
        isVideoMapMode: Boolean,
        sessionConnected: Boolean,
        speedKmh: Float,
        suppressedByUser: Boolean = false,
    ): Boolean {
        if (suppressedByUser || !clusterEnabled || !autoRoute || !isDualStream || !isVideoMapMode || !sessionConnected) {
            return false
        }
        return when (trigger) {
            ClusterAutoTrigger.NAVI_ONLY -> false
            ClusterAutoTrigger.ON_CONNECT -> true
            ClusterAutoTrigger.ON_DRIVING -> speedKmh >= DRIVING_SPEED_THRESHOLD_KMH
        }
    }

    fun shouldAutoCloseOnNaviEnd(
        trigger: ClusterAutoTrigger,
        isVideoMapMode: Boolean,
    ): Boolean = !(isVideoMapMode && trigger != ClusterAutoTrigger.NAVI_ONLY)
}

/**
 * Coordinates Lynk&Co 820A instrument cluster map projection:
 * - Talks to DimClusterBridge (DimInteraction.setPresentationToDimSwitch + AMap first-frame compat)
 * - Watches secondary Presentation Display via ClusterDisplayFinder
 * - Hosts ClusterMapPresentation and routes CarLinkManager video stream / NavigationInfo
 */
class ClusterMapController(
    private val context: Context,
    private val prefs: CarLinkPrefs,
    private val carLinkManager: CarLinkManager,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dimBridge = DimClusterBridge(context)
    private val displayFinder = ClusterDisplayFinder(context) { display ->
        onClusterDisplayChanged(display)
    }
    private val telemetryBridge = VehicleClusterDataBridge(context) { data ->
        lastTelemetry = data
        mainHandler.post {
            presentation?.renderTelemetry(data)
            if (data.speedKmh >= ClusterCruisePolicy.DRIVING_SPEED_THRESHOLD_KMH) {
                evaluateCruiseAutoOpen("行车巡航（车速 ${data.speedKmh.toInt()} km/h）")
            }
        }
    }
    private var lastTelemetry: ClusterTelemetryData = ClusterTelemetryData()

    private var currentDisplay: Display? = null
    private var presentation: ClusterMapPresentation? = null
    private var clusterSurface: Surface? = null
    private var clusterW = 0
    private var clusterH = 0
    private var presentationRequested = false
    private var autoOpenedByNavi = false
    private var autoOpenedByCruise = false
    private var cruiseDismissedByUser = false
    private var hostActivityRef: WeakReference<Activity>? = null
    private var presentationHostHash: Int = 0
    private var migrationGraceUntilMs: Long = 0L
    private var pendingNaviEndClose: Runnable? = null

    private fun cancelPendingNaviEndClose() {
        pendingNaviEndClose?.let { mainHandler.removeCallbacks(it) }
        pendingNaviEndClose = null
    }

    fun bindHostActivity(activity: Activity?) {
        hostActivityRef = if (activity != null) WeakReference(activity) else null
        if (activity != null && presentationRequested) {
            val newHash = System.identityHashCode(activity)
            val disp = currentDisplay ?: displayFinder.findClusterDisplay()
            if (disp != null && (presentation == null || presentation?.isShowing != true || presentationHostHash != newHash)) {
                currentDisplay = disp
                mainHandler.post {
                    if (presentationRequested && !activity.isFinishing && !activity.isDestroyed) {
                        showPresentationOn(disp)
                    }
                }
            }
        }
    }

    fun startMonitoring() {
        displayFinder.start()
        telemetryBridge.start()
        updateManagerClusterStatus()
    }

    fun stopMonitoring() {
        hideClusterPresentation()
        telemetryBridge.stop()
        displayFinder.stop()
    }

    fun onClusterAutoTriggerChanged(trigger: ClusterAutoTrigger) {
        prefs.clusterAutoTrigger = trigger
        cruiseDismissedByUser = false
        carLinkManager.appendLog("仪表自动投屏时机 -> ${trigger.label}")
        mainHandler.post {
            if (trigger == ClusterAutoTrigger.NAVI_ONLY &&
                presentationRequested &&
                autoOpenedByCruise &&
                !carLinkManager.state.navi.navigating
            ) {
                carLinkManager.appendLog("已切回仅导航时 -> 自动收起巡航仪表投屏")
                disableClusterProjection(userInitiated = false)
            } else {
                evaluateCruiseAutoOpen("切换为${trigger.label}")
            }
        }
    }

    fun evaluateCruiseAutoOpen(reasonPrefix: String = "巡航自动投屏"): Boolean {
        if (presentationRequested) return false
        if (carLinkManager.isMapActiveOnCenter()) return false
        val shouldOpen = ClusterCruisePolicy.shouldAutoOpenForCruise(
            trigger = prefs.clusterAutoTrigger,
            clusterEnabled = prefs.clusterEnabled,
            autoRoute = prefs.autoRouteMapToCluster,
            isDualStream = carLinkManager.isDualStreamSession(),
            isVideoMapMode = prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP,
            sessionConnected = carLinkManager.isSessionActive(),
            speedKmh = lastTelemetry.speedKmh,
            suppressedByUser = cruiseDismissedByUser,
        )
        if (!shouldOpen) return false
        autoOpenedByCruise = true
        enableClusterProjection(reason = "$reasonPrefix -> 自动开启仪表地图", fromCruise = true)
        return true
    }

    fun setMode(mode: ClusterMapMode) {
        prefs.clusterMapMode = mode
        mainHandler.post {
            presentation?.applyMode(mode)
            if (presentationRequested) {
                if (mode == ClusterMapMode.VIDEO_MAP) {
                    // Grant an 8s migration grace window so transient nav=false during 7236->7246
                    // display reparenting cannot prematurely close cluster projection.
                    migrationGraceUntilMs = System.currentTimeMillis() + MIGRATION_GRACE_MS
                    cancelPendingNaviEndClose()
                    carLinkManager.switchVideoTarget(VideoTarget.CLUSTER)
                } else {
                    presentation?.renderNavi(carLinkManager.state.navi)
                    carLinkManager.switchVideoTarget(VideoTarget.CENTER)
                }
            }
        }
        carLinkManager.appendLog("Cluster mode switched -> ${mode.label}")
    }

    fun setTheme(theme: ClusterTheme) {
        prefs.clusterTheme = theme
        mainHandler.post {
            presentation?.applyTheme(theme)
        }
        carLinkManager.appendLog("Cluster theme switched -> ${theme.label}")
    }

    /**
     * Called automatically when CarLink detects a phone MAP app entering/leaving foreground.
     */
    fun onPhoneMapForegroundChanged(isMapForeground: Boolean, appName: String) {
        if (!prefs.clusterEnabled) return
        mainHandler.post {
            if (isMapForeground) {
                carLinkManager.appendLog("Detected phone MAP app [$appName] -> enabling cluster projection")
                enableClusterProjection(reason = "地图应用 [$appName] 已激活")
            } else if (prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                carLinkManager.appendLog("Left phone MAP app -> returning video stream to center display")
                carLinkManager.switchVideoTarget(VideoTarget.CENTER)
                disableClusterProjection()
            }
        }
    }

    fun onNavigationStartedByTts() {
        mainHandler.post {
            cancelPendingNaviEndClose()
            if (!prefs.clusterEnabled || !prefs.autoRouteMapToCluster) return@post
            val mapOnCenter = carLinkManager.isMapActiveOnCenter()
            if (!presentationRequested) {
                autoOpenedByNavi = true
                if (mapOnCenter && prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                    // Keep AMap alive on center ch=7236 and show live TBT card on cluster instead of stealing AMap
                    setMode(ClusterMapMode.NAVI_CARD)
                }
                enableClusterProjection(reason = "检测到导航语音播报 -> 自动投仪表")
            } else if (!mapOnCenter && prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP && carLinkManager.needsClusterMapRecovery()) {
                carLinkManager.appendLog("Navigation TTS detected while cluster MAP stale -> pulling AMap back to ch=7246")
                carLinkManager.switchVideoTarget(VideoTarget.CLUSTER)
            }
        }
    }

    fun onNavigationUpdated(navi: NaviSnapshot) {
        mainHandler.post {
            presentation?.renderNavi(navi)
            if (prefs.clusterEnabled && prefs.autoRouteMapToCluster) {
                if (navi.navigating) {
                    cancelPendingNaviEndClose()
                    autoOpenedByCruise = false
                    val mapOnCenter = carLinkManager.isMapActiveOnCenter()
                    if (!presentationRequested) {
                        autoOpenedByNavi = true
                        if (mapOnCenter && prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                            setMode(ClusterMapMode.NAVI_CARD)
                        }
                        enableClusterProjection(reason = "检测到发起导航 -> 自动仪表投屏")
                    } else if (!mapOnCenter && prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP && carLinkManager.needsClusterMapRecovery()) {
                        carLinkManager.appendLog("NAVI nav=true while cluster MAP stale -> pulling AMap back to ch=7246")
                        carLinkManager.switchVideoTarget(VideoTarget.CLUSTER)
                    }
                } else if (presentationRequested && pendingNaviEndClose == null) {
                    if (!ClusterCruisePolicy.shouldAutoCloseOnNaviEnd(
                            trigger = prefs.clusterAutoTrigger,
                            isVideoMapMode = prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP,
                        )
                    ) {
                        carLinkManager.appendLog("Navigation nav=false received -> 当前为${prefs.clusterAutoTrigger.label}，保持仪表高德巡航")
                        return@post
                    }
                    // Debounce nav=false so transient pauses while AMap reparents between ch=7236 and ch=7246
                    // do not tear down cluster projection or kill active navigation.
                    val now = System.currentTimeMillis()
                    val graceRemain = (migrationGraceUntilMs - now).coerceAtLeast(0L)
                    val delayMs = maxOf(NAVI_END_DEBOUNCE_MS, graceRemain)
                    carLinkManager.appendLog("Navigation nav=false received -> waiting ${delayMs}ms debounce before closing cluster")
                    val task = Runnable {
                        pendingNaviEndClose = null
                        if (presentationRequested && !carLinkManager.state.navi.navigating) {
                            autoOpenedByNavi = false
                            carLinkManager.appendLog("Navigation confirmed ended (nav=false after debounce) -> auto-closing cluster projection")
                            disableClusterProjection()
                        }
                    }
                    pendingNaviEndClose = task
                    mainHandler.postDelayed(task, delayMs)
                }
            }
        }
    }

    fun onClusterVideoRendering(vw: Int, vh: Int) {
        mainHandler.post {
            presentation?.onVideoFramesActive(vw, vh)
        }
    }

    fun onSecondaryStreamUnavailable() {
        mainHandler.post {
            if (!presentationRequested) return@post
            presentation?.applyMode(ClusterMapMode.NAVI_CARD)
            presentation?.renderNavi(carLinkManager.state.navi)
            carLinkManager.appendLog("Cluster fallback -> 双屏协同仪表导航卡已渲染")
        }
    }

    fun onSessionDisconnected() {
        mainHandler.post {
            cruiseDismissedByUser = false
            disableClusterProjection(userInitiated = false)
        }
    }

    fun onMusicUpdated(music: MusicSnapshot) {
        telemetryBridge.injectPhoneMusic(music)
    }

    fun getLatestTelemetry(): ClusterTelemetryData = lastTelemetry

    /**
     * Manual toggle or AVD self-test trigger: requests DIM cluster projection and shows Presentation.
     */
    fun enableClusterProjection(
        reason: String = "手动开启仪表投地图",
        fromCruise: Boolean = false,
    ) {
        mainHandler.post {
            cancelPendingNaviEndClose()
            if (!fromCruise) {
                cruiseDismissedByUser = false
                autoOpenedByCruise = false
            }
            presentationRequested = true
            // In Scheme 3, if AMap is currently active on the center screen, show TBT NAVI_CARD
            // on the cluster instead of an empty VIDEO_MAP placeholder.
            if (carLinkManager.isMapActiveOnCenter() && prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                prefs.clusterMapMode = ClusterMapMode.NAVI_CARD
            }
            if (prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                migrationGraceUntilMs = System.currentTimeMillis() + MIGRATION_GRACE_MS
            }
            val bridgeResult = dimBridge.setClusterProjectionMode(
                enable = true,
                sendAmapCompatBroadcast = prefs.sendAmapFirstFrameCompat,
            )
            carLinkManager.appendLog("Cluster ON ($reason): $bridgeResult")

            val display = currentDisplay ?: displayFinder.findClusterDisplay()
            currentDisplay = display
            if (display != null) {
                showPresentationOn(display)
                if (prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                    carLinkManager.switchVideoTarget(VideoTarget.CLUSTER)
                } else {
                    presentation?.renderNavi(carLinkManager.state.navi)
                    carLinkManager.switchVideoTarget(VideoTarget.CENTER)
                }
            } else {
                carLinkManager.appendLog("Cluster ON requested, waiting for secondary Display to appear…")
            }
            updateManagerClusterStatus()
        }
    }

    fun disableClusterProjection(userInitiated: Boolean = false) {
        mainHandler.post {
            cancelPendingNaviEndClose()
            presentationRequested = false
            autoOpenedByNavi = false
            autoOpenedByCruise = false
            if (userInitiated) {
                cruiseDismissedByUser = true
            }
            carLinkManager.switchVideoTarget(VideoTarget.CENTER)
            hideClusterPresentation()
            val bridgeResult = dimBridge.setClusterProjectionMode(
                enable = false,
                sendAmapCompatBroadcast = prefs.sendAmapFirstFrameCompat,
            )
            carLinkManager.appendLog("Cluster OFF${if (userInitiated) " (用户手动关闭)" else ""}: $bridgeResult")
            updateManagerClusterStatus()
        }
    }

    fun resetDimLock() {
        mainHandler.post {
            cancelPendingNaviEndClose()
            presentationRequested = false
            autoOpenedByNavi = false
            autoOpenedByCruise = false
            cruiseDismissedByUser = true
            carLinkManager.switchVideoTarget(VideoTarget.CENTER)
            hideClusterPresentation()
            val res = dimBridge.resetStuckDimLock()
            carLinkManager.appendLog("Cluster DIM reset (用户强制退出): $res")
            updateManagerClusterStatus()
        }
    }

    fun isProjectionActive(): Boolean = presentationRequested && presentation != null

    fun updateClusterViewport(
        zoomPercent: Int = prefs.clusterZoomPercent,
        offsetX: Int = prefs.clusterOffsetX,
        offsetY: Int = prefs.clusterOffsetY,
        vignetteEnabled: Boolean = prefs.clusterVignetteEnabled,
    ) {
        prefs.clusterZoomPercent = zoomPercent
        prefs.clusterOffsetX = offsetX
        prefs.clusterOffsetY = offsetY
        prefs.clusterVignetteEnabled = vignetteEnabled
        mainHandler.post {
            presentation?.applyViewport(zoomPercent, offsetX, offsetY, vignetteEnabled)
        }
    }

    fun resetClusterViewport() {
        prefs.resetClusterViewport()
        updateClusterViewport(
            prefs.clusterZoomPercent,
            prefs.clusterOffsetX,
            prefs.clusterOffsetY,
            prefs.clusterVignetteEnabled,
        )
    }

    private fun onClusterDisplayChanged(display: Display?) {
        currentDisplay = display
        val desc = ClusterDisplayFinder.describe(display)
        carLinkManager.appendLog("Display scan: $desc")
        if (display == null) {
            hideClusterPresentation()
        } else if (presentationRequested && presentation?.display?.displayId != display.displayId) {
            showPresentationOn(display)
            if (prefs.clusterMapMode == ClusterMapMode.VIDEO_MAP) {
                carLinkManager.switchVideoTarget(VideoTarget.CLUSTER)
            }
        }
        updateManagerClusterStatus()
    }

    private fun showPresentationOn(display: Display) {
        hideClusterPresentation()
        try {
            val canOverlay = android.provider.Settings.canDrawOverlays(context)
            val hostAct = hostActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (!canOverlay && hostAct == null) {
                carLinkManager.appendLog("ClusterMapPresentation skipped: no active Activity host and SYSTEM_ALERT_WINDOW overlay permission not granted")
                return
            }
            // Prefer applicationContext (TYPE_APPLICATION_OVERLAY) when permitted so the cluster
            // Presentation survives ProjectionActivity moving to the background (returning to OEM desktop).
            val hostCtx: Context = if (canOverlay) context.applicationContext else hostAct!!
            presentationHostHash = if (canOverlay) 0 else System.identityHashCode(hostAct)
            val pres = ClusterMapPresentation(
                outerContext = hostCtx,
                display = display,
                initialMode = prefs.clusterMapMode,
                initialTheme = prefs.clusterTheme,
            ) { surface, w, h ->
                clusterSurface = surface
                clusterW = w
                clusterH = h
                carLinkManager.attachClusterSurface(surface, w, h)
                if (surface != null) {
                    presentation?.setVideoStatusText("LYNK&CO 仪表地图直投 · ${w}×${h}")
                }
            }
            pres.show()
            pres.applyViewport(
                prefs.clusterZoomPercent,
                prefs.clusterOffsetX,
                prefs.clusterOffsetY,
                prefs.clusterVignetteEnabled,
            )
            pres.renderNavi(carLinkManager.state.navi)
            pres.renderTelemetry(lastTelemetry)
            presentation = pres
            telemetryBridge.start()
            carLinkManager.appendLog("ClusterMapPresentation shown on ${ClusterDisplayFinder.describe(display)} (theme=${prefs.clusterTheme.label})")
        } catch (t: Throwable) {
            carLinkManager.appendLog("Failed to show ClusterMapPresentation: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun hideClusterPresentation() {
        try {
            presentation?.dismiss()
        } catch (_: Throwable) {
        } finally {
            presentation = null
            clusterSurface = null
            clusterW = 0
            clusterH = 0
            carLinkManager.attachClusterSurface(null, 0, 0)
        }
    }

    private fun updateManagerClusterStatus() {
        carLinkManager.updateClusterStatus(
            displayLabel = ClusterDisplayFinder.describe(currentDisplay),
            dimActive = presentationRequested || dimBridge.dimProjectionActive,
        )
    }

    companion object {
        private const val NAVI_END_DEBOUNCE_MS = 6000L
        private const val MIGRATION_GRACE_MS = 8000L
    }
}
