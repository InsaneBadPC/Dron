// language: Kotlin, file: CooingDvGlProtocol.kt, target: Android API 26+
package cz.wolfie.drone.protocol

object CooingDvGlProtocol {
    const val DRONE_IP = "192.168.1.1"
    const val CONTROL_PORT = 7099
    const val RTSP_PORT = 7070
    const val RTSP_URL = "rtsp://192.168.1.1:7070/webcam"

    const val CONTROL_INTERVAL_MS = 50L     // 20 Hz
    const val HEARTBEAT_INTERVAL_MS = 1000L // 1 Hz
    const val TELEMETRY_WATCHDOG_MS = 500L  // > 500 ms loss triggers watchdog

    const val FRAME_SIZE_GL = 21
    const val FRAME_SIZE_TC = 9
    const val AXIS_CENTER = 0x80            // 128

    // FLAGS1 (Byte 7) — pulse action bitmask
    const val FLAG1_NONE          = 0x00
    const val FLAG1_TAKEOFF_LAND  = 0x01    // bit 0: One-key takeoff / land (1.0 s = 20 pkts)
    const val FLAG1_EMERGENCY     = 0x02    // bit 1: Emergency motor kill switch (1.0 s = 20 pkts)
    const val FLAG1_CALIBRATE     = 0x04    // bit 2: Gyroscope calibration (2.0 s = 40 pkts)
    const val FLAG1_FLIP_360      = 0x08    // bit 3: 360° flip trigger (0.75 s = 15 pkts)
    const val FLAG1_LIGHT_TOGGLE  = 0x10    // bit 4: Toggle LED lights (0.5 s = 10 pkts)

    // FLAGS2 (Byte 8) — persistent flight mode bitmask
    const val FLAG2_HEADLESS      = 0x01    // bit 0: Headless mode
    const val FLAG2_ALTITUDE_HOLD = 0x02    // bit 1: Altitude hold (default ON)

    // Discrete 2-byte commands sent to UDP 7099
    val PKT_HEARTBEAT     = byteArrayOf(0x01, 0x01)
    val PKT_CAMERA_FRONT  = byteArrayOf(0x06, 0x01)
    val PKT_CAMERA_BOTTOM = byteArrayOf(0x06, 0x02)
    val PKT_EXIT_CONTROL  = byteArrayOf(0x08, 0x01)
    val PKT_ACK_PHOTO     = byteArrayOf(0x09, 0x01)
    val PKT_ACK_VIDEO     = byteArrayOf(0x09, 0x02)

    // Capability IDs identifying extended 21-byte GL dual-camera firmware
    val GL_RESOLUTION_IDS: Set<Int> = buildSet {
        add(82)
        add(85)
        addAll(90..101)
        add(103)
    }

    const val TELEMETRY_MARKER_PHOTO: Int = 0x4D // 'M'
    const val TELEMETRY_MARKER_VIDEO: Int = 0x58 // 'X'

