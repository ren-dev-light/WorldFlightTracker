package com.ren.worldflighttracker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.FormFactorPosture
import com.ren.worldflighttracker.domain.model.NavTab
import com.ren.worldflighttracker.ui.FlightTrackerUiState
import com.ren.worldflighttracker.ui.components.CompactSelectedFlightBar
import com.ren.worldflighttracker.ui.components.RadarNavigationRail
import com.ren.worldflighttracker.ui.components.VerticalPaneSplitDivider
import com.ren.worldflighttracker.ui.tr
import java.util.Locale

/**
 * Adaptive window posture classifier and responsive workspace layouts across:
 * - **Compact Phone / Folded Cover (`< 600.dp`)**: Bottom navigation bar + full-screen active tab
 *   with floating [CompactSelectedFlightBar].
 * - **Foldable Tabletop (`HALF_OPENED` horizontal hinge)**: Top radar above physical hinge gutter,
 *   bottom ATC console below hinge.
 * - **Foldable Book / Tablet Dual-Pane (`600..1359.dp`)**: Side [RadarNavigationRail] + hinge-aware
 *   or draggable 2-pane split (`primary >= 420.dp`).
 * - **Android Laptop / Desktop (`>= 1360.dp`)**: Side [RadarNavigationRail] + 2-pane default
 *   (`Radar + Radio`), 1-click toggleable 3-pane (`Flights + Radar + Radio`), and full-map maximize.
 */
fun detectFormFactorPosture(
    widthDp: Dp,
    foldingFeature: FoldingFeature?
): FormFactorPosture {
    if (foldingFeature != null && foldingFeature.state == FoldingFeature.State.HALF_OPENED) {
        return if (foldingFeature.orientation == FoldingFeature.Orientation.HORIZONTAL) {
            FormFactorPosture.FOLDABLE_TABLETOP
        } else {
            FormFactorPosture.FOLDABLE_BOOK
        }
    }
    return when {
        widthDp < 600.dp -> FormFactorPosture.PHONE_OR_FOLD_CLOSED
        widthDp < 1360.dp -> FormFactorPosture.FOLDABLE_OR_TABLET_DUAL
        else -> FormFactorPosture.ANDROID_LAPTOP_DESKTOP
    }
}

@Composable
internal fun FoldableTabletopWorkspace(
    heightDp: Dp,
    foldingFeature: FoldingFeature?,
    density: Density,
    radarPaneContent: @Composable () -> Unit,
    atcConsoleContent: @Composable (Boolean?, (() -> Unit)?, Boolean) -> Unit
) {
    val hingeTopDp = with(density) {
        (foldingFeature?.bounds?.top ?: (heightDp.value * density.density * 0.5f).toInt()).toDp()
    }.coerceIn(180.dp, (heightDp - 220.dp).coerceAtLeast(200.dp))
    val hingeThicknessDp = with(density) {
        (foldingFeature?.bounds?.height() ?: 16).coerceAtLeast(12).toDp()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("foldable_tabletop_layout")
    ) {
        // Top Half (Above Horizontal Fold): Interactive World Radar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hingeTopDp)
                .testTag("primary_radar_pane")
        ) {
            radarPaneContent()
        }

        // Physical Hinge Safety Gutter
        Spacer(Modifier.height(hingeThicknessDp))

        // Bottom Half (Below Horizontal Fold): Dual-Mode ATC Radio & Telemetry Console
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("atc_detail_right_pane")
        ) {
            atcConsoleContent(null, null, false)
        }
    }
}

