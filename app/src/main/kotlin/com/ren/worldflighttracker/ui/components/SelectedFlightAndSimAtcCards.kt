package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlightLand
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.audio.AudioRouteOption
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.AirportTerminalTravelGuide
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcFacilityContext
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.FlightStopoverBreak
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt

/**
 * Selected-aircraft telemetry & route summary card, `SIMULATED ATC` VHF synthesizer card,
 * and airport runway strip summary bar for [AtcRadioConsolePane].
 */
@Composable
internal fun SelectedFlightTelemetryCard(
    selectedFlight: FlightState,
    selectedAirlineDisplay: String?,
    selectedCallsignIata: String?,
    originAirport: AirportHub?,
    destinationAirport: AirportHub?,
    isRouteConfirmedSchedule: Boolean,
    isRouteLookupInProgress: Boolean,
    flightStopovers: List<FlightStopoverBreak> = emptyList(),
    hasPriorFlightLegs: Boolean = false,
    showPriorFlightLegs: Boolean = true,
    referenceAirportForTz: AirportHub? = null,
    onTogglePriorFlightLegs: (() -> Unit)? = null,
    onFocusOnRadar: () -> Unit,
    onPrintBriefing: () -> Unit,
    onDeselectFlight: (() -> Unit)?
) {
    val lang = LocalUiLanguage.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            val isHelicopter = AircraftCategoryCatalog.isHelicopter(selectedFlight)
            val heliRoleLabel = AircraftCategoryCatalog.resolveHelicopterRoleLabel(selectedFlight, lang)
            val catalogAirline = AirlineCatalog.resolveFromCallsign(
                selectedFlight.displayCallsign,
                selectedFlight.registration
            )
            val resolvedAirline = heliRoleLabel ?: catalogAirline?.displayLabel(lang) ?: selectedAirlineDisplay
            val ownerDisplay = AircraftCategoryCatalog.formatRegisteredOwnerDisplay(selectedFlight, lang)
            val fullModelDisplay = AircraftCategoryCatalog.formatCleanModelDescription(
                aircraftType = selectedFlight.aircraftType,
                rawDescription = selectedFlight.aircraftDescription
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (!selectedCallsignIata.isNullOrBlank() && selectedCallsignIata != selectedFlight.displayCallsign) {
                            "${selectedFlight.displayCallsign} ($selectedCallsignIata)"
                        } else {
                            selectedFlight.displayCallsign
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            isHelicopter ->
                                tr("機体区分: ${resolvedAirline ?: "ヘリコプター (回転翼機)"}", "Category: ${resolvedAirline ?: "Helicopter (Rotorcraft)"}")
                            resolvedAirline == null && selectedFlight.isMilitaryOrGovFlag ->
                                tr("運航区分: 軍用・官公庁機 (${selectedFlight.originCountry})", "Category: Military / Government (${selectedFlight.originCountry})")
                            else ->
                                tr(
                                    "航空会社: ${resolvedAirline ?: "不明・登録国 (${selectedFlight.originCountry})"}",
                                    "Airline: ${resolvedAirline ?: "Unknown · Country (${selectedFlight.originCountry})"}"
                                )
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    if (ownerDisplay != null && (isHelicopter || resolvedAirline == null || catalogAirline?.code == "GA")) {
                        Text(
                            text = tr(
                                "登録所有者・運航機関: $ownerDisplay",
                                "Owner / Operator: $ownerDisplay"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("selected_flight_owner_text")
                        )
                    }
                    Text(
                        text = tr(
                            "無線呼出: \"${AtcPhraseologyEngine.formatRadioCallsign(selectedFlight.displayCallsign)}\"",
                            "Radio Callsign: \"${AtcPhraseologyEngine.formatRadioCallsign(selectedFlight.displayCallsign)}\""
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                RadarTooltipIconButton(
                    tooltip = tr("地図の中心に表示・追尾", "Center & follow on map"),
                    onClick = onFocusOnRadar
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = tr("地図の中心に表示", "Center on map"))
                }
                RadarTooltipIconButton(
                    tooltip = tr("フライト＆ATCブリーフィングを印刷", "Print flight & ATC briefing"),
                    onClick = onPrintBriefing,
                    modifier = Modifier.testTag("print_briefing_button")
                ) {
                    Icon(Icons.Default.Print, contentDescription = tr("フライトブリーフィングを印刷", "Print briefing"))
                }
                if (onDeselectFlight != null) {
                    RadarTooltipIconButton(
                        tooltip = tr("航空機の選択を解除 (Esc)", "Deselect aircraft (Esc)"),
                        onClick = onDeselectFlight,
                        modifier = Modifier.testTag("deselect_flight_console_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = tr("選択を解除", "Deselect"))
                    }
                }
            }

            Text(
                text = buildString {
                    append(selectedFlight.originCountry)
                    val acCode = selectedFlight.aircraftType?.trim()?.takeIf { it.isNotEmpty() }
                    val equipmentLabel = when {
                        fullModelDisplay != null && acCode != null && !fullModelDisplay.contains(acCode, ignoreCase = true) ->
                            "$fullModelDisplay [$acCode]"
                        fullModelDisplay != null -> fullModelDisplay
                        else -> acCode
                    }
                    equipmentLabel?.let {
                        val prefix = if (isHelicopter) {
                            if (lang == UiLanguage.EN) " · Rotorcraft " else " · 回転翼機材 "
                        } else {
                            if (lang == UiLanguage.EN) " · Aircraft " else " · 機材 "
                        }
                        append("$prefix$it")
                    }
                    selectedFlight.registration?.let { append(" ($it)") }
                    val phaseLabel = if (isHelicopter) {
                        AircraftCategoryCatalog.resolveHelicopterActivityLabel(selectedFlight, lang)
                    } else {
                        selectedFlight.flightPhase.label(lang)
                    }
                    append(" · $phaseLabel")
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Origin -> Destination Route Box (full airport names + IATA / ICAO codes)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val remNm = destinationAirport?.let { dest ->
                    FlightGeodesic.haversineNm(
                        selectedFlight.latitude,
                        selectedFlight.longitude,
                        dest.latitude,
                        dest.longitude
                    ).toInt()
                }
                val hasArrivedOnGround = selectedFlight.onGround && remNm != null && remNm <= 6

                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Text(
                        text = when {
                            isRouteLookupInProgress ->
                                tr(
                                    "運航ルート (路線DB・実測航跡を照合中...)",
                                    "Flight Route (Verifying schedule & GPS track...)"
                                )
                            hasArrivedOnGround ->
                                tr(
                                    "運航ルート (目的地に着陸・到着済み)",
                                    "Flight Route (Landed at destination)"
                                )
                            isRouteConfirmedSchedule ->
                                tr(
                                    "運航ルート (路線DB・航跡照合済み · 黄色破線)",
                                    "Confirmed Route (Schedule & track verified · Dashed amber)"
                                )
                            destinationAirport != null ->
                                tr(
                                    "推定進行ルート (路線DB未登録便 · 黄色破線)",
                                    "Estimated Route (Unlisted schedule · Dashed amber)"
                                )
                            isHelicopter ->
                                tr(
                                    "ヘリコプター局地飛行・進路ガイド (黄色破線)",
                                    "Helicopter Local Flight · Heading Guide (Dashed amber)"
                                )
                            else ->
                                tr("進行方向ガイド (黄色破線)", "Heading Vector Guide (Dashed amber)")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isRouteConfirmedSchedule || hasArrivedOnGround) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                    )

                    if (originAirport != null) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                imageVector = Icons.Default.FlightTakeoff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tr(
                                    "出発: ${originAirport.displayNameWithCodes(lang)}",
                                    "Origin: ${originAirport.displayNameWithCodes(lang)}"
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    if (destinationAirport != null && remNm != null) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                imageVector = Icons.Default.FlightLand,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (hasArrivedOnGround) {
                                    tr(
                                        "行き先: ${destinationAirport.displayNameWithCodes(lang)} · 着陸・到着済み",
                                        "Destination: ${destinationAirport.displayNameWithCodes(lang)} · Landed"
                                    )
                                } else {
                                    tr(
                                        "行き先: ${destinationAirport.displayNameWithCodes(lang)} · 残り約 ${"%,d".format(remNm)} NM",
                                        "Destination: ${destinationAirport.displayNameWithCodes(lang)} · ~${"%,d".format(remNm)} NM remaining"
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        Text(
                            text = when {
                                selectedFlight.onGround ->
                                    tr(
                                        "地上走行・駐機中です（離陸後に進行ルートを表示します）。",
                                        "On ground / parked (planned route appears after takeoff)."
                                    )
                                isHelicopter ->
                                    tr(
                                        "回転翼機（ヘリコプター）の局地パトロール・旋回飛行中です（定期路線なし・機首方向の短距離ガイドを表示）。",
                                        "Rotorcraft / helicopter in local patrol or point-to-point flight (showing short-range nose heading guide)."
                                    )
                                else ->
                                    tr(
                                        "路線DB未登録便のため、現在の機首方位から約15分先の進行ベクトルを表示しています。",
                                        "Schedule unlisted; showing ~15-min forward trajectory along current nose heading."
                                    )
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Prior Flight Leg / Helipad Shift Break & Turnaround Summary + Toggle
                    val latestStopover = flightStopovers.lastOrNull()
                    if (latestStopover != null || hasPriorFlightLegs) {
                        val tzHub = originAirport ?: destinationAirport ?: referenceAirportForTz
                        val resolvedZone: ZoneId = if (tzHub != null) {
                            AirportTerminalTravelGuide.resolveZoneId(tzHub)
                        } else {
                            val lon = latestStopover?.longitude ?: selectedFlight.longitude
                            ZoneOffset.ofHours((lon / 15.0).roundToInt().coerceIn(-12, 14))
                        }
                        val localWindow = latestStopover?.formatLocalTimeWindow(resolvedZone)
                        Surface(
                            color = Color(0x267E22CE),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0x66C084FC)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .testTag("prior_leg_stopover_section")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                if (latestStopover != null) {
                                    val durStr = latestStopover.durationSummary(lang)
                                    val windowSuffixJa = if (localWindow != null) "（現地 $localWindow）" else ""
                                    val windowSuffixEn = if (localWindow != null) " ($localWindow local)" else ""
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Schedule,
                                            contentDescription = null,
                                            tint = Color(0xFFD8B4FE),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (isHelicopter) {
                                                tr(
                                                    "直前の着陸・シフト待機: $durStr$windowSuffixJa",
                                                    "Prior Landing / Shift Break: $durStr$windowSuffixEn"
                                                )
                                            } else {
                                                tr(
                                                    "前便からの着陸・折り返し待機: $durStr$windowSuffixJa",
                                                    "Prior Leg Turnaround Stop: $durStr$windowSuffixEn"
                                                )
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                Text(
                                    text = if (flightStopovers.size > 1) {
                                        tr(
                                            "計${flightStopovers.size}回の着陸・待機を検出（紫線: 休憩前の航跡 ／ 青線: 今回の離陸以降）",
                                            "${flightStopovers.size} stops detected (Purple: prior flight legs · Cyan: active leg)"
                                        )
                                    } else {
                                        tr(
                                            "紫線で着陸・休憩前のフライト航跡、青線で今回の離陸以降の航跡を表示します。",
                                            "Purple line shows the flight track before landing/rest; cyan shows the current leg."
                                        )
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (onTogglePriorFlightLegs != null) {
                                    FilterChip(
                                        selected = showPriorFlightLegs,
                                        onClick = onTogglePriorFlightLegs,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (showPriorFlightLegs) {
                                                    Icons.Default.Visibility
                                                } else {
                                                    Icons.Default.VisibilityOff
                                                },
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = if (showPriorFlightLegs) {
                                                    tr("前の航跡を表示中 (紫線)", "Showing Prior Track (Purple)")
                                                } else {
                                                    tr("前の航跡を表示 (OFF)", "Show Prior Track (OFF)")
                                                }
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0x406B21A8),
                                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                                            selectedLeadingIconColor = Color(0xFFD8B4FE)
                                        ),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .testTag("toggle_prior_legs_chip")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TelemetryStatBlock(
                    label = tr("高度", "Altitude"),
                    value = if (selectedFlight.onGround) "GND" else "${"%,d".format(selectedFlight.altitudeFeet)} ft",
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatBlock(
                    label = tr("対地速度", "Ground Speed"),
                    value = "${selectedFlight.groundSpeedKnots} kt",
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatBlock(
                    label = tr("針路 / 昇降率", "Heading / V/S"),
                    value = "${selectedFlight.headingDeg.toInt()}° / ${if (selectedFlight.verticalRateFpm >= 0) "+" else ""}${selectedFlight.verticalRateFpm} fpm",
                    modifier = Modifier.weight(1.3f)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SimulatedAtcSectionCard(
    facilityContext: AtcFacilityContext?,
    metar: MetarWeather?,
    activeRadioMode: ActiveRadioMode,
    loopSectorChatter: Boolean,
    audioRoutes: List<AudioRouteOption>,
    selectedAudioRouteId: Int?,
    onStartSimulatedAtc: () -> Unit,
    onStopSimulatedAtc: () -> Unit,
    onToggleLoopChatter: (Boolean) -> Unit,
    onSelectAudioRoute: (Int?) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("simulated_atc_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = CircleShape
                ) {
                    Text(
                        text = tr("SIMULATED ATC · 再現無線", "SIMULATED ATC · VHF SYNTH"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                facilityContext?.let { fac ->
                    Text(
                        text = tr(
                            "管轄セクター: ${fac.facilityName} (${fac.frequencyMhz} MHz)",
                            "ATC Sector: ${fac.facilityName} (${fac.frequencyMhz} MHz)"
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = tr(
                    "※実際の高度・針路・速度・最寄り空港METAR気象からICAO標準交信を組み立て、VHF無線フィルタ（320〜2,850Hz＋スケルチ音）でアプリ内合成再生します。",
                    "Synthesizes standard ICAO phraseology from live altitude, heading, speed, and nearest METAR weather through an in-app VHF band-pass filter (320–2,850 Hz + squelch)."
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            metar?.let { m ->
                Text(
                    text = tr(
                        "現地ライブ気象 (METAR ${m.icao}): 風 ${m.windDirDeg ?: "---"}°/${m.windSpeedKt ?: "--"}kt · QNH ${m.qnhHpa ?: 1013} hPa",
                        "Live Weather (METAR ${m.icao}): Wind ${m.windDirDeg ?: "---"}°/${m.windSpeedKt ?: "--"}kt · QNH ${m.qnhHpa ?: 1013} hPa"
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            val isSimPlaying = activeRadioMode == ActiveRadioMode.SIMULATED_ATC
            Button(
                onClick = {
                    if (isSimPlaying) onStopSimulatedAtc() else onStartSimulatedAtc()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 480.dp)
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("simulated_atc_play_toggle")
            ) {
                Icon(
                    imageVector = if (isSimPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isSimPlaying) {
                        tr("再現ATCの再生を停止", "Stop Simulated ATC")
                    } else {
                        tr("再現ATCを再生 (シミュレート音声)", "Play Simulated ATC (Synthetic VHF)")
                    }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .toggleable(
                        value = loopSectorChatter,
                        role = Role.Checkbox,
                        onValueChange = onToggleLoopChatter
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 6.dp)
                    .testTag("toggle_sector_chatter_loop")
            ) {
                Checkbox(
                    checked = loopSectorChatter,
                    onCheckedChange = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tr(
                        "同じ空域を飛ぶ周辺実在機の交信も連続再生する",
                        "Continuously play chatter from nearby live aircraft in this sector"
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (audioRoutes.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    audioRoutes.forEach { route ->
                        FilterChip(
                            selected = selectedAudioRouteId == route.id,
                            onClick = { onSelectAudioRoute(route.id) },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                            },
                            label = {
                                Text(route.label)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AirportRunwaySummaryBar(
    airport: AirportHub,
    highlightedRunwayIdents: Set<String>,
    onZoomToRunways: (() -> Unit)?
) {
    val runways = remember(airport.icao) { WorldAirportCatalog.runwaysForAirport(airport.icao) }
    if (runways.isEmpty() && onZoomToRunways == null) return

    val rwySummary = remember(runways, highlightedRunwayIdents) {
        runways.joinToString(" · ") { rwy ->
            val leHi = WorldAirportCatalog.matchesHighlightedRunway(rwy.leIdent, highlightedRunwayIdents)
            val heHi = WorldAirportCatalog.matchesHighlightedRunway(rwy.heIdent, highlightedRunwayIdents)
            if (leHi || heHi) "★${rwy.pairLabel}" else rwy.pairLabel
        }
    }
    val hasActiveHighlight = runways.isNotEmpty() && highlightedRunwayIdents.isNotEmpty()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = if (runways.isNotEmpty()) {
                tr("滑走路: $rwySummary", "Runways: $rwySummary")
            } else {
                tr("滑走路: 詳細番号データなし（小型飛行場）", "Runways: Unlisted small airfield")
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (hasActiveHighlight) FontWeight.Bold else FontWeight.Medium,
            color = if (hasActiveHighlight) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onZoomToRunways != null) {
            FilledTonalButton(
                onClick = onZoomToRunways,
                shape = CircleShape,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("zoom_airport_runways_button")
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (runways.isNotEmpty()) {
                        tr("滑走路を地図で表示", "Show Runways")
                    } else {
                        tr("空港を地図で表示", "Show Airport")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun TelemetryStatBlock(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}
