// language: Kotlin, file: FlightControlProcessor.kt, target: Android API 26+
package cz.wolfie.drone.control

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import cz.wolfie.drone.protocol.CooingDvGlProtocol
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

enum class GamepadAction {
    TAKEOFF_LAND,
    EMERGENCY_STOP,
    CALIBRATE_GYRO,
    SWITCH_CAMERA,
    FLIP_360,
    TOGGLE_LED,
    TOGGLE_OPTICAL_FLOW,
    TOGGLE_HEADLESS,
    TRIM_ROLL_LEFT,
    TRIM_ROLL_RIGHT,
    TRIM_PITCH_UP,
    TRIM_PITCH_DOWN
}

data class NormalizedSticks(
    val roll: Float = 0f,     // -1.0 (left) .. +1.0 (right)
    val pitch: Float = 0f,    // -1.0 (back) .. +1.0 (forward)
    val throttle: Float = 0f, // -1.0 (down) .. +1.0 (up)
    val yaw: Float = 0f       // -1.0 (CCW)  .. +1.0 (CW)
) {
    fun hasActivePilotInput(deadzone: Float): Boolean {
        val dz = deadzone.coerceIn(0f, 0.4f)
        return abs(roll) > dz || abs(pitch) > dz || abs(throttle) > dz || abs(yaw) > dz
    }
}

data class ProcessedControlAxes(
    val rollByte: Int = CooingDvGlProtocol.AXIS_CENTER,
    val pitchByte: Int = CooingDvGlProtocol.AXIS_CENTER,
    val throttleByte: Int = CooingDvGlProtocol.AXIS_CENTER,
    val yawByte: Int = CooingDvGlProtocol.AXIS_CENTER,
    val pilotMovingHorizontal: Boolean = false
)

class FlightControlProcessor {

    private var prevHatX: Float = 0f
    private var prevHatY: Float = 0f

    /**
     * Applies deadzone rescaling, cubic Expo curve:
     *   out = (1 - expo) * x + expo * x^3
     * and smooth maxPowerPercent (10..100%) scaling to convert [-1, 1] into byte range around 0x80.
     */
    fun applyDeadzoneAndExpo(
        rawInput: Float,
        deadzone: Float,
        expo: Float,
        maxPowerPercent: Int
    ): Float {
        val clamped = rawInput.coerceIn(-1f, 1f)
        val dz = deadzone.coerceIn(0f, 0.45f)
        if (abs(clamped) <= dz) return 0f

        val rescaled = sign(clamped) * ((abs(clamped) - dz) / (1f - dz))
        val e = expo.coerceIn(0f, 1f)
        val curved = (1f - e) * rescaled + e * (rescaled * rescaled * rescaled)
        val powerScale = maxPowerPercent.coerceIn(10, 100) / 100f
        return (curved * powerScale).coerceIn(-1f, 1f)
    }

    fun normalizedToProtocolByte(scaled: Float, isThrottle: Boolean = false): Int {
        val offset = (scaled.coerceIn(-1f, 1f) * 127f).roundToInt()
        val rawByte = CooingDvGlProtocol.AXIS_CENTER + offset
        return CooingDvGlProtocol.clampAxis(rawByte, isThrottle = isThrottle)
    }

    fun processSticks(
        touchSticks: NormalizedSticks,
        gamepadSticks: NormalizedSticks,
        deadzone: Float,
        expo: Float,
        maxPowerPercent: Int
    ): ProcessedControlAxes {
        // Combine virtual touch joysticks and physical gamepad (stronger deflection wins)
        val mergedRoll = dominantAxis(touchSticks.roll, gamepadSticks.roll)
        val mergedPitch = dominantAxis(touchSticks.pitch, gamepadSticks.pitch)
        val mergedThrottle = dominantAxis(touchSticks.throttle, gamepadSticks.throttle)
        val mergedYaw = dominantAxis(touchSticks.yaw, gamepadSticks.yaw)

        val dz = deadzone.coerceIn(0f, 0.45f)
        val pilotHorizontal = abs(mergedRoll) > dz || abs(mergedPitch) > dz || abs(mergedYaw) > dz

        val scaledRoll = applyDeadzoneAndExpo(mergedRoll, dz, expo, maxPowerPercent)
        val scaledPitch = applyDeadzoneAndExpo(mergedPitch, dz, expo, maxPowerPercent)
        val scaledThr = applyDeadzoneAndExpo(mergedThrottle, dz, expo * 0.5f, maxPowerPercent)
        val scaledYaw = applyDeadzoneAndExpo(mergedYaw, dz, expo, maxPowerPercent)

        return ProcessedControlAxes(
            rollByte = normalizedToProtocolByte(scaledRoll, isThrottle = false),
            pitchByte = normalizedToProtocolByte(scaledPitch, isThrottle = false),
            throttleByte = normalizedToProtocolByte(scaledThr, isThrottle = true),
            yawByte = normalizedToProtocolByte(scaledYaw, isThrottle = false),
            pilotMovingHorizontal = pilotHorizontal
        )
    }

