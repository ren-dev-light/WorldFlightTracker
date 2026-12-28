package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlightLand
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.domain.model.AirportTerminalMobilityInfo
import com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot
import com.ren.worldflighttracker.domain.model.ByokScheduleSource
import com.ren.worldflighttracker.domain.model.DiagnosticFactorTone
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightScheduleHealthStatus
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * Adaptive Material 3 card presenting practical flight & travel intelligence:
 * - **Live Today Mode**: Color-coded operational health badge (`順調（定刻通り）` / `飛行順調` /
 *   `遅延注意` / `約XX分遅延`), live landing ETA in destination local time, terminal/gate/baggage
 *   assignments, inbound turnaround aircraft link, and grounded METAR/queue delay diagnostics.
 * - **Pre-Flight Planning Mode**: Unflown or 1-month-ahead regular route preview, standard duration,
 *   timezone difference, airport terminal walking/transfer planner, and 1-tap official timetable sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightPracticalBriefingCard(
    briefing: FlightPracticalBriefing,
    isStandalonePreFlightHeader: Boolean,
    isTerminalGuideExpanded: Boolean,
    hasScheduleApiKey: Boolean,
    onToggleTerminalGuide: () -> Unit,
    onOpenOfficialScheduleUrl: (String) -> Unit,
    onOpenScheduleByokSettings: (() -> Unit)? = null,
    onFocusPlannedRouteOnMap: (() -> Unit)? = null,
    onSelectTurnaroundFlight: ((String) -> Unit)? = null,
    onCloseStandalonePreFlight: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val lang = LocalUiLanguage.current
    val (badgeBg, badgeFg, badgeIcon) = resolveHealthVisuals(briefing.healthStatus)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        border = if (isStandalonePreFlightHeader) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            null
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("flight_practical_briefing_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Standalone header when viewing an unflown / 1-month-ahead searched flight without an airborne selection
            if (isStandalonePreFlightHeader) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = briefing.callsignHeaderDisplay,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        briefing.airlineDisplay(lang)?.let { airline ->
                            Text(
                                text = airline,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (onCloseStandalonePreFlight != null) {
                        RadarTooltipIconButton(
                            tooltip = tr("事前フライト計画を閉じる", "Close pre-flight plan"),
                            onClick = onCloseStandalonePreFlight,
                            modifier = Modifier.testTag("close_preflight_briefing_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = tr("閉じる", "Close")
                            )
                        }
                    }
                }
            }

            // 1. Mode Label + Health Status Pill Badge ("順調（定刻通り）" / "飛行順調" / "約45分遅延" / "事前フライト計画")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = badgeBg,
                    shape = CircleShape,
                    modifier = Modifier.testTag("flight_health_status_badge")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = briefing.badgeText(lang),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg
                        )
                    }
                }

                Text(
                    text = if (briefing.isPreFlightPlanningMode) {
                        tr("事前計画モード", "Pre-Flight Mode")
                    } else {
                        tr("当日ライブ診断", "Live Today Mode")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = briefing.summaryText(lang),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            // 2. Origin -> Destination Route & Live ETA / Timezone Summary Box
            if (briefing.originAirport != null || briefing.destinationAirport != null || briefing.liveEtaDestLocalFormatted(lang) != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        if (isStandalonePreFlightHeader) {
                            briefing.originAirport?.let { orig ->
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(
                                        imageVector = Icons.Default.FlightTakeoff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = tr(
                                            "出発空港: ${orig.displayNameWithCodes(lang)}",
                                            "Origin: ${orig.displayNameWithCodes(lang)}"
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            briefing.destinationAirport?.let { dest ->
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(
                                        imageVector = Icons.Default.FlightLand,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = tr(
                                            "到着空港: ${dest.displayNameWithCodes(lang)}",
                                            "Destination: ${dest.displayNameWithCodes(lang)}"
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        briefing.liveEtaDestLocalFormatted(lang)?.let { etaLabel ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = tr("到着予想: $etaLabel", "Est. Arrival: $etaLabel"),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        briefing.byokSchedule?.let { sched ->
                            ByokScheduleGateSummaryBlock(sched)
                        }

                        briefing.timeDifferenceSummary(lang)?.let { tzSummary ->
                            Text(
                                text = tzSummary,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 3. Inbound Turnaround Aircraft Quick-Jump Button (when assigned tail is flying an earlier leg!)
            briefing.inboundTurnaroundFlight?.let { inbound ->
                FilledTonalButton(
                    onClick = { onSelectTurnaroundFlight?.invoke(inbound.icao24) },
                    enabled = onSelectTurnaroundFlight != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("jump_inbound_turnaround_flight_button")
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(
                            "折り返し前便 (${inbound.displayCallsign} · ${inbound.registration ?: ""}) を地図で追跡",
                            "Track Inbound Turnaround Aircraft (${inbound.displayCallsign})"
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 4. Grounded Operational Evidence & Delay Diagnostics List
            if (briefing.diagnosticFactors.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    briefing.diagnosticFactors.forEach { factor ->
                        val (icon, tint) = when (factor.tone) {
                            DiagnosticFactorTone.POSITIVE -> Icons.Default.CheckCircle to Color(0xFF10B981)
                            DiagnosticFactorTone.CAUTION -> Icons.Default.WarningAmber to Color(0xFFF59E0B)
                            DiagnosticFactorTone.ALERT -> Icons.Default.ErrorOutline to MaterialTheme.colorScheme.error
                            DiagnosticFactorTone.INFO -> Icons.Default.Info to MaterialTheme.colorScheme.primary
                        }
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(17.dp).padding(top = 2.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = factor.title(lang),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = factor.detail(lang),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 5. Collapsible Airport Terminal, Security-to-Gate Walking Time & Transfer Guide (>= 48dp toggle)
            if (briefing.originMobilityGuide != null || briefing.destMobilityGuide != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onToggleTerminalGuide)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("toggle_terminal_mobility_guide_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tr(
                                    "空港ターミナル・徒歩移動＆乗継ガイド",
                                    "Terminal, Gate Walk & Transfer Guide"
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (isTerminalGuideExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (isTerminalGuideExpanded) {
                                    tr("ガイドを折りたたむ", "Collapse guide")
                                } else {
                                    tr("ガイドを開く", "Expand guide")
                                }
                            )
                        }

                        if (isTerminalGuideExpanded) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("terminal_mobility_guide_content")
                            ) {
                                briefing.originMobilityGuide?.let { origGuide ->
                                    AirportMobilitySectionBlock(
                                        roleBadge = tr("出発空港", "ORIGIN"),
                                        info = origGuide,
                                        assignedTerminal = briefing.byokSchedule?.depTerminal,
                                        assignedGate = briefing.byokSchedule?.depGate
                                    )
                                }
                                if (briefing.originMobilityGuide != null && briefing.destMobilityGuide != null) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                                briefing.destMobilityGuide?.let { destGuide ->
                                    AirportMobilitySectionBlock(
                                        roleBadge = tr("到着空港", "DESTINATION"),
                                        info = destGuide,
                                        assignedTerminal = briefing.byokSchedule?.arrTerminal,
                                        assignedGate = briefing.byokSchedule?.arrGate
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. Action Buttons (>= 48dp targets: Map Route Focus, Side-Sheet Official Timetable, Optional Free BYOK Setup)
            // Hidden for non-scheduled helicopters and private General Aviation aircraft that have no airline timetable or gates.
            if (briefing.showCommercialScheduleControls) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isStandalonePreFlightHeader &&
                        onFocusPlannedRouteOnMap != null &&
                        (briefing.originAirport != null || briefing.destinationAirport != null)
                    ) {
                        FilledTonalButton(
                            onClick = onFocusPlannedRouteOnMap,
                            shape = CircleShape,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("focus_planned_route_map_button")
                        ) {
                            Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("予定ルートを地図で表示", "Show Planned Route on Map"))
                        }
                    }

                    OutlinedButton(
                        onClick = { onOpenOfficialScheduleUrl(briefing.officialScheduleLookupUrl) },
                        shape = CircleShape,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("open_official_schedule_sheet_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("公式発着時刻を小窓で確認", "Official Schedule (Side-Sheet)"))
                    }

                    if (!hasScheduleApiKey && onOpenScheduleByokSettings != null) {
                        OutlinedButton(
                            onClick = onOpenScheduleByokSettings,
                            shape = CircleShape,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("open_schedule_byok_button")
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("時刻表・ゲートAPI設定 (無料BYOK)", "Add Free Schedule API Key"))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact card rendered inside [FlightCollectionPane] when searching a flight number (e.g. `"JL6"`)
 * that is not currently airborne, allowing 1-tap route framing on the map or full guide inspection.
 */
@Composable
internal fun CompactPreFlightCollectionCard(
    briefing: FlightPracticalBriefing,
    onShowRouteOnMap: () -> Unit,
    onOpenFullBriefingPane: () -> Unit,
    onOpenOfficialScheduleUrl: (String) -> Unit
) {
    val lang = LocalUiLanguage.current
    val (badgeBg, badgeFg, badgeIcon) = resolveHealthVisuals(briefing.healthStatus)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("compact_preflight_collection_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(color = badgeBg, shape = CircleShape) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(badgeIcon, contentDescription = null, tint = badgeFg, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = briefing.badgeText(lang),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg
                        )
                    }
                }
            }

            Text(
                text = buildString {
                    append(briefing.callsignHeaderDisplay)
                    briefing.airlineDisplay(lang)?.let { append(" · $it") }
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (briefing.originAirport != null || briefing.destinationAirport != null) {
                val origCode = briefing.originAirport?.displayNameWithCodes(lang) ?: "---"
                val destCode = briefing.destinationAirport?.displayNameWithCodes(lang) ?: "---"
                Text(
                    text = "$origCode → $destCode",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = briefing.summaryText(lang),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (briefing.originAirport != null || briefing.destinationAirport != null) {
                    FilledTonalButton(
                        onClick = onShowRouteOnMap,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("collection_show_preflight_route_button")
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("予定ルートを地図で表示", "Show Planned Route on Map"))
                    }
                }

                OutlinedButton(
                    onClick = onOpenFullBriefingPane,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("collection_open_preflight_detail_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("ターミナル徒歩・時差ガイドを開く", "Open Terminal & Timezone Guide"))
                }

                OutlinedButton(
                    onClick = { onOpenOfficialScheduleUrl(briefing.officialScheduleLookupUrl) },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("公式発着時刻を小窓で確認", "Official Schedule (Side-Sheet)"))
                }
            }
        }
    }
}

@Composable
private fun ByokScheduleGateSummaryBlock(sched: ByokFlightScheduleSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val depTerminalGate = buildList {
            sched.depTerminal?.let { add("T$it") }
            sched.depGate?.let { add("Gate $it") }
        }.joinToString(" · ")

        val arrTerminalGate = buildList {
            sched.arrTerminal?.let { add("T$it") }
            sched.arrGate?.let { add("Gate $it") }
            sched.arrBaggage?.let { add(tr("手荷物 $it", "Belt $it")) }
        }.joinToString(" · ")

        if (depTerminalGate.isNotEmpty() || arrTerminalGate.isNotEmpty()) {
            Text(
                text = buildString {
                    if (depTerminalGate.isNotEmpty()) {
                        append(tr("出発: $depTerminalGate", "Dep: $depTerminalGate"))
                    }
                    if (depTerminalGate.isNotEmpty() && arrTerminalGate.isNotEmpty()) {
                        append("  ／  ")
                    }
                    if (arrTerminalGate.isNotEmpty()) {
                        append(tr("到着: $arrTerminalGate", "Arr: $arrTerminalGate"))
                    }
                },
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )
        }

        if (sched.source == ByokScheduleSource.LIVE_TODAY_SCHEDULE &&
            (!sched.scheduledDepLocal.isNullOrBlank() || !sched.scheduledArrLocal.isNullOrBlank())
        ) {
            val depTime = sched.estimatedDepLocal ?: sched.scheduledDepLocal ?: "--:--"
            val arrTime = sched.estimatedArrLocal ?: sched.scheduledArrLocal ?: "--:--"
            Text(
                text = tr(
                    "時刻表API: 出発 $depTime → 到着 $arrTime${sched.assignedAircraftReg?.let { " · 機材 $it" }.orEmpty()}",
                    "Timetable API: Dep $depTime → Arr $arrTime${sched.assignedAircraftReg?.let { " · Tail $it" }.orEmpty()}"
                ),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AirportMobilitySectionBlock(
    roleBadge: String,
    info: AirportTerminalMobilityInfo,
    assignedTerminal: String?,
    assignedGate: String?
) {
    val lang = LocalUiLanguage.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = roleBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Text(
                text = info.airportDisplay(lang),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Text(
            text = buildString {
                append(
                    tr(
                        "現在現地時刻 ${info.currentLocalClockHHmm} (${info.utcOffsetLabel})",
                        "Local time ${info.currentLocalClockHHmm} (${info.utcOffsetLabel})"
                    )
                )
                if (!assignedTerminal.isNullOrBlank() || !assignedGate.isNullOrBlank()) {
                    append(" · ")
                    append(
                        listOfNotNull(
                            assignedTerminal?.let { "Terminal $it" },
                            assignedGate?.let { "Gate $it" }
                        ).joinToString(" / ")
                    )
                }
            },
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.primary
        )

        Text(
            text = info.terminalSummary(lang),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = tr(
                "保安検査〜端ゲート最大徒歩: 約${info.securityToFarGateWalkMin}分 ／ ${info.interTerminalTransfer(lang)}",
                "Max walk post-security to far gate: ~${info.securityToFarGateWalkMin} min · ${info.interTerminalTransfer(lang)}"
            ),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun resolveHealthVisuals(
    status: FlightScheduleHealthStatus
): Triple<Color, Color, ImageVector> {
    return when (status) {
        FlightScheduleHealthStatus.ON_TIME_SMOOTH,
        FlightScheduleHealthStatus.FLIGHT_PACE_SMOOTH -> Triple(
            Color(0xFF065F46),
            Color(0xFFECFDF5),
            Icons.Default.CheckCircle
        )
        FlightScheduleHealthStatus.CAUTION_POSSIBLE_DELAY -> Triple(
            Color(0xFF92400E),
            Color(0xFFFEF3C7),
            Icons.Default.WarningAmber
        )
        FlightScheduleHealthStatus.DELAYED_OR_DISRUPTED -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Default.ErrorOutline
        )
        FlightScheduleHealthStatus.PRE_FLIGHT_PLANNING -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Default.CalendarMonth
        )
        FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Default.Info
        )
    }
}