@Composable
internal fun CompactPhoneWorkspace(
    uiState: FlightTrackerUiState,
    onQuickSimPlayToggle: () -> Unit,
    onSelectTab: (NavTab) -> Unit,
    onDeselectFlight: () -> Unit,
    radarPaneContent: @Composable () -> Unit,
    flightsPaneContent: @Composable (Boolean) -> Unit,
    atcConsoleContent: @Composable (Boolean?, (() -> Unit)?, Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        when (uiState.activeTab) {
            NavTab.RADAR -> {
                Box(modifier = Modifier.fillMaxSize().testTag("primary_radar_pane")) {
                    radarPaneContent()

                    uiState.selectedFlight?.let { sel ->
                        CompactSelectedFlightBar(
                            callsign = sel.displayCallsign,
                            subtitle = "${String.format(Locale.US, "%,d", sel.altitudeFeet)} ft · ${sel.groundSpeedKnots} kt · ${uiState.activeRadioMode.badgeLabel(uiState.uiLanguage)}",
                            isSimPlaying = uiState.activeRadioMode == ActiveRadioMode.SIMULATED_ATC,
                            onQuickPlayToggle = onQuickSimPlayToggle,
                            onOpenRadioConsole = { onSelectTab(NavTab.RADIO) },
                            onDeselectFlight = onDeselectFlight,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(10.dp)
                        )
                    }
                }
            }

            NavTab.FLIGHTS -> {
                flightsPaneContent(true)
            }

            NavTab.RADIO -> {
                atcConsoleContent(null, null, true)
            }
        }
    }
}

