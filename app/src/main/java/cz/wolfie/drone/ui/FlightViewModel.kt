// language: Kotlin, file: FlightViewModel.kt, target: Android API 26+
package cz.wolfie.drone.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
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
        showHudBanner(if (nowRunning) "Vzlet — roztáčím motory" else "Přistání dronu")
    }

    fun triggerEmergencyStop() {
        _touchSticks.value = NormalizedSticks()
        _gamepadSticks.value = NormalizedSticks()
        _flightTimerRunning.value = false
        opticalFlowStabilizer.reset()
        connectionManager.triggerEmergencyStop()
        showHudBanner("Nouzové zastavení motorů!", durationMs = 2200L)
    }

    fun triggerGyroCalibration() {
        if (_flightTimerRunning.value) {
            showHudBanner("Kalibrace vyžaduje dron v klidu na rovné zemi")
            return
        }
        connectionManager.triggerGyroCalibration()
        showHudBanner("Kalibrace senzorů rovnováhy (2 s)… nehýbej dronem", durationMs = 2200L)
    }

    fun triggerFlip360() {
        connectionManager.triggerFlip360()
        showHudBanner("Přemet 360° připraven — vychyl pravou páku směrem obratu")
    }

    fun triggerLedToggle() {
        connectionManager.triggerLedToggle()
        showHudBanner("Přepnutí osvětlení dronu")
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
        showHudBanner("Přepínám na: ${nextCamera.labelCs}")
    }

    fun runAutoTrim3Seconds() {
        if (_autoTrimActive.value) return
        if (linkState.value.activeCamera != ActiveCamera.BOTTOM) {
            showHudBanner("Pro automatické vyvážení přepni na spodní kameru")
            return
        }
        autoTrimJob?.cancel()
        autoTrimJob = viewModelScope.launch {
            _autoTrimActive.value = true
            showHudBanner("Automatické vyvážení: měřím posun nad podlahou (3 s)…", durationMs = 3100L)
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
                showHudBanner("Automatické vyvážení uloženo (Strany: $newRoll · Vpřed/vzad: $newPitch)")
            } else {
                showHudBanner("Vyvážení se nezdařilo: podlaha nemá dostatečný vzor nebo světlo")
            }
        }
    }

    fun reconnectToDrone() {
        opticalFlowStabilizer.reset()
        connectionManager.forceReconnect()
        rtspClient.restartStream()
        showHudBanner("Obnovuji spojení s dronem…")
    }

    fun openSystemWifiSettings() {
        try {
            val app = getApplication<Application>()
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        } catch (_: Exception) {
            showHudBanner("Nelze otevřít systémové nastavení Wi-Fi")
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
            showHudBanner("Letový režim: ${profile.labelCs}")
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
            showHudBanner("Vyvážení dronu vynulováno")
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
        viewModelScope.launch {
            trimRepository.setAltitudeHold(enabled)
            showHudBanner(if (enabled) "Držení výšky zapnuto" else "Držení výšky vypnuto")
        }
    }

    fun setHeadlessMode(enabled: Boolean) {
        viewModelScope.launch {
            trimRepository.setHeadlessMode(enabled)
            showHudBanner(
                if (enabled) "Kompasový režim zapnut (směr podle pilota)"
                else "Kompasový režim vypnut (směr podle předku dronu)"
            )
        }
    }

    fun setOpticalFlowEnabled(enabled: Boolean) {
        viewModelScope.launch {
            trimRepository.setOpticalFlowEnabled(enabled)
            if (!enabled) {
                opticalFlowStabilizer.reset()
                connectionManager.updateAutonomousOffsets(0, 0)
            }
            showHudBanner(
                if (enabled) "Držení pozice spodní kamerou zapnuto"
                else "Držení pozice spodní kamerou vypnuto"
            )
        }
    }

    fun setShowHudLabels(enabled: Boolean) {
        viewModelScope.launch { trimRepository.setShowHudLabels(enabled) }
    }

    fun setShowCrosshair(enabled: Boolean) {
        viewModelScope.launch { trimRepository.setShowCrosshair(enabled) }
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
