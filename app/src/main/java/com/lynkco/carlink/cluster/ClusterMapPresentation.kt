package com.lynkco.carlink.cluster

import android.app.Presentation
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lynkco.carlink.carlink.NaviSnapshot
import com.lynkco.carlink.config.CarLinkPrefs
import com.lynkco.carlink.config.ClusterMapMode
import com.lynkco.carlink.config.ClusterTheme

/**
 * Lynk&Co 820A Instrument Cluster Presentation (1920x720 physical HDMI / 1280x480 test overlay).
 *
 * Unified dual-mode architecture:
 * - All 9 [ClusterTheme]s work seamlessly in BOTH [ClusterMapMode.VIDEO_MAP] (Scheme 3) and
 *   [ClusterMapMode.NAVI_CARD] (Scheme 2 TBT), strictly obeying `jimu-dimcast` A–H occlusion geometry.
 * - [themeOverlay] remains permanently mounted over [textureView]:
 *   - In `VIDEO_MAP` once 7246 frames are live: punches a theme-shaped transparent center cutout
 *     revealing the 3D navigation map underneath + shows the compact Zone-C [hudPill] during guidance.
 *   - In `NAVI_CARD` (or while waiting for first 7246 frame): fills the center stage with the same
 *     theme's TBT navigation display over the full atmospheric non-black backdrop.
 */
