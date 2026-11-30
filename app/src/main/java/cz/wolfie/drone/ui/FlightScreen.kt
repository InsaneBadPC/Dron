// language: Kotlin, file: FlightScreen.kt, target: Android API 26+
package cz.wolfie.drone.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.wolfie.drone.BuildConfig
import cz.wolfie.drone.network.ActiveCamera
import cz.wolfie.drone.network.DroneLinkState
import cz.wolfie.drone.protocol.CooingDvGlProtocol
import cz.wolfie.drone.storage.FlightControlSettings
import cz.wolfie.drone.storage.FlightProfile
import cz.wolfie.drone.update.RemoteUpdateInfo
import cz.wolfie.drone.update.UpdateUiState
import cz.wolfie.drone.video.VideoStreamStats
import cz.wolfie.drone.vision.OpticalFlowTelemetry
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Composable
fun FlightScreen(viewModel: FlightViewModel) {
    val linkState by viewModel.linkState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val videoFrame by viewModel.videoFrame.collectAsState()
    val videoStats by viewModel.videoStats.collectAsState()
    val flowState by viewModel.opticalFlowState.collectAsState()
    val touchSticks by viewModel.touchSticks.collectAsState()
    val gamepadConnected by viewModel.gamepadConnected.collectAsState()
    val flightSeconds by viewModel.flightTimeSeconds.collectAsState()
    val flightRunning by viewModel.flightTimerRunning.collectAsState()
    val bannerMessage by viewModel.hudBannerMessage.collectAsState()
    val autoTrimActive by viewModel.autoTrimActive.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val updateDismissedVer by viewModel.updateDismissedVersion.collectAsState()

    var activeSettingsTab by remember { mutableStateOf<SettingsTab?>(null) }
    var showQuickTrimBar by remember { mutableStateOf(false) }

    val hasPendingUpdate = (updateState as? UpdateUiState.UpdateAvailable) != null ||
        updateState is UpdateUiState.Downloading ||
        updateState is UpdateUiState.ReadyToInstall ||
        updateState is UpdateUiState.AwaitingInstallPermission

    val showUpdateModal = when (val st = updateState) {
        is UpdateUiState.Idle -> false
        is UpdateUiState.UpdateAvailable -> st.info.versionCode != updateDismissedVer
        else -> true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CockpitColors.BgDeep)
    ) {
        // 1. Live Camera Feed + Avionics Reticle + Disconnected Onboarding Card
        CockpitVideoStage(
            frame = videoFrame,
            linkState = linkState,
            videoStats = videoStats,
            flowState = flowState,
            showCrosshair = settings.showCrosshair,
            onOpenWifiSettings = { viewModel.openSystemWifiSettings() },
            onOpenConnectionDetails = { activeSettingsTab = SettingsTab.CONNECTION },
            onOpenLegend = { activeSettingsTab = SettingsTab.LEGEND }
        )

        // 2. Top Cockpit Header Bar (Connection status, Emergency Stop, Flight Mode, Legend, Settings)
        TopCockpitBar(
            linkState = linkState,
            videoStats = videoStats,
            settings = settings,
            flightSeconds = flightSeconds,
            gamepadConnected = gamepadConnected,
            hasPendingUpdate = hasPendingUpdate,
            onOpenConnection = { activeSettingsTab = SettingsTab.CONNECTION },
            onEmergencyStop = { viewModel.triggerEmergencyStop() },
            onCycleProfile = {
                val next = if (settings.activeProfile == FlightProfile.INDOOR) {
                    FlightProfile.OUTDOOR
                } else {
                    FlightProfile.INDOOR
                }
                viewModel.selectProfile(next)
            },
            onResetTimer = { viewModel.resetFlightTimer() },
            onOpenUpdater = { viewModel.checkUpdatesManual() },
            onOpenLegend = { activeSettingsTab = SettingsTab.LEGEND },
            onOpenSettings = { activeSettingsTab = SettingsTab.FLIGHT },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp)
        )

        // 3. Critical Link-Loss Warning Banner (> 500 ms telemetry dropout)
        AnimatedVisibility(
            visible = linkState.telemetryWatchdogWarning,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(CockpitColors.DangerRed.copy(alpha = 0.94f))
                    .border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
                    .clickable { activeSettingsTab = SettingsTab.CONNECTION }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DroneIcons.DroneConnection(
                    connected = false,
                    warning = true,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Výpadek spojení s dronem (${linkState.lastTelemetryAgeMs} ms) — zkontroluj dosah a baterii",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 4. Transient Czech Status Toast (Takeoff, Calibration, Mode switches)
        AnimatedVisibility(
            visible = bannerMessage != null && !linkState.telemetryWatchdogWarning,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(CockpitColors.GlassSurfaceElevated)
                    .border(1.dp, CockpitColors.AmberAccent, RoundedCornerShape(9.dp))
                    .padding(horizontal = 15.dp, vertical = 6.dp)
            ) {
                Text(
                    text = bannerMessage.orEmpty(),
                    color = CockpitColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 5. Left Vertical Icon Rail (Takeoff/Land, Camera, Gyro Calibrate, Lights)
        LeftFlightActionRail(
            linkState = linkState,
            flightRunning = flightRunning,
            showLabels = settings.showHudLabels,
            onTakeoffLand = { viewModel.triggerTakeoffLand() },
            onSwitchCamera = { viewModel.toggleCamera() },
            onCalibrateGyro = { viewModel.triggerGyroCalibration() },
            onToggleLights = { viewModel.triggerLedToggle() },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp, top = 54.dp, bottom = 10.dp)
        )

        // 6. Right Vertical Icon Rail (Position Hold, Altitude Hold, Compass Mode, 360 Flip, Quick Trim)
        RightAssistActionRail(
            linkState = linkState,
            settings = settings,
            flowState = flowState,
            quickTrimOpen = showQuickTrimBar,
            onToggleOpticalFlow = { viewModel.setOpticalFlowEnabled(!settings.opticalFlowEnabled) },
            onToggleAltitudeHold = { viewModel.setAltitudeHold(!settings.altitudeHold) },
            onToggleHeadless = { viewModel.setHeadlessMode(!settings.headlessMode) },
            onFlip360 = { viewModel.triggerFlip360() },
            onToggleQuickTrim = { showQuickTrimBar = !showQuickTrimBar },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp, top = 54.dp, bottom = 10.dp)
        )

        // 7. Left Thumb Gimbal Joystick (Výška & Otáčení)
        AvionicsJoystickPad(
            caption = "Výška · Otáčení",
            isLeftStick = true,
            valueX = touchSticks.yaw,
            valueY = touchSticks.throttle,
            deadzone = settings.deadzone,
            accentColor = CockpitColors.AmberAccent,
            onMove = { x, y -> viewModel.updateLeftVirtualStick(yawX = x, throttleY = y) },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 78.dp, bottom = 10.dp)
        )

        // 8. Right Thumb Gimbal Joystick (Směr letu & Náklon)
        AvionicsJoystickPad(
            caption = "Směr · Náklon",
            isLeftStick = false,
            valueX = touchSticks.roll,
            valueY = touchSticks.pitch,
            deadzone = settings.deadzone,
            accentColor = CockpitColors.CyanTelemetry,
            onMove = { x, y -> viewModel.updateRightVirtualStick(rollX = x, pitchY = y) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 78.dp, bottom = 10.dp)
        )

        // 9. Compact Floating Quick-Trim Pod at Bottom Center (optional live hover tuning)
        AnimatedVisibility(
            visible = showQuickTrimBar,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
        ) {
            QuickHoverTrimPod(
                settings = settings,
                onRollDelta = { viewModel.adjustRollTrim(it) },
                onPitchDelta = { viewModel.adjustPitchTrim(it) },
                onOpenFullTrims = {
                    showQuickTrimBar = false
                    activeSettingsTab = SettingsTab.TRIMS
                },
                onClose = { showQuickTrimBar = false }
            )
        }

        // 10. Full Czech Settings, Connection Diagnostics & Legend Modal
        AnimatedVisibility(
            visible = activeSettingsTab != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            val currentTab = activeSettingsTab
            if (currentTab != null) {
                SettingsModal(
                    selectedTab = currentTab,
                    onSelectTab = { activeSettingsTab = it },
                    linkState = linkState,
                    videoStats = videoStats,
                    settings = settings,
                    gamepadConnected = gamepadConnected,
                    autoTrimActive = autoTrimActive,
                    hasPendingUpdate = hasPendingUpdate,
                    onReconnect = { viewModel.reconnectToDrone() },
                    onOpenWifiSettings = { viewModel.openSystemWifiSettings() },
                    onSelectProfile = { viewModel.selectProfile(it) },
                    onMaxPowerChange = { viewModel.setMaxPowerPercent(it) },
                    onExpoChange = { viewModel.setExpo(it) },
                    onDeadzoneChange = { viewModel.setDeadzone(it) },
                    onToggleAltitudeHold = { viewModel.setAltitudeHold(it) },
                    onToggleOpticalFlow = { viewModel.setOpticalFlowEnabled(it) },
                    onToggleHeadless = { viewModel.setHeadlessMode(it) },
                    onToggleHudLabels = { viewModel.setShowHudLabels(it) },
                    onToggleCrosshair = { viewModel.setShowCrosshair(it) },
                    onRollTrimDelta = { viewModel.adjustRollTrim(it) },
                    onPitchTrimDelta = { viewModel.adjustPitchTrim(it) },
                    onYawTrimDelta = { viewModel.adjustYawTrim(it) },
                    onAutoTrim = { viewModel.runAutoTrim3Seconds() },
                    onResetTrims = { viewModel.resetTrims() },
                    onCheckUpdates = { viewModel.checkUpdatesManual() },
                    onClose = { activeSettingsTab = null }
                )
            }
        }

        // 11. In-App OTA Update Overlay
        AnimatedVisibility(
            visible = showUpdateModal,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            InAppUpdateOverlay(
                state = updateState,
                onStartUpdate = { viewModel.startInAppUpdate(it) },
                onRetryInstall = { viewModel.retryInstallDownloadedApk() },
                onDismiss = { viewModel.dismissUpdateDialog() }
            )
        }
    }
}

