// language: Kotlin, file: FlightViewModel.kt, target: Android API 26+
package cz.wolfie.drone.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.wolfie.drone.control.FlightControlProcessor
import cz.wolfie.drone.control.GamepadAction
import cz.wolfie.drone.control.NormalizedSticks
import cz.wolfie.drone.network.ActiveCamera
import cz.wolfie.drone.network.DroneConnectionManager
import cz.wolfie.drone.network.DroneLinkState
import cz.wolfie.drone.protocol.CooingDvGlProtocol
import cz.wolfie.drone.storage.FlightControlSettings
import cz.wolfie.drone.storage.FlightProfile
import cz.wolfie.drone.storage.TrimRepository
import cz.wolfie.drone.update.AppUpdateManager
import cz.wolfie.drone.update.RemoteUpdateInfo
import cz.wolfie.drone.update.UpdateUiState
import cz.wolfie.drone.video.RtspMjpegClient
import cz.wolfie.drone.video.VideoStreamStats
import cz.wolfie.drone.vision.OpticalFlowStabilizer
import cz.wolfie.drone.vision.OpticalFlowTelemetry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class FlightViewModel(application: Application) : AndroidViewModel(application) {

    private val trimRepository = TrimRepository(application.applicationContext)
    private val controlProcessor = FlightControlProcessor()
    private val opticalFlowStabilizer = OpticalFlowStabilizer()
    private val appUpdateManager = AppUpdateManager(application.applicationContext)

    private val connectionManager = DroneConnectionManager(
        context = application.applicationContext,
        onAutonomousDisconnect = {
            opticalFlowStabilizer.reset()
        }
    )

    private val rtspClient = RtspMjpegClient(
        networkProvider = { connectionManager.boundNetwork.value },
        onFrameForVision = { bitmap, nowMs ->
            handleVisionFrame(bitmap, nowMs)
        }
    )

    val settings: StateFlow<FlightControlSettings> = trimRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FlightControlSettings()
    )

    val linkState: StateFlow<DroneLinkState> = connectionManager.linkState
    val videoFrame: StateFlow<Bitmap?> = rtspClient.videoFrame
    val videoStats: StateFlow<VideoStreamStats> = rtspClient.streamStats
    val opticalFlowState: StateFlow<OpticalFlowTelemetry> = opticalFlowStabilizer.telemetry
    val updateState: StateFlow<UpdateUiState> = appUpdateManager.uiState
    val updateDismissedVersion: StateFlow<Int> = appUpdateManager.dialogDismissedForVersion

    private val _touchSticks = MutableStateFlow(NormalizedSticks())
    val touchSticks: StateFlow<NormalizedSticks> = _touchSticks.asStateFlow()

    private val _gamepadSticks = MutableStateFlow(NormalizedSticks())
    val gamepadSticks: StateFlow<NormalizedSticks> = _gamepadSticks.asStateFlow()

    private val _gamepadConnected = MutableStateFlow(false)
    val gamepadConnected: StateFlow<Boolean> = _gamepadConnected.asStateFlow()

    private val _flightTimeSeconds = MutableStateFlow(0L)
    val flightTimeSeconds: StateFlow<Long> = _flightTimeSeconds.asStateFlow()

    private val _flightTimerRunning = MutableStateFlow(false)
    val flightTimerRunning: StateFlow<Boolean> = _flightTimerRunning.asStateFlow()

    private val _hudBannerMessage = MutableStateFlow<String?>(null)
    val hudBannerMessage: StateFlow<String?> = _hudBannerMessage.asStateFlow()

    private val _autoTrimActive = MutableStateFlow(false)
    val autoTrimActive: StateFlow<Boolean> = _autoTrimActive.asStateFlow()

    @Volatile
    private var pilotMovingHorizontally: Boolean = false

    private var bannerJob: Job? = null
    private var autoTrimJob: Job? = null

    init {
        // Propagate saved trims and flight modes immediately into the 20 Hz frame builder
        viewModelScope.launch {
            settings.collect { cfg ->
                connectionManager.updateFlightParameters(
                    rollTrim = cfg.rollTrim,
                    pitchTrim = cfg.pitchTrim,
                    yawTrim = cfg.yawTrim,
                    altitudeHold = cfg.altitudeHold,
                    headless = cfg.headlessMode
                )
                recomputePilotAxes()
            }
        }

        // 1 Hz flight stopwatch loop
        viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                if (_flightTimerRunning.value) {
                    _flightTimeSeconds.value += 1L
                }
            }
        }

        connectionManager.startConnection(autoStartControl = true)
        rtspClient.start()
        appUpdateManager.checkForUpdates(silent = true)
    }

    fun updateLeftVirtualStick(yawX: Float, throttleY: Float) {
        val prev = _touchSticks.value
        _touchSticks.value = prev.copy(
            yaw = yawX.coerceIn(-1f, 1f),
            throttle = throttleY.coerceIn(-1f, 1f)
        )
        recomputePilotAxes()
    }

    fun updateRightVirtualStick(rollX: Float, pitchY: Float) {
        val prev = _touchSticks.value
        _touchSticks.value = prev.copy(
            roll = rollX.coerceIn(-1f, 1f),
            pitch = pitchY.coerceIn(-1f, 1f)
        )
        recomputePilotAxes()
    }

    fun handleGamepadMotionEvent(event: MotionEvent): Boolean {
        val parsed = controlProcessor.processMotionEvent(event) { action ->
            executeGamepadAction(action)
        } ?: return false

        _gamepadConnected.value = true
        _gamepadSticks.value = parsed
        recomputePilotAxes()
        return true
    }

    fun handleGamepadKeyEvent(event: KeyEvent): Boolean {
        val action = controlProcessor.processKeyEvent(event) ?: return false
        _gamepadConnected.value = true
        executeGamepadAction(action)
        return true
    }

    private fun executeGamepadAction(action: GamepadAction) {
        when (action) {
            GamepadAction.TAKEOFF_LAND -> triggerTakeoffLand()
            GamepadAction.EMERGENCY_STOP -> triggerEmergencyStop()
            GamepadAction.CALIBRATE_GYRO -> triggerGyroCalibration()
            GamepadAction.SWITCH_CAMERA -> toggleCamera()
            GamepadAction.FLIP_360 -> triggerFlip360()
            GamepadAction.TOGGLE_LED -> triggerLedToggle()
            GamepadAction.TOGGLE_OPTICAL_FLOW -> setOpticalFlowEnabled(!settings.value.opticalFlowEnabled)
            GamepadAction.TOGGLE_HEADLESS -> setHeadlessMode(!settings.value.headlessMode)
            GamepadAction.TRIM_ROLL_LEFT -> adjustRollTrim(-1)
            GamepadAction.TRIM_ROLL_RIGHT -> adjustRollTrim(+1)
            GamepadAction.TRIM_PITCH_UP -> adjustPitchTrim(+1)
            GamepadAction.TRIM_PITCH_DOWN -> adjustPitchTrim(-1)
        }
    }

    private fun recomputePilotAxes() {
        val cfg = settings.value
        val processed = controlProcessor.processSticks(
            touchSticks = _touchSticks.value,
            gamepadSticks = _gamepadSticks.value,
            deadzone = cfg.deadzone,
            expo = cfg.expo,
            maxPowerPercent = cfg.maxPowerPercent
        )
        pilotMovingHorizontally = processed.pilotMovingHorizontal
        if (processed.pilotMovingHorizontal) {
            opticalFlowStabilizer.notifyPilotInput(true, SystemClock.elapsedRealtime())
            connectionManager.updateAutonomousOffsets(0, 0)
        }
        connectionManager.updatePilotAxes(
            roll = processed.rollByte,
            pitch = processed.pitchByte,
            throttle = processed.throttleByte,
            yaw = processed.yawByte
        )
    }

    private fun handleVisionFrame(bitmap: Bitmap, nowMs: Long) {
        val cfg = settings.value
        val isBottom = linkState.value.activeCamera == ActiveCamera.BOTTOM
        val (rollCorr, pitchCorr) = opticalFlowStabilizer.processBitmap(
            bitmap = bitmap,
            nowMs = nowMs,
            enabled = cfg.opticalFlowEnabled,
            isBottomCamera = isBottom,
            isPilotMoving = pilotMovingHorizontally
        )
        if (cfg.opticalFlowEnabled && isBottom && !pilotMovingHorizontally && linkState.value.linkAlive) {
            connectionManager.updateAutonomousOffsets(rollCorr, pitchCorr)
        } else {
            connectionManager.updateAutonomousOffsets(0, 0)
        }
    }

    // --- Flight Commands ---

    fun triggerTakeoffLand() {
        connectionManager.triggerTakeoffLand()
        val nowRunning = !_flightTimerRunning.value
        _flightTimerRunning.value = nowRunning
        showHudBanner(if (nowRunning) "VZLET / START MOTORŮ (1.0 s)" else "PŘISTÁNÍ (1.0 s)")
    }

    fun triggerEmergencyStop() {
        _touchSticks.value = NormalizedSticks()
        _gamepadSticks.value = NormalizedSticks()
        _flightTimerRunning.value = false
        opticalFlowStabilizer.reset()
        connectionManager.triggerEmergencyStop()
        showHudBanner("NOUZOVÉ ZASTAVENÍ MOTORŮ AKTIVNÍ!", durationMs = 2000L)
    }

    fun triggerGyroCalibration() {
        if (_flightTimerRunning.value) {
            showHudBanner("Kalibrace vyžaduje dron v klidu na zemi")
            return
        }
        connectionManager.triggerGyroCalibration()
        showHudBanner("KALIBRACE GYROSKOPU (2.0 s / 40 paketů)…", durationMs = 2100L)
    }

    fun triggerFlip360() {
        connectionManager.triggerFlip360()
        showHudBanner("360° FLIP PŘIPRAVEN — vychyl páku směru!")
    }

    fun triggerLedToggle() {
        connectionManager.triggerLedToggle()
        showHudBanner("PŘEPNUTÍ LED (0.5 s)")
    }

    fun toggleCamera() {
        val nextCamera = when (linkState.value.activeCamera) {
            ActiveCamera.FRONT -> ActiveCamera.BOTTOM
            ActiveCamera.BOTTOM -> ActiveCamera.FRONT
        }
        opticalFlowStabilizer.reset()
        connectionManager.updateAutonomousOffsets(0, 0)
        rtspClient.switchCamera {
            connectionManager.sendCameraSwitchCommand(nextCamera)
        }
        showHudBanner("PŘEPÍNÁM NA: ${nextCamera.labelCs}")
    }

    fun runAutoTrim3Seconds() {
        if (_autoTrimActive.value) return
        if (linkState.value.activeCamera != ActiveCamera.BOTTOM) {
            showHudBanner("Pro Auto-Trim přepni na SPODNÍ kameru")
            return
        }
        autoTrimJob?.cancel()
        autoTrimJob = viewModelScope.launch {
            _autoTrimActive.value = true
            showHudBanner("AUTO-TRIM: měřím optický tok 3.0 s…", durationMs = 3100L)
            var sumRoll = 0f
            var sumPitch = 0f
            var samples = 0
            repeat(30) {
                delay(100L)
                val flow = opticalFlowState.value
                if (flow.active && flow.confidencePatches >= 3) {
                    sumRoll += flow.rollCorrection
                    sumPitch += flow.pitchCorrection
                    samples++
                }
            }
            _autoTrimActive.value = false
            if (samples >= 5) {
                val cfg = settings.value
                val newRoll = TrimRepository.clampTrim(cfg.rollTrim + (sumRoll / samples).roundToInt())
                val newPitch = TrimRepository.clampTrim(cfg.pitchTrim + (sumPitch / samples).roundToInt())
                trimRepository.saveTrims(newRoll, newPitch, cfg.yawTrim)
                showHudBanner("AUTO-TRIM ULOŽEN (R:$newRoll P:$newPitch)")
            } else {
                showHudBanner("AUTO-TRIM: nedostatečná textura podlahy")
            }
        }
    }

    fun resetFlightTimer() {
        _flightTimerRunning.value = false
        _flightTimeSeconds.value = 0L
    }

    // --- Persistent Settings & Trim Mutators ---

    fun selectProfile(profile: FlightProfile) {
        viewModelScope.launch {
            trimRepository.setActiveProfile(profile)
            showHudBanner("PROFIL: ${profile.labelCs.uppercase()}")
        }
    }

    fun adjustRollTrim(delta: Int) {
        viewModelScope.launch { trimRepository.adjustRollTrim(delta) }
    }

    fun adjustPitchTrim(delta: Int) {
        viewModelScope.launch { trimRepository.adjustPitchTrim(delta) }
    }

    fun adjustYawTrim(delta: Int) {
        viewModelScope.launch { trimRepository.adjustYawTrim(delta) }
    }

    fun resetTrims() {
        viewModelScope.launch {
            trimRepository.resetTrims()
            showHudBanner("TRIMY VYNULOVÁNY")
        }
    }

    fun setExpo(value: Float) {
        viewModelScope.launch { trimRepository.setExpo(value) }
    }

    fun setDeadzone(value: Float) {
        viewModelScope.launch { trimRepository.setDeadzone(value) }
    }

    fun setMaxPowerPercent(percent: Int) {
        viewModelScope.launch { trimRepository.setMaxPowerPercent(percent) }
    }

    fun setAltitudeHold(enabled: Boolean) {
        viewModelScope.launch { trimRepository.setAltitudeHold(enabled) }
    }

    fun setHeadlessMode(enabled: Boolean) {
        viewModelScope.launch {
            trimRepository.setHeadlessMode(enabled)
            showHudBanner(if (enabled) "HEADLESS MÓD ZAPNUT" else "HEADLESS MÓD VYPNUT")
        }
    }

    fun setOpticalFlowEnabled(enabled: Boolean) {
        viewModelScope.launch {
            trimRepository.setOpticalFlowEnabled(enabled)
            if (!enabled) {
                opticalFlowStabilizer.reset()
                connectionManager.updateAutonomousOffsets(0, 0)
            }
            showHudBanner(if (enabled) "OPTICAL FLOW STABILIZACE ZAPNUTA" else "OPTICAL FLOW VYPNUT")
        }
    }

    // --- Lifecycle Safety Hooks ---

    /**
     * Immediately resets virtual & physical stick axes to 0x80 upon app backgrounding (ON_PAUSE).
     */
    fun onAppPause() {
        _touchSticks.value = NormalizedSticks()
        _gamepadSticks.value = NormalizedSticks()
        pilotMovingHorizontally = false
        opticalFlowStabilizer.reset()
        connectionManager.onAppPause()
    }

    fun onAppResume() {
        connectionManager.startConnection(autoStartControl = true)
        rtspClient.start()
        appUpdateManager.onHostResume()
        appUpdateManager.checkForUpdates(silent = true)
    }

    // --- In-App OTA Update Controls ---

    fun checkUpdatesManual() {
        appUpdateManager.reopenUpdatePrompt()
    }

    fun startInAppUpdate(info: RemoteUpdateInfo) {
        if (_flightTimerRunning.value) {
            showHudBanner("Nejdříve přistaň (nelze aktualizovat za letu)")
            return
        }
        onAppPause()
        appUpdateManager.startDownloadAndInstall(info)
    }

    fun retryInstallDownloadedApk() {
        when (val current = updateState.value) {
            is UpdateUiState.ReadyToInstall -> appUpdateManager.proceedToPackageInstall(current.info, current.apkFile)
            is UpdateUiState.AwaitingInstallPermission -> appUpdateManager.proceedToPackageInstall(current.info, current.apkFile)
            else -> Unit
        }
    }

    fun dismissUpdateDialog() {
        appUpdateManager.dismissDialog()
    }

    private fun showHudBanner(message: String, durationMs: Long = 1600L) {
        bannerJob?.cancel()
        _hudBannerMessage.value = message
        bannerJob = viewModelScope.launch {
            delay(durationMs)
            _hudBannerMessage.value = null
        }
    }

    override fun onCleared() {
        appUpdateManager.shutdown()
        rtspClient.shutdown()
        connectionManager.shutdown() // Sends 08 01 PKT_EXIT_CONTROL safely on exit
        super.onCleared()
    }
}
