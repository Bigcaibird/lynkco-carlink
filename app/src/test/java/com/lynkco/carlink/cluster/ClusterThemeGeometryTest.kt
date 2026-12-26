package com.lynkco.carlink.cluster

import com.lynkco.carlink.config.ClusterQualityMode
import com.lynkco.carlink.config.ClusterResolution
import com.lynkco.carlink.config.ClusterStreamSpec
import com.lynkco.carlink.config.ClusterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ClusterThemeGeometryTest {

    @Test
    fun allNineUnifiedThemesRoundTrip() {
        val themes = ClusterTheme.values()
        assertEquals(9, themes.size)
        for (t in themes) {
            assertEquals(t, ClusterTheme.fromName(t.name))
            assertTrue("Theme label must not be blank: ${t.name}", t.label.isNotBlank())
            assertTrue("Theme accent must have opaque alpha: ${t.name}", (t.accentColor ushr 24) == 0xFF)
        }
        assertEquals(ClusterTheme.FIGHTER_HUD, ClusterTheme.fromName("UNKNOWN_LEGACY"))
        assertEquals(ClusterTheme.FIGHTER_HUD, ClusterTheme.fromName(null))
    }

    @Test
    fun geometryStrictlyAvoidsLynkco820AZonesABDEFGH() {
        // Exact jimu-dimcast dim-geometry.json v3.0 forbidden OEM zone limits:
        val zoneABottom = 108f
        val zoneBBottom = 159f
        val zoneFTop = 443f
        val zoneGLeft = 1730f
        val zoneHTop = 620f

        assertTrue("Zone B accent must sit below OEM Zone B (y=159)", ClusterGeometry820A.ZONE_B_ACCENT_Y > zoneBBottom)
        assertTrue("Stage top must clear OEM Zone A & B", ClusterGeometry820A.STAGE_TOP > zoneBBottom && ClusterGeometry820A.STAGE_TOP > zoneABottom)
        assertTrue("Stage bottom must clear OEM Zone H (y=620)", ClusterGeometry820A.STAGE_BOTTOM < zoneHTop)
        assertTrue("Right wing pod must clear OEM Zone G (x=1730)", ClusterGeometry820A.RIGHT_POD_RIGHT < zoneGLeft)
        assertTrue("Panoramic stage right must clear OEM Zone G (x=1730)", ClusterGeometry820A.STAGE_RIGHT_PANORAMIC < zoneGLeft)

        // Speed arc outer rim (radius + 12) must clear OEM Zone F (y=443) and center stage left (x=552)
        val outerR = ClusterGeometry820A.SPEED_ARC_RADIUS + 12f
        val startRad = Math.toRadians(ClusterGeometry820A.SPEED_ARC_START_DEG.toDouble())
        val endRad = Math.toRadians((ClusterGeometry820A.SPEED_ARC_START_DEG + ClusterGeometry820A.SPEED_ARC_SWEEP_DEG).toDouble())
        val arcBottomLeftY = ClusterGeometry820A.SPEED_ARC_CY + (sin(startRad) * outerR).toFloat()
        val arcBottomRightY = ClusterGeometry820A.SPEED_ARC_CY + (sin(endRad) * outerR).toFloat()
        val arcRightmostX = ClusterGeometry820A.SPEED_ARC_CX + outerR

        assertTrue("Speed arc left bottom ($arcBottomLeftY) must stay above OEM Zone F ($zoneFTop)", arcBottomLeftY < zoneFTop)
        assertTrue("Speed arc right bottom ($arcBottomRightY) must stay above OEM Zone F ($zoneFTop)", arcBottomRightY < zoneFTop)
        assertTrue("Speed arc outer right ($arcRightmostX) must stay clear of stage left (${ClusterGeometry820A.STAGE_LEFT})", arcRightmostX < ClusterGeometry820A.STAGE_LEFT)
        assertTrue("Speed arc right X check", ClusterGeometry820A.SPEED_ARC_CX + (cos(endRad) * outerR).toFloat() < ClusterGeometry820A.STAGE_LEFT)
    }

    @Test
    fun clusterStreamSpecAutoAndManualResolution() {
        // AUTO on 5GHz -> native 1920x720 @ 240dpi @ 30fps
        val auto5g = ClusterStreamSpec.resolve(
            is5Ghz = true,
            mode = ClusterQualityMode.AUTO,
            manualResolution = ClusterResolution.SD_1280x480,
            manualFps = 60,
        )
        assertEquals(ClusterStreamSpec(1920, 720, 240, 30), auto5g)

        // AUTO on 2.4GHz -> safe 1280x480 @ 160dpi @ 30fps
        val auto24g = ClusterStreamSpec.resolve(
            is5Ghz = false,
            mode = ClusterQualityMode.AUTO,
            manualResolution = ClusterResolution.HD_1920x720,
            manualFps = 60,
        )
        assertEquals(ClusterStreamSpec(1280, 480, 160, 30), auto24g)

        // MANUAL honors user choice regardless of Wi-Fi band
        val manualHd60 = ClusterStreamSpec.resolve(
            is5Ghz = false,
            mode = ClusterQualityMode.MANUAL,
            manualResolution = ClusterResolution.HD_1920x720,
            manualFps = 60,
        )
        assertEquals(ClusterStreamSpec(1920, 720, 240, 60), manualHd60)

        val manualSd30 = ClusterStreamSpec.resolve(
            is5Ghz = true,
            mode = ClusterQualityMode.MANUAL,
            manualResolution = ClusterResolution.SD_1280x480,
            manualFps = 25,
        )
        assertEquals(ClusterStreamSpec(1280, 480, 160, 30), manualSd30)
    }
}
