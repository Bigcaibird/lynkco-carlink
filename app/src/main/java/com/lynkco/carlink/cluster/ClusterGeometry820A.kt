package com.lynkco.carlink.cluster

/**
 * Pixel-exact Lynk&Co 820A 1920x720 cluster occlusion geometry derived from
 * `jimu-dimcast/designer/data/dim-geometry.json` (v3.0).
 *
 * Rules enforced across all 9 unified themes (both Scheme 2 TBT & Scheme 3 Map Mode):
 * - Zone A [402..1520, 2..108]  : Opaque OEM top status bar -> strictly avoided
 * - Zone B [675..1340, 104..159]: Translucent OEM RPM bar -> avoided (subtle accent rail safe at y=162)
 * - Zone C [735..1180, 164..273]: OEM TBT prompt -> intentionally utilized by CarLink TBT & map stage
 * - Zone D [299..365, 181..298] : OEM speed digits (center 332,240) -> framed by left speed arc, never overwritten
 * - Zone E [243..422, 324..429] : OEM cruise cards (LIM/ACC/LKA) -> strictly inside speed arc clear interior
 * - Zone F [169..494, 443..580] : OEM ADAS lane panel -> speed arc ends at y=434, strictly above y=443
 * - Zone G [1730..1822, 247..578]: OEM right vertical menu -> all right-wing pods end at x <= 1704
 * - Zone H [0..1920, 620..720]  : Opaque OEM bottom status bar -> all foreground elements end at y <= 604
 */
object ClusterGeometry820A {
    const val CANVAS_W = 1920f
    const val CANVAS_H = 720f

    // Exact OEM Zone B (RPM bar) horizontal span & safe underline Y
    const val ZONE_B_LEFT = 675f
    const val ZONE_B_RIGHT = 1340f
    const val ZONE_B_ACCENT_Y = 162f

    // Left speed arc geometry: wraps OEM Zone D & E cleanly, outer rim r=200 stops at x=532 and y=434 (< Zone F y=443)
    const val SPEED_ARC_CX = 332f
    const val SPEED_ARC_CY = 328f
    const val SPEED_ARC_RADIUS = 188f
    const val SPEED_ARC_START_DEG = 148f
    const val SPEED_ARC_SWEEP_DEG = 244f
    const val MAX_SPEED_KMH = 240f

    // Golden unobstructed stage boundaries (zero overlap with A, B, D, E, F, G, H)
    const val STAGE_LEFT = 552f
    const val STAGE_TOP = 170f
    const val STAGE_BOTTOM = 604f
    const val STAGE_RIGHT_SPLIT = 1312f      // When right wing pod is shown (x=1332..1704)
    const val STAGE_RIGHT_PANORAMIC = 1696f  // Full-width panoramic stage (e.g. Nordic Zen)

    const val RIGHT_POD_LEFT = 1332f
    const val RIGHT_POD_RIGHT = 1704f        // Strictly 26px clear of OEM Zone G (x=1730)
}
