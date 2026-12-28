package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.domain.model.FlightCollectionViewMode
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun FlightCollectionPane(
    flights: List<FlightState>,
    selectedIcao24: String?,
    searchQuery: String,
    regionFilter: RegionFilter,
    viewMode: FlightCollectionViewMode,
    searchFocusRequester: FocusRequester,
    practicalBriefing: FlightPracticalBriefing? = null,
    onSearchQueryChanged: (String) -> Unit,
    onSubmitPreFlightLookup: (() -> Unit)? = null,
    onShowPreFlightRouteOnMap: (() -> Unit)? = null,
    onOpenPreFlightDetailPane: (() -> Unit)? = null,
    onOpenOfficialScheduleUrl: ((String) -> Unit)? = null,
    onRegionSelected: (RegionFilter) -> Unit,
    onViewModeChanged: (FlightCollectionViewMode) -> Unit,
    onFlightSelected: (String?) -> Unit,
    onTextFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalUiLanguage.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var localSearchTfv by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(searchQuery, TextRange(searchQuery.length)))
    }
    LaunchedEffect(searchQuery) {
        if (localSearchTfv.text != searchQuery) {
            localSearchTfv = TextFieldValue(searchQuery, TextRange(searchQuery.length))
        }
    }

    val chipRowState = rememberLazyListState()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            // Header Row (<= 2 rows budget above list)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = localSearchTfv,
                    onValueChange = { next ->
                        localSearchTfv = next
                        onSearchQueryChanged(next.text)
                    },
                    singleLine = true,
                    shape = CircleShape,
                    placeholder = {
                        Text(
                            tr("便名・出発予定便(例: JL6)・航空会社で検索", "Search live or upcoming flight (e.g. JL6)"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null)
                    },
                    trailingIcon = if (localSearchTfv.text.isNotEmpty()) {
                        {
                            RadarTooltipIconButton(
                                tooltip = tr("検索をクリア", "Clear search"),
                                onClick = {
                                    localSearchTfv = TextFieldValue("", TextRange.Zero)
                                    onSearchQueryChanged("")
                                }
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = tr("検索をクリア", "Clear search"))
                            }
                        }
                    } else null,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 480.dp)
                        .focusRequester(searchFocusRequester)
                        .onFocusChanged { onTextFocusChanged(it.isFocused) }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Tab) {
                                focusManager.moveFocus(
                                    if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next
                                )
                                true
                            } else if (event.type == KeyEventType.KeyDown &&
                                (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                flights.isEmpty() &&
                                FlightCallsignNormalizer.parse(localSearchTfv.text) != null
                            ) {
                                onSubmitPreFlightLookup?.invoke()
                                true
                            } else {
                                false
                            }
                        }
                        .testTag("flight_search_input")
                )

                Spacer(Modifier.width(6.dp))

                RadarTooltipIconButton(
                    tooltip = if (viewMode == FlightCollectionViewMode.LIST) {
                        tr("グリッド表示に切替", "Switch to grid view")
                    } else {
                        tr("リスト表示に切替", "Switch to list view")
                    },
                    onClick = {
                        onViewModeChanged(
                            if (viewMode == FlightCollectionViewMode.LIST) {
                                FlightCollectionViewMode.GRID
                            } else {
                                FlightCollectionViewMode.LIST
                            }
                        )
                    },
                    modifier = Modifier.testTag("toggle_collection_view_mode")
                ) {
                    Icon(
                        imageVector = if (viewMode == FlightCollectionViewMode.LIST) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList,
                        contentDescription = tr("表示切替", "Toggle view")
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Single horizontal LazyRow of compact region filters (supports Shift+Scroll)
            LazyRow(
                state = chipRowState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.type == PointerEventType.Scroll && ev.keyboardModifiers.isShiftPressed) {
                                    val delta = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                    if (delta.isFinite() && delta != 0f) {
                                        scope.launch { chipRowState.scrollBy(delta * 48f) }
                                        ev.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                    }
            ) {
                items(RegionFilter.entries) { region ->
                    FilterChip(
                        selected = regionFilter == region,
                        onClick = { onRegionSelected(region) },
                        label = {
                            Text(
                                text = region.label(lang),
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("region_chip_${region.name}")
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Flight Collection Body (>= 50% viewport height on compact screens + visible draggable scrollbar)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (flights.isEmpty()) {
                    val parsedCandidate = remember(searchQuery) { FlightCallsignNormalizer.parse(searchQuery) }
                    if (selectedIcao24 == null && practicalBriefing != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 4.dp)
                        ) {
                            CompactPreFlightCollectionCard(
                                briefing = practicalBriefing,
                                onShowRouteOnMap = { onShowPreFlightRouteOnMap?.invoke() },
                                onOpenFullBriefingPane = { onOpenPreFlightDetailPane?.invoke() },
                                onOpenOfficialScheduleUrl = { url -> onOpenOfficialScheduleUrl?.invoke(url) }
                            )
                        }
                    } else if (parsedCandidate != null && onSubmitPreFlightLookup != null) {
                        Column(
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp)
                        ) {
                            Text(
                                text = tr(
                                    "現在上空に ${parsedCandidate.dualDisplayLabel} は飛行していません",
                                    "${parsedCandidate.dualDisplayLabel} is not currently airborne"
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(
                                onClick = onSubmitPreFlightLookup,
                                shape = CircleShape,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .testTag("lookup_preflight_plan_button")
                            ) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    tr(
                                        "${parsedCandidate.dualDisplayLabel} の出発予定・事前計画を表示",
                                        "View Pre-Flight Plan for ${parsedCandidate.dualDisplayLabel}"
                                    )
                                )
                            }
                        }
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Text(
                                text = tr("該当する航空機が見つかりません", "No matching aircraft found"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                } else if (viewMode == FlightCollectionViewMode.LIST) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) {
                            items(flights, key = { it.icao24 }) { flight ->
                                FlightListItemCard(
                                    flight = flight,
                                    isSelected = flight.icao24 == selectedIcao24,
                                    onClick = {
                                        // Clicking an already-selected row toggles selection off!
                                        onFlightSelected(if (flight.icao24 == selectedIcao24) null else flight.icao24)
                                    }
                                )
                            }
                        }
                        VerticalLazyListScrollbar(listState = listState)
                    }
                } else {
                    Row(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 132.dp),
                            state = gridState,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) {
                            items(flights, key = { it.icao24 }) { flight ->
                                FlightGridItemCard(
                                    flight = flight,
                                    isSelected = flight.icao24 == selectedIcao24,
                                    onClick = {
                                        onFlightSelected(if (flight.icao24 == selectedIcao24) null else flight.icao24)
                                    }
                                )
                            }
                        }
                        VerticalLazyGridScrollbar(gridState = gridState)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlightListItemCard(
    flight: FlightState,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val lang = LocalUiLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("flight_item_${flight.icao24}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            val isHeli = remember(flight.aircraftType, flight.callsign) {
                AircraftCategoryCatalog.isHelicopter(flight)
            }
            Icon(
                imageVector = if (isHeli) HelicopterGlyphVector else Icons.Default.Flight,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.rotate(flight.headingDeg)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = flight.displayCallsign,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    flight.aircraftType?.let { acType ->
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isHeli) "🚁 $acType" else acType,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                val airlineProfile = remember(flight.displayCallsign, flight.registration) {
                    AirlineCatalog.resolveFromCallsign(flight.displayCallsign, flight.registration)
                }
                val explicitOwner = flight.registeredOwner?.trim()?.takeIf {
                    it.isNotEmpty() && !it.equals("Private", ignoreCase = true)
                }
                val heliRole = AircraftCategoryCatalog.resolveHelicopterRoleLabel(flight, lang)
                val operatorText = when {
                    isHeli && explicitOwner != null && heliRole != null -> "$explicitOwner · $heliRole"
                    heliRole != null -> heliRole
                    airlineProfile != null && airlineProfile.code != "GA" -> airlineProfile.name(lang)
                    explicitOwner != null -> explicitOwner
                    airlineProfile != null -> airlineProfile.name(lang)
                    else -> flight.originCountry
                }
                val phaseText = if (isHeli) {
                    AircraftCategoryCatalog.resolveHelicopterActivityLabel(flight, lang)
                } else {
                    flight.flightPhase.label(lang)
                }
                Text(
                    text = "$operatorText · $phaseText",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (flight.onGround) "GND" else "${String.format(Locale.US, "%,d", flight.altitudeFeet)} ft",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${flight.groundSpeedKnots} kt · ${flight.headingDeg.toInt()}°",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FlightGridItemCard(
    flight: FlightState,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val lang = LocalUiLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 120.dp, minHeight = 76.dp)
            .clip(RoundedCornerShape(12.dp))
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("flight_item_${flight.icao24}")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val isHeli = remember(flight.aircraftType, flight.callsign) {
                    AircraftCategoryCatalog.isHelicopter(flight)
                }
                Icon(
                    imageVector = if (isHeli) HelicopterGlyphVector else Icons.Default.Flight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.rotate(flight.headingDeg)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = flight.displayCallsign,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (flight.onGround) tr("地上 (GND)", "Ground (GND)") else "${String.format(Locale.US, "%,d", flight.altitudeFeet)} ft",
                style = MaterialTheme.typography.labelLarge
            )
            val airlineProfile = remember(flight.displayCallsign, flight.registration) {
                AirlineCatalog.resolveFromCallsign(flight.displayCallsign, flight.registration)
            }
            Text(
                text = "${flight.groundSpeedKnots} kt · ${airlineProfile?.name(lang) ?: flight.aircraftType ?: flight.originCountry}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