@Composable
internal fun DualPaneFoldableOrTabletWorkspace(
    uiState: FlightTrackerUiState,
    detectedPosture: FormFactorPosture,
    foldingFeature: FoldingFeature?,
    mediumShowRightAtcPane: Boolean,
    dualPanePrimaryFraction: Float,
    onUpdateMediumShowRightAtcPane: (Boolean) -> Unit,
    onUpdateDualPanePrimaryFraction: (Float) -> Unit,
    onSelectTab: (NavTab) -> Unit,
    onQuickSimPlayToggle: () -> Unit,
    onDeselectFlight: () -> Unit,
    radarPaneContent: @Composable () -> Unit,
    flightsPaneContent: @Composable (Boolean) -> Unit,
    atcConsoleContent: @Composable (Boolean?, (() -> Unit)?, Boolean) -> Unit
) {
    val density = LocalDensity.current
    Row(modifier = Modifier.fillMaxSize()) {
        RadarNavigationRail(
            isTabSelected = { tab ->
                when (tab) {
                    NavTab.RADAR -> uiState.activeTab == NavTab.RADAR
                    NavTab.FLIGHTS -> uiState.activeTab == NavTab.FLIGHTS
                    NavTab.RADIO -> mediumShowRightAtcPane
                }
            },
            onSelectTab = { tab ->
                when (tab) {
                    NavTab.RADAR -> {
                        if (uiState.activeTab == NavTab.RADAR) {
                            onUpdateMediumShowRightAtcPane(!mediumShowRightAtcPane)
                        } else {
                            onSelectTab(NavTab.RADAR)
                        }
                    }
                    NavTab.FLIGHTS -> {
                        onSelectTab(if (uiState.activeTab == NavTab.FLIGHTS) NavTab.RADAR else NavTab.FLIGHTS)
                    }
                    NavTab.RADIO -> {
                        onUpdateMediumShowRightAtcPane(!mediumShowRightAtcPane)
                    }
                }
            }
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(end = 10.dp, bottom = 8.dp)
        ) {
            val availWidthDp = maxWidth
            val dividerWidthDp = 18.dp
            val minSecondaryDp = 260.dp
            val minPrimaryDp = 420.dp.coerceAtMost((availWidthDp - minSecondaryDp - dividerWidthDp).coerceAtLeast(300.dp))
            val maxPrimaryDp = (availWidthDp - minSecondaryDp - dividerWidthDp).coerceAtLeast(minPrimaryDp)

            val bookHingePrimaryDp = if (detectedPosture == FormFactorPosture.FOLDABLE_BOOK && foldingFeature != null) {
                val hingeLeftDp = with(density) { foldingFeature.bounds.left.toDp() } - 88.dp
                hingeLeftDp.coerceIn(minPrimaryDp, maxPrimaryDp)
            } else {
                null
            }

            val primaryWidthDp: Dp = if (!mediumShowRightAtcPane) {
                availWidthDp
            } else {
                bookHingePrimaryDp
                    ?: (availWidthDp * dualPanePrimaryFraction).coerceIn(minPrimaryDp, maxPrimaryDp)
            }

            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(primaryWidthDp)
                        .fillMaxHeight()
                        .testTag("primary_radar_pane")
                ) {
                    if (uiState.activeTab == NavTab.FLIGHTS) {
                        flightsPaneContent(false)
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            radarPaneContent()
                            if (!mediumShowRightAtcPane) {
                                uiState.selectedFlight?.let { sel ->
                                    CompactSelectedFlightBar(
                                        callsign = sel.displayCallsign,
                                        subtitle = "${String.format(Locale.US, "%,d", sel.altitudeFeet)} ft · ${sel.groundSpeedKnots} kt · ${uiState.activeRadioMode.badgeLabel(uiState.uiLanguage)}",
                                        isSimPlaying = uiState.activeRadioMode == ActiveRadioMode.SIMULATED_ATC,
                                        onQuickPlayToggle = onQuickSimPlayToggle,
                                        onOpenRadioConsole = { onUpdateMediumShowRightAtcPane(true) },
                                        onDeselectFlight = onDeselectFlight,
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (mediumShowRightAtcPane) {
                    VerticalPaneSplitDivider(
                        contentDesc = tr("ペイン幅を調整", "Resize pane"),
                        onDragDeltaPx = { deltaPx ->
                            val availPx = with(density) { availWidthDp.toPx() }.coerceAtLeast(1f)
                            onUpdateDualPanePrimaryFraction(
                                (dualPanePrimaryFraction + deltaPx / availPx).coerceIn(0.42f, 0.72f)
                            )
                        },
                        modifier = Modifier.testTag("dual_pane_divider")
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("atc_detail_right_pane")
                    ) {
                        val isDualWide = dualPanePrimaryFraction < 0.52f
                        atcConsoleContent(
                            isDualWide,
                            { onUpdateDualPanePrimaryFraction(if (isDualWide) 0.56f else 0.46f) },
                            false
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DesktopThreePaneWorkspace(
    uiState: FlightTrackerUiState,
    desktopShowLeftFlightsPane: Boolean,
    desktopShowRightAtcPane: Boolean,
    laptopLeftPaneDpFloat: Float,
    laptopRightPaneDpFloat: Float,
    onToggleMaximizeRadar: () -> Unit,
    onToggleLeftFlightsPane: () -> Unit,
    onToggleRightAtcPane: () -> Unit,
    onShowRightAtcPane: () -> Unit,
    onUpdateLeftPaneDp: (Float) -> Unit,
    onUpdateRightPaneDp: (Float) -> Unit,
    onQuickSimPlayToggle: () -> Unit,
    onDeselectFlight: () -> Unit,
    radarPaneContent: @Composable () -> Unit,
    flightsPaneContent: @Composable (Boolean) -> Unit,
    atcConsoleContent: @Composable (Boolean?, (() -> Unit)?, Boolean) -> Unit
) {
    val density = LocalDensity.current
    val isRadarMaximized = !desktopShowLeftFlightsPane && !desktopShowRightAtcPane
    Row(modifier = Modifier.fillMaxSize()) {
        RadarNavigationRail(
            isTabSelected = { tab ->
                when (tab) {
                    NavTab.RADAR -> isRadarMaximized
                    NavTab.FLIGHTS -> desktopShowLeftFlightsPane
                    NavTab.RADIO -> desktopShowRightAtcPane
                }
            },
            onSelectTab = { tab ->
                when (tab) {
                    NavTab.RADAR -> onToggleMaximizeRadar()
                    NavTab.FLIGHTS -> onToggleLeftFlightsPane()
                    NavTab.RADIO -> onToggleRightAtcPane()
                }
            }
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(end = 12.dp, bottom = 10.dp)
        ) {
            val availWidthDp = maxWidth
            val minCenterRadarDp = 420f
            val dividerReserve = (if (desktopShowLeftFlightsPane) 18f else 0f) +
                (if (desktopShowRightAtcPane) 18f else 0f)
            val reservedLeft = if (desktopShowLeftFlightsPane) 260f else 0f
            val maxRightBound = (availWidthDp.value - reservedLeft - minCenterRadarDp - dividerReserve)
                .coerceIn(320f, 720f)
            val rightWidthDp = laptopRightPaneDpFloat.dp.coerceIn(320.dp, maxRightBound.dp)
            val reservedRight = if (desktopShowRightAtcPane) rightWidthDp.value else 0f
            val maxLeftBound = (availWidthDp.value - reservedRight - minCenterRadarDp - dividerReserve)
                .coerceIn(260f, 460f)
            val leftWidthDp = laptopLeftPaneDpFloat.dp.coerceIn(260.dp, maxLeftBound.dp)

            Row(modifier = Modifier.fillMaxSize()) {
                // Pane 1: Toggleable Left Flights Directory
                if (desktopShowLeftFlightsPane) {
                    Box(
                        modifier = Modifier
                            .width(leftWidthDp)
                            .fillMaxHeight()
                            .testTag("desktop_flights_left_pane")
                    ) {
                        flightsPaneContent(false)
                    }

                    VerticalPaneSplitDivider(
                        contentDesc = tr("左ペイン境界をドラッグして幅を調整", "Drag left divider to resize pane"),
                        onDragDeltaPx = { dx ->
                            val deltaDp = dx / density.density
                            val maxAllowed = (availWidthDp.value - reservedRight - minCenterRadarDp - dividerReserve)
                                .coerceAtLeast(260f)
                            onUpdateLeftPaneDp(
                                (laptopLeftPaneDpFloat + deltaDp).coerceIn(260f, maxAllowed.coerceAtMost(460f))
                            )
                        },
                        modifier = Modifier.testTag("desktop_left_divider")
                    )
                }

                // Pane 2: Center Interactive World Radar Map
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("primary_radar_pane")
                ) {
                    radarPaneContent()

                    if (!desktopShowRightAtcPane) {
                        uiState.selectedFlight?.let { sel ->
                            CompactSelectedFlightBar(
                                callsign = sel.displayCallsign,
                                subtitle = "${String.format(Locale.US, "%,d", sel.altitudeFeet)} ft · ${sel.groundSpeedKnots} kt · ${uiState.activeRadioMode.badgeLabel(uiState.uiLanguage)}",
                                isSimPlaying = uiState.activeRadioMode == ActiveRadioMode.SIMULATED_ATC,
                                onQuickPlayToggle = onQuickSimPlayToggle,
                                onOpenRadioConsole = onShowRightAtcPane,
                                onDeselectFlight = onDeselectFlight,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(12.dp)
                            )
                        }
                    }
                }

                // Pane 3: Toggleable Right Dual-Mode ATC Radio & Flight Telemetry Console
                if (desktopShowRightAtcPane) {
                    VerticalPaneSplitDivider(
                        contentDesc = tr("右ペイン境界をドラッグして幅を調整", "Drag right divider to resize pane"),
                        onDragDeltaPx = { dx ->
                            val deltaDp = -dx / density.density
                            val maxAllowed = (availWidthDp.value - reservedLeft - minCenterRadarDp - dividerReserve)
                                .coerceAtLeast(320f)
                            onUpdateRightPaneDp(
                                (laptopRightPaneDpFloat + deltaDp).coerceIn(320f, maxAllowed.coerceAtMost(720f))
                            )
                        },
                        modifier = Modifier.testTag("desktop_right_divider")
                    )

                    Box(
                        modifier = Modifier
                            .width(rightWidthDp)
                            .fillMaxHeight()
                            .testTag("atc_detail_right_pane")
                    ) {
                        val isWide = laptopRightPaneDpFloat >= 500f
                        atcConsoleContent(
                            isWide,
                            { onUpdateRightPaneDp(if (isWide) 416f else 560f.coerceAtMost(maxRightBound)) },
                            false
                        )
                    }
                }
            }
        }
    }
}
