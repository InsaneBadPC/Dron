// language: Kotlin, file: RtspMjpegClient.kt, target: Android API 26+
package cz.wolfie.drone.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.os.SystemClock
import cz.wolfie.drone.protocol.CooingDvGlProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

data class VideoStreamStats(
    val streaming: Boolean = false,
    val switchingCamera: Boolean = false,
    val fps: Int = 0,
    val rtpPacketsReceived: Long = 0L,
    val rtpPacketsLost: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val statusText: String = "Čekání na obraz z dronu"
)

class RtspMjpegClient(
    private val networkProvider: () -> Network?,
    private val onFrameForVision: ((Bitmap, Long) -> Unit)? = null
) {
    companion object {
        const val RTSP_HOST = CooingDvGlProtocol.DRONE_IP
        const val RTSP_PORT = CooingDvGlProtocol.RTSP_PORT
        const val RTSP_BASE_URL = CooingDvGlProtocol.RTSP_URL
        const val USER_AGENT = "WolfieDrone/1.0"

        const val DEFAULT_CONNECT_TIMEOUT_MS = 2000
        const val CAMERA_SWITCH_CONNECT_TIMEOUT_MS = 2500
        const val CAMERA_SWITCH_DELAY_MS = 250L
        const val RTSP_KEEPALIVE_INTERVAL_MS = 25_000L
        const val RTCP_REPORT_INTERVAL_MS = 1_000L
        const val RTP_SO_RCVBUF_BYTES = 512 * 1024
        const val BASE_CLIENT_RTP_PORT = 9450

        // Exact UDP hole-punch payloads from Chapter 3.1 of DRONE_PROTOCOL_SPEC.md
        val HOLE_PUNCH_RTP = byteArrayOf(
            0x80.toByte(), 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00
        )

        val HOLE_PUNCH_RTCP = byteArrayOf(
            0x80.toByte(), 0xC9.toByte(), 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00
        )
    }

    private data class ActiveSockets(
        val tcpSocket: Socket,
        val rtpSocket: DatagramSocket,
        val rtcpSocket: DatagramSocket
    ) {
        fun closeQuietly() {
            try { tcpSocket.close() } catch (_: Exception) {}
            try { rtpSocket.close() } catch (_: Exception) {}
            try { rtcpSocket.close() } catch (_: Exception) {}
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val switchMutex = Mutex()

    private val _videoFrame = MutableStateFlow<Bitmap?>(null)
    val videoFrame: StateFlow<Bitmap?> = _videoFrame.asStateFlow()

    private val _streamStats = MutableStateFlow(VideoStreamStats())
    val streamStats: StateFlow<VideoStreamStats> = _streamStats.asStateFlow()

    private var streamJob: Job? = null

    @Volatile
    private var activeSockets: ActiveSockets? = null

    // 3-slot mutable Bitmap ring to minimize GC pressure without RenderThread tearing
    private val bitmapRing = arrayOfNulls<Bitmap>(3)
    private var bitmapRingIndex = 0

    fun start(initialConnectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS) {
        if (streamJob?.isActive == true) return
        streamJob = scope.launch {
            runStreamSupervisor(initialConnectTimeoutMs)
        }
    }

    fun stop(clearLastFrame: Boolean = false) {
        streamJob?.cancel()
        streamJob = null
        activeSockets?.closeQuietly()
        activeSockets = null
        if (clearLastFrame) {
            _videoFrame.value = null
        }
        _streamStats.update {
            it.copy(streaming = false, switchingCamera = false, fps = 0, statusText = "Přenos zastaven")
        }
    }

    fun restartStream() {
        stop(clearLastFrame = false)
        start()
    }

    /**
     * Clean camera switch per Chapter 3.3:
     * 1. Send 06 01 / 06 02 while holding the last video frame on screen.
     * 2. Cleanly close old RTSP + RTP/RTCP sockets.
     * 3. Wait 250 ms for the drone ISP pipeline to switch CMOS sensor.
     * 4. Reconnect RTSP with 2500 ms connect timeout to catch the very first SYN,ACK.
     */
    fun switchCamera(sendSwitchCommand: suspend () -> Unit) {
        scope.launch {
            switchMutex.withLock {
                _streamStats.update {
                    it.copy(
                        switchingCamera = true,
                        streaming = false,
                        fps = 0,
                        statusText = "PŘEPÍNÁM KAMERU…"
                    )
                }
                sendSwitchCommand()
                streamJob?.cancel()
                activeSockets?.closeQuietly()
                activeSockets = null

                delay(CAMERA_SWITCH_DELAY_MS)

                streamJob = scope.launch {
                    runStreamSupervisor(CAMERA_SWITCH_CONNECT_TIMEOUT_MS)
                }
            }
        }
    }

    fun shutdown() {
        stop(clearLastFrame = true)
        scope.cancel()
    }

    private suspend fun runStreamSupervisor(firstConnectTimeoutMs: Int) {
        var nextConnectTimeout = firstConnectTimeoutMs
        while (scope.isActive) {
            try {
                runSingleRtspSession(nextConnectTimeout)
            } catch (_: Exception) {
                _streamStats.update {
                    it.copy(
                        streaming = false,
                        fps = 0,
                        statusText = if (it.switchingCamera) "Přepínám kameru…" else "Hledám přenos obrazu…"
                    )
                }
            } finally {
                activeSockets?.closeQuietly()
                activeSockets = null
            }
            nextConnectTimeout = DEFAULT_CONNECT_TIMEOUT_MS
            if (scope.isActive) {
                delay(400L)
            }
        }
    }

    private suspend fun runSingleRtspSession(connectTimeoutMs: Int) {
        val network = networkProvider()
        val hostAddr = network?.getByName(RTSP_HOST) ?: InetAddress.getByName(RTSP_HOST)

        val tcpSocket = (network?.socketFactory?.createSocket() ?: Socket()).apply {
            tcpNoDelay = true
            soTimeout = 4000
        }

        val (rtpSocket, rtcpSocket) = openEvenOddUdpPair(network)
        val sockets = ActiveSockets(tcpSocket, rtpSocket, rtcpSocket)
        activeSockets = sockets

        try {
            tcpSocket.connect(InetSocketAddress(hostAddr, RTSP_PORT), connectTimeoutMs)
            val input = BufferedInputStream(tcpSocket.getInputStream(), 8192)
            val output = tcpSocket.getOutputStream()

            var cseq = 1

            // 1. OPTIONS
            sendRtspRequest(
                output = output,
                method = "OPTIONS",
                url = RTSP_BASE_URL,
                cseq = cseq++
            )
            val optionsResp = readRtspResponse(input)
            if (optionsResp.statusCode != 200) {
                throw IllegalStateException("RTSP OPTIONS failed: ${optionsResp.statusCode}")
            }

            // 2. DESCRIBE
            sendRtspRequest(
                output = output,
                method = "DESCRIBE",
                url = RTSP_BASE_URL,
                cseq = cseq++,
                headers = mapOf("Accept" to "application/sdp")
            )
            val describeResp = readRtspResponse(input)
            if (describeResp.statusCode != 200) {
                throw IllegalStateException("RTSP DESCRIBE failed: ${describeResp.statusCode}")
            }

            val contentBase = describeResp.headers["content-base"]?.trim()
                ?: "$RTSP_BASE_URL/"
            val trackUrl = resolveTrackControlUrl(contentBase, describeResp.body)

            // 3. SETUP
            val clientRtpPort = rtpSocket.localPort
            val clientRtcpPort = rtcpSocket.localPort
            sendRtspRequest(
                output = output,
                method = "SETUP",
                url = trackUrl,
                cseq = cseq++,
                headers = mapOf(
                    "Transport" to "RTP/AVP/UDP;unicast;client_port=$clientRtpPort-$clientRtcpPort"
                )
            )
            val setupResp = readRtspResponse(input)
            if (setupResp.statusCode != 200) {
                throw IllegalStateException("RTSP SETUP failed: ${setupResp.statusCode}")
            }

            val sessionId = setupResp.headers["session"]
                ?.substringBefore(";")
                ?.trim()
                .orEmpty()
            val (serverRtpPort, serverRtcpPort) = parseServerPorts(setupResp.headers["transport"])

            // 4. CRITICAL STEP: Immediate UDP Hole-Punch right after SETUP
            if (serverRtpPort > 0) {
                rtpSocket.send(
                    DatagramPacket(HOLE_PUNCH_RTP, HOLE_PUNCH_RTP.size, hostAddr, serverRtpPort)
                )
            }
            if (serverRtcpPort > 0) {
                rtcpSocket.send(
                    DatagramPacket(HOLE_PUNCH_RTCP, HOLE_PUNCH_RTCP.size, hostAddr, serverRtcpPort)
                )
            }

            // 5. PLAY
            val playUrl = if (contentBase.endsWith("/")) contentBase else "$contentBase/"
            val playHeaders = LinkedHashMap<String, String>().apply {
                put("Range", "npt=0.000-")
                if (sessionId.isNotEmpty()) put("Session", sessionId)
            }
            sendRtspRequest(
                output = output,
                method = "PLAY",
                url = playUrl,
                cseq = cseq++,
                headers = playHeaders
            )
            val playResp = readRtspResponse(input)
            if (playResp.statusCode != 200) {
                throw IllegalStateException("RTSP PLAY failed: ${playResp.statusCode}")
            }

            // Launch 25 s RTSP OPTIONS keepalive & 1 s RTCP Receiver Report keepalive
            val rtspKeepaliveJob = scope.launch {
                while (isActive && !tcpSocket.isClosed) {
                    delay(RTSP_KEEPALIVE_INTERVAL_MS)
                    try {
                        val kaHeaders = if (sessionId.isNotEmpty()) {
                            mapOf("Session" to sessionId)
                        } else {
                            emptyMap()
                        }
                        sendRtspRequest(output, "OPTIONS", playUrl, cseq++, kaHeaders)
                        readRtspResponse(input)
                    } catch (_: Exception) {
                        break
                    }
                }
            }

            val rtcpKeepaliveJob = scope.launch {
                while (isActive && !rtcpSocket.isClosed && serverRtcpPort > 0) {
                    delay(RTCP_REPORT_INTERVAL_MS)
                    try {
                        rtcpSocket.send(
                            DatagramPacket(
                                HOLE_PUNCH_RTCP,
                                HOLE_PUNCH_RTCP.size,
                                hostAddr,
                                serverRtcpPort
                            )
                        )
                    } catch (_: Exception) {
                        break
                    }
                }
            }

            try {
                receiveAndDecodeRtpLoop(rtpSocket)
            } finally {
                rtspKeepaliveJob.cancel()
                rtcpKeepaliveJob.cancel()
            }
        } finally {
            sockets.closeQuietly()
        }
    }

    private fun receiveAndDecodeRtpLoop(rtpSocket: DatagramSocket) {
        rtpSocket.soTimeout = 1500
        val udpBuf = ByteArray(65536)
        val assembler = Rfc2435JpegAssembler()

        var framesInWindow = 0
        var windowStartMs = SystemClock.elapsedRealtime()
        var consecutiveTimeouts = 0

        while (scope.isActive && !rtpSocket.isClosed) {
            try {
                val pkt = DatagramPacket(udpBuf, udpBuf.size)
                rtpSocket.receive(pkt)
                consecutiveTimeouts = 0

                val jpegBytes = assembler.pushRtpPacket(pkt.data, pkt.length)
                if (jpegBytes != null) {
                    val decoded = decodeJpegIntoRing(jpegBytes)
                    if (decoded != null) {
                        val now = SystemClock.elapsedRealtime()
                        framesInWindow++
                        val elapsed = now - windowStartMs
                        val computedFps = if (elapsed >= 1000L) {
                            val f = ((framesInWindow * 1000L) / elapsed).toInt()
                            framesInWindow = 0
                            windowStartMs = now
                            f
                        } else {
                            _streamStats.value.fps
                        }

                        _videoFrame.value = decoded
                        _streamStats.update {
                            it.copy(
                                streaming = true,
                                switchingCamera = false,
                                fps = if (computedFps == 0) 1 else computedFps,
                                rtpPacketsReceived = assembler.packetsReceived,
                                rtpPacketsLost = assembler.packetsLost,
                                width = decoded.width,
                                height = decoded.height,
                                statusText = "Živě ${decoded.width}×${decoded.height}"
                            )
                        }
                        onFrameForVision?.invoke(decoded, now)
                    }
                }
            } catch (_: SocketTimeoutException) {
                consecutiveTimeouts++
                if (consecutiveTimeouts >= 2) {
                    throw SocketTimeoutException("RTP stream stalled")
                }
            }
        }
    }

    private fun decodeJpegIntoRing(jpegBytes: ByteArray): Bitmap? {
        val slot = bitmapRingIndex
        val reusable = bitmapRing[slot]
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
            if (reusable != null && !reusable.isRecycled) {
                inBitmap = reusable
            }
        }
        val bitmap = try {
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
        } catch (_: IllegalArgumentException) {
            // Resolution changed (e.g., 720p <-> 480p camera switch): retry without inBitmap
            val freshOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, freshOpts)
        } ?: return null

        bitmapRing[slot] = bitmap
        bitmapRingIndex = (slot + 1) % bitmapRing.size
        return bitmap
    }

    private fun openEvenOddUdpPair(network: Network?): Pair<DatagramSocket, DatagramSocket> {
        var basePort = BASE_CLIENT_RTP_PORT
        repeat(40) {
            var rtp: DatagramSocket? = null
            var rtcp: DatagramSocket? = null
            try {
                rtp = DatagramSocket(null).apply {
                    reuseAddress = true
                    receiveBufferSize = RTP_SO_RCVBUF_BYTES
                    bind(InetSocketAddress(basePort))
                }
                rtcp = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(basePort + 1))
                }
                if (network != null) {
                    try {
                        network.bindSocket(rtp)
                        network.bindSocket(rtcp)
                    } catch (_: Exception) {
                    }
                }
                return rtp to rtcp
            } catch (_: Exception) {
                try { rtp?.close() } catch (_: Exception) {}
                try { rtcp?.close() } catch (_: Exception) {}
                basePort += 2
            }
        }
        val fallbackRtp = DatagramSocket().apply { receiveBufferSize = RTP_SO_RCVBUF_BYTES }
        val fallbackRtcp = DatagramSocket()
        if (network != null) {
            try {
                network.bindSocket(fallbackRtp)
                network.bindSocket(fallbackRtcp)
            } catch (_: Exception) {
            }
        }
        return fallbackRtp to fallbackRtcp
    }

    private data class RtspResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String
    )

    private fun sendRtspRequest(
        output: OutputStream,
        method: String,
        url: String,
        cseq: Int,
        headers: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder(256)
        sb.append(method).append(' ').append(url).append(" RTSP/1.0\r\n")
        sb.append("CSeq: ").append(cseq).append("\r\n")
        sb.append("User-Agent: ").append(USER_AGENT).append("\r\n")
        for ((k, v) in headers) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
        output.flush()
    }

    private fun readRtspResponse(input: BufferedInputStream): RtspResponse {
        val statusLine = readAsciiLine(input)
            ?: throw IllegalStateException("EOF while reading RTSP status line")
        val parts = statusLine.split(' ')
        val statusCode = parts.getOrNull(1)?.toIntOrNull() ?: -1

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) {
            val bodyBytes = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            String(bodyBytes, 0, readTotal, StandardCharsets.US_ASCII)
        } else {
            ""
        }

        return RtspResponse(statusCode, headers, body)
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (sb.isEmpty()) null else sb.toString()
            }
            if (b == '\n'.code) {
                val len = sb.length
                if (len > 0 && sb[len - 1] == '\r') {
                    sb.setLength(len - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    private fun resolveTrackControlUrl(contentBase: String, sdp: String): String {
        val normalizedBase = if (contentBase.endsWith("/")) contentBase else "$contentBase/"
        var trackControl = "track0"
        var inVideoSection = false
        for (rawLine in sdp.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("m=")) {
                inVideoSection = line.startsWith("m=video")
            } else if (inVideoSection && line.startsWith("a=control:")) {
                trackControl = line.removePrefix("a=control:").trim()
                break
            }
        }
        return if (trackControl.startsWith("rtsp://", ignoreCase = true)) {
            trackControl
        } else {
            normalizedBase + trackControl.removePrefix("/")
        }
    }

    private fun parseServerPorts(transportHeader: String?): Pair<Int, Int> {
        if (transportHeader.isNullOrEmpty()) return 0 to 0
        for (token in transportHeader.split(';')) {
            val trimmed = token.trim()
            if (trimmed.startsWith("server_port=", ignoreCase = true)) {
                val value = trimmed.substringAfter('=')
                val rtp = value.substringBefore('-').toIntOrNull() ?: 0
                val rtcp = value.substringAfter('-', "0").toIntOrNull()
                    ?: if (rtp > 0) rtp + 1 else 0
                return rtp to rtcp
            }
        }
        return 0 to 0
    }
}

/**
 * Pure Kotlin RFC 2435 RTP-MJPEG (Payload Type 26) frame assembler.
 * Discards damaged frames immediately upon sequence discontinuity for zero-freeze low latency.
 */
class Rfc2435JpegAssembler {
    companion object {
        const val RTP_PAYLOAD_JPEG = 26
        private const val MAX_FRAME_BYTES = 512 * 1024

        // Standard JPEG Annex K base quantization tables (RFC 2435 Section 4.2)
        private val LUM_QUANT_BASE = intArrayOf(
            16, 11, 10, 16, 24, 40, 51, 61,
            12, 12, 14, 19, 26, 58, 60, 55,
            14, 13, 16, 24, 40, 57, 69, 56,
            14, 17, 22, 29, 51, 87, 80, 62,
            18, 22, 37, 56, 68, 109, 103, 77,
            24, 35, 55, 64, 81, 104, 113, 92,
            49, 64, 78, 87, 103, 121, 120, 101,
            72, 92, 95, 98, 112, 100, 103, 99
        )

        private val CHROM_QUANT_BASE = intArrayOf(
            17, 18, 24, 47, 99, 99, 99, 99,
            18, 21, 26, 66, 99, 99, 99, 99,
            24, 26, 56, 99, 99, 99, 99, 99,
            47, 66, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99
        )

        private val LUM_DC_CODELENS = byteArrayOf(
            0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0
        )
        private val LUM_DC_SYMBOLS = byteArrayOf(
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11
        )
        private val LUM_AC_CODELENS = byteArrayOf(
            0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d
        )
        private val LUM_AC_SYMBOLS = intArrayOf(
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12,
            0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xa1, 0x08,
            0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0,
            0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0a, 0x16,
            0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39,
            0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
            0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
            0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79,
            0x7a, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
            0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98,
            0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
            0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6,
            0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3, 0xc4, 0xc5,
            0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4,
            0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
            0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea,
            0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa
        ).map { it.toByte() }.toByteArray()

        private val CHROM_DC_CODELENS = byteArrayOf(
            0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0
        )
        private val CHROM_DC_SYMBOLS = byteArrayOf(
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11
        )
        private val CHROM_AC_CODELENS = byteArrayOf(
            0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77
        )
        private val CHROM_AC_SYMBOLS = intArrayOf(
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21,
            0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91,
            0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0,
            0x15, 0x62, 0x72, 0xd1, 0x0a, 0x16, 0x24, 0x34,
            0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26,
            0x27, 0x28, 0x29, 0x2a, 0x35, 0x36, 0x37, 0x38,
            0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
            0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
            0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
            0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78,
            0x79, 0x7a, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87,
            0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96,
            0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5,
            0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4,
            0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
            0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2,
            0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
            0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9,
            0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa
        ).map { it.toByte() }.toByteArray()
    }

    private val frameBuffer = ByteArrayOutputStream(131072)
    private var currentTimestamp: Long = -1L
    private var expectedNextSeq: Int = -1
    private var collectingFrame: Boolean = false
    private var frameCorrupted: Boolean = false

    var packetsReceived: Long = 0L
        private set

    var packetsLost: Long = 0L
        private set

    fun pushRtpPacket(data: ByteArray, length: Int = data.size): ByteArray? {
        if (length < 20 || data.size < length) return null

        val b0 = data[0].toInt() and 0xFF
        val version = b0 ushr 6
        if (version != 2) return null

        val hasPadding = (b0 and 0x20) != 0
        val hasExtension = (b0 and 0x10) != 0
        val csrcCount = b0 and 0x0F

        val b1 = data[1].toInt() and 0xFF
        val marker = (b1 and 0x80) != 0
        val payloadType = b1 and 0x7F
        if (payloadType != RTP_PAYLOAD_JPEG) return null

        val seq = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
        val timestamp = ((data[4].toLong() and 0xFF) shl 24) or
            ((data[5].toLong() and 0xFF) shl 16) or
            ((data[6].toLong() and 0xFF) shl 8) or
            (data[7].toLong() and 0xFF)

        packetsReceived++

        if (expectedNextSeq != -1 && seq != expectedNextSeq) {
            val gap = (seq - expectedNextSeq) and 0xFFFF
            if (gap in 1..1000) {
                packetsLost += gap.toLong()
            }
            frameCorrupted = true
        }
        expectedNextSeq = (seq + 1) and 0xFFFF

        var offset = 12 + csrcCount * 4
        if (hasExtension) {
            if (offset + 4 > length) return null
            val extWords = ((data[offset + 2].toInt() and 0xFF) shl 8) or
                (data[offset + 3].toInt() and 0xFF)
            offset += 4 + extWords * 4
        }

        var payloadEnd = length
        if (hasPadding) {
            val padLen = data[length - 1].toInt() and 0xFF
            payloadEnd -= padLen
        }
        if (offset + 8 > payloadEnd) return null

        // 8-byte RFC 2435 JPEG header
        val fragmentOffset = ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
        val type = data[offset + 4].toInt() and 0xFF
        val q = data[offset + 5].toInt() and 0xFF
        val widthPx = ((data[offset + 6].toInt() and 0xFF) * 8).let { if (it == 0) 640 else it }
        val heightPx = ((data[offset + 7].toInt() and 0xFF) * 8).let { if (it == 0) 480 else it }
        offset += 8

        // Restart Marker header (types 64..127)
        var dri = 0
        if ((type and 0x40) != 0) {
            if (offset + 4 > payloadEnd) return null
            dri = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            offset += 4
        }

        // Quantization Table header (Q >= 128 on first packet of frame)
        var customQTables: ByteArray? = null
        if (q >= 128 && fragmentOffset == 0) {
            if (offset + 4 > payloadEnd) return null
            val qLength = ((data[offset + 2].toInt() and 0xFF) shl 8) or
                (data[offset + 3].toInt() and 0xFF)
            offset += 4
            if (qLength > 0) {
                if (offset + qLength > payloadEnd) return null
                customQTables = data.copyOfRange(offset, offset + qLength)
                offset += qLength
            }
        }

        val scanLen = payloadEnd - offset
        if (scanLen <= 0) return null

        if (fragmentOffset == 0) {
            frameBuffer.reset()
            currentTimestamp = timestamp
            collectingFrame = true
            frameCorrupted = false

            val hasEmbeddedSoi = scanLen >= 2 &&
                data[offset] == 0xFF.toByte() &&
                data[offset + 1] == 0xD8.toByte()

            if (!hasEmbeddedSoi) {
                val lumTable: ByteArray
                val chromTable: ByteArray
                if (customQTables != null && customQTables.size >= 128) {
                    lumTable = customQTables.copyOfRange(0, 64)
                    chromTable = customQTables.copyOfRange(64, 128)
                } else if (customQTables != null && customQTables.size >= 64) {
                    lumTable = customQTables.copyOfRange(0, 64)
                    chromTable = customQTables.copyOfRange(0, 64)
                } else {
                    val tables = buildScaledQuantTables(q)
                    lumTable = tables.first
                    chromTable = tables.second
                }
                writeSynthesizedJpegHeaders(
                    out = frameBuffer,
                    type = type and 0x3F,
                    width = widthPx,
                    height = heightPx,
                    lumQuant = lumTable,
                    chromQuant = chromTable,
                    dri = dri
                )
            }
            frameBuffer.write(data, offset, scanLen)
        } else {
            if (!collectingFrame || frameCorrupted || timestamp != currentTimestamp) {
                collectingFrame = false
                frameCorrupted = true
                return null
            }
            if (frameBuffer.size() + scanLen > MAX_FRAME_BYTES) {
                collectingFrame = false
                frameCorrupted = true
                frameBuffer.reset()
                return null
            }
            frameBuffer.write(data, offset, scanLen)
        }

        if (marker) {
            collectingFrame = false
            if (frameCorrupted || frameBuffer.size() < 16) {
                frameBuffer.reset()
                return null
            }
            val raw = frameBuffer.toByteArray()
            frameBuffer.reset()
            val hasEoi = raw.size >= 2 &&
                raw[raw.size - 2] == 0xFF.toByte() &&
                raw[raw.size - 1] == 0xD9.toByte()
            return if (hasEoi) {
                raw
            } else {
                ByteArray(raw.size + 2).also {
                    System.arraycopy(raw, 0, it, 0, raw.size)
                    it[raw.size] = 0xFF.toByte()
                    it[raw.size + 1] = 0xD9.toByte()
                }
            }
        }

        return null
    }

    private fun buildScaledQuantTables(qRaw: Int): Pair<ByteArray, ByteArray> {
        val q = qRaw.coerceIn(1, 99)
        val factor = if (q < 50) 5000 / q else 200 - q * 2
        val lum = ByteArray(64) { i ->
            ((LUM_QUANT_BASE[i] * factor + 50) / 100).coerceIn(1, 255).toByte()
        }
        val chrom = ByteArray(64) { i ->
            ((CHROM_QUANT_BASE[i] * factor + 50) / 100).coerceIn(1, 255).toByte()
        }
        return lum to chrom
    }

    private fun writeSynthesizedJpegHeaders(
        out: ByteArrayOutputStream,
        type: Int,
        width: Int,
        height: Int,
        lumQuant: ByteArray,
        chromQuant: ByteArray,
        dri: Int
    ) {
        // SOI
        out.write(0xFF)
        out.write(0xD8)

        // JFIF APP0
        out.write(
            byteArrayOf(
                0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
                'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0x00,
                0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00
            )
        )

        // DQT Luma (table 0) + Chroma (table 1)
        writeDqt(out, 0, lumQuant)
        writeDqt(out, 1, chromQuant)

        // Optional DRI
        if (dri > 0) {
            out.write(
                byteArrayOf(
                    0xFF.toByte(), 0xDD.toByte(), 0x00, 0x04,
                    ((dri ushr 8) and 0xFF).toByte(),
                    (dri and 0xFF).toByte()
                )
            )
        }

        // SOF0 (Baseline DCT)
        val ySampling = if (type == 0) 0x21 else 0x22 // 0 = 4:2:2, 1 = 4:2:0
        out.write(
            byteArrayOf(
                0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
                ((height ushr 8) and 0xFF).toByte(), (height and 0xFF).toByte(),
                ((width ushr 8) and 0xFF).toByte(), (width and 0xFF).toByte(),
                0x03,
                0x01, ySampling.toByte(), 0x00,
                0x02, 0x11, 0x01,
                0x03, 0x11, 0x01
            )
        )

        // DHT (Luminance & Chrominance DC/AC)
        writeDht(out, 0x00, LUM_DC_CODELENS, LUM_DC_SYMBOLS)
        writeDht(out, 0x10, LUM_AC_CODELENS, LUM_AC_SYMBOLS)
        writeDht(out, 0x01, CHROM_DC_CODELENS, CHROM_DC_SYMBOLS)
        writeDht(out, 0x11, CHROM_AC_CODELENS, CHROM_AC_SYMBOLS)

        // SOS
        out.write(
            byteArrayOf(
                0xFF.toByte(), 0xDA.toByte(), 0x00, 0x0C,
                0x03,
                0x01, 0x00,
                0x02, 0x11,
                0x03, 0x11,
                0x00, 0x3F, 0x00
            )
        )
    }

    private fun writeDqt(out: ByteArrayOutputStream, tableId: Int, table: ByteArray) {
        out.write(0xFF)
        out.write(0xDB)
        out.write(0x00)
        out.write(67)
        out.write(tableId and 0x0F)
        out.write(table, 0, 64)
    }

    private fun writeDht(
        out: ByteArrayOutputStream,
        tableClassAndId: Int,
        codeLens: ByteArray,
        symbols: ByteArray
    ) {
        val len = 3 + codeLens.size + symbols.size
        out.write(0xFF)
        out.write(0xC4)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(tableClassAndId)
        out.write(codeLens)
        out.write(symbols)
    }
}
