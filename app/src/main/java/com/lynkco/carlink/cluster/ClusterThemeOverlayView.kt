package com.lynkco.carlink.cluster

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import com.lynkco.carlink.carlink.NaviSnapshot
import com.lynkco.carlink.cluster.ClusterGeometry820A.CANVAS_H
import com.lynkco.carlink.cluster.ClusterGeometry820A.CANVAS_W
import com.lynkco.carlink.cluster.ClusterGeometry820A.MAX_SPEED_KMH
import com.lynkco.carlink.cluster.ClusterGeometry820A.SPEED_ARC_CX
import com.lynkco.carlink.cluster.ClusterGeometry820A.SPEED_ARC_CY
import com.lynkco.carlink.cluster.ClusterGeometry820A.SPEED_ARC_RADIUS
import com.lynkco.carlink.cluster.ClusterGeometry820A.SPEED_ARC_START_DEG
import com.lynkco.carlink.cluster.ClusterGeometry820A.SPEED_ARC_SWEEP_DEG
import com.lynkco.carlink.cluster.ClusterGeometry820A.ZONE_B_ACCENT_Y
import com.lynkco.carlink.cluster.ClusterGeometry820A.ZONE_B_LEFT
import com.lynkco.carlink.cluster.ClusterGeometry820A.ZONE_B_RIGHT
import com.lynkco.carlink.config.ClusterTheme
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated 1920x720 unified dual-mode cluster theme overlay for Lynk&Co 820A.
 *
 * Strictly obeys `jimu-dimcast` `dim-geometry.json` (v3.0) A–H occlusion boundaries across all
 * 9 unified themes, working seamlessly in BOTH Scheme 3 (3D Map cutout) and Scheme 2 (TBT mode):
 * - Scheme 3 (`isTbtMode == false`): Draws full atmospheric non-black backdrop OUTSIDE the theme's
 *   center stage via hardware-accelerated `clipPath(EVEN_ODD)` so the live 3D map TextureView shines
 *   through the themed window.
 * - Scheme 2 (`isTbtMode == true`): Draws the exact same atmospheric backdrop, left speed arc,
 *   Zone B accent, and right-wing pod, while rendering themed TBT navigation guidance directly
 *   inside the center stage (reusing Zone C and the unobstructed central spotlight).
 */
class ClusterThemeOverlayView(context: Context) : View(context) {

    private val backdropCache = ClusterBackdropCache(context)