@Composable
private fun CockpitVideoStage(
    frame: Bitmap?,
    linkState: DroneLinkState,
    videoStats: VideoStreamStats,
    flowState: OpticalFlowTelemetry,
    showCrosshair: Boolean,
    onOpenWifiSettings: () -> Unit,
    onOpenConnectionDetails: () -> Unit,
    onOpenLegend: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (frame != null && !frame.isRecycled) {
            val imageBitmap = remember(frame) { frame.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = "Živý obraz z kamery dronu",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Subtle atmospheric cockpit backdrop gradient when no camera stream yet
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF101A28),
                                CockpitColors.BgDeep
                            )
                        )
                    )
            )
        }

        // Subtle Avionics Center Reticle + Live Optical Flow Drift Vector
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f

            if (frame == null) {
                // Faint horizon reference lines
                drawLine(
                    color = CockpitColors.BorderSubtle.copy(alpha = 0.45f),
                    start = Offset(size.width * 0.28f, cy),
                    end = Offset(size.width * 0.72f, cy),
                    strokeWidth = 1f
                )
            }

            if (showCrosshair) {
                val r = 20.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.30f),
                    radius = r,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.4f)
                )
                // 4 horizon brackets
                drawLine(Color.White.copy(alpha = 0.50f), Offset(cx - r * 1.7f, cy), Offset(cx - r * 0.75f, cy), 1.6f, StrokeCap.Round)
                drawLine(Color.White.copy(alpha = 0.50f), Offset(cx + r * 0.75f, cy), Offset(cx + r * 1.7f, cy), 1.6f, StrokeCap.Round)
                drawLine(Color.White.copy(alpha = 0.50f), Offset(cx, cy - r * 1.5f), Offset(cx, cy - r * 0.75f), 1.6f, StrokeCap.Round)
                drawLine(Color.White.copy(alpha = 0.50f), Offset(cx, cy + r * 0.75f), Offset(cx, cy + r * 1.5f), 1.6f, StrokeCap.Round)
                drawCircle(color = CockpitColors.AmberAccent.copy(alpha = 0.8f), radius = 2.5f, center = Offset(cx, cy))
            }

            if (flowState.active) {
                val vx = (flowState.dxPixels * 14f).coerceIn(-85f, 85f)
                val vy = (flowState.dyPixels * 14f).coerceIn(-85f, 85f)
                drawLine(
                    color = CockpitColors.SignalOk,
                    start = Offset(cx, cy),
                    end = Offset(cx + vx, cy + vy),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = CockpitColors.SignalOk,
                    radius = 4.5f,
                    center = Offset(cx + vx, cy + vy)
                )
            }
        }

        // Camera Switching Overlay
        if (videoStats.switchingCamera) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x7706090E)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CockpitColors.GlassSurfaceElevated)
                        .border(1.dp, CockpitColors.CyanTelemetry, RoundedCornerShape(10.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DroneIcons.CameraSwitch(
                        isBottomCamera = linkState.activeCamera == ActiveCamera.BOTTOM,
                        tint = CockpitColors.CyanTelemetry,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Přepínám kameru…",
                        color = CockpitColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }
        } else if (frame == null) {
            // Compact center status card positioned in upper-center clear zone (never blocking joysticks)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 74.dp)
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CockpitColors.GlassSurface)
                        .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val statusTint = if (linkState.linkAlive) CockpitColors.SignalOk else CockpitColors.AmberAccent
                    DroneIcons.DroneConnection(
                        connected = linkState.linkAlive,
                        warning = linkState.telemetryWatchdogWarning,
                        tint = statusTint,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = when {
                            linkState.linkAlive -> "Spojeno s dronem · načítám obraz…"
                            linkState.wifiBound -> "Wi-Fi připojena · zapni dron"
                            else -> "Dron není připojen"
                        },
                        color = CockpitColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (linkState.linkAlive) {
                            videoStats.statusText
                        } else {
                            "Zapni dron a připoj telefon k jeho Wi-Fi síti."
                        },
                        color = CockpitColors.TextSecondary,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 15.sp
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (!linkState.wifiBound) {
                            MiniCenterChip(
                                text = "Nastavení Wi-Fi",
                                accent = CockpitColors.AmberAccent,
                                onClick = onOpenWifiSettings
                            )
                        } else {
                            MiniCenterChip(
                                text = "Stav spojení",
                                accent = CockpitColors.SignalOk,
                                onClick = onOpenConnectionDetails
                            )
                        }
                        MiniCenterChip(
                            text = "Legenda ikon",
                            accent = CockpitColors.CyanTelemetry,
                            onClick = onOpenLegend
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniCenterChip(
    text: String,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            color = CockpitColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun TopCockpitBar(
    linkState: DroneLinkState,
    videoStats: VideoStreamStats,
    settings: FlightControlSettings,
    flightSeconds: Long,
    gamepadConnected: Boolean,
    hasPendingUpdate: Boolean,
    onOpenConnection: () -> Unit,
    onEmergencyStop: () -> Unit,
    onCycleProfile: () -> Unit,
    onResetTimer: () -> Unit,
    onOpenUpdater: () -> Unit,
    onOpenLegend: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // LEFT POD: Clear Drone Connection Status + Camera Stream Status
        Row(
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(CockpitColors.GlassSurface)
                .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(11.dp))
                .clickable(onClick = onOpenConnection)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val connColor = when {
                linkState.telemetryWatchdogWarning -> CockpitColors.DangerBright
                linkState.linkAlive -> CockpitColors.SignalOk
                else -> CockpitColors.AmberAccent
            }
            DroneIcons.DroneConnection(
                connected = linkState.linkAlive,
                warning = linkState.telemetryWatchdogWarning,
                tint = connColor,
                modifier = Modifier.size(21.dp)
            )

            val connText = when {
                linkState.telemetryWatchdogWarning -> "Výpadek spojení!"
                linkState.linkAlive -> "Spojeno · ${linkState.linkQualityPercent} %"
                linkState.wifiBound -> "Čekám na dron…"
                else -> "Nepřipojeno"
            }

            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = connText,
                    color = if (linkState.linkAlive) CockpitColors.SignalOk else CockpitColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subText = if (videoStats.streaming) {
                    "${linkState.activeCamera.labelCs} · ${videoStats.fps} sn./s"
                } else {
                    "Klepni pro detail spojení"
                }
                Text(
                    text = subText,
                    color = CockpitColors.TextSecondary,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (gamepadConnected) {
                DroneIcons.Gamepad(
                    tint = CockpitColors.CyanTelemetry,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // CENTER SAFETY POD: Prominent Emergency Stop with custom octagon rotor-cut icon
        Row(
            modifier = Modifier
                .height(42.dp)
                .clip(CutCornerShape(9.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(CockpitColors.DangerBright, CockpitColors.DangerRed)
                    )
                )
                .border(1.5.dp, Color.White.copy(alpha = 0.55f), CutCornerShape(9.dp))
                .clickable(onClick = onEmergencyStop)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            DroneIcons.EmergencyStop(
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "STOP MOTORŮ",
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 12.sp,
                letterSpacing = 0.6.sp
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // RIGHT POD: Flight Profile, Stopwatch, Update Badge, Legend Icon, Settings Icon
        Row(
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(CockpitColors.GlassSurface)
                .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(11.dp))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            // Flight Mode Pill (Interiér / Venku)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(CockpitColors.CardSurface)
                    .clickable(onClick = onCycleProfile)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (settings.activeProfile == FlightProfile.INDOOR) {
                    DroneIcons.IndoorMode(tint = CockpitColors.AmberAccent, modifier = Modifier.size(15.dp))
                } else {
                    DroneIcons.OutdoorMode(tint = CockpitColors.AmberAccent, modifier = Modifier.size(15.dp))
                }
                Text(
                    text = "${settings.activeProfile.labelCs} ${settings.maxPowerPercent}%",
                    color = CockpitColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(7.dp))

            // Flight Timer
            val mins = flightSeconds / 60L
            val secs = flightSeconds % 60L
            Text(
                text = "%02d:%02d".format(mins, secs),
                color = if (flightSeconds >= 390L) CockpitColors.DangerBright else CockpitColors.SignalOk,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onResetTimer)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            if (hasPendingUpdate) {
                TopIconChip(
                    borderColor = CockpitColors.SignalOk,
                    bgColor = CockpitColors.SignalOkSoft,
                    onClick = onOpenUpdater
                ) {
                    DroneIcons.UpdateDownload(
                        tint = CockpitColors.SignalOk,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(5.dp))
            }

            // Quick Legend Button
            TopIconChip(
                borderColor = CockpitColors.BorderHighlight,
                bgColor = CockpitColors.CardSurface,
                onClick = onOpenLegend
            ) {
                DroneIcons.LegendBook(
                    tint = CockpitColors.CyanTelemetry,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(5.dp))

            // Main Settings Menu Button
            TopIconChip(
                borderColor = CockpitColors.AmberAccent.copy(alpha = 0.8f),
                bgColor = CockpitColors.CardSurfaceActive,
                onClick = onOpenSettings
            ) {
                DroneIcons.SettingsSliders(
                    tint = CockpitColors.AmberAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun TopIconChip(
    borderColor: Color,
    bgColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun LeftFlightActionRail(
    linkState: DroneLinkState,
    flightRunning: Boolean,
    showLabels: Boolean,
    onTakeoffLand: () -> Unit,
    onSwitchCamera: () -> Unit,
    onCalibrateGyro: () -> Unit,
    onToggleLights: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTakeoffPulse = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_TAKEOFF_LAND) != 0
    val isCalibrating = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_CALIBRATE) != 0
    val isLedPulse = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_LIGHT_TOGGLE) != 0
    val isBottomCam = linkState.activeCamera == ActiveCamera.BOTTOM

    Column(
        modifier = modifier
            .width(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(CockpitColors.GlassSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(vertical = 6.dp, horizontal = 5.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CockpitIconAction(
            caption = if (flightRunning) "Přistát" else "Vzlet",
            showLabel = showLabels,
            active = flightRunning || isTakeoffPulse,
            activeColor = CockpitColors.SignalOk,
            onClick = onTakeoffLand
        ) { tint ->
            DroneIcons.TakeoffLand(
                isFlying = flightRunning,
                tint = tint,
                modifier = Modifier.size(23.dp)
            )
        }

        CockpitIconAction(
            caption = if (isBottomCam) "Spodní" else "Přední",
            showLabel = showLabels,
            active = isBottomCam,
            activeColor = CockpitColors.CyanTelemetry,
            onClick = onSwitchCamera
        ) { tint ->
            DroneIcons.CameraSwitch(
                isBottomCamera = isBottomCam,
                tint = tint,
                modifier = Modifier.size(23.dp)
            )
        }

        CockpitIconAction(
            caption = "Rovina",
            showLabel = showLabels,
            active = isCalibrating,
            activeColor = CockpitColors.AmberAccent,
            onClick = onCalibrateGyro
        ) { tint ->
            DroneIcons.GyroCalibrate(
                tint = tint,
                modifier = Modifier.size(23.dp)
            )
        }

        CockpitIconAction(
            caption = "Světla",
            showLabel = showLabels,
            active = isLedPulse,
            activeColor = CockpitColors.AmberAccent,
            onClick = onToggleLights
        ) { tint ->
            DroneIcons.DroneLights(
                tint = tint,
                modifier = Modifier.size(23.dp)
            )
        }
    }
}

@Composable
private fun RightAssistActionRail(
    linkState: DroneLinkState,
    settings: FlightControlSettings,
    flowState: OpticalFlowTelemetry,
    quickTrimOpen: Boolean,
    onToggleOpticalFlow: () -> Unit,
    onToggleAltitudeHold: () -> Unit,
    onToggleHeadless: () -> Unit,
    onFlip360: () -> Unit,
    onToggleQuickTrim: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isFlipActive = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_FLIP_360) != 0
    val hasNonZeroTrim = settings.rollTrim != 0 || settings.pitchTrim != 0 || settings.yawTrim != 0

    Column(
        modifier = modifier
            .width(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(CockpitColors.GlassSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(vertical = 6.dp, horizontal = 5.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        CockpitIconAction(
            caption = "Pozice",
            showLabel = settings.showHudLabels,
            active = settings.opticalFlowEnabled,
            activeColor = if (flowState.active) CockpitColors.SignalOk else CockpitColors.CyanTelemetry,
            onClick = onToggleOpticalFlow
        ) { tint ->
            DroneIcons.PositionHoldFlow(
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }

        CockpitIconAction(
            caption = "Výška",
            showLabel = settings.showHudLabels,
            active = settings.altitudeHold,
            activeColor = CockpitColors.SignalOk,
            onClick = onToggleAltitudeHold
        ) { tint ->
            DroneIcons.AltitudeHold(
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }

        CockpitIconAction(
            caption = "Směr",
            showLabel = settings.showHudLabels,
            active = settings.headlessMode,
            activeColor = CockpitColors.AmberAccent,
            onClick = onToggleHeadless
        ) { tint ->
            DroneIcons.CompassHeadless(
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }

        CockpitIconAction(
            caption = "Přemet",
            showLabel = settings.showHudLabels,
            active = isFlipActive,
            activeColor = CockpitColors.AmberAccent,
            onClick = onFlip360
        ) { tint ->
            DroneIcons.AcroFlip360(
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }

        CockpitIconAction(
            caption = "Vyvážit",
            showLabel = settings.showHudLabels,
            active = quickTrimOpen || hasNonZeroTrim,
            activeColor = CockpitColors.CyanTelemetry,
            onClick = onToggleQuickTrim
        ) { tint ->
            DroneIcons.TrimCrosshair(
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun CockpitIconAction(
    caption: String,
    showLabel: Boolean,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val bg = if (active) activeColor.copy(alpha = 0.20f) else CockpitColors.CardSurface.copy(alpha = 0.85f)
    val border = if (active) activeColor else CockpitColors.BorderSubtle
    val iconColor = if (active) activeColor else CockpitColors.TextPrimary
    val captionColor = if (active) activeColor else CockpitColors.TextSecondary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = if (showLabel) 5.dp else 8.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        icon(iconColor)
        if (showLabel) {
            Text(
                text = caption,
                color = captionColor,
                fontSize = 9.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AvionicsJoystickPad(
    caption: String,
    isLeftStick: Boolean,
    valueX: Float,
    valueY: Float,
    deadzone: Float,
    accentColor: Color,
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(168.dp)
                .onSizeChanged { boxSize = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pointerId = down.id

                        fun dispatchPosition(pos: Offset) {
                            val w = boxSize.width.toFloat().coerceAtLeast(1f)
                            val h = boxSize.height.toFloat().coerceAtLeast(1f)
                            val cx = w * 0.5f
                            val cy = h * 0.5f
                            val maxRadius = (minOf(w, h) * 0.42f).coerceAtLeast(1f)

                            var dx = (pos.x - cx) / maxRadius
                            var dy = (cy - pos.y) / maxRadius
                            val mag = hypot(dx, dy)
                            if (mag > 1f) {
                                dx /= mag
                                dy /= mag
                            }
                            onMove(dx.coerceIn(-1f, 1f), dy.coerceIn(-1f, 1f))
                        }

                        dispatchPosition(down.position)
                        down.consume()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId }
                            if (change == null || !change.pressed) {
                                onMove(0f, 0f)
                                break
                            }
                            dispatchPosition(change.position)
                            change.consume()
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val maxR = minOf(size.width, size.height) * 0.45f
                val deflected = hypot(valueX, valueY) > deadzone

                // 1. Translucent multi-stop radial gimbal bowl
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x990D1520),
                            Color(0xCC080C12)
                        ),
                        center = Offset(cx, cy),
                        radius = maxR
                    ),
                    radius = maxR,
                    center = Offset(cx, cy)
                )

                // 2. Outer precision bezel ring
                drawCircle(
                    color = if (deflected) accentColor.copy(alpha = 0.85f) else CockpitColors.BorderHighlight,
                    radius = maxR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.2f)
                )

                // 3. 24 radial degree ticks around perimeter
                for (i in 0 until 24) {
                    val angleRad = (i * 15.0) * PI / 180.0
                    val isCardinal = i % 6 == 0
                    val innerR = if (isCardinal) maxR * 0.86f else maxR * 0.91f
                    val outerR = maxR * 0.97f
                    drawLine(
                        color = if (isCardinal) {
                            accentColor.copy(alpha = 0.70f)
                        } else {
                            CockpitColors.BorderSubtle.copy(alpha = 0.85f)
                        },
                        start = Offset(
                            cx + (innerR * cos(angleRad)).toFloat(),
                            cy + (innerR * sin(angleRad)).toFloat()
                        ),
                        end = Offset(
                            cx + (outerR * cos(angleRad)).toFloat(),
                            cy + (outerR * sin(angleRad)).toFloat()
                        ),
                        strokeWidth = if (isCardinal) 2f else 1.2f,
                        cap = StrokeCap.Round
                    )
                }

                // 4. Subtle directional chevrons inside ring
                val chevDist = maxR * 0.74f
                val chevSize = 4.5.dp.toPx()
                val hintCol = CockpitColors.TextMuted.copy(alpha = 0.65f)
                // Top chevron
                val topPath = Path().apply {
                    moveTo(cx - chevSize, cy - chevDist + chevSize * 0.7f)
                    lineTo(cx, cy - chevDist - chevSize * 0.4f)
                    lineTo(cx + chevSize, cy - chevDist + chevSize * 0.7f)
                }
                drawPath(topPath, hintCol, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
                // Bottom chevron
                val botPath = Path().apply {
                    moveTo(cx - chevSize, cy + chevDist - chevSize * 0.7f)
                    lineTo(cx, cy + chevDist + chevSize * 0.4f)
                    lineTo(cx + chevSize, cy + chevDist - chevSize * 0.7f)
                }
                drawPath(botPath, hintCol, style = Stroke(width = 1.8f, cap = StrokeCap.Round))

                if (isLeftStick) {
                    // Curved yaw arcs left/right
                    drawArc(
                        color = hintCol,
                        startAngle = 160f,
                        sweepAngle = 40f,
                        useCenter = false,
                        topLeft = Offset(cx - chevDist, cy - chevDist),
                        size = androidx.compose.ui.geometry.Size(chevDist * 2f, chevDist * 2f),
                        style = Stroke(width = 1.8f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = hintCol,
                        startAngle = -20f,
                        sweepAngle = 40f,
                        useCenter = false,
                        topLeft = Offset(cx - chevDist, cy - chevDist),
                        size = androidx.compose.ui.geometry.Size(chevDist * 2f, chevDist * 2f),
                        style = Stroke(width = 1.8f, cap = StrokeCap.Round)
                    )
                } else {
                    // Left/right roll chevrons
                    val leftPath = Path().apply {
                        moveTo(cx - chevDist + chevSize * 0.7f, cy - chevSize)
                        lineTo(cx - chevDist - chevSize * 0.4f, cy)
                        lineTo(cx - chevDist + chevSize * 0.7f, cy + chevSize)
                    }
                    drawPath(leftPath, hintCol, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
                    val rightPath = Path().apply {
                        moveTo(cx + chevDist - chevSize * 0.7f, cy - chevSize)
                        lineTo(cx + chevDist + chevSize * 0.4f, cy)
                        lineTo(cx + chevDist - chevSize * 0.7f, cy + chevSize)
                    }
                    drawPath(rightPath, hintCol, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
                }

                // 5. Deadzone ring + fine center crosshair
                val dzRadius = maxR * deadzone.coerceIn(0.04f, 0.30f)
                drawCircle(
                    color = CockpitColors.BorderHighlight.copy(alpha = 0.55f),
                    radius = dzRadius,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = 1.2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
                    )
                )
                drawLine(
                    color = CockpitColors.BorderSubtle.copy(alpha = 0.55f),
                    start = Offset(cx - maxR * 0.55f, cy),
                    end = Offset(cx + maxR * 0.55f, cy),
                    strokeWidth = 1f
                )
                drawLine(
                    color = CockpitColors.BorderSubtle.copy(alpha = 0.55f),
                    start = Offset(cx, cy - maxR * 0.55f),
                    end = Offset(cx, cy + maxR * 0.55f),
                    strokeWidth = 1f
                )

                // 6. Active vector stem + 3-layer tactile thumbstick knob
                val knobX = cx + valueX * (maxR * 0.84f)
                val knobY = cy - valueY * (maxR * 0.84f)
                if (deflected) {
                    drawLine(
                        color = accentColor.copy(alpha = 0.85f),
                        start = Offset(cx, cy),
                        end = Offset(knobX, knobY),
                        strokeWidth = 3.2f,
                        cap = StrokeCap.Round
                    )
                }

                // Soft halo
                drawCircle(
                    color = accentColor.copy(alpha = if (deflected) 0.30f else 0.14f),
                    radius = 24.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
                // Dark machined cap
                drawCircle(
                    color = Color(0xFF141E2B),
                    radius = 18.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
                // Crisp outer ring on thumb cap
                drawCircle(
                    color = accentColor,
                    radius = 18.dp.toPx(),
                    center = Offset(knobX, knobY),
                    style = Stroke(width = 2.4f)
                )
                // Inner grip core
                drawCircle(
                    color = accentColor.copy(alpha = 0.85f),
                    radius = 6.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
            }
        }

        Text(
            text = caption,
            color = CockpitColors.TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun QuickHoverTrimPod(
    settings: FlightControlSettings,
    onRollDelta: (Int) -> Unit,
    onPitchDelta: (Int) -> Unit,
    onOpenFullTrims: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(236.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(CockpitColors.GlassSurfaceElevated)
            .border(1.dp, CockpitColors.CyanTelemetry.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Rychlé vyvážení letu",
                color = CockpitColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Více…",
                    color = CockpitColors.CyanTelemetry,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onOpenFullTrims)
                )
                Text(
                    text = "✕",
                    color = CockpitColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onClose)
                )
            }
        }

        QuickTrimMiniRow(
            label = "Do stran",
            value = settings.rollTrim,
            leftSymbol = "◄",
            rightSymbol = "►",
            onLeft = { onRollDelta(-1) },
            onRight = { onRollDelta(+1) }
        )
        QuickTrimMiniRow(
            label = "Vpřed/vzad",
            value = settings.pitchTrim,
            leftSymbol = "▼",
            rightSymbol = "▲",
            onLeft = { onPitchDelta(-1) },
            onRight = { onPitchDelta(+1) }
        )
    }
}

@Composable
private fun QuickTrimMiniRow(
    label: String,
    value: Int,
    leftSymbol: String,
    rightSymbol: String,
    onLeft: () -> Unit,
    onRight: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = CockpitColors.TextSecondary,
            fontSize = 11.sp,
            modifier = Modifier.width(74.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CockpitColors.CardSurfaceActive)
                    .border(1.dp, CockpitColors.BorderHighlight, RoundedCornerShape(6.dp))
                    .clickable(onClick = onLeft),
                contentAlignment = Alignment.Center
            ) {
                Text(text = leftSymbol, color = CockpitColors.TextPrimary, fontSize = 11.sp)
            }
            Text(
                text = "%+d".format(value),
                color = if (value == 0) CockpitColors.TextPrimary else CockpitColors.AmberAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(34.dp)
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CockpitColors.CardSurfaceActive)
                    .border(1.dp, CockpitColors.BorderHighlight, RoundedCornerShape(6.dp))
                    .clickable(onClick = onRight),
                contentAlignment = Alignment.Center
            ) {
                Text(text = rightSymbol, color = CockpitColors.TextPrimary, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun InAppUpdateOverlay(
    state: UpdateUiState,
    onStartUpdate: (RemoteUpdateInfo) -> Unit,
    onRetryInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC004070B))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = CockpitColors.GlassSurfaceElevated,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.5.dp, CockpitColors.AmberAccent),
            modifier = Modifier
                .width(420.dp)
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (state) {
                    is UpdateUiState.Checking -> {
                        Text(
                            text = "Kontroluji dostupnost aktualizace…",
                            color = CockpitColors.AmberAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        LinearProgressIndicator(
                            color = CockpitColors.AmberAccent,
                            trackColor = CockpitColors.BorderSubtle,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Ověřuji nejnovější vydání na GitHubu (${BuildConfig.GITHUB_REPO})…",
                            color = CockpitColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    is UpdateUiState.UpdateAvailable -> {
                        Text(
                            text = "Je dostupná nová verze aplikace",
                            color = CockpitColors.SignalOk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Nainstalováno: ${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})\n" +
                                "Nová verze: ${state.info.versionName} (#${state.info.versionCode})",
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                        if (state.info.notes.isNotBlank()) {
                            Text(
                                text = state.info.notes,
                                color = CockpitColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DialogButton(
                                label = "Později",
                                primary = false,
                                accent = CockpitColors.BorderHighlight,
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            )
                            DialogButton(
                                label = "Stáhnout a nainstalovat",
                                primary = true,
                                accent = CockpitColors.SignalOk,
                                onClick = { onStartUpdate(state.info) },
                                modifier = Modifier.weight(1.6f)
                            )
                        }
                    }

                    is UpdateUiState.Downloading -> {
                        Text(
                            text = "Stahuji aktualizaci ${state.info.versionName}…",
                            color = CockpitColors.AmberAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                                color = CockpitColors.SignalOk,
                                trackColor = CockpitColors.BorderSubtle,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val dlMb = state.downloadedBytes / (1024f * 1024f)
                            val totMb = state.totalBytes / (1024f * 1024f)
                            Text(
                                text = "${state.progressPercent} %  (%.2f / %.2f MB) · kontrola integrity".format(dlMb, totMb),
                                color = CockpitColors.TextPrimary,
                                fontSize = 12.sp
                            )
                        } else {
                            LinearProgressIndicator(
                                color = CockpitColors.SignalOk,
                                trackColor = CockpitColors.BorderSubtle,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    is UpdateUiState.AwaitingInstallPermission -> {
                        Text(
                            text = "Povol instalaci aktualizace",
                            color = CockpitColors.AmberAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Balíček ${state.info.versionName} je stažen a ověřen. Povol v systému instalaci pro Wolfie Drone a pokračuj.",
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        DialogButton(
                            label = "Povolit a nainstalovat",
                            primary = true,
                            accent = CockpitColors.SignalOk,
                            onClick = onRetryInstall,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        Text(
                            text = "Aktualizace připravena k instalaci",
                            color = CockpitColors.SignalOk,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Verze ${state.info.versionName} (#${state.info.versionCode}) je připravena.",
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DialogButton(
                                label = "Zavřít",
                                primary = false,
                                accent = CockpitColors.BorderHighlight,
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            )
                            DialogButton(
                                label = "Spustit instalaci",
                                primary = true,
                                accent = CockpitColors.SignalOk,
                                onClick = onRetryInstall,
                                modifier = Modifier.weight(1.5f)
                            )
                        }
                    }

                    is UpdateUiState.UpToDate -> {
                        Text(
                            text = "Aplikace je aktuální",
                            color = CockpitColors.SignalOk,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Používáš nejnovější verzi ${state.currentVersionName} (#${state.currentVersionCode}).",
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp
                        )
                        DialogButton(
                            label = "Hotovo",
                            primary = false,
                            accent = CockpitColors.AmberAccent,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is UpdateUiState.Error -> {
                        Text(
                            text = "Upozornění aktualizace",
                            color = CockpitColors.DangerBright,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = state.message,
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        DialogButton(
                            label = "Zavřít",
                            primary = false,
                            accent = CockpitColors.AmberAccent,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is UpdateUiState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
private fun DialogButton(
    label: String,
    primary: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (primary) accent.copy(alpha = 0.22f) else CockpitColors.CardSurface)
            .border(1.dp, if (primary) accent else CockpitColors.BorderHighlight, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (primary) accent else CockpitColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}
