// language: Kotlin, file: CooingDvGlProtocolTest.kt, target: JVM Unit Test
package cz.wolfie.drone.protocol

import cz.wolfie.drone.protocol.CooingDvGlProtocol.toHexString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CooingDvGlProtocolTest {

    @Test
    fun `vector 1 - hover neutral sticks with altitude hold ON`() {
        val frame = CooingDvGlProtocol.buildControlFrame()
        assertEquals(
            "03 66 14 80 80 80 80 00 02 00 00 00 00 00 00 00 00 00 00 02 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 2 - gyroscope calibration pulse flag 0x04`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            flags1 = CooingDvGlProtocol.FLAG1_CALIBRATE
        )
        assertEquals(
            "03 66 14 80 80 80 80 04 02 00 00 00 00 00 00 00 00 00 00 06 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 3 - one-key takeoff or landing flag 0x01`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            flags1 = CooingDvGlProtocol.FLAG1_TAKEOFF_LAND
        )
        assertEquals(
            "03 66 14 80 80 80 80 01 02 00 00 00 00 00 00 00 00 00 00 03 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 4 - emergency stop kill switch flag 0x02`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            flags1 = CooingDvGlProtocol.FLAG1_EMERGENCY
        )
        assertEquals(
            "03 66 14 80 80 80 80 02 02 00 00 00 00 00 00 00 00 00 00 00 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 5 - 360 flip trigger flag 0x08`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            flags1 = CooingDvGlProtocol.FLAG1_FLIP_360
        )
        assertEquals(
            "03 66 14 80 80 80 80 08 02 00 00 00 00 00 00 00 00 00 00 0a 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 6 - headless ON combined with altitude hold ON`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            altitudeHold = true,
            headless = true
        )
        assertEquals(
            "03 66 14 80 80 80 80 00 03 00 00 00 00 00 00 00 00 00 00 03 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 7 - full throttle 0xFF and slight yaw CW 0xA0`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            throttle = 0xFF,
            yaw = 0xA0
        )
        assertEquals(
            "03 66 14 80 80 ff a0 00 02 00 00 00 00 00 00 00 00 00 00 5d 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 8 - pitch forward 0xA8`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            pitch = 0xA8
        )
        assertEquals(
            "03 66 14 80 a8 80 80 00 02 00 00 00 00 00 00 00 00 00 00 2a 99",
            frame.toHexString()
        )
    }

    @Test
    fun `vector 9 - pitch backward 0x5F with slight roll right 0x85`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            roll = 0x85,
            pitch = 0x5F
        )
        assertEquals(
            "03 66 14 85 5f 80 80 00 02 00 00 00 00 00 00 00 00 00 00 d8 99",
            frame.toHexString()
        )
    }

    @Test
    fun `discrete UDP commands match exact protocol bytes`() {
        assertEquals("01 01", CooingDvGlProtocol.PKT_HEARTBEAT.toHexString())
        assertEquals("06 01", CooingDvGlProtocol.PKT_CAMERA_FRONT.toHexString())
        assertEquals("06 02", CooingDvGlProtocol.PKT_CAMERA_BOTTOM.toHexString())
        assertEquals("08 01", CooingDvGlProtocol.PKT_EXIT_CONTROL.toHexString())
        assertEquals("09 01", CooingDvGlProtocol.PKT_ACK_PHOTO.toHexString())
        assertEquals("09 02", CooingDvGlProtocol.PKT_ACK_VIDEO.toHexString())
    }

    @Test
    fun `throttle firmware quirk maps clamped 1 to 0x00 while roll clamps to 0x01`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            roll = 0,
            throttle = 1
        )
        assertEquals(0x01, frame[3].toInt() and 0xFF)
        assertEquals(0x00, frame[5].toInt() and 0xFF)
        assertEquals(21, frame.size)
    }

    @Test
    fun `trims add cleanly around center and preserve valid XOR checksum`() {
        val frame = CooingDvGlProtocol.buildControlFrame(
            roll = 0x80,
            pitch = 0x80,
            yaw = 0x80,
            rollTrim = 5,
            pitchTrim = -33,
            yawTrim = 0
        )
        // 0x80 + 5 = 0x85, 0x80 - 33 = 0x5F -> matches Vector 9!
        assertArrayEquals(
            CooingDvGlProtocol.hexToByteArray("03 66 14 85 5f 80 80 00 02 00 00 00 00 00 00 00 00 00 00 d8 99"),
            frame
        )
    }

    @Test
    fun `telemetry parser decodes 1F1F GL packet and RC photo video markers`() {
        val normalRx = CooingDvGlProtocol.hexToByteArray("65 02 31 46 31 46 00 00 00 00 00")
        val parsed = CooingDvGlProtocol.parseTelemetry(normalRx)
        assertNotNull(parsed)
        assertEquals(0x65, parsed!!.capabilityId)
        assertEquals(0x02, parsed.cameraModuleState)
        assertEquals("1F1F", parsed.boardSignature)
        assertTrue(parsed.isGlProtocol)
        assertFalse(parsed.rcPhotoTriggered)
        assertFalse(parsed.rcVideoTriggered)

        val photoRx = CooingDvGlProtocol.hexToByteArray("65 02 4d 07 31 46 00 00 00 00 00")
        val parsedPhoto = CooingDvGlProtocol.parseTelemetry(photoRx)!!
        assertTrue(parsedPhoto.rcPhotoTriggered)
        assertEquals(7, parsedPhoto.rcPhotoCounter)

        val videoRx = CooingDvGlProtocol.hexToByteArray("65 02 58 00 03 46 00 00 00 00 00")
        val parsedVideo = CooingDvGlProtocol.parseTelemetry(videoRx)!!
        assertTrue(parsedVideo.rcVideoTriggered)
        assertEquals(3, parsedVideo.rcVideoCounter)
    }
}