    private var theme: ClusterTheme = ClusterTheme.FIGHTER_HUD
    private var isTbtMode: Boolean = false
    private var telemetry: ClusterTelemetryData = ClusterTelemetryData()
    private var displayedSpeedKmh: Float = 0f
    private var navi: NaviSnapshot = NaviSnapshot()
    private var cachedTurnIcon: Bitmap? = null
    private var lastTurnIconHash: Int = 0
    private var vignetteEnabled: Boolean = true

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.DEFAULT_BOLD
    }
    private val italicPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.DEFAULT
    }

    private val fullRect = RectF(0f, 0f, CANVAS_W, CANVAS_H)
    private val stagePath = Path()
    private val outerMaskPath = Path()
    private val tempPath = Path()
    private val tempRect = RectF()
    private val iconDestRect = RectF()

    // Pre-cached shaders to avoid per-frame native Shader allocations during driving
    private val cyberArcGradient = LinearGradient(
        SPEED_ARC_CX - SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        SPEED_ARC_CX + SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        intArrayOf(Color.rgb(0, 245, 255), Color.rgb(244, 63, 148)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val synthArcGradient = LinearGradient(
        SPEED_ARC_CX - SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        SPEED_ARC_CX + SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        intArrayOf(Color.rgb(244, 63, 180), Color.rgb(255, 168, 60)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val nebulaArcGradient = LinearGradient(
        SPEED_ARC_CX - SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        SPEED_ARC_CX + SPEED_ARC_RADIUS,
        SPEED_ARC_CY,
        intArrayOf(Color.rgb(56, 189, 248), Color.rgb(168, 85, 247)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val nebulaBarGradient = LinearGradient(
        596f, 0f, 1060f, 0f,
        intArrayOf(Color.rgb(56, 189, 248), Color.rgb(168, 85, 247)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val synthHaloShader = RadialGradient(
        920f, 378f, 290f,
        intArrayOf(Color.argb(175, 14, 6, 32), Color.argb(95, 14, 6, 32), Color.TRANSPARENT),
        floatArrayOf(0f, 0.58f, 1f),
        Shader.TileMode.CLAMP,
    )

    private var vigLeftW: Float = -1f
    private var vigRightX: Float = -1f
    private var vigTopH: Float = -1f
    private var vigBottomY: Float = -1f
    private var vigLeftShader: LinearGradient? = null
    private var vigRightShader: LinearGradient? = null
    private var vigTopShader: LinearGradient? = null
    private var vigBottomShader: LinearGradient? = null

    fun setTheme(newTheme: ClusterTheme) {
        if (theme != newTheme) {
            theme = newTheme
            invalidate()
        }
    }

    fun setTbtMode(tbt: Boolean) {
        if (isTbtMode != tbt) {
            isTbtMode = tbt
            invalidate()
        }
    }

    fun setVignetteEnabled(enabled: Boolean) {
        if (vignetteEnabled != enabled) {
            vignetteEnabled = enabled
            invalidate()
        }
    }

    fun updateTelemetry(data: ClusterTelemetryData) {
        if (telemetry == data) return
        telemetry = data
        invalidate()
    }

    fun updateNavi(snapshot: NaviSnapshot) {
        val iconHash = snapshot.directionIcon?.contentHashCode() ?: 0
        if (navi.navigating == snapshot.navigating &&
            navi.distance == snapshot.distance &&
            navi.distanceUnit == snapshot.distanceUnit &&
            navi.operation == snapshot.operation &&
            navi.where == snapshot.where &&
            navi.title1 == snapshot.title1 &&
            navi.title2 == snapshot.title2 &&
            lastTurnIconHash == iconHash
        ) {
            return
        }
        navi = snapshot
        if (lastTurnIconHash != iconHash) {
            lastTurnIconHash = iconHash
            cachedTurnIcon?.let { if (!it.isRecycled) it.recycle() }
            cachedTurnIcon = null
            val bytes = snapshot.directionIcon
            if (bytes != null && bytes.isNotEmpty()) {
                cachedTurnIcon = try {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (_: Throwable) {
                    null
                }
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        backdropCache.release()
        cachedTurnIcon?.let { if (!it.isRecycled) it.recycle() }
        cachedTurnIcon = null
        lastTurnIconHash = 0
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val sx = w / CANVAS_W
        val sy = h / CANVAS_H
        canvas.save()
        canvas.scale(sx, sy)

        // Smooth 20fps easing for speed arc sweep (prevents 60fps contention with TextureView on 820A)
        val targetSpeed = telemetry.speedKmh.coerceIn(0f, MAX_SPEED_KMH)
        val delta = targetSpeed - displayedSpeedKmh
        if (abs(delta) > 0.6f) {
            displayedSpeedKmh += delta * 0.45f
            postInvalidateDelayed(50L)
        } else {
            displayedSpeedKmh = targetSpeed
        }

        // 1. Build center stage silhouette & draw rich non-black atmospheric backdrop
        buildCenterStagePath(theme, stagePath)
        drawThemeBackdrop(canvas, theme, stagePath)

        // 2. Render theme-specific foreground (Zone B rail + Center Stage frame/TBT + Right Wing + Left Speed Arc)
        when (theme) {
            ClusterTheme.FIGHTER_HUD -> drawFighterHud(canvas)
            ClusterTheme.NORDIC_ZEN -> drawNordicZen(canvas)
            ClusterTheme.CYBER_MECHA -> drawCyberMecha(canvas)
            ClusterTheme.GT_TWIN_DIAL -> drawGtTwinDial(canvas)
            ClusterTheme.WTCR_RACING -> drawWtcrRacing(canvas)
            ClusterTheme.SYNTHWAVE_VINYL -> drawSynthwaveVinyl(canvas)
            ClusterTheme.EVA_MECHA -> drawEvaMecha(canvas)
            ClusterTheme.ORIENTAL_INK -> drawOrientalInk(canvas)
            ClusterTheme.LIQUID_NEBULA -> drawLiquidNebula(canvas)
        }

        // 3. Draw left speed arc cleanly wrapping OEM Zone D & E (strictly above OEM Zone F y=443)
        drawLeftSpeedArc(canvas, theme)

        canvas.restore()
    }

    // ==================== BACKDROP & CENTER STAGE GEOMETRY ====================

    private fun buildCenterStagePath(t: ClusterTheme, out: Path) {
        out.reset()
        when (t) {
            ClusterTheme.FIGHTER_HUD -> {
                val ch = 38f
                addOctagon(out, 552f, 172f, 1380f, 602f, ch)
            }
            ClusterTheme.NORDIC_ZEN -> {
                tempRect.set(552f, 172f, 1696f, 600f)
                out.addRoundRect(tempRect, 26f, 26f, Path.Direction.CW)
            }
            ClusterTheme.CYBER_MECHA -> {
                out.moveTo(584f, 172f)
                out.lineTo(1374f, 172f)
                out.lineTo(1312f, 602f)
                out.lineTo(552f, 602f)
                out.close()
            }
            ClusterTheme.GT_TWIN_DIAL -> {
                tempRect.set(558f, 168f, 1344f, 604f)
                out.addOval(tempRect, Path.Direction.CW)
            }
            ClusterTheme.WTCR_RACING -> {
                val skew = 34f
                out.moveTo(554f + skew, 178f)
                out.lineTo(1312f, 178f)
                out.lineTo(1312f - skew, 596f)
                out.lineTo(554f, 596f)
                out.close()
            }
            ClusterTheme.SYNTHWAVE_VINYL -> {
                tempRect.set(556f, 178f, 1296f, 594f)
                out.addRoundRect(tempRect, 28f, 28f, Path.Direction.CW)
            }
            ClusterTheme.EVA_MECHA -> {
                addOctagon(out, 554f, 184f, 1310f, 596f, 36f)
            }
            ClusterTheme.ORIENTAL_INK -> {
                tempRect.set(562f, 178f, 1262f, 596f)
                out.addRoundRect(tempRect, 160f, 160f, Path.Direction.CW)
            }
            ClusterTheme.LIQUID_NEBULA -> {
                tempRect.set(556f, 184f, 1304f, 592f)
                out.addRoundRect(tempRect, 34f, 34f, Path.Direction.CW)
            }
        }
    }

    private fun addOctagon(path: Path, l: Float, t: Float, r: Float, b: Float, ch: Float) {
        path.moveTo(l + ch, t)
        path.lineTo(r - ch, t)
        path.lineTo(r, t + ch)
        path.lineTo(r, b - ch)
        path.lineTo(r - ch, b)
        path.lineTo(l + ch, b)
        path.lineTo(l, b - ch)
        path.lineTo(l, t + ch)
        path.close()
    }

    private fun drawThemeBackdrop(canvas: Canvas, t: ClusterTheme, cutoutPath: Path) {
        val backdrop = backdropCache.get(t)
        if (isTbtMode) {
            canvas.drawBitmap(backdrop, null, fullRect, bitmapPaint)
        } else {
            // Hardware-accelerated EVEN_ODD clipPath punches a clean transparent map cutout
            canvas.save()
            outerMaskPath.reset()
            outerMaskPath.fillType = Path.FillType.EVEN_ODD
            outerMaskPath.addRect(0f, 0f, CANVAS_W, CANVAS_H, Path.Direction.CW)
            outerMaskPath.addPath(cutoutPath)
            canvas.clipPath(outerMaskPath)
            canvas.drawBitmap(backdrop, null, fullRect, bitmapPaint)
            canvas.restore()

            if (vignetteEnabled) {
                val (lw, rx, th, by) = when (t) {
                    ClusterTheme.NORDIC_ZEN -> floatArrayOf(580f, 1660f, 198f, 578f)
                    else -> floatArrayOf(590f, 1295f, 196f, 582f)
                }
                canvas.save()
                canvas.clipPath(cutoutPath)
                drawSoftMapInnerVignette(canvas, lw, rx, th, by)
                canvas.restore()
            }
        }
    }

    // ==================== 1. FIGHTER HUD ====================

    private fun drawFighterHud(canvas: Canvas) {
        val green = Color.rgb(74, 222, 128)
        val brightGreen = Color.rgb(134, 239, 172)
        val amber = Color.rgb(251, 191, 36)
        val danger = Color.rgb(255, 90, 95)

        drawZoneBAccent(canvas, Color.argb(190, 74, 222, 128), 2.5f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(202, 8, 22, 15)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Chamfered reticle outline + pitch ladders
        strokePaint.color = Color.argb(240, 74, 222, 128)
        strokePaint.strokeWidth = 4f
        canvas.drawPath(stagePath, strokePaint)

        strokePaint.color = Color.argb(215, 74, 222, 128)
        strokePaint.strokeWidth = 2.6f
        var py = 224f
        var idx = 0
        while (py < 564f) {
            val tick = if (idx % 2 == 0) 18f else 10f
            canvas.drawLine(562f, py, 562f + tick, py, strokePaint)
            canvas.drawLine(1370f - tick, py, 1370f, py, strokePaint)
            py += 28f
            idx++
        }

        if (isTbtMode) {
            drawStandardTbtStage(
                canvas = canvas,
                left = 592f,
                right = 1340f,
                top = 188f,
                bottom = 588f,
                badgeLeft = "HUD // 领航锁定",
                badgeRight = "ALT 820A",
                accent = green,
                subAccent = brightGreen,
                progressBg = Color.argb(180, 18, 44, 30),
                progressFill = green,
                italicDist = false,
            )
        }

        // Right Wing Pod (x=1404..1704, y=176..600 — strictly 26px clear of OEM Zone G x=1730!)
        fillPaint.color = Color.argb(214, 9, 24, 16)
        tempRect.set(1404f, 176f, 1704f, 600f)
        canvas.drawRoundRect(tempRect, 14f, 14f, fillPaint)
        strokePaint.color = Color.argb(200, 74, 222, 128)
        strokePaint.strokeWidth = 2.2f
        canvas.drawRoundRect(tempRect, 14f, 14f, strokePaint)

        textPaint.color = brightGreen
        textPaint.textSize = 17f
        canvas.drawText("SYS // 车身 & 胎压", 1420f, 206f, textPaint)
        textPaint.color = if (telemetry.anyDoorOrLidOpen()) danger else brightGreen
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(if (telemetry.anyDoorOrLidOpen()) "ALERT" else "OK", 1688f, 206f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        drawWireframeCarTpms(canvas, 1554f, 336f, accent = green, okCol = green, textCol = Color.WHITE)

        textPaint.color = if (telemetry.anyDoorOrLidOpen()) amber else brightGreen
        textPaint.textSize = 16f
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(telemetry.doorSummaryText(), 1554f, 466f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        strokePaint.color = Color.argb(175, 251, 191, 36)
        strokePaint.strokeWidth = 2f
        canvas.drawLine(1420f, 486f, 1688f, 486f, strokePaint)
        textPaint.color = amber
        textPaint.textSize = 15f
        canvas.drawText("NAV // 实时行程", 1420f, 512f, textPaint)
        val etaPrimary = navi.title1.ifBlank { if (navi.navigating) "导航进行中" else "待机巡航" }
        val etaSub = navi.title2.ifBlank { telemetry.mediaTitle.ifBlank { "820A HUD 就绪" } }
        textPaint.color = Color.WHITE
        textPaint.textSize = 21f
        canvas.drawText(etaPrimary.take(14), 1420f, 546f, textPaint)
        subTextPaint.color = amber
        subTextPaint.textSize = 17f
        canvas.drawText(etaSub.take(16), 1420f, 576f, subTextPaint)
    }

    // ==================== 2. NORDIC ZEN ====================

    private fun drawNordicZen(canvas: Canvas) {
        val ice = Color.rgb(125, 211, 252)
        val sky = Color.rgb(56, 189, 248)

        drawZoneBAccent(canvas, Color.argb(145, 125, 211, 252), 2f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(162, 10, 22, 42)
            canvas.drawPath(stagePath, fillPaint)
        }
        strokePaint.color = Color.argb(165, 125, 211, 252)
        strokePaint.strokeWidth = 2.2f
        canvas.drawPath(stagePath, strokePaint)

        if (isTbtMode) {
            drawStandardTbtStage(
                canvas = canvas,
                left = 610f,
                right = 1638f,
                top = 196f,
                bottom = 524f,
                badgeLeft = "NORDIC // 极简领航",
                badgeRight = telemetry.doorSummaryText(),
                accent = sky,
                subAccent = ice,
                progressBg = Color.argb(110, 255, 255, 255),
                progressFill = ice,
                italicDist = false,
            )
        }

        // Bottom-right floating minimalist music capsule strictly inside panoramic frame (<= x=1680, y=584)
        val lyric = telemetry.mediaLyric.ifBlank { telemetry.mediaTitle.ifBlank { "CarLink 静谧巡航" } }
        tempRect.set(1344f, 524f, 1678f, 584f)
        fillPaint.color = Color.argb(196, 10, 22, 42)
        canvas.drawRoundRect(tempRect, 18f, 18f, fillPaint)
        strokePaint.color = Color.argb(150, 125, 211, 252)
        strokePaint.strokeWidth = 1.5f
        canvas.drawRoundRect(tempRect, 18f, 18f, strokePaint)
        textPaint.color = Color.argb(245, 241, 248, 255)
        textPaint.textSize = 21f
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("♪  ${lyric.take(14)}", 1658f, 562f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    // ==================== 3. CYBER MECHA ====================

    private fun drawCyberMecha(canvas: Canvas) {
        val cyan = Color.rgb(0, 245, 255)
        val magenta = Color.rgb(244, 63, 148)

        // Split cyan/magenta rail under Zone B
        strokePaint.strokeWidth = 2.5f
        strokePaint.color = Color.argb(215, 0, 245, 255)
        canvas.drawLine(ZONE_B_LEFT, ZONE_B_ACCENT_Y, 1007f, ZONE_B_ACCENT_Y, strokePaint)
        strokePaint.color = Color.argb(215, 244, 63, 148)
        canvas.drawLine(1007f, ZONE_B_ACCENT_Y, ZONE_B_RIGHT, ZONE_B_ACCENT_Y, strokePaint)

        if (isTbtMode) {
            fillPaint.color = Color.argb(210, 18, 10, 38)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Glowing diagonal neon rails flanking the slanted stage
        strokePaint.color = cyan
        strokePaint.strokeWidth = 4.5f
        canvas.drawLine(584f, 172f, 552f, 602f, strokePaint)
        strokePaint.color = magenta
        strokePaint.strokeWidth = 4.5f
        canvas.drawLine(1374f, 172f, 1312f, 602f, strokePaint)
        strokePaint.color = Color.argb(120, 0, 245, 255)
        strokePaint.strokeWidth = 1.8f
        canvas.drawLine(584f, 172f, 1374f, 172f, strokePaint)
        canvas.drawLine(552f, 602f, 1312f, 602f, strokePaint)

        if (isTbtMode) {
            drawStandardTbtStage(
                canvas = canvas,
                left = 594f,
                right = 1314f,
                top = 188f,
                bottom = 584f,
                badgeLeft = "CYBER // 霓虹领航",
                badgeRight = "NET 2077",
                accent = cyan,
                subAccent = Color.rgb(249, 168, 212),
                progressBg = Color.argb(200, 44, 22, 74),
                progressFill = magenta,
                italicDist = true,
            )
        }

        // Right Wing: 3 Skewed Neon Blocks strictly <= x=1702 (28px clear of OEM Zone G)
        // Block 1: Live Lyrics & Spectrum
        drawSkewBlock(canvas, 1412f, 182f, 290f, 132f, 20f, Color.argb(218, 20, 12, 42), magenta)
        textPaint.color = cyan; textPaint.textSize = 14f
        canvas.drawText("LIVE LYRIC // 声浪", 1428f, 208f, textPaint)
        val lyricLine = telemetry.mediaLyric.ifBlank { telemetry.mediaTitle.ifBlank { "等待媒体播放" } }
        textPaint.color = Color.WHITE; textPaint.textSize = 23f
        canvas.drawText(lyricLine.take(11), 1420f, 244f, textPaint)
        val bars = intArrayOf(12, 24, 16, 30, 20, 26, 14, 22, 28, 16, 20)
        for (i in bars.indices) {
            val bx = 1414f + i * 23f
            val bh = if (telemetry.mediaPlaying || telemetry.mediaTitle.isNotBlank()) bars[i].toFloat() else 7f
            fillPaint.color = if (i % 2 == 0) cyan else magenta
            canvas.drawRect(bx, 298f - bh, bx + 11f, 298f, fillPaint)
        }

        // Block 2: Dual-Zone HVAC
        drawSkewBlock(canvas, 1400f, 330f, 290f, 122f, 18f, Color.argb(218, 14, 14, 38), cyan)
        textPaint.color = magenta; textPaint.textSize = 14f
        canvas.drawText("CABIN // 双区空调", 1416f, 356f, textPaint)
        val drvStr = telemetry.driverTempC?.let { String.format("%.1f°", it) } ?: "--°"
        val pasStr = telemetry.passengerTempC?.let { String.format("%.1f°", it) } ?: "--°"
        textPaint.color = Color.WHITE; textPaint.textSize = 33f
        canvas.drawText("$drvStr / $pasStr", 1410f, 412f, textPaint)
        subTextPaint.color = cyan; subTextPaint.textSize = 15f
        canvas.drawText("主驾 · 副驾温度", 1408f, 438f, subTextPaint)

        // Block 3: Live ETA
        drawSkewBlock(canvas, 1388f, 468f, 290f, 124f, 18f, Color.argb(218, 20, 12, 42), magenta)
        textPaint.color = cyan; textPaint.textSize = 14f
        canvas.drawText("ETA // 实时导航", 1404f, 494f, textPaint)
        val etaHead = navi.title1.ifBlank { if (navi.navigating) "导航进行中" else "待机就绪" }
        textPaint.color = Color.WHITE; textPaint.textSize = 23f
        canvas.drawText(etaHead.take(12), 1396f, 530f, textPaint)
        subTextPaint.color = Color.rgb(249, 168, 212); subTextPaint.textSize = 15f
        canvas.drawText(navi.title2.ifBlank { navi.where.ifBlank { "手机发起导航同步" } }.take(15), 1392f, 560f, subTextPaint)
        fillPaint.color = Color.rgb(46, 24, 76)
        canvas.drawRect(1390f, 574f, 1644f, 582f, fillPaint)
        fillPaint.color = cyan
        canvas.drawRect(1390f, 574f, if (navi.navigating) 1560f else 1445f, 582f, fillPaint)
    }

    // ==================== 4. GT TWIN-DIAL ====================

    private fun drawGtTwinDial(canvas: Canvas) {
        val gold = Color.rgb(218, 180, 92)
        val silver = Color.rgb(200, 210, 222)

        drawZoneBAccent(canvas, Color.argb(180, 218, 180, 92), 2.2f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(220, 16, 18, 24)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Champagne gold sculpted elliptical porthole rim
        strokePaint.color = Color.argb(235, 218, 180, 92)
        strokePaint.strokeWidth = 4f
        canvas.drawPath(stagePath, strokePaint)
        strokePaint.color = Color.argb(115, 200, 210, 222)
        strokePaint.strokeWidth = 1.8f
        tempRect.set(548f, 162f, 1354f, 610f)
        canvas.drawArc(tempRect, 146f, 68f, false, strokePaint)
        canvas.drawArc(tempRect, -34f, 68f, false, strokePaint)

        if (isTbtMode) {
            drawCenteredClassicTbt(
                canvas = canvas,
                cx = 951f,
                topY = 216f,
                accent = gold,
                secondary = silver,
                barLeft = 700f,
                barRight = 1202f,
            )
        }

        // Right Wing: Classic Companion Circular Dial (cx=1538, cy=386, R=158 => right edge 1696, 34px clear of Zone G!)
        val rx = 1538f
        val ry = 386f
        val radius = 158f
        fillPaint.color = Color.argb(236, 16, 18, 24)
        canvas.drawCircle(rx, ry, radius + 5f, fillPaint)
        strokePaint.color = Color.argb(165, 200, 210, 222)
        strokePaint.strokeWidth = 2.5f
        canvas.drawCircle(rx, ry, radius + 5f, strokePaint)
        strokePaint.color = Color.argb(235, 218, 180, 92)
        strokePaint.strokeWidth = 2.2f
        canvas.drawCircle(rx, ry, radius, strokePaint)

        for (deg in 0 until 360 step 15) {
            val rad = Math.toRadians(deg.toDouble())
            val r1 = if (deg % 45 == 0) radius - 14f else radius - 8f
            val r2 = radius - 3f
            strokePaint.color = if (deg % 90 == 0) gold else Color.argb(180, 128, 138, 156)
            strokePaint.strokeWidth = 2f
            canvas.drawLine(
                rx + (cos(rad) * r1).toFloat(),
                ry + (sin(rad) * r1).toFloat(),
                rx + (cos(rad) * r2).toFloat(),
                ry + (sin(rad) * r2).toFloat(),
                strokePaint,
            )
        }

        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER

        textPaint.color = gold; textPaint.textSize = 17f
        canvas.drawText("车况 · 胎压", rx, ry - 92f, textPaint)
        val fl = telemetry.tireFlBar?.let { String.format("%.1f", it) } ?: "--"
        val fr = telemetry.tireFrBar?.let { String.format("%.1f", it) } ?: "--"
        val rl = telemetry.tireRlBar?.let { String.format("%.1f", it) } ?: "--"
        val rr = telemetry.tireRrBar?.let { String.format("%.1f", it) } ?: "--"
        textPaint.color = Color.WHITE; textPaint.textSize = 29f
        canvas.drawText("$fl  |  $fr", rx, ry - 44f, textPaint)
        canvas.drawText("$rl  |  $rr", rx, ry - 2f, textPaint)

        strokePaint.color = Color.argb(135, 218, 180, 92)
        strokePaint.strokeWidth = 1.5f
        canvas.drawLine(rx - 96f, ry + 18f, rx + 96f, ry + 18f, strokePaint)

        val drvStr = telemetry.driverTempC?.let { String.format("%.0f°", it) } ?: "--°"
        val pasStr = telemetry.passengerTempC?.let { String.format("%.0f°", it) } ?: "--°"
        textPaint.color = Color.rgb(232, 238, 246); textPaint.textSize = 18f
        canvas.drawText("空调 $drvStr / $pasStr", rx, ry + 52f, textPaint)

        val song = telemetry.mediaTitle.ifBlank { navi.title1.ifBlank { "GT 巡航就绪" } }
        textPaint.color = gold; textPaint.textSize = 16f
        canvas.drawText("♪ ${song.take(11)}", rx, ry + 84f, textPaint)

        subTextPaint.color = if (telemetry.anyDoorOrLidOpen()) Color.rgb(248, 113, 113) else Color.rgb(110, 220, 165)
        subTextPaint.textSize = 14f
        canvas.drawText(if (telemetry.anyDoorOrLidOpen()) "车门未关" else "四门已闭", rx, ry + 114f, subTextPaint)

        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    // ==================== 5. WTCR RACING (T1) ====================

    private fun drawWtcrRacing(canvas: Canvas) {
        val orange = Color.rgb(255, 102, 26)
        val cyan = Color.rgb(0, 212, 255)

        drawZoneBAccent(canvas, Color.argb(225, 255, 102, 26), 3f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(214, 16, 18, 24)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Crisp slanted carbon wing bevel rails (blaze orange left, cyan right)
        strokePaint.color = Color.argb(235, 255, 102, 26)
        strokePaint.strokeWidth = 2.6f
        canvas.drawPath(stagePath, strokePaint)
        strokePaint.color = Color.rgb(255, 92, 24)
        strokePaint.strokeWidth = 6f
        canvas.drawLine(588f, 178f, 554f, 596f, strokePaint)
        strokePaint.color = cyan
        strokePaint.strokeWidth = 4f
        canvas.drawLine(1312f, 178f, 1278f, 596f, strokePaint)

        if (isTbtMode) {
            drawStandardTbtStage(
                canvas = canvas,
                left = 598f,
                right = 1270f,
                top = 194f,
                bottom = 582f,
                badgeLeft = "WTCR // 领克赛道领航",
                badgeRight = "SECTOR 02",
                accent = orange,
                subAccent = cyan,
                progressBg = Color.argb(220, 38, 42, 52),
                progressFill = orange,
                italicDist = true,
                checkeredFlag = true,
            )
        }

        // Right Wing Slanted TPMS Pod (x=1334..1702, y=178..470 — strictly clear of OEM Zone G)
        drawSkewBlock(canvas, 1358f, 178f, 344f, 292f, 24f, Color.argb(214, 14, 18, 24), Color.argb(195, 255, 102, 26))
        textPaint.color = Color.rgb(255, 140, 68)
        textPaint.textSize = 17f
        canvas.drawText("TPMS // 四轮胎压", 1378f, 210f, textPaint)
        drawWireframeCarTpms(canvas, 1518f, 344f, accent = orange, okCol = Color.rgb(74, 222, 128), textCol = Color.WHITE)

        // Bottom Right Slanted Music Bar (x=1328..1692, y=492..596)
        drawSkewBlock(canvas, 1342f, 492f, 350f, 104f, 14f, Color.argb(222, 18, 22, 30), Color.argb(195, 0, 212, 255))
        val song = telemetry.mediaTitle.ifBlank { "WTCR 车载音频" }
        val lyric = telemetry.mediaLyric.ifBlank { telemetry.mediaArtist.ifBlank { "CarLink 实时同步" } }
        textPaint.color = Color.WHITE; textPaint.textSize = 22f
        canvas.drawText("♪ ${song.take(13)}", 1356f, 534f, textPaint)
        subTextPaint.color = Color.rgb(148, 215, 248); subTextPaint.textSize = 17f
        canvas.drawText(lyric.take(17), 1356f, 570f, subTextPaint)
    }

    // ==================== 6. SYNTHWAVE VINYL (T2) ====================

    private fun drawSynthwaveVinyl(canvas: Canvas) {
        strokePaint.strokeWidth = 2.4f
        strokePaint.color = Color.argb(215, 0, 240, 255)
        canvas.drawLine(ZONE_B_LEFT, ZONE_B_ACCENT_Y, 1007f, ZONE_B_ACCENT_Y, strokePaint)
        strokePaint.color = Color.argb(215, 244, 63, 180)
        canvas.drawLine(1007f, ZONE_B_ACCENT_Y, ZONE_B_RIGHT, ZONE_B_ACCENT_Y, strokePaint)

        if (isTbtMode) {
            // Frameless feathered radial halo so TBT floats directly over the 3D neon sunset highway!
            fillPaint.shader = synthHaloShader
            canvas.drawCircle(920f, 378f, 290f, fillPaint)
            fillPaint.shader = null

            drawSynthFramelessTbt(canvas)
        } else {
            // In Map Mode: crisp glowing cyan/pink synthwave frame around the center 3D map window
            strokePaint.color = Color.argb(235, 0, 240, 255)
            strokePaint.strokeWidth = 3.5f
            canvas.drawPath(stagePath, strokePaint)
            strokePaint.color = Color.argb(135, 244, 63, 180)
            strokePaint.strokeWidth = 2f
            tempRect.set(550f, 172f, 1302f, 600f)
            canvas.drawRoundRect(tempRect, 32f, 32f, strokePaint)
        }

        // Right Wing: Glossy Vinyl Platter + Neon Equalizer + Lyrics (x=1314..1700, y=188..592)
        val vcx = 1506f
        val vcy = 304f
        val vr = 110f
        fillPaint.color = Color.argb(95, 244, 63, 180)
        canvas.drawCircle(vcx, vcy, vr + 7f, fillPaint)
        fillPaint.color = Color.argb(248, 14, 14, 18)
        canvas.drawCircle(vcx, vcy, vr, fillPaint)
        strokePaint.color = Color.argb(215, 92, 98, 122)
        strokePaint.strokeWidth = 2f
        canvas.drawCircle(vcx, vcy, vr, strokePaint)
        strokePaint.color = Color.argb(145, 58, 62, 84)
        strokePaint.strokeWidth = 1.2f
        for (gr in floatArrayOf(94f, 80f, 66f, 52f)) {
            canvas.drawCircle(vcx, vcy, gr, strokePaint)
        }
        fillPaint.color = Color.rgb(244, 63, 148)
        canvas.drawCircle(vcx, vcy, 36f, fillPaint)
        strokePaint.color = Color.rgb(255, 180, 80)
        strokePaint.strokeWidth = 3f
        canvas.drawCircle(vcx, vcy, 36f, strokePaint)
        fillPaint.color = Color.rgb(16, 12, 26)
        canvas.drawCircle(vcx, vcy, 9f, fillPaint)

        // Neon equalizer & lyric card below vinyl
        tempRect.set(1314f, 432f, 1700f, 592f)
        fillPaint.color = Color.argb(214, 20, 10, 42)
        canvas.drawRoundRect(tempRect, 18f, 18f, fillPaint)
        strokePaint.color = Color.argb(220, 244, 63, 180)
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, 18f, 18f, strokePaint)

        val bars = intArrayOf(14, 30, 20, 42, 26, 36, 18, 34, 40, 22, 30, 16, 28, 36, 18)
        val playing = telemetry.mediaPlaying || telemetry.mediaTitle.isNotBlank()
        for (i in bars.indices) {
            val bx = 1336f + i * 23f
            val bh = if (playing) bars[i].toFloat() else (8f + (i % 3) * 4f)
            val frac = i / (bars.size - 1f)
            fillPaint.color = Color.rgb(
                (255 * frac).toInt(),
                (240 * (1f - frac) + 120 * frac).toInt(),
                (255 * (1f - frac) + 150 * frac).toInt(),
            )
            tempRect.set(bx, 492f - bh, bx + 12f, 492f)
            canvas.drawRoundRect(tempRect, 4f, 4f, fillPaint)
        }
        val title = telemetry.mediaTitle.ifBlank { "Synthwave FM" }
        val sub = telemetry.mediaLyric.ifBlank { telemetry.mediaArtist.ifBlank { "等待蓝牙/CarLink 音乐" } }
        textPaint.color = Color.WHITE; textPaint.textSize = 22f
        canvas.drawText("♪ ${title.take(14)}", 1336f, 534f, textPaint)
        subTextPaint.color = Color.rgb(249, 168, 212); subTextPaint.textSize = 17f
        canvas.drawText(sub.take(18), 1336f, 568f, subTextPaint)
    }

    // ==================== 7. EVA MECHA (T3) ====================

    private fun drawEvaMecha(canvas: Canvas) {
        val amber = Color.rgb(245, 158, 11)
        val cyan = Color.rgb(34, 211, 238)

        // Industrial caution stripes flanking outer safe top edges (y=165..173)
        fillPaint.color = Color.argb(215, 245, 158, 11)
        drawCautionStripes(canvas, 568f, 728f, 165f, 173f)
        drawCautionStripes(canvas, 1142f, 1300f, 165f, 173f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(224, 14, 16, 20)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Double-layered octagonal tactical border
        strokePaint.color = Color.argb(245, 245, 158, 11)
        strokePaint.strokeWidth = 3f
        canvas.drawPath(stagePath, strokePaint)
        tempPath.reset()
        addOctagon(tempPath, 566f, 196f, 1298f, 584f, 26f)
        strokePaint.color = Color.argb(115, 245, 158, 11)
        strokePaint.strokeWidth = 1.5f
        canvas.drawPath(tempPath, strokePaint)

        // Top tactical lock pill (y=172..206); yields cleanly to Zone-C HUD pill during active 3D map guidance
        if (isTbtMode || !hasActiveNavi()) {
            tempRect.set(740f, 172f, 1124f, 206f)
            fillPaint.color = Color.argb(242, 28, 22, 12)
            canvas.drawRoundRect(tempRect, 6f, 6f, fillPaint)
            strokePaint.color = Color.argb(235, 245, 158, 11)
            strokePaint.strokeWidth = 2f
            canvas.drawRoundRect(tempRect, 6f, 6f, strokePaint)
            textPaint.color = amber; textPaint.textSize = 16f; textPaint.textAlign = Paint.Align.CENTER
            val lockText = if (isTbtMode) "NAV // 转向指令 LOCKED" else "MAP // 战术全景 LOCKED"
            canvas.drawText(lockText, 932f, 195f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
        }

        if (isTbtMode) {
            drawEvaTbtInterior(canvas, amber, cyan)
        }

        // Right Wing: Vertical Energy Bars + Compact TPMS + HVAC + SYS ALL GREEN (x=1332..1702, y=184..596)
        tempRect.set(1332f, 184f, 1702f, 596f)
        fillPaint.color = Color.argb(222, 14, 16, 20)
        canvas.drawRoundRect(tempRect, 14f, 14f, fillPaint)
        strokePaint.color = Color.argb(215, 245, 158, 11)
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, 14f, 14f, strokePaint)

        val spdBlocks = ((displayedSpeedKmh / MAX_SPEED_KMH) * 14f).toInt().coerceIn(3, 14)
        for (i in 0 until 14) {
            val ey = 426f - i * 16f
            fillPaint.color = if (i < spdBlocks) amber else Color.argb(160, 50, 44, 34)
            canvas.drawRect(1352f, ey, 1370f, ey + 10f, fillPaint)
            fillPaint.color = if (i < 11) cyan else Color.argb(160, 36, 46, 54)
            canvas.drawRect(1378f, ey, 1396f, ey + 10f, fillPaint)
        }

        drawWireframeCarTpms(canvas, 1554f, 300f, accent = amber, okCol = amber, textCol = Color.WHITE)

        strokePaint.color = Color.argb(145, 245, 158, 11)
        strokePaint.strokeWidth = 2f
        canvas.drawLine(1352f, 456f, 1682f, 456f, strokePaint)

        val drv = telemetry.driverTempC?.let { String.format("%.1f°", it) } ?: "23.0°"
        val pas = telemetry.passengerTempC?.let { String.format("%.1f°", it) } ?: "23.0°"
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.WHITE; textPaint.textSize = 24f
        canvas.drawText("空调  $drv / $pas", 1517f, 498f, textPaint)

        val alert = telemetry.anyDoorOrLidOpen()
        tempRect.set(1402f, 526f, 1632f, 572f)
        fillPaint.color = if (alert) Color.argb(235, 68, 18, 18) else Color.argb(235, 16, 48, 30)
        canvas.drawRoundRect(tempRect, 8f, 8f, fillPaint)
        strokePaint.color = if (alert) Color.rgb(248, 113, 113) else Color.rgb(74, 222, 128)
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, 8f, 8f, strokePaint)
        textPaint.color = if (alert) Color.rgb(254, 202, 202) else Color.rgb(134, 239, 172)
        textPaint.textSize = 19f
        canvas.drawText(if (alert) "DOOR ALERT" else "SYS ALL GREEN", 1517f, 556f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    // ==================== 8. ORIENTAL INK (T4) ====================

    private fun drawOrientalInk(canvas: Canvas) {
        val gold = Color.rgb(224, 192, 118)
        val jade = Color.rgb(148, 242, 218)
        val vermilion = Color.rgb(212, 62, 52)

        drawZoneBAccent(canvas, Color.argb(170, 224, 192, 118), 2f)

        if (isTbtMode) {
            fillPaint.color = Color.argb(176, 8, 24, 32)
            canvas.drawPath(stagePath, fillPaint)
        }

        // Gilded Song-Dynasty moon-gate arch frame (in Map Mode it frames the 3D map like a moon-gate!)
        strokePaint.color = Color.argb(232, 224, 192, 118)
        strokePaint.strokeWidth = 3.2f
        canvas.drawPath(stagePath, strokePaint)
        strokePaint.color = Color.argb(105, 224, 192, 118)
        strokePaint.strokeWidth = 1.4f
        tempRect.set(572f, 188f, 1252f, 586f)
        canvas.drawRoundRect(tempRect, 150f, 150f, strokePaint)

        if (isTbtMode) {
            // Vermilion seal stamp "导"
            tempRect.set(1018f, 222f, 1068f, 272f)
            fillPaint.color = Color.argb(224, 140, 26, 22)
            canvas.drawRoundRect(tempRect, 6f, 6f, fillPaint)
            strokePaint.color = vermilion; strokePaint.strokeWidth = 2f
            canvas.drawRoundRect(tempRect, 6f, 6f, strokePaint)
            textPaint.color = Color.rgb(255, 232, 220); textPaint.textSize = 27f; textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("导", 1043f, 257f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT

            drawCenteredClassicTbt(
                canvas = canvas,
                cx = 912f,
                topY = 232f,
                accent = jade,
                secondary = gold,
                barLeft = 690f,
                barRight = 1134f,
                luminousBead = true,
            )
        }

        // Right Wing: Dark-Jade Gilded Music & Telemetry Tablet (x=1306..1698, y=224..548)
        tempRect.set(1306f, 224f, 1698f, 548f)
        fillPaint.color = Color.argb(198, 10, 30, 36)
        canvas.drawRoundRect(tempRect, 18f, 18f, fillPaint)
        strokePaint.color = Color.argb(220, 224, 192, 118)
        strokePaint.strokeWidth = 2.2f
        canvas.drawRoundRect(tempRect, 18f, 18f, strokePaint)
        tempRect.set(1316f, 234f, 1688f, 538f)
        strokePaint.color = Color.argb(105, 224, 192, 118)
        strokePaint.strokeWidth = 1.2f
        canvas.drawRoundRect(tempRect, 12f, 12f, strokePaint)

        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER

        val song = telemetry.mediaTitle.ifBlank { "千里江山 · 静享旅途" }
        val lyric = telemetry.mediaLyric.ifBlank { telemetry.mediaArtist.ifBlank { "山水清音 · 伴君同行" } }
        textPaint.color = Color.rgb(252, 248, 238); textPaint.textSize = 25f
        canvas.drawText("♪  ${song.take(12)}", 1502f, 300f, textPaint)
        subTextPaint.color = jade; subTextPaint.textSize = 20f
        canvas.drawText(lyric.take(15), 1502f, 350f, subTextPaint)

        // Gold thread progress divider + bead
        strokePaint.color = Color.argb(120, 224, 192, 118); strokePaint.strokeWidth = 2f
        canvas.drawLine(1360f, 404f, 1644f, 404f, strokePaint)
        strokePaint.color = Color.argb(240, 224, 192, 118); strokePaint.strokeWidth = 3f
        canvas.drawLine(1360f, 404f, 1536f, 404f, strokePaint)
        fillPaint.color = Color.rgb(255, 244, 204)
        canvas.drawCircle(1536f, 404f, 6f, fillPaint)

        val avgTire = listOfNotNull(telemetry.tireFlBar, telemetry.tireFrBar, telemetry.tireRlBar, telemetry.tireRrBar)
            .takeIf { it.isNotEmpty() }?.average()?.let { String.format("%.1f bar", it) } ?: "胎压正常"
        val shortDoor = if (telemetry.anyDoorOrLidOpen()) "车门未关" else "四门已闭"
        subTextPaint.color = Color.rgb(208, 226, 220); subTextPaint.textSize = 19f
        canvas.drawText("$shortDoor  ·  $avgTire", 1502f, 464f, subTextPaint)

        // Small vermilion seal "乐"
        tempRect.set(1636f, 488f, 1668f, 520f)
        fillPaint.color = Color.argb(214, 140, 26, 22)
        canvas.drawRoundRect(tempRect, 4f, 4f, fillPaint)
        strokePaint.color = vermilion; strokePaint.strokeWidth = 1.4f
        canvas.drawRoundRect(tempRect, 4f, 4f, strokePaint)
        textPaint.color = Color.rgb(255, 228, 218); textPaint.textSize = 18f
        canvas.drawText("乐", 1652f, 511f, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    // ==================== 9. LIQUID NEBULA (T5) ====================

    private fun drawLiquidNebula(canvas: Canvas) {
        drawZoneBAccent(canvas, Color.argb(175, 125, 211, 252), 2f)

        if (isTbtMode) {
            // Translucent frosted spatial-glass card tint
            fillPaint.color = Color.argb(156, 18, 30, 58)
            canvas.drawPath(stagePath, fillPaint)
        }
        // Specular frosted glass rim + bright top refraction highlight
        strokePaint.color = Color.argb(185, 165, 220, 255)
        strokePaint.strokeWidth = 2.4f
        canvas.drawPath(stagePath, strokePaint)
        strokePaint.color = Color.argb(210, 255, 255, 255)
        strokePaint.strokeWidth = 2f
        canvas.drawLine(592f, 185f, 1268f, 185f, strokePaint)

        if (isTbtMode) {
            drawNebulaGlassTbt(canvas)
        }

        // Right Capsule 1: Spatial Glass Music Card (x=1332..1700, y=200..412)
        drawGlassCapsule(canvas, 1332f, 200f, 1700f, 412f, 30f, Color.argb(154, 22, 34, 66), Color.argb(180, 185, 210, 255))
        tempRect.set(1360f, 236f, 1456f, 332f)
        fillPaint.color = Color.argb(210, 90, 130, 220)
        canvas.drawRoundRect(tempRect, 18f, 18f, fillPaint)
        strokePaint.color = Color.argb(175, 255, 255, 255); strokePaint.strokeWidth = 1.8f
        canvas.drawRoundRect(tempRect, 18f, 18f, strokePaint)
        textPaint.color = Color.WHITE; textPaint.textSize = 44f; textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("♪", 1408f, 300f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        val song = telemetry.mediaTitle.ifBlank { "星云座舱音频" }
        val artist = telemetry.mediaLyric.ifBlank { telemetry.mediaArtist.ifBlank { "CarLink 空间音频" } }
        textPaint.color = Color.WHITE; textPaint.textSize = 26f
        canvas.drawText(song.take(9), 1476f, 274f, textPaint)
        subTextPaint.color = Color.rgb(195, 220, 248); subTextPaint.textSize = 16f
        canvas.drawText(artist.take(12), 1476f, 310f, subTextPaint)

        tempRect.set(1360f, 366f, 1672f, 376f)
        fillPaint.color = Color.argb(55, 255, 255, 255)
        canvas.drawRoundRect(tempRect, 5f, 5f, fillPaint)
        tempRect.set(1360f, 366f, 1554f, 376f)
        fillPaint.color = Color.rgb(125, 211, 252)
        canvas.drawRoundRect(tempRect, 5f, 5f, fillPaint)

        // Right Capsule 2: Spatial Glass TPMS & HVAC Card (x=1332..1700, y=434..576)
        drawGlassCapsule(canvas, 1332f, 434f, 1700f, 576f, 26f, Color.argb(154, 16, 28, 54), Color.argb(165, 150, 215, 255))
        val avgTire = listOfNotNull(telemetry.tireFlBar, telemetry.tireFrBar, telemetry.tireRlBar, telemetry.tireRrBar)
            .takeIf { it.isNotEmpty() }?.average()?.let { String.format("%.1f bar", it) } ?: "2.4 bar"
        val drv = telemetry.driverTempC?.let { String.format("%.0f°C", it) } ?: "23°C"
        val pas = telemetry.passengerTempC?.let { String.format("%.0f°C", it) } ?: "23°C"
        val shortDoor = if (telemetry.anyDoorOrLidOpen()) "车门未关" else "四门已闭"
        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.rgb(235, 246, 255); textPaint.textSize = 21f
        canvas.drawText("胎压 $avgTire  ·  全轮正常", 1516f, 488f, textPaint)
        subTextPaint.color = Color.rgb(185, 214, 242); subTextPaint.textSize = 17f
        canvas.drawText("双区空调 $drv / $pas · $shortDoor", 1516f, 534f, subTextPaint)
        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    // ==================== UNIFIED TBT RENDERERS (USED WHEN isTbtMode == true) ====================

    private fun hasActiveNavi(): Boolean =
        navi.navigating && (
            navi.distance.isNotBlank() ||
                navi.where.isNotBlank() ||
                navi.operation.isNotBlank() ||
                navi.title1.isNotBlank() ||
                navi.title2.isNotBlank()
            )

    /** Returns [dist, op, fullRoadLine, roadOnlyLine, etaLine]. */
    private fun formatNaviStrings(): Array<String> {
        if (!hasActiveNavi()) {
            return if (navi.navigating) {
                arrayOf("导航中", "", "正在同步手机实时指引…", "正在同步手机实时指引…", "CarLink 实时互联 · 领克 820A")
            } else {
                arrayOf("导航就绪", "", "请在手机高德发起导航", "请在手机高德发起导航", "CarLink 实时互联 · 领克 820A")
            }
        }
        val dist = "${navi.distance}${navi.distanceUnit}".trim().ifBlank { navi.operation.ifBlank { "导航中" } }
        val op = navi.operation.trim()
        val roadRaw = navi.where.trim().ifBlank { navi.title1.trim() }
        val roadClean = when {
            roadRaw.isBlank() -> ""
            roadRaw.startsWith("进入") || roadRaw.startsWith("驶入") || roadRaw.startsWith("沿") -> roadRaw
            else -> "进入 $roadRaw"
        }
        val fullRoad = when {
            op.isNotBlank() && roadClean.isNotBlank() -> "$op · $roadClean"
            roadClean.isNotBlank() -> roadClean
            op.isNotBlank() -> op
            else -> "沿当前道路行驶"
        }
        val roadOnly = roadClean.ifBlank { op.ifBlank { "沿当前道路行驶" } }
        val eta = listOf(navi.title1, navi.title2)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { "实时指引中 · 领克 820A" }
        return arrayOf(dist, op, fullRoad, roadOnly, eta)
    }

    private fun drawStandardTbtStage(
        canvas: Canvas,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
        badgeLeft: String,
        badgeRight: String,
        accent: Int,
        subAccent: Int,
        progressBg: Int,
        progressFill: Int,
        italicDist: Boolean,
        checkeredFlag: Boolean = false,
    ) {
        val parts = formatNaviStrings()
        val dist = parts[0]
        val roadLine = parts[2]
        val etaLine = parts[4]
        val active = hasActiveNavi()

        // Top badges
        textPaint.color = subAccent; textPaint.textSize = 17f
        canvas.drawText(badgeLeft, left + 10f, top + 28f, textPaint)
        textPaint.color = accent; textPaint.textSize = 15f; textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(badgeRight, right - 10f, top + 28f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        // Turn icon (real phone bitmap or crisp themed vector arrow)
        drawTurnIconOrArrow(canvas, left + 82f, top + 148f, 126f, accent)

        // Giant distance readout (auto-fits longer strings like "12.4公里")
        val distPaint = if (italicDist) italicPaint else textPaint
        distPaint.color = Color.WHITE
        distPaint.textSize = when {
            !active -> 56f
            dist.length > 5 -> 72f
            else -> 94f
        }
        canvas.drawText(dist.take(10), left + 180f, top + 146f, distPaint)

        // Road & maneuver line
        textPaint.color = Color.rgb(238, 244, 252)
        textPaint.textSize = 32f
        canvas.drawText(roadLine.take(18), left + 180f, top + 210f, textPaint)

        // Progress bar
        val barLeft = left + 12f
        val barRight = if (checkeredFlag) right - 46f else right - 14f
        val barY = bottom - 98f
        tempRect.set(barLeft, barY, barRight, barY + 18f)
        fillPaint.color = progressBg
        canvas.drawRoundRect(tempRect, 7f, 7f, fillPaint)
        val frac = if (active) 0.62f else 0.20f
        val fillX = barLeft + (barRight - barLeft) * frac
        tempRect.set(barLeft, barY, fillX, barY + 18f)
        fillPaint.color = progressFill
        canvas.drawRoundRect(tempRect, 7f, 7f, fillPaint)
        fillPaint.color = Color.WHITE
        tempRect.set(fillX - 7f, barY - 3f, fillX + 7f, barY + 21f)
        canvas.drawRoundRect(tempRect, 3f, 3f, fillPaint)

        if (checkeredFlag) {
            for (r in 0 until 3) {
                for (c in 0 until 4) {
                    fillPaint.color = if ((r + c) % 2 == 0) Color.WHITE else Color.rgb(24, 28, 36)
                    canvas.drawRect(
                        barRight + 10f + c * 7f,
                        barY - 1f + r * 7f,
                        barRight + 17f + c * 7f,
                        barY + 6f + r * 7f,
                        fillPaint,
                    )
                }
            }
        }

        // ETA line
        subTextPaint.color = Color.rgb(216, 228, 240)
        subTextPaint.textSize = 23f
        canvas.drawText(etaLine.take(28), barLeft, bottom - 34f, subTextPaint)
    }

    private fun drawSynthFramelessTbt(canvas: Canvas) {
        val parts = formatNaviStrings()
        val dist = parts[0]
        val op = parts[1]
        val roadOnly = parts[3]
        val etaLine = parts[4]
        val active = hasActiveNavi()
        val cx = 920f

        drawTurnIconOrArrow(canvas, cx, 272f, 140f, Color.rgb(230, 254, 255), glowColor = Color.argb(145, 0, 240, 255))

        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER

        val headline = if (active && op.isNotBlank() && !dist.contains(op)) "$dist  $op" else dist
        // Subtle neon magenta shadow halo behind headline
        textPaint.color = Color.argb(130, 244, 63, 180)
        textPaint.textSize = if (active) 58f else 48f
        canvas.drawText(headline.take(14), cx + 2f, 408f, textPaint)
        textPaint.color = Color.WHITE
        canvas.drawText(headline.take(14), cx, 405f, textPaint)

        textPaint.color = Color.rgb(254, 224, 245)
        textPaint.textSize = 30f
        canvas.drawText(roadOnly.take(18), cx, 464f, textPaint)

        // Neon pill ETA
        tempRect.set(652f, 506f, 1188f, 566f)
        fillPaint.color = Color.argb(212, 22, 10, 44)
        canvas.drawRoundRect(tempRect, 30f, 30f, fillPaint)
        strokePaint.color = Color.rgb(0, 240, 255)
        strokePaint.strokeWidth = 2.2f
        canvas.drawRoundRect(tempRect, 30f, 30f, strokePaint)
        textPaint.color = Color.rgb(226, 246, 255)
        textPaint.textSize = 21f
        canvas.drawText(etaLine.take(30), cx, 544f, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawEvaTbtInterior(canvas: Canvas, amber: Int, cyan: Int) {
        val parts = formatNaviStrings()
        val dist = parts[0]
        val roadLine = parts[2]
        val etaLine = parts[4]
        val active = hasActiveNavi()

        drawTurnIconOrArrow(canvas, 668f, 344f, 132f, amber)

        textPaint.color = Color.rgb(255, 250, 240)
        textPaint.textSize = when {
            !active -> 54f
            dist.length > 5 -> 66f
            else -> 88f
        }
        canvas.drawText(dist.take(9), 758f, 348f, textPaint)

        textPaint.color = Color.rgb(254, 243, 199)
        textPaint.textSize = 26f
        canvas.drawText(roadLine.take(16), 758f, 408f, textPaint)

        // Right tactical sub-panel inside octagon: LIMIT + LANE LOCK
        strokePaint.color = Color.argb(95, 245, 158, 11)
        strokePaint.strokeWidth = 2f
        canvas.drawLine(1124f, 244f, 1124f, 440f, strokePaint)

        textPaint.textAlign = Paint.Align.CENTER
        tempRect.set(1148f, 246f, 1268f, 336f)
        fillPaint.color = Color.argb(228, 28, 20, 12)
        canvas.drawRoundRect(tempRect, 10f, 10f, fillPaint)
        strokePaint.color = Color.rgb(239, 68, 68); strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(tempRect, 10f, 10f, strokePaint)
        textPaint.color = Color.rgb(248, 113, 113); textPaint.textSize = 14f
        canvas.drawText("SPEED", 1208f, 272f, textPaint)
        textPaint.color = Color.WHITE; textPaint.textSize = 38f
        canvas.drawText("${displayedSpeedKmh.toInt()}", 1208f, 318f, textPaint)

        tempRect.set(1148f, 354f, 1268f, 438f)
        fillPaint.color = Color.argb(228, 14, 24, 30)
        canvas.drawRoundRect(tempRect, 10f, 10f, fillPaint)
        strokePaint.color = cyan; strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, 10f, 10f, strokePaint)
        textPaint.color = cyan; textPaint.textSize = 13f
        canvas.drawText("LANE LOCK", 1208f, 378f, textPaint)
        textPaint.color = Color.WHITE; textPaint.textSize = 20f
        canvas.drawText("← | ↑ | ↑", 1208f, 416f, textPaint)

        // 22-block segmented amber energy progress bar
        val litCount = if (active) 15 else 5
        for (i in 0 until 22) {
            val bx = 594f + i * 29f
            fillPaint.color = if (i < litCount) amber else Color.argb(190, 60, 50, 38)
            canvas.drawRect(bx, 474f, bx + 22f, 492f, fillPaint)
        }

        textPaint.color = cyan; textPaint.textSize = 20f
        canvas.drawText(etaLine.take(30), 932f, 546f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCenteredClassicTbt(
        canvas: Canvas,
        cx: Float,
        topY: Float,
        accent: Int,
        secondary: Int,
        barLeft: Float,
        barRight: Float,
        luminousBead: Boolean = false,
    ) {
        val parts = formatNaviStrings()
        val dist = parts[0]
        val op = parts[1]
        val roadOnly = parts[3]
        val etaLine = parts[4]
        val active = hasActiveNavi()

        drawTurnIconOrArrow(canvas, cx, topY + 60f, 128f, Color.rgb(240, 252, 248), glowColor = Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent)))

        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER

        val headline = if (active && op.isNotBlank() && !dist.contains(op)) "$dist  $op" else dist
        textPaint.color = Color.rgb(252, 248, 238)
        textPaint.textSize = if (active) 54f else 44f
        canvas.drawText(headline.take(14), cx, topY + 186f, textPaint)

        subTextPaint.color = Color.rgb(218, 234, 230)
        subTextPaint.textSize = 28f
        canvas.drawText(roadOnly.take(18), cx, topY + 236f, subTextPaint)

        // Delicate gold-thread route progress line + luminous bead
        val barY = topY + 282f
        val fillX = barLeft + (barRight - barLeft) * (if (active) 0.62f else 0.22f)
        strokePaint.color = Color.argb(120, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
        strokePaint.strokeWidth = 3f
        canvas.drawLine(barLeft, barY, barRight, barY, strokePaint)
        strokePaint.color = secondary
        strokePaint.strokeWidth = 4f
        canvas.drawLine(barLeft, barY, fillX, barY, strokePaint)
        if (luminousBead) {
            fillPaint.color = Color.rgb(255, 244, 204)
            canvas.drawCircle(fillX, barY, 8f, fillPaint)
            strokePaint.color = secondary; strokePaint.strokeWidth = 2f
            canvas.drawCircle(fillX, barY, 8f, strokePaint)
        }

        subTextPaint.color = Color.rgb(224, 232, 224)
        subTextPaint.textSize = 20f
        canvas.drawText(etaLine.take(30), cx, topY + 326f, subTextPaint)

        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawNebulaGlassTbt(canvas: Canvas) {
        val parts = formatNaviStrings()
        val dist = parts[0]
        val op = parts[1]
        val roadOnly = parts[3]
        val etaLine = parts[4]
        val active = hasActiveNavi()

        // Frosted glass icon tile
        tempRect.set(594f, 252f, 744f, 402f)
        fillPaint.color = Color.argb(54, 56, 189, 248)
        canvas.drawRoundRect(tempRect, 28f, 28f, fillPaint)
        strokePaint.color = Color.argb(165, 140, 225, 255); strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, 28f, 28f, strokePaint)
        drawTurnIconOrArrow(canvas, 669f, 327f, 114f, Color.rgb(225, 248, 255), glowColor = Color.argb(120, 56, 189, 248))

        val headline = if (active && op.isNotBlank() && !dist.contains(op)) "$dist  $op" else dist
        textPaint.color = Color.WHITE
        textPaint.textSize = if (active) 58f else 46f
        canvas.drawText(headline.take(13), 776f, 316f, textPaint)

        subTextPaint.color = Color.rgb(212, 234, 252)
        subTextPaint.textSize = 30f
        canvas.drawText(roadOnly.take(18), 776f, 372f, subTextPaint)

        // Glass ETA pill
        tempRect.set(774f, 416f, 1256f, 468f)
        fillPaint.color = Color.argb(34, 255, 255, 255)
        canvas.drawRoundRect(tempRect, 26f, 26f, fillPaint)
        strokePaint.color = Color.argb(95, 255, 255, 255); strokePaint.strokeWidth = 1.2f
        canvas.drawRoundRect(tempRect, 26f, 26f, strokePaint)
        subTextPaint.color = Color.rgb(232, 244, 255); subTextPaint.textSize = 20f
        subTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(etaLine.take(30), 1015f, 449f, subTextPaint)
        subTextPaint.textAlign = Paint.Align.LEFT

        // Liquid cyan-to-violet gradient progress track
        tempRect.set(596f, 524f, 1256f, 540f)
        fillPaint.color = Color.argb(42, 255, 255, 255)
        canvas.drawRoundRect(tempRect, 8f, 8f, fillPaint)
        val endX = if (active) 1036f else 740f
        tempRect.set(596f, 524f, endX, 540f)
        fillPaint.shader = nebulaBarGradient
        canvas.drawRoundRect(tempRect, 8f, 8f, fillPaint)
        fillPaint.shader = null
        fillPaint.color = Color.WHITE
        canvas.drawCircle(endX, 532f, 11f, fillPaint)
    }

    private fun drawTurnIconOrArrow(canvas: Canvas, cx: Float, cy: Float, size: Float, fillCol: Int, glowColor: Int? = null) {
        val bmp = cachedTurnIcon
        if (bmp != null && !bmp.isRecycled && hasActiveNavi()) {
            val half = size * 0.48f
            iconDestRect.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawBitmap(bmp, null, iconDestRect, bitmapPaint)
            return
        }
        val s = size / 100f
        val op = navi.operation
        tempPath.reset()
        when {
            op.contains("左转") || op.contains("向左") -> {
                tempPath.moveTo(cx + 16 * s, cy + 44 * s)
                tempPath.lineTo(cx + 34 * s, cy + 44 * s)
                tempPath.lineTo(cx + 34 * s, cy - 22 * s)
                tempPath.lineTo(cx - 10 * s, cy - 22 * s)
                tempPath.lineTo(cx - 10 * s, cy - 42 * s)
                tempPath.lineTo(cx - 46 * s, cy - 12 * s)
                tempPath.lineTo(cx - 10 * s, cy + 18 * s)
                tempPath.lineTo(cx - 10 * s, cy - 2 * s)
                tempPath.lineTo(cx + 16 * s, cy - 2 * s)
                tempPath.close()
            }
            op.contains("右转") || op.contains("向右") -> {
                tempPath.moveTo(cx - 16 * s, cy + 44 * s)
                tempPath.lineTo(cx - 34 * s, cy + 44 * s)
                tempPath.lineTo(cx - 34 * s, cy - 22 * s)
                tempPath.lineTo(cx + 10 * s, cy - 22 * s)
                tempPath.lineTo(cx + 10 * s, cy - 42 * s)
                tempPath.lineTo(cx + 46 * s, cy - 12 * s)
                tempPath.lineTo(cx + 10 * s, cy + 18 * s)
                tempPath.lineTo(cx + 10 * s, cy - 2 * s)
                tempPath.lineTo(cx - 16 * s, cy - 2 * s)
                tempPath.close()
            }
            op.contains("掉头") -> {
                tempPath.moveTo(cx + 14 * s, cy + 42 * s)
                tempPath.lineTo(cx + 32 * s, cy + 42 * s)
                tempPath.lineTo(cx + 32 * s, cy - 34 * s)
                tempPath.lineTo(cx - 28 * s, cy - 34 * s)
                tempPath.lineTo(cx - 28 * s, cy + 6 * s)
                tempPath.lineTo(cx - 46 * s, cy + 6 * s)
                tempPath.lineTo(cx - 19 * s, cy + 40 * s)
                tempPath.lineTo(cx + 8 * s, cy + 6 * s)
                tempPath.lineTo(cx - 10 * s, cy + 6 * s)
                tempPath.lineTo(cx - 10 * s, cy - 16 * s)
                tempPath.lineTo(cx + 14 * s, cy - 16 * s)
                tempPath.close()
            }
            else -> {
                // Crisp straight-ahead arrow
                tempPath.moveTo(cx - 10 * s, cy + 44 * s)
                tempPath.lineTo(cx + 10 * s, cy + 44 * s)
                tempPath.lineTo(cx + 10 * s, cy - 8 * s)
                tempPath.lineTo(cx + 32 * s, cy - 8 * s)
                tempPath.lineTo(cx, cy - 46 * s)
                tempPath.lineTo(cx - 32 * s, cy - 8 * s)
                tempPath.lineTo(cx - 10 * s, cy - 8 * s)
                tempPath.close()
            }
        }
        if (glowColor != null) {
            strokePaint.color = glowColor
            strokePaint.strokeWidth = 8f
            canvas.drawPath(tempPath, strokePaint)
        }
        fillPaint.color = fillCol
        canvas.drawPath(tempPath, fillPaint)
    }

    // ==================== SHARED A–H SAFE WIDGETS ====================

    private fun drawZoneBAccent(canvas: Canvas, color: Int, width: Float) {
        strokePaint.color = color
        strokePaint.strokeWidth = width
        canvas.drawLine(ZONE_B_LEFT, ZONE_B_ACCENT_Y, ZONE_B_RIGHT, ZONE_B_ACCENT_Y, strokePaint)
    }

    private fun drawCautionStripes(canvas: Canvas, startX: Float, endX: Float, topY: Float, botY: Float) {
        var sx = startX
        while (sx < endX) {
            tempPath.reset()
            tempPath.moveTo(sx, topY)
            tempPath.lineTo(sx + 10f, topY)
            tempPath.lineTo(sx + 4f, botY)
            tempPath.lineTo(sx - 6f, botY)
            tempPath.close()
            canvas.drawPath(tempPath, fillPaint)
            sx += 18f
        }
    }

    private fun drawGlassCapsule(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, tint: Int, border: Int) {
        tempRect.set(l, t, r, b)
        fillPaint.color = tint
        canvas.drawRoundRect(tempRect, radius, radius, fillPaint)
        strokePaint.color = border; strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tempRect, radius, radius, strokePaint)
        strokePaint.color = Color.argb(190, 255, 255, 255); strokePaint.strokeWidth = 1.6f
        canvas.drawLine(l + radius, t + 1f, r - radius, t + 1f, strokePaint)
    }

    private fun drawSkewBlock(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, skew: Float, fillCol: Int, strokeCol: Int) {
        tempPath.reset()
        tempPath.moveTo(x, y)
        tempPath.lineTo(x + w, y)
        tempPath.lineTo(x + w - skew, y + h)
        tempPath.lineTo(x - skew, y + h)
        tempPath.close()
        fillPaint.color = fillCol
        canvas.drawPath(tempPath, fillPaint)
        strokePaint.color = strokeCol
        strokePaint.strokeWidth = 2f
        canvas.drawPath(tempPath, strokePaint)
    }

    private fun drawWireframeCarTpms(canvas: Canvas, cx: Float, cy: Float, accent: Int, okCol: Int, textCol: Int) {
        tempPath.reset()
        tempPath.moveTo(cx - 22f, cy - 66f); tempPath.lineTo(cx + 22f, cy - 66f)
        tempPath.lineTo(cx + 32f, cy - 36f); tempPath.lineTo(cx + 34f, cy + 46f)
        tempPath.lineTo(cx + 24f, cy + 68f); tempPath.lineTo(cx - 24f, cy + 68f)
        tempPath.lineTo(cx - 34f, cy + 46f); tempPath.lineTo(cx - 32f, cy - 36f)
        tempPath.close()
        fillPaint.color = Color.argb(185, 20, 30, 40)
        canvas.drawPath(tempPath, fillPaint)
        strokePaint.color = if (telemetry.anyDoorOrLidOpen()) Color.rgb(255, 90, 95) else accent
        strokePaint.strokeWidth = 2.6f
        canvas.drawPath(tempPath, strokePaint)

        // Windshield
        tempPath.reset()
        tempPath.moveTo(cx - 20f, cy - 34f); tempPath.lineTo(cx + 20f, cy - 34f)
        tempPath.lineTo(cx + 24f, cy - 10f); tempPath.lineTo(cx - 24f, cy - 10f)
        tempPath.close()
        fillPaint.color = Color.argb(72, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawPath(tempPath, fillPaint)

        // Open door red highlights
        strokePaint.color = Color.rgb(255, 90, 95); strokePaint.strokeWidth = 5f
        if (telemetry.doorFlOpen) canvas.drawLine(cx - 34f, cy - 30f, cx - 44f, cy + 4f, strokePaint)
        if (telemetry.doorFrOpen) canvas.drawLine(cx + 34f, cy - 30f, cx + 44f, cy + 4f, strokePaint)
        if (telemetry.doorRlOpen) canvas.drawLine(cx - 34f, cy + 8f, cx - 44f, cy + 44f, strokePaint)
        if (telemetry.doorRrOpen) canvas.drawLine(cx + 34f, cy + 8f, cx + 44f, cy + 44f, strokePaint)

        drawWheelTpms(canvas, cx - 38f, cy - 36f, cx - 98f, cy - 36f, telemetry.tireFlBar, "FL", accent, okCol, textCol)
        drawWheelTpms(canvas, cx + 38f, cy - 36f, cx + 98f, cy - 36f, telemetry.tireFrBar, "FR", accent, okCol, textCol)
        drawWheelTpms(canvas, cx - 38f, cy + 34f, cx - 98f, cy + 34f, telemetry.tireRlBar, "RL", accent, okCol, textCol)
        drawWheelTpms(canvas, cx + 38f, cy + 34f, cx + 98f, cy + 34f, telemetry.tireRrBar, "RR", accent, okCol, textCol)
    }

    private fun drawWheelTpms(
        canvas: Canvas,
        wx: Float,
        wy: Float,
        tx: Float,
        ty: Float,
        bar: Float?,
        label: String,
        accent: Int,
        okCol: Int,
        textCol: Int,
    ) {
        val low = bar != null && bar < 2.0f
        fillPaint.color = if (low) Color.rgb(255, 90, 95) else okCol
        tempRect.set(wx - 5f, wy - 14f, wx + 5f, wy + 14f)
        canvas.drawRoundRect(tempRect, 2f, 2f, fillPaint)

        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER
        textPaint.color = if (low) Color.rgb(254, 202, 202) else textCol
        textPaint.textSize = 24f
        canvas.drawText(if (bar != null) String.format("%.1f", bar) else "--", tx, ty, textPaint)
        subTextPaint.color = accent
        subTextPaint.textSize = 13f
        canvas.drawText("$label bar", tx, ty + 18f, subTextPaint)
        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    /**
     * Left-wing speedometer arc framing OEM Zone D (speed) & E (cruise) without touching Zone F (y=443).
     * Exact dim-geometry.json alignment: center=(332, 328), r=188 (outer rim r=200 => right=532, bottom=434 < 443).
     */
    private fun drawLeftSpeedArc(canvas: Canvas, style: ClusterTheme) {
        val cx = SPEED_ARC_CX
        val cy = SPEED_ARC_CY
        val radius = SPEED_ARC_RADIUS
        val startDeg = SPEED_ARC_START_DEG
        val sweepDeg = SPEED_ARC_SWEEP_DEG
        val ratio = (displayedSpeedKmh / MAX_SPEED_KMH).coerceIn(0f, 1f)
        val activeSweep = sweepDeg * ratio

        val prevCap = strokePaint.strokeCap
        textPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textAlign = Paint.Align.CENTER

        // Subtle dark housing backing
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.color = Color.argb(185, 8, 12, 20)
        strokePaint.strokeWidth = 24f
        tempRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)

        // Outer & inner hairline rims
        val (primaryCol, secondaryCol, redlineCol) = when (style) {
            ClusterTheme.FIGHTER_HUD -> Triple(Color.rgb(74, 222, 128), Color.rgb(251, 191, 36), Color.rgb(255, 90, 95))
            ClusterTheme.NORDIC_ZEN -> Triple(Color.rgb(56, 189, 248), Color.rgb(125, 211, 252), Color.rgb(255, 90, 95))
            ClusterTheme.CYBER_MECHA -> Triple(Color.rgb(0, 245, 255), Color.rgb(244, 63, 148), Color.rgb(244, 63, 148))
            ClusterTheme.GT_TWIN_DIAL -> Triple(Color.rgb(218, 180, 92), Color.rgb(226, 232, 240), Color.rgb(239, 68, 68))
            ClusterTheme.WTCR_RACING -> Triple(Color.rgb(255, 102, 26), Color.rgb(255, 45, 55), Color.rgb(255, 45, 55))
            ClusterTheme.SYNTHWAVE_VINYL -> Triple(Color.rgb(244, 63, 180), Color.rgb(255, 168, 60), Color.rgb(255, 90, 95))
            ClusterTheme.EVA_MECHA -> Triple(Color.rgb(245, 158, 11), Color.rgb(255, 80, 40), Color.rgb(239, 68, 68))
            ClusterTheme.ORIENTAL_INK -> Triple(Color.rgb(224, 192, 118), Color.rgb(94, 234, 212), Color.rgb(220, 68, 55))
            ClusterTheme.LIQUID_NEBULA -> Triple(Color.rgb(56, 189, 248), Color.rgb(168, 85, 247), Color.rgb(244, 114, 182))
        }

        strokePaint.color = Color.argb(190, Color.red(primaryCol), Color.green(primaryCol), Color.blue(primaryCol))
        strokePaint.strokeWidth = 2.8f
        tempRect.set(cx - radius - 12f, cy - radius - 12f, cx + radius + 12f, cy + radius + 12f)
        canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)

        strokePaint.color = Color.argb(90, Color.red(primaryCol), Color.green(primaryCol), Color.blue(primaryCol))
        strokePaint.strokeWidth = 1.6f
        tempRect.set(cx - radius + 12f, cy - radius + 12f, cx + radius - 12f, cy + radius - 12f)
        canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)

        tempRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        when (style) {
            ClusterTheme.FIGHTER_HUD, ClusterTheme.WTCR_RACING, ClusterTheme.EVA_MECHA, ClusterTheme.SYNTHWAVE_VINYL -> {
                // 24 crisp segmented motorsport/tactical blocks
                val segs = 24
                val step = sweepDeg / segs
                val gap = 2.4f
                val activeN = (ratio * segs).toInt()
                strokePaint.strokeWidth = 17f
                for (i in 0 until segs) {
                    val a0 = startDeg + i * step + gap * 0.5f
                    val span = (step - gap).coerceAtLeast(1.2f)
                    val t = i / (segs - 1f)
                    val segRgb = if (style == ClusterTheme.FIGHTER_HUD) {
                        when {
                            i >= 16 -> redlineCol
                            i >= 10 -> secondaryCol
                            else -> primaryCol
                        }
                    } else {
                        lerpColor(primaryCol, secondaryCol, t)
                    }
                    strokePaint.color = if (i <= activeN && displayedSpeedKmh > 0.5f) {
                        Color.argb(248, Color.red(segRgb), Color.green(segRgb), Color.blue(segRgb))
                    } else {
                        Color.argb(72, Color.red(segRgb), Color.green(segRgb), Color.blue(segRgb))
                    }
                    canvas.drawArc(tempRect, a0, span, false, strokePaint)
                }
            }
            ClusterTheme.CYBER_MECHA, ClusterTheme.LIQUID_NEBULA -> {
                strokePaint.strokeWidth = 16f
                strokePaint.color = Color.argb(75, Color.red(primaryCol), Color.green(primaryCol), Color.blue(primaryCol))
                canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)
                if (activeSweep > 0.5f) {
                    strokePaint.shader = if (style == ClusterTheme.CYBER_MECHA) cyberArcGradient else nebulaArcGradient
                    canvas.drawArc(tempRect, startDeg, activeSweep, false, strokePaint)
                    strokePaint.shader = null
                }
            }
            ClusterTheme.GT_TWIN_DIAL -> {
                strokePaint.strokeWidth = 15f
                strokePaint.color = Color.argb(95, 203, 213, 225)
                canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)
                strokePaint.color = Color.argb(215, 239, 68, 68)
                canvas.drawArc(tempRect, startDeg + sweepDeg * 0.75f, sweepDeg * 0.25f, false, strokePaint)
                if (activeSweep > 0.5f) {
                    strokePaint.color = primaryCol
                    canvas.drawArc(tempRect, startDeg, activeSweep, false, strokePaint)
                }
            }
            ClusterTheme.NORDIC_ZEN, ClusterTheme.ORIENTAL_INK -> {
                strokePaint.strokeCap = Paint.Cap.ROUND
                strokePaint.strokeWidth = 10f
                strokePaint.color = Color.argb(85, Color.red(primaryCol), Color.green(primaryCol), Color.blue(primaryCol))
                canvas.drawArc(tempRect, startDeg, sweepDeg, false, strokePaint)
                if (activeSweep > 0.5f) {
                    strokePaint.color = primaryCol
                    canvas.drawArc(tempRect, startDeg, activeSweep, false, strokePaint)
                }
            }
        }

        // Scale ticks & numbers strictly clear of OEM Zone D [285..380, 172..312] & Zone E [232..432, 316..436]
        for (spd in 0..240 step 20) {
            val frac = spd / MAX_SPEED_KMH
            val rad = Math.toRadians((startDeg + sweepDeg * frac).toDouble())
            val isLabel = spd % 40 == 0
            val rOut = radius - 14f
            val rIn = rOut - (if (isLabel) 11f else 6f)
            strokePaint.color = if (spd >= 180) redlineCol else Color.argb(200, 226, 232, 240)
            strokePaint.strokeWidth = if (isLabel) 2.4f else 1.6f
            canvas.drawLine(
                cx + (cos(rad) * rIn).toFloat(),
                cy + (sin(rad) * rIn).toFloat(),
                cx + (cos(rad) * rOut).toFloat(),
                cy + (sin(rad) * rOut).toFloat(),
                strokePaint,
            )
            if (isLabel) {
                val lx = cx + (cos(rad) * (radius - 36f)).toFloat()
                val ly = cy + (sin(rad) * (radius - 36f)).toFloat()
                val hitsZoneD = lx in 285f..380f && ly in 172f..312f
                val hitsZoneE = lx in 232f..432f && ly in 316f..436f
                if (!hitsZoneD && !hitsZoneE) {
                    subTextPaint.color = if (spd >= 180) redlineCol else Color.argb(220, 224, 234, 246)
                    subTextPaint.textSize = 15f
                    canvas.drawText(spd.toString(), lx, ly + 5f, subTextPaint)
                }
            }
        }

        // Luminous tip indicator at current speed
        val curRad = Math.toRadians((startDeg + activeSweep).toDouble())
        val px = cx + (cos(curRad) * radius).toFloat()
        val py = cy + (sin(curRad) * radius).toFloat()
        fillPaint.color = Color.argb(120, Color.red(primaryCol), Color.green(primaryCol), Color.blue(primaryCol))
        canvas.drawCircle(px, py, 11f, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawCircle(px, py, 5f, fillPaint)

        strokePaint.strokeCap = prevCap
        textPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(c1) * (1f - f) + Color.red(c2) * f).toInt(),
            (Color.green(c1) * (1f - f) + Color.green(c2) * f).toInt(),
            (Color.blue(c1) * (1f - f) + Color.blue(c2) * f).toInt(),
        )
    }

    private fun drawSoftMapInnerVignette(
        canvas: Canvas,
        leftWidth: Float,
        rightStart: Float,
        topHeight: Float,
        bottomStart: Float,
    ) {
        if (vigLeftW != leftWidth || vigRightX != rightStart || vigTopH != topHeight || vigBottomY != bottomStart) {
            val edge = Color.argb(150, 6, 10, 18)
            val clear = Color.TRANSPARENT
            vigLeftShader = LinearGradient(540f, 0f, leftWidth + 40f, 0f, intArrayOf(edge, clear), null, Shader.TileMode.CLAMP)
            vigRightShader = LinearGradient(rightStart + 60f, 0f, rightStart - 30f, 0f, intArrayOf(edge, clear), null, Shader.TileMode.CLAMP)
            vigTopShader = LinearGradient(0f, 165f, 0f, topHeight + 30f, intArrayOf(edge, clear), null, Shader.TileMode.CLAMP)
            vigBottomShader = LinearGradient(0f, 610f, 0f, bottomStart - 24f, intArrayOf(edge, clear), null, Shader.TileMode.CLAMP)
            vigLeftW = leftWidth
            vigRightX = rightStart
            vigTopH = topHeight
            vigBottomY = bottomStart
        }
        fillPaint.shader = vigLeftShader; canvas.drawRect(540f, 165f, leftWidth + 40f, 610f, fillPaint)
        fillPaint.shader = vigRightShader; canvas.drawRect(rightStart - 30f, 165f, rightStart + 60f, 610f, fillPaint)
        fillPaint.shader = vigTopShader; canvas.drawRect(540f, 165f, 1710f, topHeight + 30f, fillPaint)
        fillPaint.shader = vigBottomShader; canvas.drawRect(540f, bottomStart - 24f, 1710f, 610f, fillPaint)
        fillPaint.shader = null
    }
}
