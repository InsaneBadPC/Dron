// language: Kotlin, file: CockpitTheme.kt, target: Android API 26+
package cz.wolfie.drone.ui

import androidx.compose.ui.graphics.Color

/**
 * Cohesive obsidian-slate & avionics color palette for Wolfie Drone.
 */
object CockpitColors {
    val BgDeep = Color(0xFF06090E)
    val GlassSurface = Color(0xD90C121B)
    val GlassSurfaceElevated = Color(0xF2101824)
    val CardSurface = Color(0xFF131D2B)
    val CardSurfaceActive = Color(0xFF19283A)

    val BorderSubtle = Color(0xFF223246)
    val BorderHighlight = Color(0xFF354D69)

    // Primary avionics accents
    val AmberAccent = Color(0xFFE58A43)
    val AmberSoft = Color(0x33E58A43)
    val CyanTelemetry = Color(0xFF38BDF8)
    val CyanSoft = Color(0x2E38BDF8)
    val SignalOk = Color(0xFF14E076)
    val SignalOkSoft = Color(0x2E14E076)
    val DangerRed = Color(0xFFE11D38)
    val DangerBright = Color(0xFFFF3B56)
    val DangerSoft = Color(0x33E11D38)

    val TextPrimary = Color(0xFFF0F5FA)
    val TextSecondary = Color(0xFF9FB0C3)
    val TextMuted = Color(0xFF6B7E94)
}
