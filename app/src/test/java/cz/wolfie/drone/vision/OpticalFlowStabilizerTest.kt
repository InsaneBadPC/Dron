// language: Kotlin, file: OpticalFlowStabilizerTest.kt, target: JVM Unit Test
package cz.wolfie.drone.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OpticalFlowStabilizerTest {

    private fun generateTexturedFloor(width: Int, height: Int, shiftX: Int, shiftY: Int): IntArray {
        return IntArray(width * height) { idx ->
            val x = idx % width - shiftX
            val y = idx / width - shiftY
            // Rich non-periodic synthetic floor texture
            val v = ((x * 17 xor y * 31) + (x * x * 3 + y * y * 5)) and 0xFF
            v
        }
    }

    @Test
    fun `detects floor translation and clamps PD output within plus minus 25`() {
        val stabilizer = OpticalFlowStabilizer(gridWidth = 80, gridHeight = 60)
        val frame0 = generateTexturedFloor(80, 60, shiftX = 0, shiftY = 0)
        val frame1 = generateTexturedFloor(80, 60, shiftX = 2, shiftY = -2)

        stabilizer.processLumaFrame(frame0, nowMs = 1000L, enabled = true, isBottomCamera = true)
        val (rollCorr, pitchCorr) = stabilizer.processLumaFrame(
            frame1,
            nowMs = 1050L,
            enabled = true,
            isBottomCamera = true
        )

        val state = stabilizer.telemetry.value
        assertTrue(state.active)
        assertTrue("Expected positive dx, got ${state.dxPixels}", state.dxPixels > 1.0f)
        assertTrue("Expected negative dy, got ${state.dyPixels}", state.dyPixels < -1.0f)
        assertTrue(abs(rollCorr) in 1..OpticalFlowStabilizer.MAX_CORRECTION)
        assertTrue(abs(pitchCorr) in 1..OpticalFlowStabilizer.MAX_CORRECTION)
    }

    @Test
    fun `pilot input immediately disconnects stabilizer for 600 ms`() {
        val stabilizer = OpticalFlowStabilizer(gridWidth = 80, gridHeight = 60)
        val frame0 = generateTexturedFloor(80, 60, 0, 0)
        val frame1 = generateTexturedFloor(80, 60, 3, 0)
        val frame2 = generateTexturedFloor(80, 60, 6, 0)

        stabilizer.processLumaFrame(frame0, nowMs = 1000L, enabled = true, isBottomCamera = true)

        // Pilot moves stick at t = 1050 ms -> lockout until 1650 ms
        val duringPilot = stabilizer.processLumaFrame(
            frame1,
            nowMs = 1050L,
            enabled = true,
            isBottomCamera = true,
            isPilotMoving = true
        )
        assertEquals(0 to 0, duringPilot)
        assertTrue(stabilizer.telemetry.value.pilotLockedOut)

        // Still inside 600 ms window at t = 1500 ms
        val stillLocked = stabilizer.processLumaFrame(
            frame2,
            nowMs = 1500L,
            enabled = true,
            isBottomCamera = true,
            isPilotMoving = false
        )
        assertEquals(0 to 0, stillLocked)
        assertTrue(stabilizer.telemetry.value.pilotLockedOut)
    }
}
