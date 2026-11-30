// language: Kotlin, file: DroneConnectionManager.kt, target: Android API 26+
package cz.wolfie.drone.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import cz.wolfie.drone.protocol.CooingDvGlProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class ActiveCamera(val labelCs: String) {
    FRONT("Přední 720p"),
    BOTTOM("Spodní 480p")
}

data class DroneLinkState(
    val wifiBound: Boolean = false,
    val socketOpen: Boolean = false,
    val controlLoopActive: Boolean = false,
    val linkAlive: Boolean = false,
    val telemetryWatchdogWarning: Boolean = false,
    val linkQualityPercent: Int = 0,
    val lastTelemetryAgeMs: Long = -1L,
    val capabilityId: Int = 0x65,
    val boardSignature: String = "----",
    val isGlProtocol: Boolean = true,
    val activeFlags1: Int = CooingDvGlProtocol.FLAG1_NONE,
    val txRoll: Int = CooingDvGlProtocol.AXIS_CENTER,
    val txPitch: Int = CooingDvGlProtocol.AXIS_CENTER,
    val txThrottle: Int = CooingDvGlProtocol.AXIS_CENTER,
    val txYaw: Int = CooingDvGlProtocol.AXIS_CENTER,
    val txPacketsCount: Long = 0L,
    val rxTelemetryCount: Long = 0L,
    val activeCamera: ActiveCamera = ActiveCamera.FRONT
)