class ClusterMapPresentation(
    outerContext: Context,
    display: Display,
    private val initialMode: ClusterMapMode,
    private val initialTheme: ClusterTheme = ClusterTheme.FIGHTER_HUD,
    private val onSurfaceReady: (Surface?, Int, Int) -> Unit,
) : Presentation(outerContext, display) {

    private val isActivityHost: Boolean = outerContext is android.app.Activity

    /** Scale factor relative to canonical 1920x720 canvas (1.0 on real 820A HDMI, 0.667 on 1280x480 test). */
    private var uiScale: Float = 1f
    private fun sx(px: Int): Int = (px * uiScale).toInt().coerceAtLeast(1)
    private fun sf(px: Float): Float = px * uiScale

    private lateinit var root: FrameLayout
    private lateinit var textureView: TextureView
    private var activeSurface: Surface? = null
    private lateinit var themeOverlay: ClusterThemeOverlayView
    private var currentTheme: ClusterTheme = initialTheme
    private var lastTelemetry: ClusterTelemetryData = ClusterTelemetryData()

    private var zoomPct: Int = CarLinkPrefs.DEFAULT_CLUSTER_ZOOM
    private var offsetXPx: Int = CarLinkPrefs.DEFAULT_CLUSTER_OFFSET_X
    private var offsetYPx: Int = CarLinkPrefs.DEFAULT_CLUSTER_OFFSET_Y
    private var vignetteOn: Boolean = true

    // Compact Zone-C TBT HUD pill layered over live 3D VIDEO_MAP during active navigation
    private lateinit var hudPill: LinearLayout
    private lateinit var ivHudIcon: ImageView
    private lateinit var tvHudArrowFallback: TextView
    private lateinit var tvHudDist: TextView
    private lateinit var tvHudOp: TextView
    private lateinit var tvHudRoad: TextView

    private var currentMode: ClusterMapMode = initialMode
    private var videoFramesLive: Boolean = false
    private var lastNavi: NaviSnapshot = NaviSnapshot()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isActivityHost) {
            try {
                window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            } catch (_: Throwable) {
            }
        }
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(dm)
        val dispW = dm.widthPixels.coerceAtLeast(640)
        uiScale = (dispW / 1920f).coerceIn(0.45f, 1.5f)

        root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#08101C"))
            clipChildren = true
            clipToPadding = true
        }

        // Underlying 3D Map TextureView (stays attached in VIDEO_MAP so SurfaceTexture never tears down)
        textureView = TextureView(context).apply {
            val s = zoomPct / 100f
            scaleX = s
            scaleY = s
            translationX = sf(offsetXPx.toFloat())
            translationY = sf(offsetYPx.toFloat())
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    activeSurface?.release()
                    val surf = Surface(st)
                    activeSurface = surf
                    onSurfaceReady(surf, width.coerceAtLeast(1280), height.coerceAtLeast(480))
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    val surf = activeSurface ?: Surface(st).also { activeSurface = it }
                    onSurfaceReady(surf, width, height)
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    onSurfaceReady(null, 0, 0)
                    activeSurface?.release()
                    activeSurface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        root.addView(
            textureView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Unified 1920x720 dual-mode theme overlay (handles all 9 themes in both TBT & Map cutout modes)
        themeOverlay = ClusterThemeOverlayView(context).apply {
            setTheme(currentTheme)
            setVignetteEnabled(vignetteOn)
            updateTelemetry(lastTelemetry)
            updateNavi(lastNavi)
        }
        root.addView(
            themeOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Compact floating Zone-C HUD pill shown ONLY when live 3D VIDEO_MAP is active & navigating
        hudPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sx(18), sx(12), sx(26), sx(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = sf(24f)
                setColor(Color.parseColor("#DC08101C"))
                setStroke(sx(2), currentTheme.accentColor)
            }
            visibility = View.GONE
        }
        val hudIconBox = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = sf(16f)
                setColor(Color.parseColor("#DC142A44"))
            }
        }
        ivHudIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        tvHudArrowFallback = TextView(context).apply {
            text = "⬆"
            setTextColor(currentTheme.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sf(32f))
            gravity = Gravity.CENTER
        }
        hudIconBox.addView(ivHudIcon, FrameLayout.LayoutParams(sx(48), sx(48), Gravity.CENTER))
        hudIconBox.addView(tvHudArrowFallback, FrameLayout.LayoutParams(sx(48), sx(48), Gravity.CENTER))
        hudPill.addView(hudIconBox, LinearLayout.LayoutParams(sx(64), sx(64)).apply { rightMargin = sx(18) })

        val hudTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val hudTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvHudDist = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sf(30f))
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
        }
        tvHudOp = TextView(context).apply {
            setTextColor(currentTheme.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sf(24f))
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
        }
        hudTopRow.addView(tvHudDist)
        hudTopRow.addView(
            tvHudOp,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = sx(12) }
        )
        tvHudRoad = TextView(context).apply {
            setTextColor(Color.parseColor("#BAD4EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sf(18f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        hudTextCol.addView(hudTopRow)
        hudTextCol.addView(
            tvHudRoad,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = sx(4) }
        )
        hudPill.addView(hudTextCol)

        root.addView(
            hudPill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = sx(174)
            }
        )

        setContentView(root)
        applyMode(currentMode)
        applyViewport(zoomPct, offsetXPx, offsetYPx, vignetteOn)
        renderNavi(lastNavi)
    }

    fun applyViewport(zoomPercent: Int, offsetX: Int, offsetY: Int, vignetteEnabled: Boolean) {
        zoomPct = zoomPercent.coerceIn(80, 220)
        offsetXPx = offsetX.coerceIn(-450, 450)
        offsetYPx = offsetY.coerceIn(-300, 300)
        vignetteOn = vignetteEnabled
        if (::textureView.isInitialized) {
            val s = zoomPct / 100f
            textureView.scaleX = s
            textureView.scaleY = s
            textureView.translationX = sf(offsetXPx.toFloat())
            textureView.translationY = sf(offsetYPx.toFloat())
        }
        if (::themeOverlay.isInitialized) {
            themeOverlay.setVignetteEnabled(vignetteOn)
        }
    }

    fun applyTheme(theme: ClusterTheme) {
        currentTheme = theme
        if (::themeOverlay.isInitialized) {
            themeOverlay.setTheme(theme)
        }
        if (::hudPill.isInitialized) {
            (hudPill.background as? GradientDrawable)?.setStroke(sx(2), theme.accentColor)
            tvHudOp.setTextColor(theme.accentColor)
            tvHudArrowFallback.setTextColor(theme.accentColor)
        }
    }

    fun renderTelemetry(data: ClusterTelemetryData) {
        lastTelemetry = data
        if (::themeOverlay.isInitialized) {
            themeOverlay.updateTelemetry(data)
        }
    }

    fun applyMode(mode: ClusterMapMode) {
        currentMode = mode
        if (mode == ClusterMapMode.NAVI_CARD) {
            videoFramesLive = false
        }
        syncPresentationLayers()
    }

    fun setVideoStatusText(text: String) {
        // Unified themed TBT view automatically displays clean standby state until video frames arrive.
    }

    fun onVideoFramesActive(vw: Int, vh: Int) {
        videoFramesLive = true
        syncPresentationLayers()
    }

    private fun isOverlayInTbtMode(): Boolean =
        currentMode == ClusterMapMode.NAVI_CARD || !videoFramesLive

    private fun syncPresentationLayers() {
        if (!::themeOverlay.isInitialized) return
        val tbtMode = isOverlayInTbtMode()
        themeOverlay.setTbtMode(tbtMode)
        if (::textureView.isInitialized) {
            // Keep TextureView VISIBLE in VIDEO_MAP so SurfaceTexture stays active for ch=7246 frames
            textureView.visibility = if (currentMode == ClusterMapMode.VIDEO_MAP) View.VISIBLE else View.INVISIBLE
        }
        updateHudPillVisibility()
    }

    fun renderNavi(navi: NaviSnapshot) {
        lastNavi = navi
        if (::themeOverlay.isInitialized) {
            themeOverlay.updateNavi(navi)
        }
        if (!::hudPill.isInitialized) return
        val hasRealNavi = hasRealNavi(navi)
        if (!hasRealNavi) {
            hudPill.visibility = View.GONE
            return
        }

        val distText = "${navi.distance}${navi.distanceUnit}".trim()
            .ifBlank { navi.operation.ifBlank { "导航中" } }
        val opText = navi.operation.trim()
        val roadName = navi.where.trim().ifBlank { navi.title1.trim() }
        val roadSubtitle = when {
            roadName.isBlank() -> "沿当前道路行驶"
            roadName.startsWith("进入") || roadName.startsWith("驶入") || roadName.startsWith("沿") -> roadName
            else -> "进入 $roadName"
        }

        val bytes = navi.directionIcon
        val bmp = if (bytes != null && bytes.isNotEmpty()) {
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Throwable) {
                null
            }
        } else null

        tvHudDist.text = distText
        tvHudOp.text = opText
        tvHudOp.visibility = if (opText.isNotBlank() && opText != distText) View.VISIBLE else View.GONE
        val hudSubParts = listOfNotNull(
            roadSubtitle.takeIf { it.isNotBlank() },
            navi.title1.trim().takeIf { it.isNotBlank() && it != roadName },
        )
        tvHudRoad.text = hudSubParts.joinToString(" · ").ifBlank { "高德导航中" }
        if (bmp != null) {
            ivHudIcon.setImageBitmap(bmp)
            ivHudIcon.visibility = View.VISIBLE
            tvHudArrowFallback.visibility = View.GONE
        } else {
            ivHudIcon.visibility = View.GONE
            tvHudArrowFallback.visibility = View.VISIBLE
            tvHudArrowFallback.text = pickArrow(opText)
        }
        updateHudPillVisibility()
    }

    private fun updateHudPillVisibility() {
        if (!::hudPill.isInitialized) return
        hudPill.visibility = if (!isOverlayInTbtMode() && hasRealNavi(lastNavi)) View.VISIBLE else View.GONE
    }

    private fun hasRealNavi(navi: NaviSnapshot): Boolean =
        navi.navigating && (
            navi.distance.isNotBlank() ||
                navi.where.isNotBlank() ||
                navi.operation.isNotBlank() ||
                navi.title1.isNotBlank() ||
                navi.title2.isNotBlank()
            )

    private fun pickArrow(op: String): String = when {
        op.contains("左转") || op.contains("向左") -> "⬅"
        op.contains("右转") || op.contains("向右") -> "➡"
        op.contains("掉头") -> "↩"
        op.contains("环岛") -> "⟳"
        op.contains("到达") || op.contains("目的地") -> "⚑"
        else -> "⬆"
    }
}
