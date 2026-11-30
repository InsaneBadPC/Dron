// language: Kotlin, file: FlightControlProcessorTest.kt, target: JVM Unit Test
package cz.wolfie.drone.control

import cz.wolfie.drone.protocol.CooingDvGlProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightControlProcessorTest {

    private val processor = FlightControlProcessor()

    @Test
    fun `inputs inside deadzone produce exact 0x80 center`() {
        val out = processor.processSticks(
            touchSticks = NormalizedSticks(roll = 0.04f, pitch = -0.05f, throttle = 0.02f, yaw = 0f),
            gamepadSticks = NormalizedSticks(),
            deadzone = 0.06f,
            expo = 0.4f,
            maxPowerPercent = 100
        )
        assertEquals(CooingDvGlProtocol.AXIS_CENTER, out.rollByte)
        assertEquals(CooingDvGlProtocol.AXIS_CENTER, out.pitchByte)
        assertEquals(CooingDvGlProtocol.AXIS_CENTER, out.throttleByte)
        assertEquals(CooingDvGlProtocol.AXIS_CENTER, out.yawByte)
    }

    @Test
    fun `cubic expo softens mid-stick while preserving full throw at 100 percent`() {
        val halfLinear = processor.applyDeadzoneAndExpo(0.5f, deadzone = 0f, expo = 0f, maxPowerPercent = 100)
        val halfExpo = processor.applyDeadzoneAndExpo(0.5f, deadzone = 0f, expo = 0.6f, maxPowerPercent = 100)
        val fullExpo = processor.applyDeadzoneAndExpo(1.0f, deadzone = 0f, expo = 0.6f, maxPowerPercent = 100)

        assertEquals(0.5f, halfLinear, 1e-4f)
        // (1 - 0.6)*0.5 + 0.6*(0.125) = 0.20 + 0.075 = 0.275
        assertEquals(0.275f, halfExpo, 1e-4f)
        assertEquals(1.0f, fullExpo, 1e-4f)
        assertTrue(halfExpo < halfLinear)
    }

    @Test
    fun `power scaler limits full stick output proportionally`() {
        val scaled50 = processor.applyDeadzoneAndExpo(1.0f, deadzone = 0f, expo = 0.5f, maxPowerPercent = 50)
        assertEquals(0.5f, scaled50, 1e-4f)
        val byteVal = processor.normalizedToProtocolByte(scaled50)
        assertEquals(128 + 64, byteVal)
    }
}
