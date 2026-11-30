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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import kotlin.math.hypot
import kotlin.math.roundToInt

// Strict tactical HUD palette per specification
private val HudBackground = Color(0xFF070A0D)
private val HudPanelBg = Color(0xD80B1016)
private val HudBorderSubtle = Color(0xFF23303D)
private val CopperAccent = Color(0xFFC6784E)
private val CopperDim = Color(0x66C6784E)
private val SignalGreen = Color(0xFF19E66B)
private val CrimsonEmergency = Color(0xFFDC1E32)
private val CrimsonBright = Color(0xFFFF2A40)
private val HudTextPrimary = Color(0xFFEAF0F6)
private val HudTextMuted = Color(0xFF8A99A8)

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
    val bannerMessage by viewModel.hudBannerMessage.collectAsState()
    val autoTrimActive by viewModel.autoTrimActive.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val updateDismissedVer by viewModel.updateDismissedVersion.collectAsState()

    var showTrimPanel by remember { mutableStateOf(false) }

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
            .background(HudBackground)
    ) {
        // 1. Fullscreen low-latency MJPEG video layer + tactical reticle
        FullscreenVideoBackdrop(
            frame = videoFrame,
            videoStats = videoStats,
            flowState = flowState
        )

        // 2. Top OSD Telemetry Bar + Prominent Crimson EMERGENCY STOP
        TopOsdTelemetryBar(
            linkState = linkState,
            videoStats = videoStats,
            flowState = flowState,
            settings = settings,
            flightSeconds = flightSeconds,
            gamepadConnected = gamepadConnected,
            trimPanelOpen = showTrimPanel,
            hasPendingUpdate = hasPendingUpdate,
            onEmergencyStop = { viewModel.triggerEmergencyStop() },
            onToggleTrimPanel = { showTrimPanel = !showTrimPanel },
            onOpenUpdater = { viewModel.checkUpdatesManual() },
            onResetTimer = { viewModel.resetFlightTimer() },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )

        // Watchdog Link Loss Critical Warning Banner (> 500 ms telemetry dropout)
        AnimatedVisibility(
            visible = linkState.telemetryWatchdogWarning,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp)
        ) {
            Box(
                modifier = Modifier
                    .background(CrimsonEmergency.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 16.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "VAROVÁNÍ: VÝPADEK TELEMETRIE >500 ms (${linkState.lastTelemetryAgeMs} ms) — AUTONOMNÍ KOREKCE ODPOJENY",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Transient Action Banner (Calibration, Camera Switch, Takeoff, Auto-Trim)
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
                    .background(HudPanelBg, RoundedCornerShape(4.dp))
                    .border(1.dp, CopperAccent, RoundedCornerShape(4.dp))
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            ) {
                Text(
                    text = bannerMessage.orEmpty(),
                    color = CopperAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // 3. Dual Virtual Spring-Return Joysticks + Center Flight Action Deck
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp, top = 64.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            // Left Stick: Throttle (Y) + Yaw (X)
            VirtualJoystickPad(
                title = "THR / YAW",
                valueX = touchSticks.yaw,
                valueY = touchSticks.throttle,
                deadzone = settings.deadzone,
                hexReadout = "T:%02X Y:%02X".format(linkState.txThrottle, linkState.txYaw),
                onMove = { x, y -> viewModel.updateLeftVirtualStick(yawX = x, throttleY = y) },
                modifier = Modifier.size(196.dp)
            )

            // Center Deck: Takeoff/Land, Calibration, Camera Switch, Optical Flow, Modes
            CenterTacticalDeck(
                linkState = linkState,
                settings = settings,
                onTakeoffLand = { viewModel.triggerTakeoffLand() },
                onCalibrateGyro = { viewModel.triggerGyroCalibration() },
                onSwitchCamera = { viewModel.toggleCamera() },
                onToggleOpticalFlow = { viewModel.setOpticalFlowEnabled(!settings.opticalFlowEnabled) },
                onFlip360 = { viewModel.triggerFlip360() },
                onToggleLed = { viewModel.triggerLedToggle() },
                onToggleHeadless = { viewModel.setHeadlessMode(!settings.headlessMode) },
                onToggleAltHold = { viewModel.setAltitudeHold(!settings.altitudeHold) },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
            )

            // Right Stick: Pitch (Y) + Roll (X)
            VirtualJoystickPad(
                title = "PIT / ROL",
                valueX = touchSticks.roll,
                valueY = touchSticks.pitch,
                deadzone = settings.deadzone,
                hexReadout = "P:%02X R:%02X".format(linkState.txPitch, linkState.txRoll),
                onMove = { x, y -> viewModel.updateRightVirtualStick(rollX = x, pitchY = y) },
                modifier = Modifier.size(196.dp)
            )
        }

        // 4. Trim, Profile & Curve Tuning Drawer Overlay
        AnimatedVisibility(
            visible = showTrimPanel,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 54.dp, end = 12.dp, bottom = 12.dp)
        ) {
            TrimAndProfilePanel(
                settings = settings,
                autoTrimActive = autoTrimActive,
                onSelectProfile = { viewModel.selectProfile(it) },
                onRollTrimDelta = { viewModel.adjustRollTrim(it) },
                onPitchTrimDelta = { viewModel.adjustPitchTrim(it) },
                onYawTrimDelta = { viewModel.adjustYawTrim(it) },
                onResetTrims = { viewModel.resetTrims() },
                onAutoTrim = { viewModel.runAutoTrim3Seconds() },
                onExpoChange = { viewModel.setExpo(it) },
                onDeadzoneChange = { viewModel.setDeadzone(it) },
                onMaxPowerChange = { viewModel.setMaxPowerPercent(it) },
                onCheckUpdates = {
                    showTrimPanel = false
                    viewModel.checkUpdatesManual()
                },
                onClose = { showTrimPanel = false }
            )
        }

        // 5. In-App OTA Update Modal Dialog (direct download & installation)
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
private fun FullscreenVideoBackdrop(
    frame: Bitmap?,
    videoStats: VideoStreamStats,
    flowState: OpticalFlowTelemetry
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (frame != null && !frame.isRecycled) {
            val imageBitmap = remember(frame) { frame.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = "Živý obraz dronu",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Tactical crosshair + Optical Flow velocity vector overlay
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f

            if (frame == null) {
                // Subtle grid when awaiting stream on bench
                val step = 48.dp.toPx()
                var x = step
                while (x < size.width) {
                    drawLine(
                        color = Color(0x14C6784E),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f
                    )
                    x += step
                }
                var y = step
                while (y < size.height) {
                    drawLine(
                        color = Color(0x14C6784E),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f
                    )
                    y += step
                }
            }

            // Center HUD reticle
            val r = 22.dp.toPx()
            drawCircle(
                color = CopperAccent.copy(alpha = 0.55f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 1.5f)
            )
            drawLine(
                color = CopperAccent.copy(alpha = 0.7f),
                start = Offset(cx - r * 1.6f, cy),
                end = Offset(cx - r * 0.6f, cy),
                strokeWidth = 1.5f
            )
            drawLine(
                color = CopperAccent.copy(alpha = 0.7f),
                start = Offset(cx + r * 0.6f, cy),
                end = Offset(cx + r * 1.6f, cy),
                strokeWidth = 1.5f
            )
            drawLine(
                color = CopperAccent.copy(alpha = 0.7f),
                start = Offset(cx, cy - r * 1.6f),
                end = Offset(cx, cy - r * 0.6f),
                strokeWidth = 1.5f
            )
            drawLine(
                color = CopperAccent.copy(alpha = 0.7f),
                start = Offset(cx, cy + r * 0.6f),
                end = Offset(cx, cy + r * 1.6f),
                strokeWidth = 1.5f
            )

            // Live Optical Flow displacement vector arrow
            if (flowState.active) {
                val vx = (flowState.dxPixels * 14f).coerceIn(-90f, 90f)
                val vy = (flowState.dyPixels * 14f).coerceIn(-90f, 90f)
                drawLine(
                    color = SignalGreen,
                    start = Offset(cx, cy),
                    end = Offset(cx + vx, cy + vy),
                    strokeWidth = 3f
                )
                drawCircle(
                    color = SignalGreen,
                    radius = 4f,
                    center = Offset(cx + vx, cy + vy)
                )
            }
        }

        // Camera Switching Hold-Last-Frame Overlay
        if (videoStats.switchingCamera) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88070A0D)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .background(HudPanelBg, RoundedCornerShape(6.dp))
                        .border(1.dp, CopperAccent, RoundedCornerShape(6.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "PŘEPÍNÁM KAMERU…",
                        color = CopperAccent,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        } else if (frame == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "RTSP 192.168.1.1:7070/webcam · ${videoStats.statusText}",
                    color = HudTextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun TopOsdTelemetryBar(
    linkState: DroneLinkState,
    videoStats: VideoStreamStats,
    flowState: OpticalFlowTelemetry,
    settings: FlightControlSettings,
    flightSeconds: Long,
    gamepadConnected: Boolean,
    trimPanelOpen: Boolean,
    hasPendingUpdate: Boolean,
    onEmergencyStop: () -> Unit,
    onToggleTrimPanel: () -> Unit,
    onOpenUpdater: () -> Unit,
    onResetTimer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left OSD Telemetry Cluster
        Row(
            modifier = Modifier
                .weight(1f)
                .background(HudPanelBg, RoundedCornerShape(6.dp))
                .border(1.dp, HudBorderSubtle, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val dotColor = when {
                linkState.telemetryWatchdogWarning -> CrimsonBright
                linkState.linkAlive -> SignalGreen
                else -> CopperAccent
            }
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            val linkLabel = when {
                linkState.telemetryWatchdogWarning -> "LINK LOST"
                linkState.linkAlive -> "LINK ${linkState.linkQualityPercent}% · ${linkState.boardSignature}"
                linkState.wifiBound -> "WIFI OK · ČEKÁM 7099"
                else -> "HLEDÁM AP 192.168.1.1"
            }
            Text(
                text = linkLabel,
                color = if (linkState.linkAlive) SignalGreen else HudTextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )

            Text(
                text = "VID:${videoStats.fps}fps L:${videoStats.rtpPacketsLost}",
                color = HudTextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )

            if (flowState.active || flowState.pilotLockedOut) {
                Text(
                    text = if (flowState.pilotLockedOut) {
                        "FLOW:LOCK600"
                    } else {
                        "FLOW:${flowState.rollCorrection}/${flowState.pitchCorrection}"
                    },
                    color = if (flowState.active) SignalGreen else CopperAccent,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (gamepadConnected) {
                Text(
                    text = "PAD",
                    color = CopperAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Unmissable Center Crimson EMERGENCY STOP Button
        Button(
            onClick = onEmergencyStop,
            colors = ButtonDefaults.buttonColors(
                containerColor = CrimsonEmergency,
                contentColor = Color.White
            ),
            shape = CutCornerShape(8.dp),
            border = BorderStroke(2.dp, CrimsonBright),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            modifier = Modifier.height(42.dp)
        ) {
            Text(
                text = "EMERGENCY STOP",
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                letterSpacing = 1.sp
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Right OSD Telemetry Cluster (Trims, Profile, Flight Timer, Trim Drawer Button)
        Row(
            modifier = Modifier
                .weight(1f)
                .background(HudPanelBg, RoundedCornerShape(6.dp))
                .border(1.dp, HudBorderSubtle, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = "${settings.activeProfile.labelCs.uppercase()} ${settings.maxPowerPercent}%",
                color = CopperAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "TR R:%+d P:%+d Y:%+d".format(
                    settings.rollTrim,
                    settings.pitchTrim,
                    settings.yawTrim
                ),
                color = HudTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.width(8.dp))
            val mins = flightSeconds / 60L
            val secs = flightSeconds % 60L
            Text(
                text = "%02d:%02d".format(mins, secs),
                color = if (flightSeconds >= 390L) CrimsonBright else SignalGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable { onResetTimer() }
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (hasPendingUpdate) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(SignalGreen.copy(alpha = 0.22f))
                        .border(1.dp, SignalGreen, RoundedCornerShape(4.dp))
                        .clickable { onOpenUpdater() }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "UPD ↑",
                        color = SignalGreen,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (trimPanelOpen) CopperAccent else Color(0xFF16202B))
                    .border(1.dp, CopperAccent, RoundedCornerShape(4.dp))
                    .clickable { onToggleTrimPanel() }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "TRIMY",
                    color = if (trimPanelOpen) HudBackground else CopperAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun VirtualJoystickPad(
    title: String,
    valueX: Float,
    valueY: Float,
    deadzone: Float,
    hexReadout: String,
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "$title  [$hexReadout]",
            color = HudTextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = modifier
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
                            var dy = (cy - pos.y) / maxRadius // Up is +1.0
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
                                // Immediate spring-return to neutral center (0x80)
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
                val maxR = minOf(size.width, size.height) * 0.44f

                // Outer ring
                drawCircle(
                    color = Color(0x66070A0D),
                    radius = maxR,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = CopperAccent.copy(alpha = 0.70f),
                    radius = maxR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2f)
                )

                // Deadzone ring
                val dzRadius = maxR * deadzone.coerceIn(0.02f, 0.35f)
                drawCircle(
                    color = HudBorderSubtle,
                    radius = dzRadius,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = 1.2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                )

                // Axis crosshairs
                drawLine(
                    color = HudBorderSubtle,
                    start = Offset(cx - maxR, cy),
                    end = Offset(cx + maxR, cy),
                    strokeWidth = 1f
                )
                drawLine(
                    color = HudBorderSubtle,
                    start = Offset(cx, cy - maxR),
                    end = Offset(cx, cy + maxR),
                    strokeWidth = 1f
                )

                // Active stick vector & thumb puck
                val knobX = cx + valueX * (maxR * 0.88f)
                val knobY = cy - valueY * (maxR * 0.88f)
                drawLine(
                    color = CopperAccent,
                    start = Offset(cx, cy),
                    end = Offset(knobX, knobY),
                    strokeWidth = 3f
                )
                drawCircle(
                    color = CopperDim,
                    radius = 24.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
                drawCircle(
                    color = CopperAccent,
                    radius = 16.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
            }
        }
    }
}

@Composable
private fun CenterTacticalDeck(
    linkState: DroneLinkState,
    settings: FlightControlSettings,
    onTakeoffLand: () -> Unit,
    onCalibrateGyro: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleOpticalFlow: () -> Unit,
    onFlip360: () -> Unit,
    onToggleLed: () -> Unit,
    onToggleHeadless: () -> Unit,
    onToggleAltHold: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isCalibrating = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_CALIBRATE) != 0
    val isTakeoffActive = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_TAKEOFF_LAND) != 0

    Column(
        modifier = modifier
            .background(HudPanelBg, RoundedCornerShape(8.dp))
            .border(1.dp, HudBorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Primary Row: Takeoff/Land + Camera Switch + Gyro Calibrate
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HudCommandButton(
                label = "VZLET / PŘISTÁT",
                active = isTakeoffActive,
                activeColor = SignalGreen,
                onClick = onTakeoffLand,
                modifier = Modifier.weight(1.15f)
            )
            HudCommandButton(
                label = if (linkState.activeCamera == ActiveCamera.FRONT) "KAM: PŘEDNÍ" else "KAM: SPODNÍ",
                active = linkState.activeCamera == ActiveCamera.BOTTOM,
                activeColor = CopperAccent,
                onClick = onSwitchCamera,
                modifier = Modifier.weight(1f)
            )
            HudCommandButton(
                label = if (isCalibrating) "KALIBRUJI…" else "KALIBRACE",
                active = isCalibrating,
                activeColor = CopperAccent,
                onClick = onCalibrateGyro,
                modifier = Modifier.weight(0.95f)
            )
        }

        // Secondary Row: Optical Flow, Altitude Hold, Headless, 360 Flip, LED
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            HudCommandButton(
                label = "OPT-FLOW",
                active = settings.opticalFlowEnabled,
                activeColor = SignalGreen,
                onClick = onToggleOpticalFlow,
                modifier = Modifier.weight(1.1f)
            )
            HudCommandButton(
                label = "ALT HOLD",
                active = settings.altitudeHold,
                activeColor = SignalGreen,
                onClick = onToggleAltHold,
                modifier = Modifier.weight(1f)
            )
            HudCommandButton(
                label = "HEADLESS",
                active = settings.headlessMode,
                activeColor = CopperAccent,
                onClick = onToggleHeadless,
                modifier = Modifier.weight(1f)
            )
            HudCommandButton(
                label = "360°",
                active = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_FLIP_360) != 0,
                activeColor = CopperAccent,
                onClick = onFlip360,
                modifier = Modifier.weight(0.75f)
            )
            HudCommandButton(
                label = "LED",
                active = (linkState.activeFlags1 and CooingDvGlProtocol.FLAG1_LIGHT_TOGGLE) != 0,
                activeColor = CopperAccent,
                onClick = onToggleLed,
                modifier = Modifier.weight(0.7f)
            )
        }
    }
}

@Composable
private fun HudCommandButton(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) activeColor.copy(alpha = 0.24f) else Color(0xFF101720)
    val border = if (active) activeColor else CopperAccent.copy(alpha = 0.55f)
    val textCol = if (active) activeColor else HudTextPrimary

    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textCol,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun TrimAndProfilePanel(
    settings: FlightControlSettings,
    autoTrimActive: Boolean,
    onSelectProfile: (FlightProfile) -> Unit,
    onRollTrimDelta: (Int) -> Unit,
    onPitchTrimDelta: (Int) -> Unit,
    onYawTrimDelta: (Int) -> Unit,
    onResetTrims: () -> Unit,
    onAutoTrim: () -> Unit,
    onExpoChange: (Float) -> Unit,
    onDeadzoneChange: (Float) -> Unit,
    onMaxPowerChange: (Int) -> Unit,
    onCheckUpdates: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        color = Color(0xF20A0F15),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, CopperAccent),
        modifier = Modifier
            .width(308.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TRIMY & LETOVÉ KŘIVKY (ULOŽENO)",
                    color = CopperAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "ZAVŘÍT ✕",
                    color = HudTextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable { onClose() }
                )
            }

            // Profile switcher (Interiér / Venku)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FlightProfile.entries.forEach { profile ->
                    HudCommandButton(
                        label = "PROFIL: ${profile.labelCs.uppercase()}",
                        active = settings.activeProfile == profile,
                        activeColor = CopperAccent,
                        onClick = { onSelectProfile(profile) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            TrimAxisRow("ROLL TRIM", settings.rollTrim, onRollTrimDelta)
            TrimAxisRow("PITCH TRIM", settings.pitchTrim, onPitchTrimDelta)
            TrimAxisRow("YAW TRIM", settings.yawTrim, onYawTrimDelta)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HudCommandButton(
                    label = if (autoTrimActive) "MĚŘÍM 3s…" else "AUTO-TRIM (3s)",
                    active = autoTrimActive,
                    activeColor = SignalGreen,
                    onClick = onAutoTrim,
                    modifier = Modifier.weight(1f)
                )
                HudCommandButton(
                    label = "NULOVAT TRIMY",
                    active = false,
                    activeColor = CopperAccent,
                    onClick = onResetTrims,
                    modifier = Modifier.weight(1f)
                )
            }

            // Max Power (10..100%)
            Text(
                text = "MAX VÝKON: ${settings.maxPowerPercent} %",
                color = HudTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Slider(
                value = settings.maxPowerPercent.toFloat(),
                onValueChange = { onMaxPowerChange(it.roundToInt()) },
                valueRange = 10f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = CopperAccent,
                    activeTrackColor = CopperAccent,
                    inactiveTrackColor = HudBorderSubtle
                ),
                modifier = Modifier.height(24.dp)
            )

            // Cubic Expo (0..100%)
            Text(
                text = "EXPO KŘIVKA: ${(settings.expo * 100).roundToInt()} %",
                color = HudTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Slider(
                value = settings.expo,
                onValueChange = onExpoChange,
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = CopperAccent,
                    activeTrackColor = CopperAccent,
                    inactiveTrackColor = HudBorderSubtle
                ),
                modifier = Modifier.height(24.dp)
            )

            // Deadzone (0..25%)
            Text(
                text = "DEADZONE: ${(settings.deadzone * 100).roundToInt()} %",
                color = HudTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Slider(
                value = settings.deadzone,
                onValueChange = onDeadzoneChange,
                valueRange = 0f..0.25f,
                colors = SliderDefaults.colors(
                    thumbColor = CopperAccent,
                    activeTrackColor = CopperAccent,
                    inactiveTrackColor = HudBorderSubtle
                ),
                modifier = Modifier.height(24.dp)
            )

            Spacer(modifier = Modifier.height(4.dp))
            HudCommandButton(
                label = "OVĚŘIT AKTUALIZACI (v${BuildConfig.VERSION_NAME} #${BuildConfig.VERSION_CODE})",
                active = false,
                activeColor = SignalGreen,
                onClick = onCheckUpdates,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun TrimAxisRow(
    label: String,
    value: Int,
    onDelta: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF101720), RoundedCornerShape(5.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = HudTextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(84.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallStepBtn("-5") { onDelta(-5) }
            SmallStepBtn("-1") { onDelta(-1) }
            Text(
                text = "%+03d".format(value),
                color = if (value == 0) HudTextPrimary else CopperAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(42.dp)
            )
            SmallStepBtn("+1") { onDelta(+1) }
            SmallStepBtn("+5") { onDelta(+5) }
        }
    }
}

@Composable
private fun SmallStepBtn(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF1A2533))
            .border(1.dp, CopperAccent.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = HudTextPrimary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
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
            .background(Color(0xB8070A0D))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xFA0B1016),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.5.dp, CopperAccent),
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
                            text = "KONTROLA AKTUALIZACE…",
                            color = CopperAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        LinearProgressIndicator(
                            color = CopperAccent,
                            trackColor = HudBorderSubtle,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Dotazuji GitHub Releases (${BuildConfig.GITHUB_REPO})…",
                            color = HudTextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    is UpdateUiState.UpdateAvailable -> {
                        Text(
                            text = "DOSTUPNÁ AKTUALIZACE APLIKACE",
                            color = SignalGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Nainstalováno: v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})\n" +
                                "Nová verze:    v${state.info.versionName} (#${state.info.versionCode})",
                            color = HudTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        if (state.info.notes.isNotBlank()) {
                            Text(
                                text = state.info.notes,
                                color = HudTextMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HudCommandButton(
                                label = "POZDĚJI",
                                active = false,
                                activeColor = CopperAccent,
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            )
                            HudCommandButton(
                                label = "AKTUALIZOVAT V APLIKACI",
                                active = true,
                                activeColor = SignalGreen,
                                onClick = { onStartUpdate(state.info) },
                                modifier = Modifier.weight(1.6f)
                            )
                        }
                    }

                    is UpdateUiState.Downloading -> {
                        Text(
                            text = "STAHUJI AKTUALIZACI v${state.info.versionName}…",
                            color = CopperAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                                color = SignalGreen,
                                trackColor = HudBorderSubtle,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val dlMb = state.downloadedBytes / (1024f * 1024f)
                            val totMb = state.totalBytes / (1024f * 1024f)
                            Text(
                                text = "${state.progressPercent} %  (%.2f / %.2f MB) · SHA-256 kontrola".format(dlMb, totMb),
                                color = HudTextPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            LinearProgressIndicator(
                                color = SignalGreen,
                                trackColor = HudBorderSubtle,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    is UpdateUiState.AwaitingInstallPermission -> {
                        Text(
                            text = "POVOL INSTALACI Z TÉTO APLIKACE",
                            color = CopperAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "APK v${state.info.versionName} je staženo a ověřeno. Povol instalaci neznámých aplikací pro Wolfie Drone a pokračuj.",
                            color = HudTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        HudCommandButton(
                            label = "POVOLIT A NAINSTALOVAT",
                            active = true,
                            activeColor = SignalGreen,
                            onClick = onRetryInstall,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        Text(
                            text = "AKTUALIZACE PŘIPRAVENA K INSTALACI",
                            color = SignalGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Balíček v${state.info.versionName} (#${state.info.versionCode}) je stažen a kryptograficky ověřen.",
                            color = HudTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HudCommandButton(
                                label = "ZAVŘÍT",
                                active = false,
                                activeColor = CopperAccent,
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            )
                            HudCommandButton(
                                label = "SPUSTIT INSTALACI",
                                active = true,
                                activeColor = SignalGreen,
                                onClick = onRetryInstall,
                                modifier = Modifier.weight(1.5f)
                            )
                        }
                    }

                    is UpdateUiState.UpToDate -> {
                        Text(
                            text = "APLIKACE JE AKTUÁLNÍ",
                            color = SignalGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Běží nejnovější sestavení v${state.currentVersionName} (#${state.currentVersionCode}).",
                            color = HudTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        HudCommandButton(
                            label = "OK",
                            active = false,
                            activeColor = CopperAccent,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is UpdateUiState.Error -> {
                        Text(
                            text = "UPOZORNĚNÍ AKTUALIZACE",
                            color = CrimsonBright,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = state.message,
                            color = HudTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        HudCommandButton(
                            label = "ZAVŘÍT",
                            active = false,
                            activeColor = CopperAccent,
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
