// language: Kotlin, file: DroneIcons.kt, target: Android API 26+
package cz.wolfie.drone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom multi-layer vector iconography crafted specifically for Wolfie Drone HUD and Legend.
 * Replaces generic text labels with clear aerospace symbols.
 */
object DroneIcons {

    @Composable
    fun DroneConnection(
        connected: Boolean,
        warning: Boolean,
        tint: Color,
        modifier: Modifier = Modifier.size(22.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.60f
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val thinStroke = Stroke(width = w * 0.06f, cap = StrokeCap.Round)

            // Radio waves above drone
            if (!warning) {
                drawArc(
                    color = tint.copy(alpha = if (connected) 0.95f else 0.45f),
                    startAngle = 215f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(cx - w * 0.22f, h * 0.10f),
                    size = Size(w * 0.44f, w * 0.44f),
                    style = thinStroke
                )
                drawArc(
                    color = tint.copy(alpha = if (connected) 0.70f else 0.30f),
                    startAngle = 220f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(cx - w * 0.36f, h * 0.01f),
                    size = Size(w * 0.72f, w * 0.72f),
                    style = thinStroke
                )
            } else {
                // Disconnected slash mark at top
                drawLine(
                    color = tint,
                    start = Offset(cx - w * 0.12f, h * 0.08f),
                    end = Offset(cx + w * 0.12f, h * 0.28f),
                    strokeWidth = w * 0.08f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = tint,
                    start = Offset(cx + w * 0.12f, h * 0.08f),
                    end = Offset(cx - w * 0.12f, h * 0.28f),
                    strokeWidth = w * 0.08f,
                    cap = StrokeCap.Round
                )
            }

            // Quadcopter X arms
            val armDx = w * 0.27f
            val armDy = h * 0.19f
            drawLine(tint, Offset(cx - armDx, cy - armDy), Offset(cx + armDx, cy + armDy), stroke.width, StrokeCap.Round)
            drawLine(tint, Offset(cx + armDx, cy - armDy), Offset(cx - armDx, cy + armDy), stroke.width, StrokeCap.Round)

            // Central fuselage pod
            drawRoundRect(
                color = tint,
                topLeft = Offset(cx - w * 0.11f, cy - h * 0.12f),
                size = Size(w * 0.22f, h * 0.24f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
            )

            // 4 rotor rings
            val rotorR = w * 0.115f
            val rotors = listOf(
                Offset(cx - armDx, cy - armDy),
                Offset(cx + armDx, cy - armDy),
                Offset(cx - armDx, cy + armDy),
                Offset(cx + armDx, cy + armDy)
            )
            rotors.forEach { pos ->
                drawCircle(color = tint.copy(alpha = 0.22f), radius = rotorR, center = pos)
                drawCircle(color = tint, radius = rotorR, center = pos, style = thinStroke)
            }
        }
    }

    @Composable
    fun EmergencyStop(
        tint: Color,
        modifier: Modifier = Modifier.size(22.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = w * 0.42f

            // Octagon danger shield
            val octagon = Path().apply {
                for (i in 0 until 8) {
                    val angle = (22.5 + i * 45.0) * PI / 180.0
                    val px = cx + (r * cos(angle)).toFloat()
                    val py = cy + (r * sin(angle)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            drawPath(octagon, color = tint.copy(alpha = 0.22f))
            drawPath(
                octagon,
                color = tint,
                style = Stroke(width = w * 0.08f, join = StrokeJoin.Round)
            )

            // Propeller blades inside
            drawLine(
                color = tint,
                start = Offset(cx - w * 0.22f, cy),
                end = Offset(cx + w * 0.22f, cy),
                strokeWidth = w * 0.09f,
                cap = StrokeCap.Round
            )
            drawCircle(color = tint, radius = w * 0.07f, center = Offset(cx, cy))

            // Diagonal cut-off strike
            drawLine(
                color = tint,
                start = Offset(cx - w * 0.24f, cy + h * 0.24f),
                end = Offset(cx + w * 0.24f, cy - h * 0.24f),
                strokeWidth = w * 0.095f,
                cap = StrokeCap.Round
            )
        }
    }

    @Composable
    fun TakeoffLand(
        isFlying: Boolean,
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Landing pad base at bottom
            drawLine(
                color = tint.copy(alpha = 0.75f),
                start = Offset(w * 0.16f, h * 0.88f),
                end = Offset(w * 0.84f, h * 0.88f),
                strokeWidth = w * 0.08f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint.copy(alpha = 0.45f),
                start = Offset(w * 0.28f, h * 0.88f),
                end = Offset(w * 0.22f, h * 0.96f),
                strokeWidth = w * 0.06f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint.copy(alpha = 0.45f),
                start = Offset(w * 0.72f, h * 0.88f),
                end = Offset(w * 0.78f, h * 0.96f),
                strokeWidth = w * 0.06f,
                cap = StrokeCap.Round
            )

            // Side-profile drone silhouette
            val droneY = if (isFlying) h * 0.28f else h * 0.44f
            // Rotor bars
            drawLine(tint, Offset(w * 0.12f, droneY - h * 0.08f), Offset(w * 0.38f, droneY - h * 0.08f), w * 0.065f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.62f, droneY - h * 0.08f), Offset(w * 0.88f, droneY - h * 0.08f), w * 0.065f, StrokeCap.Round)
            // Rotor masts
            drawLine(tint, Offset(w * 0.25f, droneY - h * 0.08f), Offset(w * 0.25f, droneY), w * 0.06f)
            drawLine(tint, Offset(w * 0.75f, droneY - h * 0.08f), Offset(w * 0.75f, droneY), w * 0.06f)
            // Main body
            drawRoundRect(
                color = tint.copy(alpha = 0.28f),
                topLeft = Offset(w * 0.22f, droneY - h * 0.02f),
                size = Size(w * 0.56f, h * 0.13f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.22f, droneY - h * 0.02f),
                size = Size(w * 0.56f, h * 0.13f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = stroke
            )

            // Vertical arrow (Down when flying -> Land; Up when landed -> Takeoff)
            val arrowTop = if (isFlying) h * 0.50f else h * 0.58f
            val arrowBottom = h * 0.78f
            drawLine(tint, Offset(cx, arrowTop), Offset(cx, arrowBottom), w * 0.08f, StrokeCap.Round)
            if (isFlying) {
                // Downward chevron (Přistát)
                val head = Path().apply {
                    moveTo(cx - w * 0.13f, arrowBottom - h * 0.11f)
                    lineTo(cx, arrowBottom)
                    lineTo(cx + w * 0.13f, arrowBottom - h * 0.11f)
                }
                drawPath(head, color = tint, style = stroke)
            } else {
                // Upward chevron (Vzlet) - placed at top of screen above drone
                val upY = h * 0.10f
                val head = Path().apply {
                    moveTo(cx - w * 0.14f, upY + h * 0.12f)
                    lineTo(cx, upY)
                    lineTo(cx + w * 0.14f, upY + h * 0.12f)
                }
                drawPath(head, color = tint, style = stroke)
            }
        }
    }

    @Composable
    fun CameraSwitch(
        isBottomCamera: Boolean,
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Camera housing
            val bodyTop = h * 0.24f
            val bodyH = h * 0.44f
            drawRoundRect(
                color = tint.copy(alpha = 0.20f),
                topLeft = Offset(w * 0.14f, bodyTop),
                size = Size(w * 0.72f, bodyH),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f)
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.14f, bodyTop),
                size = Size(w * 0.72f, bodyH),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = stroke
            )

            // Top viewfinder hump
            val hump = Path().apply {
                moveTo(w * 0.33f, bodyTop)
                lineTo(w * 0.39f, h * 0.14f)
                lineTo(w * 0.61f, h * 0.14f)
                lineTo(w * 0.67f, bodyTop)
            }
            drawPath(hump, color = tint, style = stroke)

            // Aperture lens
            val lensCenter = Offset(w * 0.5f, bodyTop + bodyH * 0.52f)
            drawCircle(color = tint, radius = w * 0.14f, center = lensCenter, style = stroke)
            drawCircle(color = tint, radius = w * 0.05f, center = lensCenter)

            // Bottom indicator: downward scan beam when bottom camera is active, or swap arrow
            if (isBottomCamera) {
                drawLine(tint, Offset(w * 0.5f, h * 0.72f), Offset(w * 0.5f, h * 0.92f), w * 0.075f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.83f), Offset(w * 0.5f, h * 0.93f), w * 0.07f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.83f), Offset(w * 0.5f, h * 0.93f), w * 0.07f, StrokeCap.Round)
            } else {
                drawLine(tint.copy(alpha = 0.85f), Offset(w * 0.28f, h * 0.84f), Offset(w * 0.72f, h * 0.84f), w * 0.065f, StrokeCap.Round)
                drawLine(tint.copy(alpha = 0.85f), Offset(w * 0.60f, h * 0.76f), Offset(w * 0.72f, h * 0.84f), w * 0.065f, StrokeCap.Round)
                drawLine(tint.copy(alpha = 0.85f), Offset(w * 0.60f, h * 0.92f), Offset(w * 0.72f, h * 0.84f), w * 0.065f, StrokeCap.Round)
            }
        }
    }

    @Composable
    fun GyroCalibrate(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round)

            // Outer gyroscope ring
            drawCircle(
                color = tint.copy(alpha = 0.16f),
                radius = w * 0.38f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = tint,
                radius = w * 0.38f,
                center = Offset(cx, cy),
                style = stroke
            )

            // Elliptical 3D gimbal orbit
            drawOval(
                color = tint.copy(alpha = 0.75f),
                topLeft = Offset(cx - w * 0.38f, cy - h * 0.15f),
                size = Size(w * 0.76f, h * 0.30f),
                style = Stroke(width = w * 0.055f)
            )

            // Spirit-level horizontal ticks + center bubble
            drawLine(tint, Offset(w * 0.05f, cy), Offset(w * 0.20f, cy), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.80f, cy), Offset(w * 0.95f, cy), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(cx, h * 0.05f), Offset(cx, h * 0.20f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(cx, h * 0.80f), Offset(cx, h * 0.95f), w * 0.075f, StrokeCap.Round)
            drawCircle(color = tint, radius = w * 0.09f, center = Offset(cx, cy))
        }
    }

    @Composable
    fun PositionHoldFlow(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val stroke = Stroke(width = w * 0.07f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Top optical sensor eye
            drawCircle(color = tint, radius = w * 0.12f, center = Offset(cx, h * 0.22f), style = stroke)
            drawCircle(color = tint, radius = w * 0.05f, center = Offset(cx, h * 0.22f))

            // Downward vision cone rays
            val cone = Path().apply {
                moveTo(cx - w * 0.08f, h * 0.33f)
                lineTo(w * 0.14f, h * 0.82f)
                lineTo(w * 0.86f, h * 0.82f)
                lineTo(cx + w * 0.08f, h * 0.33f)
                close()
            }
            drawPath(cone, color = tint.copy(alpha = 0.18f))
            drawLine(tint.copy(alpha = 0.8f), Offset(cx - w * 0.09f, h * 0.33f), Offset(w * 0.15f, h * 0.82f), w * 0.06f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.8f), Offset(cx + w * 0.09f, h * 0.33f), Offset(w * 0.85f, h * 0.82f), w * 0.06f, StrokeCap.Round)

            // Perspective floor grid at bottom
            drawLine(tint, Offset(w * 0.10f, h * 0.84f), Offset(w * 0.90f, h * 0.84f), w * 0.075f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.65f), Offset(w * 0.22f, h * 0.68f), Offset(w * 0.78f, h * 0.68f), w * 0.05f, StrokeCap.Round)
            drawCircle(color = tint, radius = w * 0.065f, center = Offset(cx, h * 0.76f))
        }
    }

    @Composable
    fun AltitudeHold(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f

            // Upper and lower altitude ceiling/floor lock bars
            drawLine(tint, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.84f, h * 0.16f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.84f, h * 0.84f), w * 0.075f, StrokeCap.Round)

            // Opposing lock arrows pointing inward toward held altitude
            drawLine(tint.copy(alpha = 0.8f), Offset(cx, h * 0.18f), Offset(cx, h * 0.35f), w * 0.065f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.8f), Offset(cx - w * 0.09f, h * 0.27f), Offset(cx, h * 0.36f), w * 0.065f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.8f), Offset(cx + w * 0.09f, h * 0.27f), Offset(cx, h * 0.36f), w * 0.065f, StrokeCap.Round)

            drawLine(tint.copy(alpha = 0.8f), Offset(cx, h * 0.82f), Offset(cx, h * 0.65f), w * 0.065f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.8f), Offset(cx - w * 0.09f, h * 0.73f), Offset(cx, h * 0.64f), w * 0.065f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.8f), Offset(cx + w * 0.09f, h * 0.73f), Offset(cx, h * 0.64f), w * 0.065f, StrokeCap.Round)

            // Stabilized drone wing bar in exact center
            drawRoundRect(
                color = tint.copy(alpha = 0.28f),
                topLeft = Offset(w * 0.22f, cy - h * 0.07f),
                size = Size(w * 0.56f, h * 0.14f),
                cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
            )
            drawLine(tint, Offset(w * 0.14f, cy), Offset(w * 0.86f, cy), w * 0.085f, StrokeCap.Round)
            drawCircle(color = tint, radius = w * 0.08f, center = Offset(cx, cy))
        }
    }

    @Composable
    fun CompassHeadless(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val stroke = Stroke(width = w * 0.07f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Outer compass ring
            drawCircle(
                color = tint.copy(alpha = 0.16f),
                radius = w * 0.40f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = tint,
                radius = w * 0.40f,
                center = Offset(cx, cy),
                style = stroke
            )

            // North compass needle / fixed forward heading diamond
            val needle = Path().apply {
                moveTo(cx, h * 0.20f)
                lineTo(cx + w * 0.15f, cy + h * 0.06f)
                lineTo(cx, cy - h * 0.02f)
                lineTo(cx - w * 0.15f, cy + h * 0.06f)
                close()
            }
            drawPath(needle, color = tint)

            // Pilot reference dot at bottom edge
            drawCircle(color = tint, radius = w * 0.075f, center = Offset(cx, h * 0.76f))
        }
    }

    @Composable
    fun AcroFlip360(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // 300-degree dynamic loop arc
            drawArc(
                color = tint,
                startAngle = -50f,
                sweepAngle = 295f,
                useCenter = false,
                topLeft = Offset(w * 0.15f, h * 0.15f),
                size = Size(w * 0.70f, h * 0.70f),
                style = stroke
            )

            // Arrowhead at end of loop
            val arrowTip = Offset(w * 0.76f, h * 0.24f)
            drawLine(tint, Offset(w * 0.58f, h * 0.22f), arrowTip, w * 0.08f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.77f, h * 0.42f), arrowTip, w * 0.08f, StrokeCap.Round)

            // Center banked drone bar
            drawLine(
                color = tint.copy(alpha = 0.85f),
                start = Offset(cx - w * 0.16f, cy + h * 0.08f),
                end = Offset(cx + w * 0.16f, cy - h * 0.08f),
                strokeWidth = w * 0.075f,
                cap = StrokeCap.Round
            )
            drawCircle(color = tint, radius = w * 0.06f, center = Offset(cx, cy))
        }
    }

    @Composable
    fun DroneLights(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cy = h * 0.5f
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Headlamp dome
            val lamp = Path().apply {
                moveTo(w * 0.46f, h * 0.24f)
                cubicTo(w * 0.14f, h * 0.24f, w * 0.14f, h * 0.76f, w * 0.46f, h * 0.76f)
                close()
            }
            drawPath(lamp, color = tint.copy(alpha = 0.25f))
            drawPath(lamp, color = tint, style = stroke)

            // Three crisp light beams
            drawLine(tint, Offset(w * 0.58f, h * 0.30f), Offset(w * 0.88f, h * 0.20f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.60f, cy), Offset(w * 0.90f, cy), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.58f, h * 0.70f), Offset(w * 0.88f, h * 0.80f), w * 0.075f, StrokeCap.Round)
        }
    }

    @Composable
    fun TrimCrosshair(
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f

            drawCircle(
                color = tint,
                radius = w * 0.26f,
                center = Offset(cx, cy),
                style = Stroke(width = w * 0.065f)
            )
            // 4 vernier crosshair ticks
            drawLine(tint, Offset(cx, h * 0.08f), Offset(cx, h * 0.30f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(cx, h * 0.70f), Offset(cx, h * 0.92f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.08f, cy), Offset(w * 0.30f, cy), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.70f, cy), Offset(w * 0.92f, cy), w * 0.075f, StrokeCap.Round)
            drawCircle(color = tint, radius = w * 0.07f, center = Offset(cx, cy))
        }
    }

    @Composable
    fun SettingsSliders(
        tint: Color,
        modifier: Modifier = Modifier.size(22.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val rows = listOf(h * 0.25f to w * 0.65f, h * 0.50f to w * 0.35f, h * 0.75f to w * 0.70f)
            rows.forEach { (ry, knobX) ->
                drawLine(
                    color = tint.copy(alpha = 0.45f),
                    start = Offset(w * 0.14f, ry),
                    end = Offset(w * 0.86f, ry),
                    strokeWidth = w * 0.075f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.14f, ry),
                    end = Offset(knobX, ry),
                    strokeWidth = w * 0.075f,
                    cap = StrokeCap.Round
                )
                drawCircle(color = Color(0xFF0A1017), radius = w * 0.095f, center = Offset(knobX, ry))
                drawCircle(
                    color = tint,
                    radius = w * 0.095f,
                    center = Offset(knobX, ry),
                    style = Stroke(width = w * 0.065f)
                )
            }
        }
    }

    @Composable
    fun LegendBook(
        tint: Color,
        modifier: Modifier = Modifier.size(22.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Open manual cover
            val book = Path().apply {
                moveTo(w * 0.5f, h * 0.22f)
                quadraticBezierTo(w * 0.30f, h * 0.15f, w * 0.12f, h * 0.22f)
                lineTo(w * 0.12f, h * 0.80f)
                quadraticBezierTo(w * 0.30f, h * 0.73f, w * 0.5f, h * 0.82f)
                quadraticBezierTo(w * 0.70f, h * 0.73f, w * 0.88f, h * 0.80f)
                lineTo(w * 0.88f, h * 0.22f)
                quadraticBezierTo(w * 0.70f, h * 0.15f, w * 0.5f, h * 0.22f)
                close()
            }
            drawPath(book, color = tint.copy(alpha = 0.16f))
            drawPath(book, color = tint, style = stroke)
            drawLine(tint, Offset(w * 0.5f, h * 0.22f), Offset(w * 0.5f, h * 0.82f), w * 0.065f, StrokeCap.Round)

            // Mini lines on pages
            drawLine(tint.copy(alpha = 0.75f), Offset(w * 0.22f, h * 0.40f), Offset(w * 0.40f, h * 0.40f), w * 0.055f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.75f), Offset(w * 0.22f, h * 0.56f), Offset(w * 0.40f, h * 0.56f), w * 0.055f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.75f), Offset(w * 0.60f, h * 0.40f), Offset(w * 0.78f, h * 0.40f), w * 0.055f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.75f), Offset(w * 0.60f, h * 0.56f), Offset(w * 0.78f, h * 0.56f), w * 0.055f, StrokeCap.Round)
        }
    }

    @Composable
    fun Gamepad(
        tint: Color,
        modifier: Modifier = Modifier.size(18.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = tint.copy(alpha = 0.20f),
                topLeft = Offset(w * 0.10f, h * 0.26f),
                size = Size(w * 0.80f, h * 0.48f),
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f)
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.10f, h * 0.26f),
                size = Size(w * 0.80f, h * 0.48f),
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
                style = stroke
            )
            drawCircle(color = tint, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.50f))
            drawCircle(color = tint, radius = w * 0.08f, center = Offset(w * 0.66f, h * 0.50f))
        }
    }

    @Composable
    fun IndoorMode(
        tint: Color,
        modifier: Modifier = Modifier.size(20.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val roof = Path().apply {
                moveTo(w * 0.12f, h * 0.48f)
                lineTo(w * 0.50f, h * 0.16f)
                lineTo(w * 0.88f, h * 0.48f)
            }
            drawPath(roof, color = tint, style = stroke)
            drawLine(tint, Offset(w * 0.24f, h * 0.44f), Offset(w * 0.24f, h * 0.84f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.76f, h * 0.44f), Offset(w * 0.76f, h * 0.84f), w * 0.075f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.24f, h * 0.84f), Offset(w * 0.76f, h * 0.84f), w * 0.075f, StrokeCap.Round)
        }
    }

    @Composable
    fun OutdoorMode(
        tint: Color,
        modifier: Modifier = Modifier.size(20.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val peaks = Path().apply {
                moveTo(w * 0.10f, h * 0.82f)
                lineTo(w * 0.42f, h * 0.28f)
                lineTo(w * 0.62f, h * 0.58f)
                lineTo(w * 0.74f, h * 0.40f)
                lineTo(w * 0.92f, h * 0.82f)
                close()
            }
            drawPath(peaks, color = tint.copy(alpha = 0.20f))
            drawPath(peaks, color = tint, style = stroke)
            drawCircle(color = tint, radius = w * 0.10f, center = Offset(w * 0.76f, h * 0.22f))
        }
    }

    @Composable
    fun UpdateDownload(
        tint: Color,
        modifier: Modifier = Modifier.size(20.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(color = tint.copy(alpha = 0.20f), radius = w * 0.40f, center = Offset(cx, h * 0.5f))
            drawCircle(color = tint, radius = w * 0.40f, center = Offset(cx, h * 0.5f), style = stroke)
            drawLine(tint, Offset(cx, h * 0.26f), Offset(cx, h * 0.68f), w * 0.08f, StrokeCap.Round)
            drawLine(tint, Offset(cx - w * 0.15f, h * 0.52f), Offset(cx, h * 0.68f), w * 0.08f, StrokeCap.Round)
            drawLine(tint, Offset(cx + w * 0.15f, h * 0.52f), Offset(cx, h * 0.68f), w * 0.08f, StrokeCap.Round)
        }
    }

    @Composable
    fun JoystickSymbol(
        isLeftStick: Boolean,
        tint: Color,
        modifier: Modifier = Modifier.size(24.dp)
    ) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            drawCircle(
                color = tint.copy(alpha = 0.18f),
                radius = w * 0.42f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = tint,
                radius = w * 0.42f,
                center = Offset(cx, cy),
                style = Stroke(width = w * 0.07f)
            )
            // Vertical axis line
            drawLine(tint.copy(alpha = 0.7f), Offset(cx, h * 0.16f), Offset(cx, h * 0.84f), w * 0.055f, StrokeCap.Round)
            // Horizontal axis line (curved rotation hint for left yaw, straight for right roll)
            if (isLeftStick) {
                drawArc(
                    color = tint.copy(alpha = 0.8f),
                    startAngle = 155f,
                    sweepAngle = 50f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = Stroke(width = w * 0.06f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = tint.copy(alpha = 0.8f),
                    startAngle = -25f,
                    sweepAngle = 50f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = Stroke(width = w * 0.06f, cap = StrokeCap.Round)
                )
            } else {
                drawLine(tint.copy(alpha = 0.7f), Offset(w * 0.16f, cy), Offset(w * 0.84f, cy), w * 0.055f, StrokeCap.Round)
            }
            drawCircle(color = tint, radius = w * 0.14f, center = Offset(cx, cy))
        }
    }
}