    data class TelemetryPacket(
        val capabilityId: Int,
        val cameraModuleState: Int,
        val boardSignature: String,
        val isGlProtocol: Boolean,
        val rcPhotoTriggered: Boolean,
        val rcPhotoCounter: Int,
        val rcVideoTriggered: Boolean,
        val rcVideoCounter: Int,
        val rawBytes: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TelemetryPacket) return false
            return capabilityId == other.capabilityId &&
                cameraModuleState == other.cameraModuleState &&
                boardSignature == other.boardSignature &&
                isGlProtocol == other.isGlProtocol &&
                rcPhotoTriggered == other.rcPhotoTriggered &&
                rcPhotoCounter == other.rcPhotoCounter &&
                rcVideoTriggered == other.rcVideoTriggered &&
                rcVideoCounter == other.rcVideoCounter &&
                rawBytes.contentEquals(other.rawBytes)
        }

        override fun hashCode(): Int = rawBytes.contentHashCode()
    }

    fun clampAxis(raw: Int, isThrottle: Boolean = false): Int {
        val clamped = raw.coerceIn(1, 255)
        return if (isThrottle && clamped == 1) 0 else clamped
    }

    /**
     * Builds the 21-byte CooingDV GL flight frame with verified XOR checksum.
     */
    fun buildControlFrame(
        roll: Int = AXIS_CENTER,
        pitch: Int = AXIS_CENTER,
        throttle: Int = AXIS_CENTER,
        yaw: Int = AXIS_CENTER,
        rollTrim: Int = 0,
        pitchTrim: Int = 0,
        yawTrim: Int = 0,
        flags1: Int = FLAG1_NONE,
        altitudeHold: Boolean = true,
        headless: Boolean = false
    ): ByteArray {
        val bRoll = clampAxis(roll + rollTrim)
        val bPitch = clampAxis(pitch + pitchTrim)
        val bThr = clampAxis(throttle, isThrottle = true)
        val bYaw = clampAxis(yaw + yawTrim)
        val bFlags1 = flags1 and 0xFF
        val bFlags2 = (if (altitudeHold) FLAG2_ALTITUDE_HOLD else 0) or
                      (if (headless) FLAG2_HEADLESS else 0)

        val checksum = (bRoll xor bPitch xor bThr xor bYaw xor bFlags1 xor bFlags2) and 0xFF

        return ByteArray(FRAME_SIZE_GL).apply {
            this[0] = 0x03
            this[1] = 0x66
            this[2] = 0x14
            this[3] = bRoll.toByte()
            this[4] = bPitch.toByte()
            this[5] = bThr.toByte()
            this[6] = bYaw.toByte()
            this[7] = bFlags1.toByte()
            this[8] = bFlags2.toByte()
            // [9..18] are initialized to 0x00 by ByteArray(21)
            this[19] = checksum.toByte()
            this[20] = 0x99.toByte()
        }
    }

    /**
     * Optional 9-byte legacy TC frame fallback for older non-GL boards.
     */
    fun buildLegacyTcFrame(
        roll: Int = AXIS_CENTER,
        pitch: Int = AXIS_CENTER,
        throttle: Int = AXIS_CENTER,
        yaw: Int = AXIS_CENTER,
        rollTrim: Int = 0,
        pitchTrim: Int = 0,
        yawTrim: Int = 0,
        flags1: Int = FLAG1_NONE
    ): ByteArray {
        val bRoll = clampAxis(roll + rollTrim)
        val bPitch = clampAxis(pitch + pitchTrim)
        val bThr = clampAxis(throttle, isThrottle = true)
        val bYaw = clampAxis(yaw + yawTrim)
        val bFlags = flags1 and 0xFF
        val checksum = (bRoll xor bPitch xor bThr xor bYaw xor bFlags) and 0xFF

        return ByteArray(FRAME_SIZE_TC).apply {
            this[0] = 0x03
            this[1] = 0x66
            this[2] = bRoll.toByte()
            this[3] = bPitch.toByte()
            this[4] = bThr.toByte()
            this[5] = bYaw.toByte()
            this[6] = bFlags.toByte()
            this[7] = checksum.toByte()
            this[8] = 0x99.toByte()
        }
    }

    /**
     * Parses incoming 10 Hz telemetry packet from UDP port 7099 (e.g. 65 02 31 46 31 46 00 00 00 00 00).
     */
    fun parseTelemetry(buffer: ByteArray, length: Int = buffer.size): TelemetryPacket? {
        if (length < 6 || buffer.size < length) return null
        val payload = buffer.copyOfRange(0, length)
        val capId = payload[0].toInt() and 0xFF
        val camState = payload[1].toInt() and 0xFF
        val b2 = payload[2].toInt() and 0xFF

        val photoTriggered = b2 == TELEMETRY_MARKER_PHOTO
        val videoTriggered = b2 == TELEMETRY_MARKER_VIDEO
        val photoCounter = if (photoTriggered) (payload[3].toInt() and 0xFF) else 0
        val videoCounter = if (videoTriggered) (payload[4].toInt() and 0xFF) else 0

        val signature = if (!photoTriggered && !videoTriggered) {
            buildString(4) {
                for (i in 2..5) {
                    val ch = payload[i].toInt() and 0xFF
                    append(if (ch in 32..126) ch.toChar() else '?')
                }
            }
        } else {
            "1F1F"
        }

        return TelemetryPacket(
            capabilityId = capId,
            cameraModuleState = camState,
            boardSignature = signature,
            isGlProtocol = capId in GL_RESOLUTION_IDS,
            rcPhotoTriggered = photoTriggered,
            rcPhotoCounter = photoCounter,
            rcVideoTriggered = videoTriggered,
            rcVideoCounter = videoCounter,
            rawBytes = payload
        )
    }

    fun ByteArray.toHexString(separator: String = " "): String =
        joinToString(separator) { "%02x".format(it.toInt() and 0xFF) }

    fun hexToByteArray(hex: String): ByteArray {
        val clean = hex.replace("\\s+".toRegex(), "")
        require(clean.length % 2 == 0) { "Hex string must have an even length" }
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }
}
