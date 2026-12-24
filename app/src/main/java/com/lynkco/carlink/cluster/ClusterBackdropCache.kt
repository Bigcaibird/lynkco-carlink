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
import android.graphics.Shader
import com.lynkco.carlink.R
import com.lynkco.carlink.config.ClusterTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * Single-active-slot offscreen 1920x720 RGB_565 backdrop cache (~2.7 MB RAM total).
 *
 * Ensures every theme (both TBT and Scheme 3 Map Mode) renders a rich, atmospheric, non-black
 * backdrop in a single GPU `drawBitmap` call per frame while immediately recycling the previous
 * theme's Bitmap on theme switch or detach.
 */
class ClusterBackdropCache(private val context: Context) {

    private var cachedTheme: ClusterTheme? = null
    private var cachedBitmap: Bitmap? = null

    fun get(theme: ClusterTheme): Bitmap {
        val existing = cachedBitmap
        if (cachedTheme == theme && existing != null && !existing.isRecycled) {
            return existing
        }
        release()
        val bmp = when (theme) {
            ClusterTheme.WTCR_RACING -> decodeWebp(R.drawable.bg_cluster_wtcr)
            ClusterTheme.SYNTHWAVE_VINYL -> decodeWebp(R.drawable.bg_cluster_synthwave)
            ClusterTheme.EVA_MECHA -> decodeWebp(R.drawable.bg_cluster_eva_mecha)
            ClusterTheme.ORIENTAL_INK -> decodeWebp(R.drawable.bg_cluster_oriental_ink)
            ClusterTheme.GT_TWIN_DIAL -> decodeWebp(R.drawable.bg_cluster_gt_carbon)
            ClusterTheme.FIGHTER_HUD -> buildFighterBackdrop()
            ClusterTheme.CYBER_MECHA -> buildCyberBackdrop()
            ClusterTheme.NORDIC_ZEN -> buildNordicBackdrop()
            ClusterTheme.LIQUID_NEBULA -> buildNebulaBackdrop()
        }
        cachedTheme = theme
        cachedBitmap = bmp
        return bmp
    }

    fun release() {
        cachedBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        cachedBitmap = null
        cachedTheme = null
    }