class DroneConnectionManager(
    context: Context,
    private val onAutonomousDisconnect: (() -> Unit)? = null,
    private val onRcPhotoTrigger: ((Int) -> Unit)? = null,
    private val onRcVideoTrigger: ((Int) -> Unit)? = null
) {
    companion object {
        // Exact pulse durations per protocol specification
        const val PULSE_TAKEOFF_LAND_MS = 1000L   // 1.0 s = 20 packets at 20 Hz
        const val PULSE_EMERGENCY_STOP_MS = 1000L // 1.0 s = 20 packets at 20 Hz
        const val PULSE_CALIBRATE_GYRO_MS = 2000L // 2.0 s = 40 packets at 20 Hz
        const val PULSE_FLIP_360_MS = 750L        // 0.75 s = 15 packets at 20 Hz
        const val PULSE_LED_TOGGLE_MS = 500L      // 0.5 s = 10 packets at 20 Hz
    }

    private data class ControlAxesSnapshot(
        val pilotRoll: Int = CooingDvGlProtocol.AXIS_CENTER,
        val pilotPitch: Int = CooingDvGlProtocol.AXIS_CENTER,
        val pilotThrottle: Int = CooingDvGlProtocol.AXIS_CENTER,
        val pilotYaw: Int = CooingDvGlProtocol.AXIS_CENTER,
        val autoRollOffset: Int = 0,
        val autoPitchOffset: Int = 0,
        val rollTrim: Int = 0,
        val pitchTrim: Int = 0,
        val yawTrim: Int = 0,
        val altitudeHold: Boolean = true,
        val headless: Boolean = false
    )

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Dedicated high-priority single thread solely for the 20 Hz (50 ms) flight control loop
    private val controlExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WolfieDrone-20Hz-Control").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
    }
    private val controlDispatcher = controlExecutor.asCoroutineDispatcher()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _boundNetwork = MutableStateFlow<Network?>(null)
    val boundNetwork: StateFlow<Network?> = _boundNetwork.asStateFlow()

    private val _linkState = MutableStateFlow(DroneLinkState())
    val linkState: StateFlow<DroneLinkState> = _linkState.asStateFlow()

    private val axesState = AtomicReference(ControlAxesSnapshot())

    // Monotonic pulse expiration timestamps (SystemClock.elapsedRealtime())
    private val takeoffPulseUntilMs = AtomicLong(0L)
    private val emergencyPulseUntilMs = AtomicLong(0L)
    private val calibratePulseUntilMs = AtomicLong(0L)
    private val flipPulseUntilMs = AtomicLong(0L)
    private val ledPulseUntilMs = AtomicLong(0L)

    private val lastTelemetryRxElapsedMs = AtomicLong(0L)
    private val everReceivedTelemetry = AtomicBoolean(false)
    private val controlActive = AtomicBoolean(false)
    private val watchdogTripped = AtomicBoolean(false)

    @Volatile
    private var sharedSocket: DatagramSocket? = null

    @Volatile
    private var droneAddress: InetAddress? = null

    private var networkCallbackRegistered = false
    private var heartbeatJob: Job? = null
    private var telemetryRxJob: Job? = null
    private var watchdogJob: Job? = null
    private var controlLoopJob: Job? = null

    private var lastAckedPhotoCounter: Int = -1
    private var lastAckedVideoCounter: Int = -1

    private val wifiNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            try {
                connectivityManager.bindProcessToNetwork(network)
            } catch (_: SecurityException) {
            }
            _boundNetwork.value = network
            _linkState.update { it.copy(wifiBound = true) }
            rebindSharedSocket(network)
        }

        override fun onLost(network: Network) {
            if (_boundNetwork.value == network) {
                try {
                    connectivityManager.bindProcessToNetwork(null)
                } catch (_: SecurityException) {
                }
                _boundNetwork.value = null
                _linkState.update { it.copy(wifiBound = false) }
            }
        }
    }

    /**
     * Binds process and shared UDP socket to local drone Wi-Fi AP without Internet capability,
     * opens the single shared DatagramSocket for UDP 7099, and starts 1 Hz heartbeat + 10 Hz telemetry.
     */
    @Synchronized
    fun startConnection(autoStartControl: Boolean = true) {
        registerWifiBinding()
        ensureSharedSocket(_boundNetwork.value)

        if (heartbeatJob?.isActive != true) {
            heartbeatJob = managerScope.launch(Dispatchers.IO) {
                runHeartbeatLoop()
            }
        }
        if (telemetryRxJob?.isActive != true) {
            telemetryRxJob = managerScope.launch(Dispatchers.IO) {
                runTelemetryReceiveLoop()
            }
        }
        if (watchdogJob?.isActive != true) {
            watchdogJob = managerScope.launch(Dispatchers.Default) {
                runLinkWatchdogLoop()
            }
        }
        if (autoStartControl) {
            startControlLoop()
        }
    }

    /**
     * Re-binds Wi-Fi callback and recreates the UDP 7099 socket to force fresh discovery.
     */
    @Synchronized
    fun forceReconnect() {
        unregisterWifiBinding()
        try {
            sharedSocket?.close()
        } catch (_: Exception) {
        }
        sharedSocket = null
        _linkState.update {
            it.copy(
                socketOpen = false,
                linkAlive = false,
                telemetryWatchdogWarning = false,
                linkQualityPercent = 0
            )
        }
        startConnection(autoStartControl = true)
    }

    /**
     * Starts the 20 Hz (50 ms) flight control packet loop on the isolated control thread.
     * Never sends 08 01 on start.
     */
    @Synchronized
    fun startControlLoop() {
        if (controlActive.getAndSet(true)) return
        _linkState.update { it.copy(controlLoopActive = true) }
        controlLoopJob?.cancel()
        controlLoopJob = managerScope.launch(controlDispatcher) {
            runControlLoop20Hz()
        }
    }

    /**
     * Stops the 20 Hz flight control loop and sends discrete 08 01 (PKT_EXIT_CONTROL) once.
     */
    @Synchronized
    fun stopControlLoop(sendExitCommand: Boolean = true) {
        val wasActive = controlActive.getAndSet(false)
        controlLoopJob?.cancel()
        controlLoopJob = null
        zeroStickAxesInternal()
        _linkState.update {
            it.copy(
                controlLoopActive = false,
                activeFlags1 = CooingDvGlProtocol.FLAG1_NONE,
                txRoll = CooingDvGlProtocol.AXIS_CENTER,
                txPitch = CooingDvGlProtocol.AXIS_CENTER,
                txThrottle = CooingDvGlProtocol.AXIS_CENTER,
                txYaw = CooingDvGlProtocol.AXIS_CENTER
            )
        }
        if (wasActive && sendExitCommand) {
            managerScope.launch(Dispatchers.IO) {
                sendRawUdpPacket(CooingDvGlProtocol.PKT_EXIT_CONTROL)
            }
        }
    }

    /**
     * Called immediately on Lifecycle ON_PAUSE: zeroes all stick axes to 0x80 (128)
     * and clears autonomous offsets in the same millisecond so the drone hovers safely.
     */
    fun onAppPause() {
        zeroStickAxesInternal()
        val snap = axesState.get()
        val neutralFrame = CooingDvGlProtocol.buildControlFrame(
            roll = CooingDvGlProtocol.AXIS_CENTER,
            pitch = CooingDvGlProtocol.AXIS_CENTER,
            throttle = CooingDvGlProtocol.AXIS_CENTER,
            yaw = CooingDvGlProtocol.AXIS_CENTER,
            rollTrim = snap.rollTrim,
            pitchTrim = snap.pitchTrim,
            yawTrim = snap.yawTrim,
            flags1 = computeActiveFlags1(SystemClock.elapsedRealtime()),
            altitudeHold = snap.altitudeHold,
            headless = snap.headless
        )
        managerScope.launch(Dispatchers.IO) {
            sendRawUdpPacket(neutralFrame)
        }
    }

    fun updatePilotAxes(roll: Int, pitch: Int, throttle: Int, yaw: Int) {
        axesState.updateAndGet { current ->
            current.copy(
                pilotRoll = roll.coerceIn(0, 255),
                pilotPitch = pitch.coerceIn(0, 255),
                pilotThrottle = throttle.coerceIn(0, 255),
                pilotYaw = yaw.coerceIn(0, 255)
            )
        }
    }

    fun updateAutonomousOffsets(rollOffset: Int, pitchOffset: Int) {
        if (watchdogTripped.get() || !_linkState.value.linkAlive) {
            axesState.updateAndGet { it.copy(autoRollOffset = 0, autoPitchOffset = 0) }
            return
        }
        axesState.updateAndGet { current ->
            current.copy(
                autoRollOffset = rollOffset.coerceIn(-25, 25),
                autoPitchOffset = pitchOffset.coerceIn(-25, 25)
            )
        }
    }

    fun updateFlightParameters(
        rollTrim: Int,
        pitchTrim: Int,
        yawTrim: Int,
        altitudeHold: Boolean,
        headless: Boolean
    ) {
        axesState.updateAndGet { current ->
            current.copy(
                rollTrim = rollTrim.coerceIn(-40, 40),
                pitchTrim = pitchTrim.coerceIn(-40, 40),
                yawTrim = yawTrim.coerceIn(-40, 40),
                altitudeHold = altitudeHold,
                headless = headless
            )
        }
    }

    // --- FLAGS1 Pulse Triggers ---

    fun triggerTakeoffLand() {
        takeoffPulseUntilMs.set(SystemClock.elapsedRealtime() + PULSE_TAKEOFF_LAND_MS)
    }

    fun triggerEmergencyStop() {
        val now = SystemClock.elapsedRealtime()
        emergencyPulseUntilMs.set(now + PULSE_EMERGENCY_STOP_MS)
        zeroStickAxesInternal()
        // Immediate priority kill packet without waiting for the next 50 ms tick
        val snap = axesState.get()
        val killPacket = CooingDvGlProtocol.buildControlFrame(
            roll = CooingDvGlProtocol.AXIS_CENTER,
            pitch = CooingDvGlProtocol.AXIS_CENTER,
            throttle = CooingDvGlProtocol.AXIS_CENTER,
            yaw = CooingDvGlProtocol.AXIS_CENTER,
            flags1 = CooingDvGlProtocol.FLAG1_EMERGENCY,
            altitudeHold = snap.altitudeHold,
            headless = snap.headless
        )
        managerScope.launch(Dispatchers.IO) {
            sendRawUdpPacket(killPacket)
        }
    }

    fun triggerGyroCalibration() {
        calibratePulseUntilMs.set(SystemClock.elapsedRealtime() + PULSE_CALIBRATE_GYRO_MS)
    }

    fun triggerFlip360() {
        flipPulseUntilMs.set(SystemClock.elapsedRealtime() + PULSE_FLIP_360_MS)
    }

    fun triggerLedToggle() {
        ledPulseUntilMs.set(SystemClock.elapsedRealtime() + PULSE_LED_TOGGLE_MS)
    }

    /**
     * Sends discrete camera switch command (06 01 Front / 06 02 Bottom) over the shared UDP 7099 socket.
     */
    suspend fun sendCameraSwitchCommand(camera: ActiveCamera) {
        val pkt = when (camera) {
            ActiveCamera.FRONT -> CooingDvGlProtocol.PKT_CAMERA_FRONT
            ActiveCamera.BOTTOM -> CooingDvGlProtocol.PKT_CAMERA_BOTTOM
        }
        sendRawUdpPacket(pkt)
        _linkState.update { it.copy(activeCamera = camera) }
    }

    @Synchronized
    fun shutdown() {
        val wasControlActive = controlActive.getAndSet(false)
        controlLoopJob?.cancel()
        heartbeatJob?.cancel()
        telemetryRxJob?.cancel()
        watchdogJob?.cancel()

        if (wasControlActive) {
            sendRawUdpPacketBlocking(CooingDvGlProtocol.PKT_EXIT_CONTROL)
        }

        try {
            sharedSocket?.close()
        } catch (_: Exception) {
        }
        sharedSocket = null

        unregisterWifiBinding()
        managerScope.cancel()
        controlExecutor.shutdownNow()
    }

    private fun zeroStickAxesInternal() {
        axesState.updateAndGet { current ->
            current.copy(
                pilotRoll = CooingDvGlProtocol.AXIS_CENTER,
                pilotPitch = CooingDvGlProtocol.AXIS_CENTER,
                pilotThrottle = CooingDvGlProtocol.AXIS_CENTER,
                pilotYaw = CooingDvGlProtocol.AXIS_CENTER,
                autoRollOffset = 0,
                autoPitchOffset = 0
            )
        }
    }

    private fun computeActiveFlags1(nowElapsedMs: Long): Int {
        var flags = CooingDvGlProtocol.FLAG1_NONE
        if (nowElapsedMs < takeoffPulseUntilMs.get()) {
            flags = flags or CooingDvGlProtocol.FLAG1_TAKEOFF_LAND
        }
        if (nowElapsedMs < emergencyPulseUntilMs.get()) {
            flags = flags or CooingDvGlProtocol.FLAG1_EMERGENCY
        }
        if (nowElapsedMs < calibratePulseUntilMs.get()) {
            flags = flags or CooingDvGlProtocol.FLAG1_CALIBRATE
        }
        if (nowElapsedMs < flipPulseUntilMs.get()) {
            flags = flags or CooingDvGlProtocol.FLAG1_FLIP_360
        }
        if (nowElapsedMs < ledPulseUntilMs.get()) {
            flags = flags or CooingDvGlProtocol.FLAG1_LIGHT_TOGGLE
        }
        return flags
    }

    private suspend fun runHeartbeatLoop() {
        while (managerScope.isActive) {
            sendRawUdpPacket(CooingDvGlProtocol.PKT_HEARTBEAT)
            delay(CooingDvGlProtocol.HEARTBEAT_INTERVAL_MS)
        }
    }

    private suspend fun runControlLoop20Hz() {
        var nextTickMs = SystemClock.elapsedRealtime()
        while (managerScope.isActive && controlActive.get()) {
            val now = SystemClock.elapsedRealtime()
            val flags1 = computeActiveFlags1(now)
            val snap = axesState.get()
            val isCalibrating = (flags1 and CooingDvGlProtocol.FLAG1_CALIBRATE) != 0
            val isEmergency = (flags1 and CooingDvGlProtocol.FLAG1_EMERGENCY) != 0

            val allowAuto = !watchdogTripped.get() && _linkState.value.linkAlive && !isCalibrating && !isEmergency
            val autoR = if (allowAuto) snap.autoRollOffset else 0
            val autoP = if (allowAuto) snap.autoPitchOffset else 0

            val effectiveRoll = if (isCalibrating || isEmergency) {
                CooingDvGlProtocol.AXIS_CENTER
            } else {
                (snap.pilotRoll + autoR).coerceIn(1, 255)
            }
            val effectivePitch = if (isCalibrating || isEmergency) {
                CooingDvGlProtocol.AXIS_CENTER
            } else {
                (snap.pilotPitch + autoP).coerceIn(1, 255)
            }
            val effectiveThrottle = if (isCalibrating || isEmergency) {
                CooingDvGlProtocol.AXIS_CENTER
            } else {
                snap.pilotThrottle
            }
            val effectiveYaw = if (isCalibrating || isEmergency) {
                CooingDvGlProtocol.AXIS_CENTER
            } else {
                snap.pilotYaw
            }

            val trimRoll = if (isCalibrating || isEmergency) 0 else snap.rollTrim
            val trimPitch = if (isCalibrating || isEmergency) 0 else snap.pitchTrim
            val trimYaw = if (isCalibrating || isEmergency) 0 else snap.yawTrim

            val useGl = _linkState.value.isGlProtocol
            val frame = if (useGl) {
                CooingDvGlProtocol.buildControlFrame(
                    roll = effectiveRoll,
                    pitch = effectivePitch,
                    throttle = effectiveThrottle,
                    yaw = effectiveYaw,
                    rollTrim = trimRoll,
                    pitchTrim = trimPitch,
                    yawTrim = trimYaw,
                    flags1 = flags1,
                    altitudeHold = snap.altitudeHold,
                    headless = snap.headless
                )
            } else {
                CooingDvGlProtocol.buildLegacyTcFrame(
                    roll = effectiveRoll,
                    pitch = effectivePitch,
                    throttle = effectiveThrottle,
                    yaw = effectiveYaw,
                    rollTrim = trimRoll,
                    pitchTrim = trimPitch,
                    yawTrim = trimYaw,
                    flags1 = flags1
                )
            }

            val sent = sendRawUdpPacket(frame)
            if (sent) {
                val txRollByte = frame[if (useGl) 3 else 2].toInt() and 0xFF
                val txPitchByte = frame[if (useGl) 4 else 3].toInt() and 0xFF
                val txThrByte = frame[if (useGl) 5 else 4].toInt() and 0xFF
                val txYawByte = frame[if (useGl) 6 else 5].toInt() and 0xFF
                _linkState.update { state ->
                    state.copy(
                        activeFlags1 = flags1,
                        txRoll = txRollByte,
                        txPitch = txPitchByte,
                        txThrottle = txThrByte,
                        txYaw = txYawByte,
                        txPacketsCount = state.txPacketsCount + 1L
                    )
                }
            }

            nextTickMs += CooingDvGlProtocol.CONTROL_INTERVAL_MS
            val sleepMs = nextTickMs - SystemClock.elapsedRealtime()
            if (sleepMs > 0L) {
                delay(sleepMs)
            } else {
                nextTickMs = SystemClock.elapsedRealtime()
            }
        }
    }

    private suspend fun runTelemetryReceiveLoop() {
        val rxBuf = ByteArray(64)
        while (managerScope.isActive) {
            val socket = sharedSocket
            if (socket == null || socket.isClosed) {
                ensureSharedSocket(_boundNetwork.value)
                delay(200L)
                continue
            }

            try {
                val packet = DatagramPacket(rxBuf, rxBuf.size)
                socket.receive(packet)
                val now = SystemClock.elapsedRealtime()
                lastTelemetryRxElapsedMs.set(now)
                everReceivedTelemetry.set(true)
                watchdogTripped.set(false)

                val parsed = CooingDvGlProtocol.parseTelemetry(packet.data, packet.length)
                if (parsed != null) {
                    if (parsed.rcPhotoTriggered) {
                        sendRawUdpPacket(CooingDvGlProtocol.PKT_ACK_PHOTO)
                        if (parsed.rcPhotoCounter != lastAckedPhotoCounter) {
                            lastAckedPhotoCounter = parsed.rcPhotoCounter
                            onRcPhotoTrigger?.invoke(parsed.rcPhotoCounter)
                        }
                    }
                    if (parsed.rcVideoTriggered) {
                        sendRawUdpPacket(CooingDvGlProtocol.PKT_ACK_VIDEO)
                        if (parsed.rcVideoCounter != lastAckedVideoCounter) {
                            lastAckedVideoCounter = parsed.rcVideoCounter
                            onRcVideoTrigger?.invoke(parsed.rcVideoCounter)
                        }
                    }

                    _linkState.update { state ->
                        state.copy(
                            linkAlive = true,
                            telemetryWatchdogWarning = false,
                            linkQualityPercent = 100,
                            lastTelemetryAgeMs = 0L,
                            capabilityId = parsed.capabilityId,
                            boardSignature = parsed.boardSignature,
                            isGlProtocol = parsed.isGlProtocol,
                            rxTelemetryCount = state.rxTelemetryCount + 1L
                        )
                    }
                }
            } catch (_: SocketTimeoutException) {
                // Normal timeout every 250 ms allowing loop cancellation & rebind checks
            } catch (_: Exception) {
                delay(150L)
            }
        }
    }

    private suspend fun runLinkWatchdogLoop() {
        while (managerScope.isActive) {
            delay(100L)
            if (!everReceivedTelemetry.get()) continue

            val ageMs = SystemClock.elapsedRealtime() - lastTelemetryRxElapsedMs.get()
            if (ageMs > CooingDvGlProtocol.TELEMETRY_WATCHDOG_MS) {
                val newlyTripped = !watchdogTripped.getAndSet(true)
                // Disconnect autonomous optical-flow corrections immediately
                axesState.updateAndGet { it.copy(autoRollOffset = 0, autoPitchOffset = 0) }
                if (newlyTripped) {
                    onAutonomousDisconnect?.invoke()
                }
                _linkState.update { state ->
                    state.copy(
                        linkAlive = false,
                        telemetryWatchdogWarning = true,
                        linkQualityPercent = 0,
                        lastTelemetryAgeMs = ageMs
                    )
                }
            } else {
                val quality = when {
                    ageMs <= 140L -> 100
                    ageMs <= 250L -> 80
                    ageMs <= 380L -> 55
                    else -> 30
                }
                _linkState.update { state ->
                    state.copy(
                        linkAlive = true,
                        telemetryWatchdogWarning = false,
                        linkQualityPercent = quality,
                        lastTelemetryAgeMs = ageMs
                    )
                }
            }
        }
    }

    private fun registerWifiBinding() {
        if (networkCallbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.requestNetwork(request, wifiNetworkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterWifiBinding() {
        if (!networkCallbackRegistered) return
        try {
            connectivityManager.bindProcessToNetwork(null)
            connectivityManager.unregisterNetworkCallback(wifiNetworkCallback)
        } catch (_: Exception) {
        }
        networkCallbackRegistered = false
    }

    @Synchronized
    private fun ensureSharedSocket(network: Network?): DatagramSocket? {
        val current = sharedSocket
        if (current != null && !current.isClosed) return current
        return try {
            val socket = DatagramSocket().apply {
                reuseAddress = true
                soTimeout = 250
                trafficClass = 0x10 // IPTOS_LOWDELAY
            }
            if (network != null) {
                try {
                    network.bindSocket(socket)
                } catch (_: Exception) {
                }
            }
            droneAddress = network?.getByName(CooingDvGlProtocol.DRONE_IP)
                ?: InetAddress.getByName(CooingDvGlProtocol.DRONE_IP)
            sharedSocket = socket
            _linkState.update { it.copy(socketOpen = true) }
            socket
        } catch (_: Exception) {
            _linkState.update { it.copy(socketOpen = false) }
            null
        }
    }

    @Synchronized
    private fun rebindSharedSocket(network: Network) {
        val existing = sharedSocket
        if (existing != null && !existing.isClosed) {
            try {
                network.bindSocket(existing)
                droneAddress = network.getByName(CooingDvGlProtocol.DRONE_IP)
                return
            } catch (_: Exception) {
                try {
                    existing.close()
                } catch (_: Exception) {
                }
                sharedSocket = null
            }
        }
        ensureSharedSocket(network)
    }

    private suspend fun sendRawUdpPacket(payload: ByteArray): Boolean {
        return sendRawUdpPacketBlocking(payload)
    }

    private fun sendRawUdpPacketBlocking(payload: ByteArray): Boolean {
        val socket = sharedSocket ?: ensureSharedSocket(_boundNetwork.value) ?: return false
        val target = droneAddress ?: try {
            InetAddress.getByName(CooingDvGlProtocol.DRONE_IP).also { droneAddress = it }
        } catch (_: Exception) {
            return false
        }
        return try {
            val packet = DatagramPacket(payload, payload.size, target, CooingDvGlProtocol.CONTROL_PORT)
            socket.send(packet)
            true
        } catch (_: Exception) {
            false
        }
    }
}
