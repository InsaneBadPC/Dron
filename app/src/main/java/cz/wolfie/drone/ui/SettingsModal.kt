// language: Kotlin, file: SettingsModal.kt, target: Android API 26+
package cz.wolfie.drone.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.wolfie.drone.BuildConfig
import cz.wolfie.drone.network.DroneLinkState
import cz.wolfie.drone.storage.FlightControlSettings
import cz.wolfie.drone.storage.FlightProfile
import cz.wolfie.drone.video.VideoStreamStats
import kotlin.math.roundToInt

enum class SettingsTab(val titleCs: String) {
    CONNECTION("Spojení s dronem"),
    FLIGHT("Ovládání a let"),
    TRIMS("Vyvážení dronu"),
    LEGEND("Legenda ovládání"),
    UPDATES("Aktualizace")
}

@Composable
fun SettingsModal(
    selectedTab: SettingsTab,
    onSelectTab: (SettingsTab) -> Unit,
    linkState: DroneLinkState,
    videoStats: VideoStreamStats,
    settings: FlightControlSettings,
    gamepadConnected: Boolean,
    autoTrimActive: Boolean,
    hasPendingUpdate: Boolean,
    onReconnect: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onSelectProfile: (FlightProfile) -> Unit,
    onMaxPowerChange: (Int) -> Unit,
    onExpoChange: (Float) -> Unit,
    onDeadzoneChange: (Float) -> Unit,
    onToggleAltitudeHold: (Boolean) -> Unit,
    onToggleOpticalFlow: (Boolean) -> Unit,
    onToggleHeadless: (Boolean) -> Unit,
    onToggleHudLabels: (Boolean) -> Unit,
    onToggleCrosshair: (Boolean) -> Unit,
    onRollTrimDelta: (Int) -> Unit,
    onPitchTrimDelta: (Int) -> Unit,
    onYawTrimDelta: (Int) -> Unit,
    onAutoTrim: () -> Unit,
    onResetTrims: () -> Unit,
    onCheckUpdates: () -> Unit,
    onClose: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC804070B))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = CockpitColors.GlassSurfaceElevated,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, CockpitColors.BorderHighlight),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.90f)
                .clickable(enabled = false) {}
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                // Left Navigation Rail
                Column(
                    modifier = Modifier
                        .width(208.dp)
                        .fillMaxHeight()
                        .background(Color(0xFF0A1018))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            DroneIcons.SettingsSliders(
                                tint = CockpitColors.AmberAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Nastavení",
                                color = CockpitColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        SidebarTabItem(
                            title = SettingsTab.CONNECTION.titleCs,
                            selected = selectedTab == SettingsTab.CONNECTION,
                            badgeColor = when {
                                linkState.telemetryWatchdogWarning -> CockpitColors.DangerBright
                                linkState.linkAlive -> CockpitColors.SignalOk
                                else -> CockpitColors.AmberAccent
                            },
                            icon = { col ->
                                DroneIcons.DroneConnection(
                                    connected = linkState.linkAlive,
                                    warning = linkState.telemetryWatchdogWarning,
                                    tint = col,
                                    modifier = Modifier.size(19.dp)
                                )
                            },
                            onClick = { onSelectTab(SettingsTab.CONNECTION) }
                        )

                        SidebarTabItem(
                            title = SettingsTab.FLIGHT.titleCs,
                            selected = selectedTab == SettingsTab.FLIGHT,
                            icon = { col ->
                                DroneIcons.SettingsSliders(tint = col, modifier = Modifier.size(19.dp))
                            },
                            onClick = { onSelectTab(SettingsTab.FLIGHT) }
                        )

                        SidebarTabItem(
                            title = SettingsTab.TRIMS.titleCs,
                            selected = selectedTab == SettingsTab.TRIMS,
                            icon = { col ->
                                DroneIcons.TrimCrosshair(tint = col, modifier = Modifier.size(19.dp))
                            },
                            onClick = { onSelectTab(SettingsTab.TRIMS) }
                        )

                        SidebarTabItem(
                            title = SettingsTab.LEGEND.titleCs,
                            selected = selectedTab == SettingsTab.LEGEND,
                            icon = { col ->
                                DroneIcons.LegendBook(tint = col, modifier = Modifier.size(19.dp))
                            },
                            onClick = { onSelectTab(SettingsTab.LEGEND) }
                        )

                        SidebarTabItem(
                            title = SettingsTab.UPDATES.titleCs,
                            selected = selectedTab == SettingsTab.UPDATES,
                            badgeColor = if (hasPendingUpdate) CockpitColors.SignalOk else null,
                            icon = { col ->
                                DroneIcons.UpdateDownload(tint = col, modifier = Modifier.size(19.dp))
                            },
                            onClick = { onSelectTab(SettingsTab.UPDATES) }
                        )
                    }

                    // Bottom Close Button inside Sidebar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CockpitColors.CardSurface)
                            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .clickable(onClick = onClose)
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Zpět do kokpitu",
                            color = CockpitColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Vertical Divider
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(CockpitColors.BorderSubtle)
                )

                // Right Content Area
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    // Header row with quick close X
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedTab.titleCs,
                            color = CockpitColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(CockpitColors.CardSurface)
                                .border(1.dp, CockpitColors.BorderSubtle, CircleShape)
                                .clickable(onClick = onClose),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "✕",
                                color = CockpitColors.TextSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (selectedTab) {
                            SettingsTab.CONNECTION -> ConnectionTabContent(
                                linkState = linkState,
                                videoStats = videoStats,
                                gamepadConnected = gamepadConnected,
                                onOpenWifiSettings = onOpenWifiSettings,
                                onReconnect = onReconnect
                            )

                            SettingsTab.FLIGHT -> FlightTabContent(
                                settings = settings,
                                onSelectProfile = onSelectProfile,
                                onMaxPowerChange = onMaxPowerChange,
                                onExpoChange = onExpoChange,
                                onDeadzoneChange = onDeadzoneChange,
                                onToggleAltitudeHold = onToggleAltitudeHold,
                                onToggleOpticalFlow = onToggleOpticalFlow,
                                onToggleHeadless = onToggleHeadless,
                                onToggleHudLabels = onToggleHudLabels,
                                onToggleCrosshair = onToggleCrosshair
                            )

                            SettingsTab.TRIMS -> TrimsTabContent(
                                settings = settings,
                                autoTrimActive = autoTrimActive,
                                onRollTrimDelta = onRollTrimDelta,
                                onPitchTrimDelta = onPitchTrimDelta,
                                onYawTrimDelta = onYawTrimDelta,
                                onAutoTrim = onAutoTrim,
                                onResetTrims = onResetTrims
                            )

                            SettingsTab.LEGEND -> LegendTabContent()

                            SettingsTab.UPDATES -> UpdatesTabContent(
                                hasPendingUpdate = hasPendingUpdate,
                                onCheckUpdates = {
                                    onClose()
                                    onCheckUpdates()
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarTabItem(
    title: String,
    selected: Boolean,
    badgeColor: Color? = null,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val bg = if (selected) CockpitColors.CardSurfaceActive else Color.Transparent
    val borderCol = if (selected) CockpitColors.AmberAccent else Color.Transparent
    val contentCol = if (selected) CockpitColors.AmberAccent else CockpitColors.TextSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            icon(contentCol)
            Text(
                text = title,
                color = if (selected) CockpitColors.TextPrimary else CockpitColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
        if (badgeColor != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
            )
        }
    }
}

@Composable
private fun ConnectionTabContent(
    linkState: DroneLinkState,
    videoStats: VideoStreamStats,
    gamepadConnected: Boolean,
    onOpenWifiSettings: () -> Unit,
    onReconnect: () -> Unit
) {
    val statusAccent = when {
        linkState.telemetryWatchdogWarning -> CockpitColors.DangerBright
        linkState.linkAlive -> CockpitColors.SignalOk
        else -> CockpitColors.AmberAccent
    }
    val headline = when {
        linkState.telemetryWatchdogWarning -> "Spojení s dronem bylo přerušeno!"
        linkState.linkAlive -> "Spojeno s dronem — připraveno k letu"
        linkState.wifiBound -> "Wi-Fi připojena · čekám na odezvu dronu"
        else -> "Dron není připojen"
    }
    val subline = when {
        linkState.telemetryWatchdogWarning ->
            "Dron neodpověděl déle než 0,5 sekundy (${linkState.lastTelemetryAgeMs} ms). Zkontroluj zapnutí dronu, nabití baterie a dosah Wi-Fi."
        linkState.linkAlive ->
            "Obousměrná komunikace s dronem běží plynule. Síla spojení ${linkState.linkQualityPercent} %, rozpoznaná deska ${linkState.boardSignature}."
        linkState.wifiBound ->
            "Telefon je připojen k lokální Wi-Fi bez internetu, ale dron z adresy 192.168.1.1 zatím neposílá data. Ujisti se, že je zapnutý a jsi na správné Wi-Fi síti."
        else ->
            "1. Zapni dron (rozblikají se jeho světla).\n2. Otevři Wi-Fi v telefonu a připoj se k Wi-Fi síti dronu (bez internetu).\n3. Vrať se sem — aplikace se spojí automaticky."
    }

    // Prominent Hero Connection Card
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        statusAccent.copy(alpha = 0.18f),
                        CockpitColors.CardSurface
                    )
                )
            )
            .border(1.dp, statusAccent.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(statusAccent.copy(alpha = 0.16f))
                    .border(1.dp, statusAccent.copy(alpha = 0.6f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                DroneIcons.DroneConnection(
                    connected = linkState.linkAlive,
                    warning = linkState.telemetryWatchdogWarning,
                    tint = statusAccent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    color = CockpitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subline,
                    color = CockpitColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionPillButton(
                text = "Nastavení Wi-Fi telefonu",
                primary = !linkState.wifiBound,
                accent = CockpitColors.AmberAccent,
                onClick = onOpenWifiSettings,
                modifier = Modifier.weight(1f)
            )
            ActionPillButton(
                text = "Znovu navázat spojení",
                primary = linkState.wifiBound && !linkState.linkAlive,
                accent = CockpitColors.SignalOk,
                onClick = onReconnect,
                modifier = Modifier.weight(1f)
            )
        }
    }

    // Detailed Checklist Cards
    ConnectionCheckRow(
        title = "Wi-Fi síť dronu (192.168.1.1)",
        value = if (linkState.wifiBound) "Připojeno k lokální Wi-Fi" else "Nepřipojeno k Wi-Fi dronu",
        ok = linkState.wifiBound
    )
    ConnectionCheckRow(
        title = "Řídicí linka a telemetrie (port 7099)",
        value = if (linkState.linkAlive) {
            "Spojeno · kvalita ${linkState.linkQualityPercent} % · přijato ${linkState.rxTelemetryCount} zpráv"
        } else {
            "Čekám na odpověď z dronu (odesláno ${linkState.txPacketsCount} paketů)"
        },
        ok = linkState.linkAlive
    )
    ConnectionCheckRow(
        title = "Živý obraz z kamery (${linkState.activeCamera.labelCs})",
        value = if (videoStats.streaming) {
            "Běží živě · ${videoStats.width}×${videoStats.height} · ${videoStats.fps} sn./s"
        } else {
            videoStats.statusText
        },
        ok = videoStats.streaming
    )
    ConnectionCheckRow(
        title = "Fyzický herní ovladač (Bluetooth / USB)",
        value = if (gamepadConnected) "Připojen a aktivní" else "Nepřipojen — aktivní dotykové páčky na displeji",
        ok = gamepadConnected,
        neutralWhenFalse = true
    )
}

@Composable
private fun ConnectionCheckRow(
    title: String,
    value: String,
    ok: Boolean,
    neutralWhenFalse: Boolean = false
) {
    val dotCol = when {
        ok -> CockpitColors.SignalOk
        neutralWhenFalse -> CockpitColors.TextMuted
        else -> CockpitColors.AmberAccent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotCol)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = CockpitColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = value,
                color = CockpitColors.TextSecondary,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun FlightTabContent(
    settings: FlightControlSettings,
    onSelectProfile: (FlightProfile) -> Unit,
    onMaxPowerChange: (Int) -> Unit,
    onExpoChange: (Float) -> Unit,
    onDeadzoneChange: (Float) -> Unit,
    onToggleAltitudeHold: (Boolean) -> Unit,
    onToggleOpticalFlow: (Boolean) -> Unit,
    onToggleHeadless: (Boolean) -> Unit,
    onToggleHudLabels: (Boolean) -> Unit,
    onToggleCrosshair: (Boolean) -> Unit
) {
    Text(
        text = "Prostředí a letový režim",
        color = CockpitColors.AmberAccent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ProfileChoiceCard(
            title = "Interiér (Doma)",
            subtitle = "Klidnější reakce a nižší výkon (60 %) pro bezpečný let v místnosti.",
            selected = settings.activeProfile == FlightProfile.INDOOR,
            icon = { col -> DroneIcons.IndoorMode(tint = col, modifier = Modifier.size(22.dp)) },
            onClick = { onSelectProfile(FlightProfile.INDOOR) },
            modifier = Modifier.weight(1f)
        )
        ProfileChoiceCard(
            title = "Venku",
            subtitle = "Plný výkon (100 %) a ostřejší náklon dronu proti větru.",
            selected = settings.activeProfile == FlightProfile.OUTDOOR,
            icon = { col -> DroneIcons.OutdoorMode(tint = col, modifier = Modifier.size(22.dp)) },
            onClick = { onSelectProfile(FlightProfile.OUTDOOR) },
            modifier = Modifier.weight(1f)
        )
    }

    // Sliders Card
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LabeledSliderRow(
            title = "Maximální výkon a rychlost letu",
            valueBadge = "${settings.maxPowerPercent} %",
            description = "Omezuje maximální náklon a rychlost dronu. Pro učení v bytě nech 40–60 %.",
            value = settings.maxPowerPercent.toFloat(),
            range = 10f..100f,
            onValueChange = { onMaxPowerChange(it.roundToInt()) }
        )

        LabeledSliderRow(
            title = "Jemnost pák kolem středu",
            valueBadge = "${(settings.expo * 100).roundToInt()} %",
            description = "Vyšší procento zjemní citlivost uprostřed páky, takže dron necuká při drobném pohybu palce.",
            value = settings.expo,
            range = 0f..1f,
            onValueChange = onExpoChange
        )

        LabeledSliderRow(
            title = "Mrtvá zóna pák uprostřed",
            valueBadge = "${(settings.deadzone * 100).roundToInt()} %",
            description = "Malá oblast v úplném středu páky, která odfiltruje nechtěné chvění prstu.",
            value = settings.deadzone,
            range = 0f..0.25f,
            onValueChange = onDeadzoneChange
        )
    }

    Text(
        text = "Letoví asistenti a zobrazení kokpitu",
        color = CockpitColors.AmberAccent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold
    )

    SettingToggleRow(
        title = "Automatické držení výšky",
        description = "Dron si sám hlídá výšku pomocí barometru, když pustíš levou páku na střed.",
        checked = settings.altitudeHold,
        onCheckedChange = onToggleAltitudeHold
    )
    SettingToggleRow(
        title = "Držení pozice spodní kamerou",
        description = "Sleduje podlahu spodní kamerou a automaticky brzdí nechtěné ujíždění do stran.",
        checked = settings.opticalFlowEnabled,
        onCheckedChange = onToggleOpticalFlow
    )
    SettingToggleRow(
        title = "Kompasový (bezhlavý) režim",
        description = "Směr letu se řídí podle postoje pilota místo toho, kam zrovna míří předek dronu.",
        checked = settings.headlessMode,
        onCheckedChange = onToggleHeadless
    )
    SettingToggleRow(
        title = "Krátké české popisky pod ikonami",
        description = "Zobrazuje pod ikonami na hlavní obrazovce stručný jednoslovný název funkce.",
        checked = settings.showHudLabels,
        onCheckedChange = onToggleHudLabels
    )
    SettingToggleRow(
        title = "Středový zaměřovač na obraze kamery",
        description = "Vykresluje jemný orientační kříž a šipku optického posunu uprostřed videa.",
        checked = settings.showCrosshair,
        onCheckedChange = onToggleCrosshair
    )
}

@Composable
private fun ProfileChoiceCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val border = if (selected) CockpitColors.AmberAccent else CockpitColors.BorderSubtle
    val bg = if (selected) CockpitColors.CardSurfaceActive else CockpitColors.CardSurface
    val iconTint = if (selected) CockpitColors.AmberAccent else CockpitColors.TextSecondary

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.5.dp, border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            icon(iconTint)
            Text(
                text = title,
                color = CockpitColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = subtitle,
            color = CockpitColors.TextSecondary,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}

@Composable
private fun LabeledSliderRow(
    title: String,
    valueBadge: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = CockpitColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = valueBadge,
                color = CockpitColors.AmberAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        Text(
            text = description,
            color = CockpitColors.TextMuted,
            fontSize = 11.sp
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = CockpitColors.AmberAccent,
                activeTrackColor = CockpitColors.AmberAccent,
                inactiveTrackColor = CockpitColors.BorderSubtle
            ),
            modifier = Modifier.height(28.dp)
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = CockpitColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                color = CockpitColors.TextSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CockpitColors.BgDeep,
                checkedTrackColor = CockpitColors.SignalOk,
                uncheckedThumbColor = CockpitColors.TextSecondary,
                uncheckedTrackColor = CockpitColors.BgDeep,
                uncheckedBorderColor = CockpitColors.BorderHighlight
            )
        )
    }
}