    /**
     * Parses physical Bluetooth / USB-C OTG Gamepad MotionEvent (Mode 2 stick mapping).
     * Returns updated NormalizedSticks and any D-Pad (HAT) trim step triggered on edge.
     */
    fun processMotionEvent(
        event: MotionEvent,
        onGamepadAction: ((GamepadAction) -> Unit)? = null
    ): NormalizedSticks? {
        val src = event.source
        val isJoystick = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || event.action != MotionEvent.ACTION_MOVE) return null

        val leftX = getCenteredAxis(event, MotionEvent.AXIS_X)
        val leftY = -getCenteredAxis(event, MotionEvent.AXIS_Y) // Up on stick is negative Y in Android

        // Standard Xbox / Generic HID uses Z / RZ; some controllers expose RX / RY
        val rightXPrimary = getCenteredAxis(event, MotionEvent.AXIS_Z)
        val rightXFallback = getCenteredAxis(event, MotionEvent.AXIS_RX)
        val rightX = dominantAxis(rightXPrimary, rightXFallback)

        val rightYPrimary = -getCenteredAxis(event, MotionEvent.AXIS_RZ)
        val rightYFallback = -getCenteredAxis(event, MotionEvent.AXIS_RY)
        val rightY = dominantAxis(rightYPrimary, rightYFallback)

        // D-Pad HAT edges for fine digital trim nudging
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        if (hatX > 0.5f && prevHatX <= 0.5f) onGamepadAction?.invoke(GamepadAction.TRIM_ROLL_RIGHT)
        if (hatX < -0.5f && prevHatX >= -0.5f) onGamepadAction?.invoke(GamepadAction.TRIM_ROLL_LEFT)
        if (hatY < -0.5f && prevHatY >= -0.5f) onGamepadAction?.invoke(GamepadAction.TRIM_PITCH_UP)
        if (hatY > 0.5f && prevHatY <= 0.5f) onGamepadAction?.invoke(GamepadAction.TRIM_PITCH_DOWN)
        prevHatX = hatX
        prevHatY = hatY

        return NormalizedSticks(
            roll = rightX,
            pitch = rightY,
            throttle = leftY,
            yaw = leftX
        )
    }

    /**
     * Maps physical gamepad KeyEvent (ACTION_DOWN, repeatCount == 0) to discrete drone actions.
     */
    fun processKeyEvent(event: KeyEvent): GamepadAction? {
        val src = event.source
        val fromPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (!fromPad || event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) {
            return null
        }

        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> GamepadAction.TAKEOFF_LAND
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_SELECT -> GamepadAction.EMERGENCY_STOP
            KeyEvent.KEYCODE_BUTTON_X -> GamepadAction.SWITCH_CAMERA
            KeyEvent.KEYCODE_BUTTON_Y -> GamepadAction.CALIBRATE_GYRO
            KeyEvent.KEYCODE_BUTTON_R1 -> GamepadAction.FLIP_360
            KeyEvent.KEYCODE_BUTTON_L1 -> GamepadAction.TOGGLE_LED
            KeyEvent.KEYCODE_BUTTON_THUMBL -> GamepadAction.TOGGLE_OPTICAL_FLOW
            KeyEvent.KEYCODE_BUTTON_THUMBR -> GamepadAction.TOGGLE_HEADLESS
            KeyEvent.KEYCODE_DPAD_LEFT -> GamepadAction.TRIM_ROLL_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> GamepadAction.TRIM_ROLL_RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> GamepadAction.TRIM_PITCH_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> GamepadAction.TRIM_PITCH_DOWN
            else -> null
        }
    }

    private fun getCenteredAxis(event: MotionEvent, axis: Int): Float {
        val device = event.device
        val range = device?.getMotionRange(axis, event.source)
        val value = event.getAxisValue(axis)
        val flat = range?.flat ?: 0.05f
        return if (abs(value) > flat) value.coerceIn(-1f, 1f) else 0f
    }

    private fun dominantAxis(a: Float, b: Float): Float =
        if (abs(b) > abs(a)) b else a
}
