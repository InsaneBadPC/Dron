// language: Kotlin, file: Rfc2435JpegAssemblerTest.kt, target: JVM Unit Test
package cz.wolfie.drone.video

import cz.wolfie.drone.protocol.CooingDvGlProtocol.toHexString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Rfc2435JpegAssemblerTest {

    @Test
    fun `RTSP hole punch packets match exact specification bytes`() {
        assertEquals(
            "80 00 00 00 00 00 00 00 00 00 00 00",
            RtspMjpegClient.HOLE_PUNCH_RTP.toHexString()
        )
        assertEquals(
            "80 c9 00 01 00 00 00 00",
            RtspMjpegClient.HOLE_PUNCH_RTCP.toHexString()
        )
    }

    @Test
    fun `reassembles two-fragment RFC 2435 RTP MJPEG frame with SOI and EOI`() {
        val assembler = Rfc2435JpegAssembler()

        val frag1 = buildRtpJpegPacket(
            seq = 100,
            timestamp = 9000L,
            marker = false,
            fragmentOffset = 0,
            payload = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x01)
        )
        val frag2 = buildRtpJpegPacket(
            seq = 101,
            timestamp = 9000L,
            marker = true,
            fragmentOffset = 8,
            payload = byteArrayOf(0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28)
        )

        assertNull(assembler.pushRtpPacket(frag1))
        val jpeg = assembler.pushRtpPacket(frag2)
        assertNotNull(jpeg)
        // Must begin with JPEG SOI (FF D8) and end with EOI (FF D9)
        assertEquals(0xFF, jpeg!![0].toInt() and 0xFF)
        assertEquals(0xD8, jpeg[1].toInt() and 0xFF)
        assertEquals(0xFF, jpeg[jpeg.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, jpeg[jpeg.size - 1].toInt() and 0xFF)
    }

    @Test
    fun `discards corrupted frame when RTP sequence number skips`() {
        val assembler = Rfc2435JpegAssembler()

        val frag1 = buildRtpJpegPacket(
            seq = 200,
            timestamp = 18000L,
            marker = false,
            fragmentOffset = 0,
            payload = ByteArray(16) { 0x33 }
        )
        // Missing seq 201!
        val frag3 = buildRtpJpegPacket(
            seq = 202,
            timestamp = 18000L,
            marker = true,
            fragmentOffset = 32,
            payload = ByteArray(16) { 0x44 }
        )

        assertNull(assembler.pushRtpPacket(frag1))
        assertNull(assembler.pushRtpPacket(frag3))
        assertEquals(1L, assembler.packetsLost)
    }

    private fun buildRtpJpegPacket(
        seq: Int,
        timestamp: Long,
        marker: Boolean,
        fragmentOffset: Int,
        payload: ByteArray
    ): ByteArray {
        val pkt = ByteArray(20 + payload.size)
        pkt[0] = 0x80.toByte() // V=2
        pkt[1] = ((if (marker) 0x80 else 0x00) or 26).toByte()
        pkt[2] = ((seq ushr 8) and 0xFF).toByte()
        pkt[3] = (seq and 0xFF).toByte()
        pkt[4] = ((timestamp ushr 24) and 0xFF).toByte()
        pkt[5] = ((timestamp ushr 16) and 0xFF).toByte()
        pkt[6] = ((timestamp ushr 8) and 0xFF).toByte()
        pkt[7] = (timestamp and 0xFF).toByte()
        // SSRC [8..11] = 0
        // RFC 2435 header [12..19]
        pkt[12] = 0x00
        pkt[13] = ((fragmentOffset ushr 16) and 0xFF).toByte()
        pkt[14] = ((fragmentOffset ushr 8) and 0xFF).toByte()
        pkt[15] = (fragmentOffset and 0xFF).toByte()
        pkt[16] = 0x01 // Type 1 (YUV 4:2:0)
        pkt[17] = 50   // Q = 50
        pkt[18] = 80   // Width = 640 / 8
        pkt[19] = 60   // Height = 480 / 8
        System.arraycopy(payload, 0, pkt, 20, payload.size)
        return pkt
    }
}