@Composable
private fun TrimsTabContent(
    settings: FlightControlSettings,
    autoTrimActive: Boolean,
    onRollTrimDelta: (Int) -> Unit,
    onPitchTrimDelta: (Int) -> Unit,
    onYawTrimDelta: (Int) -> Unit,
    onAutoTrim: () -> Unit,
    onResetTrims: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Text(
            text = "Ujíždí dron po vzletu sám jedním směrem, i když nedržíš páčky? Klikáním na tlačítka níže ho jemně vyvážíš proti směru ujíždění. Hodnoty zůstávají uložené v paměti pro režim ${settings.activeProfile.labelCs}.",
            color = CockpitColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }

    TrimControlCard(
        title = "Vyvážení do stran (náklon vlevo / vpravo)",
        hintLeft = "◄ Doleva",
        hintRight = "Doprava ►",
        value = settings.rollTrim,
        onDelta = onRollTrimDelta
    )

    TrimControlCard(
        title = "Vyvážení vpřed a vzad",
        hintLeft = "▼ Dozadu",
        hintRight = "Dopředu ▲",
        value = settings.pitchTrim,
        onDelta = onPitchTrimDelta
    )

    TrimControlCard(
        title = "Vyvážení otáčení kolem vlastní osy",
        hintLeft = "↺ Vlevo",
        hintRight = "Vpravo ↻",
        value = settings.yawTrim,
        onDelta = onYawTrimDelta
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ActionPillButton(
            text = if (autoTrimActive) "Měřím vyvážení (3 s)…" else "Automatické vyvážení kamerou (3 s)",
            primary = true,
            accent = CockpitColors.SignalOk,
            onClick = onAutoTrim,
            modifier = Modifier.weight(1.3f)
        )
        ActionPillButton(
            text = "Vynulovat vyvážení na 0",
            primary = false,
            accent = CockpitColors.AmberAccent,
            onClick = onResetTrims,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TrimControlCard(
    title: String,
    hintLeft: String,
    hintRight: String,
    value: Int,
    onDelta: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            color = CockpitColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StepChipButton("$hintLeft -5") { onDelta(-5) }
                StepChipButton("-1") { onDelta(-1) }
            }
            Text(
                text = "%+d".format(value),
                color = if (value == 0) CockpitColors.TextPrimary else CockpitColors.AmberAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(56.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StepChipButton("+1") { onDelta(+1) }
                StepChipButton("+5 $hintRight") { onDelta(+5) }
            }
        }
    }
}

@Composable
private fun StepChipButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(CockpitColors.CardSurfaceActive)
            .border(1.dp, CockpitColors.BorderHighlight, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = CockpitColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun LegendTabContent() {
    Text(
        text = "Přehled všech ikon a ovládacích prvků v aplikaci. Každá položka vysvětluje, co daná ikona dělá a kdy ji při letu použít.",
        color = CockpitColors.TextSecondary,
        fontSize = 12.sp,
        lineHeight = 17.sp
    )

    LegendSectionHeader("1. Virtuální páčky na displeji")

    LegendEntryCard(
        title = "Levá páka — Výška a otáčení",
        badge = "Levá strana displeje",
        description = "Pohybem nahoru dron stoupá, pohybem dolů klesá. Pohybem doleva a doprava se dron otáčí na místě kolem své svislé osy (mění směr, kam se dívá přední kamera).",
        icon = {
            DroneIcons.JoystickSymbol(
                isLeftStick = true,
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Pravá páka — Směr letu a náklon",
        badge = "Pravá strana displeje",
        description = "Pohybem nahoru dron letí dopředu, dolů couvá dozadu. Pohybem doleva a doprava se nakloní a letí bokem do strany. Po puštění prstu se páka sama vrátí na střed a dron zabrzdí.",
        icon = {
            DroneIcons.JoystickSymbol(
                isLeftStick = false,
                tint = CockpitColors.CyanTelemetry,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendSectionHeader("2. Ikony na horní liště")

    LegendEntryCard(
        title = "Stav spojení s dronem",
        badge = "Vlevo nahoře (klikací)",
        description = "Zelená ikona znamená aktivní spojení s dronem. Oranžová znamená čekání na Wi-Fi dronu a červená výpadek signálu. Klepnutím na ni otevřeš detail spojení a nastavení Wi-Fi.",
        icon = {
            DroneIcons.DroneConnection(
                connected = true,
                warning = false,
                tint = CockpitColors.SignalOk,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Nouzové zastavení motorů (STOP)",
        badge = "Uprostřed nahoře",
        description = "Okamžitě natvrdo vypne všechny čtyři motory dronu. Používej výhradně v nouzi při hrozící srážce s člověkem, zvířetem nebo překážkou — dron ihned spadne z výšky.",
        icon = {
            DroneIcons.EmergencyStop(
                tint = CockpitColors.DangerBright,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Nastavení a Legenda",
        badge = "Vpravo nahoře",
        description = "Otevře toto menu s přehledem připojení k dronu, volbou režimu Interiér/Venku, citlivostí pák, vyvážením a touto legendou.",
        icon = {
            DroneIcons.SettingsSliders(
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(24.dp)
            )
        }
    )

    LegendSectionHeader("3. Levý panel — Vzlet, kamera a příprava")

    LegendEntryCard(
        title = "Automatický vzlet / Přistání",
        badge = "Ikona: Vzlet · Přistát",
        description = "Když je dron na zemi, klepnutím sám vzlétne a ustálí se ve vzduchu. Během letu stejným tlačítkem dron plynule klesne na zem a vypne motory.",
        icon = {
            DroneIcons.TakeoffLand(
                isFlying = false,
                tint = CockpitColors.SignalOk,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Přepnutí kamery (Přední / Spodní)",
        badge = "Ikona: Kamera",
        description = "Přepíná živý přenos mezi přední kamerou (pohled před dron) a spodní kamerou mířící kolmo pod dron. Spodní kamera je zároveň nutná pro automatické držení pozice nad podlahou.",
        icon = {
            DroneIcons.CameraSwitch(
                isBottomCamera = false,
                tint = CockpitColors.CyanTelemetry,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Kalibrace rovnováhy (Gyroskop)",
        badge = "Ikona: Rovnováha",
        description = "Před prvním vzletem nebo po tvrdším nárazu polož dron na vodorovnou podlahu a klepni na tuto ikonu. Během 2 sekund si dron srovná vnitřní senzory roviny, aby neujížděl.",
        icon = {
            DroneIcons.GyroCalibrate(
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Osvětlení dronu (Světla)",
        badge = "Ikona: Světla",
        description = "Zapíná nebo vypíná orientační diody na těle dronu pro lepší viditelnost v šeru.",
        icon = {
            DroneIcons.DroneLights(
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendSectionHeader("4. Pravý panel — Stabilizace a letové režimy")

    LegendEntryCard(
        title = "Držení pozice spodní kamerou",
        badge = "Ikona: Pozice",
        description = "Dron vyhodnocuje pohyb podlahy ze spodní kamery a automaticky vyrovnává nechtěné plavání do stran. Nejlépe funguje se zapnutou spodní kamerou nad osvětleným povrchem se vzorem (koberec, dlažba, parkety).",
        icon = {
            DroneIcons.PositionHoldFlow(
                tint = CockpitColors.SignalOk,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Automatické držení výšky",
        badge = "Ikona: Výška",
        description = "Udržuje stálou letovou výšku podle tlaku vzduchu. Doporučeno nechat trvale zapnuté — po puštění levé páky dron nepadá ani nestoupá ke stropu.",
        icon = {
            DroneIcons.AltitudeHold(
                tint = CockpitColors.SignalOk,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Kompasový (bezhlavý) režim",
        badge = "Ikona: Směr",
        description = "Usnadňuje orientaci, když se dron ve vzduchu otočí: směr dopředu/dozadu/do stran se řídí podle toho, jak jsi stál při vzletu, bez ohledu na to, kam zrovna míří čumák dronu.",
        icon = {
            DroneIcons.CompassHeadless(
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Akrobatický přemet 360°",
        badge = "Ikona: Přemet",
        description = "Po klepnutí na ikonu vychyl pravou páku do strany, kam má dron udělat přemet ve vzduchu. Zkoušej jen v dostatečné výšce a s volným prostorem kolem dronu.",
        icon = {
            DroneIcons.AcroFlip360(
                tint = CockpitColors.AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendEntryCard(
        title = "Rychlé vyvážení (Trimy)",
        badge = "Ikona: Vyvážit",
        description = "Otevře jemné doladění, pokud dron při visení na místě sám pomalu táhne do jedné strany.",
        icon = {
            DroneIcons.TrimCrosshair(
                tint = CockpitColors.CyanTelemetry,
                modifier = Modifier.size(26.dp)
            )
        }
    )

    LegendSectionHeader("5. Fyzický herní ovladač (Bluetooth / USB)")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        GamepadMappingRow("Levá a pravá páčka", "Stejné řízení jako dotykové páčky na displeji")
        GamepadMappingRow("Tlačítko A", "Automatický vzlet / Přistání")
        GamepadMappingRow("Tlačítko B nebo Select", "Nouzové zastavení motorů (STOP)")
        GamepadMappingRow("Tlačítko X", "Přepnutí přední a spodní kamery")
        GamepadMappingRow("Tlačítko Y", "Kalibrace rovnováhy (dron na zemi)")
        GamepadMappingRow("Horní tlačítka L1 / R1", "L1 = Světla dronu · R1 = Přemet 360°")
        GamepadMappingRow("Stisk páček L3 / R3", "L3 = Držení pozice kamerou · R3 = Kompasový režim")
        GamepadMappingRow("Směrový kříž (D-Pad)", "Jemné vyvážení dronu po krocích")
    }
}

@Composable
private fun LegendSectionHeader(title: String) {
    Text(
        text = title,
        color = CockpitColors.AmberAccent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun LegendEntryCard(
    title: String,
    badge: String,
    description: String,
    icon: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(11.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(CockpitColors.BgDeep)
                .border(1.dp, CockpitColors.BorderHighlight, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = CockpitColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = badge,
                    color = CockpitColors.CyanTelemetry,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = description,
                color = CockpitColors.TextSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun GamepadMappingRow(buttonName: String, actionDesc: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = buttonName,
            color = CockpitColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(165.dp)
        )
        Text(
            text = actionDesc,
            color = CockpitColors.TextSecondary,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun UpdatesTabContent(
    hasPendingUpdate: Boolean,
    onCheckUpdates: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CockpitColors.CardSurface)
            .border(1.dp, CockpitColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Wolfie Drone — Ovladač dronu",
            color = CockpitColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Nainstalovaná verze: ${BuildConfig.VERSION_NAME} (sestavení #${BuildConfig.VERSION_CODE})",
            color = CockpitColors.TextSecondary,
            fontSize = 12.sp
        )
        Text(
            text = if (hasPendingUpdate) {
                "Je připravena nová aktualizace ke stažení a instalaci přímo v aplikaci."
            } else {
                "Aktualizace se stahují přímo z GitHubu přes mobilní data nebo domácí Wi-Fi (funguje i při současném připojení k dronu, pokud má telefon zapnutá mobilní data)."
            },
            color = if (hasPendingUpdate) CockpitColors.SignalOk else CockpitColors.TextMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        ActionPillButton(
            text = if (hasPendingUpdate) "Otevřít připravenou aktualizaci" else "Zkontrolovat novou verzi",
            primary = true,
            accent = CockpitColors.SignalOk,
            onClick = onCheckUpdates,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ActionPillButton(
    text: String,
    primary: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (primary) accent.copy(alpha = 0.22f) else CockpitColors.CardSurfaceActive
    val border = if (primary) accent else CockpitColors.BorderHighlight
    val textColor = if (primary) accent else CockpitColors.TextPrimary

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}
