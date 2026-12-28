package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.map.EarthMapStyle
import com.ren.worldflighttracker.ui.tr
import java.util.Locale

/**
 * Floating HUD overlay controls anchored around [WorldRadarCanvas].
 *
 * Every interactive chip and icon button strictly enforces `>= 48.dp x 48.dp` touch/pointer
 * targets for phone, foldable, tablet, and Android Laptop / Desktop windowing modes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.RadarTopLeftLegendAndChips(
    zoomStageLabel: String,
    earthMapStyle: EarthMapStyle,
    selectedFlight: FlightState?,
    isFollowingSelected: Boolean,
    traveledSolidColor: Color,
    plannedDashedColor: Color,
    priorTraveledColor: Color = Color(0xFFC084FC),
    hasPriorFlightLegs: Boolean = false,
    showPriorFlightLegs: Boolean = true,
    onCycleEarthMapStyle: () -> Unit,
    onToggleFollowSelected: () -> Unit,
    onTogglePriorFlightLegs: (() -> Unit)? = null,
    onDeselectFlight: () -> Unit
) {
    val lang = LocalUiLanguage.current
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(start = 12.dp, top = 12.dp, end = 68.dp)
    ) {
        Surface(
            color = Color(0xCC06101D),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .padding(vertical = 2.dp)
                            .background(traveledSolidColor)
                            .padding(vertical = 1.5.dp)
                    )
                    if (hasPriorFlightLegs && showPriorFlightLegs) {
                        Spacer(Modifier.width(5.dp))
                        Box(
                            modifier = Modifier
                                .width(14.dp)
                                .padding(vertical = 2.dp)
                                .background(priorTraveledColor.copy(alpha = 0.85f))
                                .padding(vertical = 1.2.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (hasPriorFlightLegs && showPriorFlightLegs) {
                            tr(
                                "青線: 今回  紫線: 休憩前  ╌╌ 予定 · $zoomStageLabel",
                                "Cyan: Current  Purple: Prior Leg  ╌╌ Planned · $zoomStageLabel"
                            )
                        } else {
                            tr(
                                "実線: 来た箇所  ╌╌ 破線: 予定進路 · $zoomStageLabel",
                                "Solid: Traveled  ╌╌ Dashed: Planned · $zoomStageLabel"
                            )
                        },
                        color = plannedDashedColor,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = true,
                onClick = onCycleEarthMapStyle,
                leadingIcon = {
                    Icon(Icons.Default.Layers, contentDescription = null)
                },
                label = {
                    Text(
                        text = earthMapStyle.label(lang),
                        maxLines = 1,
                        softWrap = false
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Color(0xD90A1626),
                    labelColor = Color(0xFFE2E8F0),
                    iconColor = Color(0xFF7DD3FC),
                    selectedContainerColor = Color(0xE6102A44),
                    selectedLabelColor = Color(0xFFBAE6FD),
                    selectedLeadingIconColor = Color(0xFF5EEAD4)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("map_style_chip")
            )

            if (selectedFlight != null) {
                FilterChip(
                    selected = isFollowingSelected,
                    onClick = onToggleFollowSelected,
                    leadingIcon = {
                        Icon(
                            imageVector = if (isFollowingSelected) Icons.Default.GpsFixed else Icons.Default.GpsNotFixed,
                            contentDescription = null
                        )
                    },
                    label = {
                        Text(
                            text = if (isFollowingSelected) {
                                tr("追尾中: ${selectedFlight.displayCallsign}", "Following: ${selectedFlight.displayCallsign}")
                            } else {
                                tr("自動追尾 OFF", "Follow OFF")
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Color(0xD90A1626),
                        labelColor = Color(0xFFE2E8F0),
                        selectedContainerColor = Color(0xE6422C00),
                        selectedLabelColor = Color(0xFFFEF08A),
                        selectedLeadingIconColor = Color(0xFFFDE047)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("follow_selected_chip")
                )

                if (hasPriorFlightLegs && onTogglePriorFlightLegs != null) {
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
                                contentDescription = null
                            )
                        },
                        label = {
                            Text(
                                text = if (showPriorFlightLegs) {
                                    tr("休憩前の航跡 ON", "Prior Track ON")
                                } else {
                                    tr("休憩前の航跡 OFF", "Prior Track OFF")
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0xD90A1626),
                            labelColor = Color(0xFFE2E8F0),
                            iconColor = Color(0xFFD8B4FE),
                            selectedContainerColor = Color(0xE62E1065),
                            selectedLabelColor = Color(0xFFF3E8FF),
                            selectedLeadingIconColor = Color(0xFFD8B4FE)
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("radar_prior_legs_chip")
                    )
                }

                FilterChip(
                    selected = false,
                    onClick = onDeselectFlight,
                    leadingIcon = {
                        Icon(Icons.Default.Close, contentDescription = tr("選択解除", "Deselect"))
                    },
                    label = {
                        Text(
                            text = tr("選択解除", "Deselect"),
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Color(0xD90A1626),
                        labelColor = Color(0xFFFCA5A5),
                        iconColor = Color(0xFFFCA5A5)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("deselect_flight_map_chip")
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.RadarOffScreenLocatorButton(
    offScreenSelectedInfo: Triple<String, Float, Int>,
    onFocusSelected: () -> Unit
) {
    val (callsign, bearingDeg, distNm) = offScreenSelectedInfo
    FilledTonalButton(
        onClick = onFocusSelected,
        shape = CircleShape,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(start = 12.dp, end = 12.dp, bottom = 88.dp)
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("offscreen_aircraft_locator")
    ) {
        Icon(
            imageVector = Icons.Default.Navigation,
            contentDescription = null,
            modifier = Modifier.rotate(bearingDeg)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = tr(
                "$callsign (${String.format(Locale.US, "%,d", distNm)} NM先) へ戻る",
                "Return to $callsign (${String.format(Locale.US, "%,d", distNm)} NM)"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
internal fun BoxScope.RadarTopRightZoomControls(
    effectiveViewport: MapViewport,
    hasSelectedFlight: Boolean,
    onViewportChanged: (Double, Double, Float, Boolean) -> Unit,
    onFocusSelected: () -> Unit,
    onResetWorld: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
        shape = CircleShape,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(12.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RadarTooltipIconButton(
                tooltip = tr("さらに拡大 (滑走路レベルまで対応)", "Zoom in (up to runway level)"),
                onClick = {
                    onViewportChanged(
                        effectiveViewport.centerLat,
                        effectiveViewport.centerLon,
                        (effectiveViewport.zoom * 1.85f).coerceAtMost(FlightGeodesic.MAX_ZOOM),
                        false
                    )
                },
                modifier = Modifier.testTag("map_zoom_in")
            ) {
                Icon(Icons.Default.Add, contentDescription = tr("ズームイン", "Zoom in"))
            }
            RadarTooltipIconButton(
                tooltip = tr("縮小", "Zoom out"),
                onClick = {
                    onViewportChanged(
                        effectiveViewport.centerLat,
                        effectiveViewport.centerLon,
                        (effectiveViewport.zoom / 1.85f).coerceAtLeast(FlightGeodesic.MIN_ZOOM),
                        false
                    )
                },
                modifier = Modifier.testTag("map_zoom_out")
            ) {
                Icon(Icons.Default.Remove, contentDescription = tr("ズームアウト", "Zoom out"))
            }
            if (hasSelectedFlight) {
                RadarTooltipIconButton(
                    tooltip = tr("選択機にズーム＆自動追尾", "Focus & follow selected aircraft"),
                    onClick = onFocusSelected,
                    modifier = Modifier.testTag("map_focus_selected")
                ) {
                    Icon(
                        Icons.Default.CenterFocusStrong,
                        contentDescription = tr("選択機を中心に表示", "Center selected aircraft")
                    )
                }
            }
            RadarTooltipIconButton(
                tooltip = tr("世界全体を表示", "Reset to world view"),
                onClick = onResetWorld,
                modifier = Modifier.testTag("map_reset_world")
            ) {
                Icon(Icons.Default.Public, contentDescription = tr("世界全体を表示", "Reset to world view"))
            }
        }
    }
}