    private fun decodeWebp(resId: Int): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inScaled = false
        }
        return BitmapFactory.decodeResource(context.resources, resId, opts)
            ?: buildNebulaBackdrop()
    }

    private fun createCanvasBitmap(): Pair<Bitmap, Canvas> {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.RGB_565)
        return bmp to Canvas(bmp)
    }

    /** Fighter HUD: Deep emerald tactical radar concentric rings + scanlines + side emerald glow. */
    private fun buildFighterBackdrop(): Bitmap {
        val (bmp, c) = createCanvasBitmap()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.shader = LinearGradient(
            0f, 0f, 0f, H.toFloat(),
            intArrayOf(Color.rgb(6, 22, 16), Color.rgb(10, 34, 24), Color.rgb(5, 16, 12)),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)

        // Left & right ambient emerald glow
        p.shader = RadialGradient(
            350f, 340f, 380f,
            intArrayOf(Color.argb(95, 34, 197, 94), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(350f, 340f, 380f, p)
        p.shader = RadialGradient(
            1560f, 360f, 400f,
            intArrayOf(Color.argb(115, 34, 197, 94), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(1560f, 360f, 400f, p)
        p.shader = null

        // Concentric radar rings centered on cluster
        p.style = Paint.Style.STROKE
        p.color = Color.argb(52, 74, 222, 128)
        p.strokeWidth = 2f
        var r = 130f
        while (r <= 960f) {
            c.drawCircle(960f, 380f, r, p)
            r += 95f
        }
        // Subtle radial radar spokes & horizontal scanlines
        p.color = Color.argb(28, 74, 222, 128)
        p.strokeWidth = 1.4f
        for (deg in 0 until 360 step 30) {
            val rad = Math.toRadians(deg.toDouble())
            c.drawLine(960f, 380f, 960f + (cos(rad) * 980f).toFloat(), 380f + (sin(rad) * 980f).toFloat(), p)
        }
        var y = 110f
        while (y < 620f) {
            c.drawLine(0f, y, W.toFloat(), y, p)
            y += 18f
        }

        drawOemReadabilityScrim(c, 0.38f, 0.30f)
        return bmp
    }

    /** Cyber Mecha: Deep indigo-violet cyberpunk night + glowing cyan/magenta perspective grid (distinct from T2 sunset). */
    private fun buildCyberBackdrop(): Bitmap {
        val (bmp, c) = createCanvasBitmap()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Deep violet-indigo sky transitioning to electric purple horizon
        p.shader = LinearGradient(
            0f, 0f, 0f, H.toFloat(),
            intArrayOf(
                Color.rgb(12, 8, 30),
                Color.rgb(34, 14, 62),
                Color.rgb(58, 16, 86),
                Color.rgb(14, 10, 36),
            ),
            floatArrayOf(0f, 0.40f, 0.54f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)

        // Dual cyan (left) and magenta (right) ambient neon blooms
        p.shader = RadialGradient(
            360f, 320f, 420f,
            intArrayOf(Color.argb(115, 0, 225, 255), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(360f, 320f, 420f, p)
        p.shader = RadialGradient(
            1540f, 350f, 460f,
            intArrayOf(Color.argb(135, 244, 63, 148), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(1540f, 350f, 460f, p)
        p.shader = null

        // Perspective neon cyber floor grid below horizon y=380
        val horizonY = 380f
        p.style = Paint.Style.STROKE
        p.color = Color.argb(175, 244, 63, 148)
        p.strokeWidth = 2.6f
        c.drawLine(0f, horizonY, W.toFloat(), horizonY, p)

        // Horizontal depth lines (exponential spacing)
        for (i in 1..12) {
            val t = (i / 12f) * (i / 12f)
            val gy = horizonY + t * (H - horizonY)
            p.color = Color.argb(65 + (t * 110).toInt(), 0, 240, 255)
            p.strokeWidth = 1.2f + t * 1.4f
            c.drawLine(0f, gy, W.toFloat(), gy, p)
        }
        // Converging perspective rays
        for (k in -14..14) {
            val topX = 960f + k * 72f
            val botX = 960f + k * 255f
            p.color = if (k % 2 == 0) Color.argb(115, 0, 240, 255) else Color.argb(110, 244, 63, 148)
            p.strokeWidth = 1.6f
            c.drawLine(topX, horizonY, botX, H.toFloat(), p)
        }
        // Subtle cyber circuit accent lines in upper wings
        p.color = Color.argb(65, 0, 240, 255)
        p.strokeWidth = 2f
        c.drawLine(80f, 185f, 260f, 185f, p)
        c.drawLine(260f, 185f, 310f, 235f, p)
        p.color = Color.argb(65, 244, 63, 148)
        c.drawLine(1620f, 190f, 1820f, 190f, p)
        c.drawLine(1570f, 240f, 1620f, 190f, p)

        drawOemReadabilityScrim(c, 0.42f, 0.34f)
        return bmp
    }

    /** Nordic Zen: Midnight Scandinavian fjord sapphire blue + soft polar cyan aurora sweep + starlight. */
    private fun buildNordicBackdrop(): Bitmap {
        val (bmp, c) = createCanvasBitmap()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.shader = LinearGradient(
            0f, 0f, W.toFloat(), H.toFloat(),
            intArrayOf(Color.rgb(8, 22, 46), Color.rgb(12, 36, 68), Color.rgb(7, 18, 38)),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)

        // Soft polar aurora blooms
        p.shader = RadialGradient(
            420f, 210f, 520f,
            intArrayOf(Color.argb(115, 56, 189, 248), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(420f, 210f, 520f, p)
        p.shader = RadialGradient(
            1420f, 240f, 560f,
            intArrayOf(Color.argb(110, 45, 212, 191), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(1420f, 240f, 560f, p)
        p.shader = RadialGradient(
            980f, 560f, 520f,
            intArrayOf(Color.argb(80, 99, 102, 241), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawCircle(980f, 560f, 520f, p)
        p.shader = null

        drawStarlight(c, count = 110, seedInit = 1337)
        drawOemReadabilityScrim(c, 0.34f, 0.26f)
        return bmp
    }

    /** Liquid Nebula: Deep royal indigo cosmos + sweeping cyan/violet/magenta liquid silk aurora ribbons + starlight. */
    private fun buildNebulaBackdrop(): Bitmap {
        val (bmp, c) = createCanvasBitmap()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.shader = LinearGradient(
            0f, 0f, 0f, H.toFloat(),
            intArrayOf(Color.rgb(11, 20, 56), Color.rgb(18, 16, 54), Color.rgb(14, 10, 38)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)

        // Luminous volumetric nebula clouds
        val clouds = arrayOf(
            floatArrayOf(680f, 180f, 560f),
            floatArrayOf(1340f, 380f, 560f),
            floatArrayOf(920f, 440f, 460f),
            floatArrayOf(1540f, 170f, 440f),
            floatArrayOf(280f, 380f, 400f),
        )
        val cloudColors = intArrayOf(
            Color.argb(135, 38, 165, 255),
            Color.argb(145, 168, 72, 255),
            Color.argb(115, 34, 224, 248),
            Color.argb(105, 236, 72, 185),
            Color.argb(95, 28, 118, 220),
        )
        for (i in clouds.indices) {
            val (cx, cy, cr) = clouds[i]
            p.shader = RadialGradient(cx, cy, cr, intArrayOf(cloudColors[i], Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, cr, p)
        }
        p.shader = null

        // Flowing translucent liquid silk aurora ribbons (layered strokes for smooth glow without BlurMaskFilter cost)
        val ribbonSpecs = arrayOf(
            Triple(-55f, Color.rgb(56, 212, 255), 54f),
            Triple(10f, Color.rgb(192, 102, 255), 48f),
            Triple(65f, Color.rgb(244, 114, 206), 36f),
            Triple(-20f, Color.rgb(200, 244, 255), 22f),
        )
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        val path = Path()
        for ((offset, rgb, baseW) in ribbonSpecs) {
            path.reset()
            var first = true
            var x = -40f
            while (x <= W + 60f) {
                val y = 350f + offset +
                    sin(x * 0.0034 + offset * 0.015).toFloat() * 140f +
                    cos(x * 0.0019).toFloat() * 60f
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += 32f
            }
            // Outer soft halo -> mid glow -> bright core
            p.color = Color.argb(36, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            p.strokeWidth = baseW * 2.2f
            c.drawPath(path, p)
            p.color = Color.argb(72, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            p.strokeWidth = baseW * 1.1f
            c.drawPath(path, p)
            p.color = Color.argb(135, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            p.strokeWidth = baseW * 0.42f
            c.drawPath(path, p)
        }

        drawStarlight(c, count = 175, seedInit = 42)
        drawOemReadabilityScrim(c, 0.36f, 0.28f)
        return bmp
    }

    private fun drawStarlight(c: Canvas, count: Int, seedInit: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        var seed = seedInit
        for (i in 0 until count) {
            seed = (seed * 1103515245 + 12345) and 0x7FFFFFFF
            val sx = (seed % W).toFloat()
            seed = (seed * 1103515245 + 12345) and 0x7FFFFFFF
            val sy = (seed % H).toFloat()
            seed = (seed * 1103515245 + 12345) and 0x7FFFFFFF
            val sr = if (seed % 5 == 0) 2.2f else 1.2f
            val sa = 95 + (seed % 145)
            p.color = Color.argb(sa, 225, 242, 255)
            c.drawCircle(sx, sy, sr, p)
        }
    }

    /** Subtle protective readability scrim over OEM left (D/E/F), top RPM (B), and far-right menu (G). */
    private fun drawOemReadabilityScrim(c: Canvas, leftAlpha: Float, rightAlpha: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, 520f, 0f,
            intArrayOf(Color.argb((255 * leftAlpha).toInt(), 5, 8, 15), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, 520f, H.toFloat(), p)

        p.shader = LinearGradient(
            W.toFloat(), 0f, 1700f, 0f,
            intArrayOf(Color.argb((255 * rightAlpha).toInt(), 5, 8, 15), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRect(1700f, 0f, W.toFloat(), H.toFloat(), p)

        p.shader = LinearGradient(
            0f, 96f, 0f, 168f,
            intArrayOf(Color.TRANSPARENT, Color.argb(105, 5, 8, 15), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawRect(650f, 96f, 1360f, 168f, p)
    }

    companion object {
        private const val W = 1920
        private const val H = 720
    }
}
