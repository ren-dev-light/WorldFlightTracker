package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.audio.AudioRouteOption
import com.ren.worldflighttracker.data.AiTranscriptionConfig
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AiTranscriberState
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcFacilityContext
import com.ren.worldflighttracker.domain.model.AtcTransmission
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.FlightStopoverBreak
import com.ren.worldflighttracker.domain.model.LiveAtcMiniSession
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.LocalSdrRadioSession
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TranscriptThreadFilter
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * Dual-mode ATC Radio & Flight Telemetry Console Pane (Right pane on Laptop/Tablet/Foldable,
 * `RADIO` tab on Phone):
 * - Coordinates [SelectedFlightTelemetryCard], [SimulatedAtcSectionCard], [LiveAtcInPaneConsoleSection],
 *   [LiveAtcAiTranscriptionSection], [NearbyRadioCallsignGuideSection], and selectable/copyable
 *   Simulated ATC transcripts.
 * - Preserves live `REAL LIVE ATC` playback and callsign guide even when the user deselects an aircraft.
 */
@Composable
fun AtcRadioConsolePane(
    selectedFlight: FlightState?,
    allFlights: List<FlightState> = emptyList(),
    liveAtcSession: LiveAtcMiniSession? = null,
    localSdrSession: LocalSdrRadioSession? = null,
    liveAtcWebController: LiveAtcWebController? = null,
    selectedAirlineDisplay: String? = null,
    selectedCallsignIata: String? = null,
    practicalBriefing: FlightPracticalBriefing? = null,
    isTerminalGuideExpanded: Boolean = false,
    onToggleTerminalGuide: (() -> Unit)? = null,
    onOpenOfficialScheduleUrl: ((String) -> Unit)? = null,
    onFocusPlannedRouteOnMap: (() -> Unit)? = null,
    onClearPreFlightBriefing: (() -> Unit)? = null,
    originAirport: AirportHub? = null,
    destinationAirport: AirportHub?,
    isRouteConfirmedSchedule: Boolean = false,
    isRouteLookupInProgress: Boolean = false,
    flightStopovers: List<FlightStopoverBreak> = emptyList(),
    hasPriorFlightLegs: Boolean = false,
    showPriorFlightLegs: Boolean = true,
    onTogglePriorFlightLegs: (() -> Unit)? = null,
    facilityContext: AtcFacilityContext?,
    metar: MetarWeather?,
    transmissions: List<AtcTransmission>,
    activeTransmissionId: String?,
    activeRadioMode: ActiveRadioMode,
    loopSectorChatter: Boolean,
    audioRoutes: List<AudioRouteOption>,
    selectedAudioRouteId: Int?,
    isWidePaneExpanded: Boolean? = null,
    onToggleWidePane: (() -> Unit)? = null,
    onStartSimulatedAtc: () -> Unit,
    onStopSimulatedAtc: () -> Unit,
    onToggleLoopChatter: (Boolean) -> Unit,
    onSelectAudioRoute: (Int?) -> Unit,
    onOpenLiveAtcMiniPlayer: ((AirportHub, String) -> Unit)? = null,
    onSelectLiveAtcChannel: ((String) -> Unit)? = null,
    onSetLiveAtcPaused: ((Boolean) -> Unit)? = null,
    onToggleLiveAtcWebFrameDetails: (() -> Unit)? = null,
    onCloseLiveAtcSession: (() -> Unit)? = null,
    onLaunchLiveAtcExternal: (String) -> Unit,
    onStartLocalSdrStream: ((AirportHub?) -> Unit)? = null,
    onStopLocalSdrStream: ((Boolean) -> Unit)? = null,
    aiConfig: AiTranscriptionConfig = AiTranscriptionConfig(),
    aiTranscriberState: AiTranscriberState = AiTranscriberState.OFF,
    aiCaptureAudioLevel: Float = 0f,
    aiRecordingElapsedSec: Float = 0f,
    aiInFlightCount: Int = 0,
    aiTranscriberError: String? = null,
    aiLastActivityNote: String? = null,
    liveAtcTranscripts: List<LiveAtcTranscriptEntry> = emptyList(),
    activeTranscriptFilter: TranscriptThreadFilter? = null,
    onToggleTranscriptFilter: ((LiveAtcTranscriptEntry) -> Unit)? = null,
    onClearTranscriptFilter: (() -> Unit)? = null,
    onToggleAiTranscription: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    onClearLiveAtcTranscripts: (() -> Unit)? = null,
    onSelectFlightFromGuide: ((String) -> Unit)? = null,
    highlightedRunwayAirportIcao: String? = null,
    highlightedRunwayIdents: Set<String> = emptySet(),
    onFocusAirportRunways: ((AirportHub) -> Unit)? = null,
    onFocusOnRadar: () -> Unit,
    onPrintBriefing: () -> Unit,
    onDeselectFlight: (() -> Unit)? = null,
    onTextFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalUiLanguage.current
    val scrollState = rememberScrollState()
    val helicopterIcao24s = remember(allFlights) {
        allFlights.asSequence()
            .filter { AircraftCategoryCatalog.isHelicopter(it) }
            .mapTo(HashSet()) { it.icao24 }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxSize()
    ) {
        if (selectedFlight == null) {
            val activeLiveAirport = liveAtcSession?.let {
                it.airportHub ?: WorldAirportCatalog.findByIcao(it.airportIcao)
            }
            val activeLocalAirport = localSdrSession?.let {
                it.airportHub ?: it.airportIcao.takeIf(String::isNotBlank)?.let(WorldAirportCatalog::findByIcao)
            }
            val preferLocalUnselectedCard = localSdrSession != null &&
                (activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM || activeLiveAirport == null)

            if (activeLiveAirport != null || localSdrSession != null || practicalBriefing != null) {
                // Keep showing Pre-Flight Plan Card and/or In-Pane LiveATC / Local SDR Console when no live aircraft is selected
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(scrollState)
                            .padding(16.dp)
                    ) {
                        if (practicalBriefing != null) {
                            FlightPracticalBriefingCard(
                                briefing = practicalBriefing,
                                isStandalonePreFlightHeader = true,
                                isTerminalGuideExpanded = isTerminalGuideExpanded,
                                hasScheduleApiKey = aiConfig.hasScheduleApiKey,
                                onToggleTerminalGuide = { onToggleTerminalGuide?.invoke() },
                                onOpenOfficialScheduleUrl = { url -> onOpenOfficialScheduleUrl?.invoke(url) },
                                onOpenScheduleByokSettings = onOpenAiSettings,
                                onFocusPlannedRouteOnMap = onFocusPlannedRouteOnMap,
                                onSelectTurnaroundFlight = onSelectFlightFromGuide,
                                onCloseStandalonePreFlight = onClearPreFlightBriefing
                            )
                        }
                        if (preferLocalUnselectedCard) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(
                                        text = "REAL LIVE ATC · ${localSdrSession.airportDisplayName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (activeLocalAirport != null) {
                                        val localBarHighlights = if (
                                            highlightedRunwayAirportIcao == null ||
                                            highlightedRunwayAirportIcao.equals(activeLocalAirport.icao, ignoreCase = true)
                                        ) {
                                            highlightedRunwayIdents
                                        } else {
                                            emptySet()
                                        }
                                        AirportRunwaySummaryBar(
                                            airport = activeLocalAirport,
                                            highlightedRunwayIdents = localBarHighlights,
                                            onZoomToRunways = onFocusAirportRunways?.let { cb -> { cb(activeLocalAirport) } }
                                        )
                                    }
                                    LocalSdrInPaneConsoleSection(
                                        localSdrConfig = aiConfig.localSdr,
                                        session = localSdrSession,
                                        fallbackAirport = activeLocalAirport,
                                        onStartStream = { hub -> onStartLocalSdrStream?.invoke(hub) },
                                        onStopStream = { close -> onStopLocalSdrStream?.invoke(close) }
                                    )
                                    LiveAtcAiTranscriptionSection(
                                        aiConfig = aiConfig,
                                        transcriberState = aiTranscriberState,
                                        audioLevel = aiCaptureAudioLevel,
                                        recordingElapsedSec = aiRecordingElapsedSec,
                                        inFlightAiCount = aiInFlightCount,
                                        errorMessage = aiTranscriberError,
                                        lastActivityNote = aiLastActivityNote,
                                        transcripts = liveAtcTranscripts,
                                        activeThreadFilter = activeTranscriptFilter,
                                        activeRadioAirport = activeLocalAirport,
                                        helicopterIcao24s = helicopterIcao24s,
                                        onToggleTranscriptThread = { onToggleTranscriptFilter?.invoke(it) },
                                        onClearTranscriptThread = { onClearTranscriptFilter?.invoke() },
                                        onToggleTranscription = { onToggleAiTranscription?.invoke() },
                                        onOpenAiSettings = { onOpenAiSettings?.invoke() },
                                        onClearTranscripts = { onClearLiveAtcTranscripts?.invoke() },
                                        onSelectFlightOnRadar = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) }
                                    )
                                }
                            }
                            if (activeLocalAirport != null) {
                                NearbyRadioCallsignGuideSection(
                                    referenceAirport = activeLocalAirport,
                                    selectedIcao24 = null,
                                    allFlights = allFlights,
                                    onSelectFlight = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) },
                                    onTextFocusChanged = onTextFocusChanged
                                )
                            }
                        } else if (activeLiveAirport != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(
                                        text = "REAL LIVE ATC · ${activeLiveAirport.displayNameWithCodes(lang)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val liveBarHighlights = if (
                                        highlightedRunwayAirportIcao == null ||
                                        highlightedRunwayAirportIcao.equals(activeLiveAirport.icao, ignoreCase = true)
                                    ) {
                                        highlightedRunwayIdents
                                    } else {
                                        emptySet()
                                    }
                                    AirportRunwaySummaryBar(
                                        airport = activeLiveAirport,
                                        highlightedRunwayIdents = liveBarHighlights,
                                        onZoomToRunways = onFocusAirportRunways?.let { cb -> { cb(activeLiveAirport) } }
                                    )
                                    LiveAtcInPaneConsoleSection(
                                        airport = activeLiveAirport,
                                        liveAtcUrl = liveAtcSession.url,
                                        recommendedHintJa = AtcPhraseologyEngine.recommendLiveAtcChannelHintForRole(
                                            liveAtcSession.targetSectorRole,
                                            lang
                                        ),
                                        session = liveAtcSession,
                                        controller = liveAtcWebController,
                                        onStartForAirport = { hub, url -> onOpenLiveAtcMiniPlayer?.invoke(hub, url) },
                                        onSelectChannel = { chId -> onSelectLiveAtcChannel?.invoke(chId) },
                                        onSetPaused = { paused -> onSetLiveAtcPaused?.invoke(paused) },
                                        onToggleWebFrameDetails = { onToggleLiveAtcWebFrameDetails?.invoke() },
                                        onDisconnect = { onCloseLiveAtcSession?.invoke() },
                                        onOpenExternalBrowser = onLaunchLiveAtcExternal
                                    )
                                    LiveAtcAiTranscriptionSection(
                                        aiConfig = aiConfig,
                                        transcriberState = aiTranscriberState,
                                        audioLevel = aiCaptureAudioLevel,
                                        recordingElapsedSec = aiRecordingElapsedSec,
                                        inFlightAiCount = aiInFlightCount,
                                        errorMessage = aiTranscriberError,
                                        lastActivityNote = aiLastActivityNote,
                                        transcripts = liveAtcTranscripts,
                                        activeThreadFilter = activeTranscriptFilter,
                                        activeRadioAirport = activeLiveAirport,
                                        helicopterIcao24s = helicopterIcao24s,
                                        onToggleTranscriptThread = { onToggleTranscriptFilter?.invoke(it) },
                                        onClearTranscriptThread = { onClearTranscriptFilter?.invoke() },
                                        onToggleTranscription = { onToggleAiTranscription?.invoke() },
                                        onOpenAiSettings = { onOpenAiSettings?.invoke() },
                                        onClearTranscripts = { onClearLiveAtcTranscripts?.invoke() },
                                        onSelectFlightOnRadar = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) }
                                    )
                                }
                            }
                            NearbyRadioCallsignGuideSection(
                                referenceAirport = activeLiveAirport,
                                selectedIcao24 = null,
                                allFlights = allFlights,
                                onSelectFlight = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) },
                                onTextFocusChanged = onTextFocusChanged
                            )
                        }
                    }
                    VerticalColumnScrollbar(scrollState = scrollState)
                }
                return@Surface
            }

            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Radio,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = tr(
                        "地図上の航空機をタップするか、便一覧から選択してください",
                        "Tap any aircraft on the map or select one from Flights"
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = tr(
                        "飛行済み軌跡（実線）・予定大圏航路（破線）の表示と同時に、このペイン内で再現ATC音声や担当管制塔のLiveATCライブ無線をワンタップで再生・停止できます。",
                        "View traveled tracks (solid) and planned geodesic routes (dashed), and listen to Simulated VHF ATC or real LiveATC tower/approach streams right in this pane."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onOpenAiSettings != null) {
                    Spacer(Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = onOpenAiSettings,
                        shape = CircleShape,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("empty_pane_ai_settings_button")
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (aiConfig.hasApiKeyForSelectedProvider) {
                                tr(
                                    "AI文字起こし設定済み (${aiConfig.provider.name} · ${aiConfig.targetLanguage.displayLabel})",
                                    "AI Transcription Ready (${aiConfig.provider.name} · ${aiConfig.targetLanguage.displayLabel})"
                                )
                            } else {
                                tr(
                                    "AI文字起こし・APIキーを設定 (Gemini等)",
                                    "Set Up AI Transcription & API Key (Gemini, etc.)"
                                )
                            }
                        )
                    }
                }
                if (aiConfig.localSdr.hasActiveAirbandStream && onStartLocalSdrStream != null) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { onStartLocalSdrStream(null) },
                        shape = CircleShape,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("empty_pane_start_local_sdr_button")
                    ) {
                        Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr(
                                "▶ ローカルSDR無線を再生 (Experimental)",
                                "▶ Play Local SDR Radio (Experimental)"
                            )
                        )
                    }
                }
            }
            return@Surface
        }

        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(scrollState)
                    .padding(16.dp)
            ) {
                // 1. Active Audio Source Distinction Banner + Optional One-Click Pane Width Expand Button
                val bannerContainerColor = when (activeRadioMode) {
                    ActiveRadioMode.NONE -> MaterialTheme.colorScheme.surfaceContainer
                    ActiveRadioMode.SIMULATED_ATC -> MaterialTheme.colorScheme.tertiaryContainer
                    ActiveRadioMode.LIVE_ATC_EXTERNAL,
                    ActiveRadioMode.LOCAL_SDR_STREAM -> MaterialTheme.colorScheme.primaryContainer
                }
                val bannerContentColor = when (activeRadioMode) {
                    ActiveRadioMode.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
                    ActiveRadioMode.SIMULATED_ATC -> MaterialTheme.colorScheme.onTertiaryContainer
                    ActiveRadioMode.LIVE_ATC_EXTERNAL,
                    ActiveRadioMode.LOCAL_SDR_STREAM -> MaterialTheme.colorScheme.onPrimaryContainer
                }

                Surface(
                    color = bannerContainerColor,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("radio_mode_status_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = bannerContentColor
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("現在の無線ソース", "Active Radio Source"),
                                style = MaterialTheme.typography.labelMedium,
                                color = bannerContentColor
                            )
                            Text(
                                text = activeRadioMode.badgeLabel(lang),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = bannerContentColor
                            )
                        }
                        if (onToggleWidePane != null && isWidePaneExpanded != null) {
                            RadarTooltipIconButton(
                                tooltip = if (isWidePaneExpanded) {
                                    tr("右ペインを標準幅に戻す", "Restore standard pane width")
                                } else {
                                    tr("右ペインをワイド表示に広げる", "Expand right pane width")
                                },
                                onClick = onToggleWidePane,
                                modifier = Modifier.testTag("toggle_right_pane_width_button")
                            ) {
                                Icon(
                                    imageVector = if (isWidePaneExpanded) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                                    contentDescription = tr("右ペイン幅切替", "Toggle right pane width"),
                                    tint = bannerContentColor
                                )
                            }
                        }
                    }
                }

                // 2. Selected Aircraft Telemetry & Route Summary Card
                SelectedFlightTelemetryCard(
                    selectedFlight = selectedFlight,
                    selectedAirlineDisplay = selectedAirlineDisplay,
                    selectedCallsignIata = selectedCallsignIata,
                    originAirport = originAirport,
                    destinationAirport = destinationAirport,
                    isRouteConfirmedSchedule = isRouteConfirmedSchedule,
                    isRouteLookupInProgress = isRouteLookupInProgress,
                    flightStopovers = flightStopovers,
                    hasPriorFlightLegs = hasPriorFlightLegs,
                    showPriorFlightLegs = showPriorFlightLegs,
                    referenceAirportForTz = facilityContext?.airport,
                    onTogglePriorFlightLegs = onTogglePriorFlightLegs,
                    onFocusOnRadar = onFocusOnRadar,
                    onPrintBriefing = onPrintBriefing,
                    onDeselectFlight = onDeselectFlight
                )

                // 2.5. Live Today Operational Health, ETA, Delay Diagnostics & Terminal Walking Guide Card
                if (practicalBriefing != null) {
                    FlightPracticalBriefingCard(
                        briefing = practicalBriefing,
                        isStandalonePreFlightHeader = false,
                        isTerminalGuideExpanded = isTerminalGuideExpanded,
                        hasScheduleApiKey = aiConfig.hasScheduleApiKey,
                        onToggleTerminalGuide = { onToggleTerminalGuide?.invoke() },
                        onOpenOfficialScheduleUrl = { url -> onOpenOfficialScheduleUrl?.invoke(url) },
                        onOpenScheduleByokSettings = onOpenAiSettings,
                        onFocusPlannedRouteOnMap = onFocusPlannedRouteOnMap,
                        onSelectTurnaroundFlight = onSelectFlightFromGuide
                    )
                }

                // 3. Mode B Card: Simulated VHF ATC Synthesizer
                SimulatedAtcSectionCard(
                    facilityContext = facilityContext,
                    metar = metar,
                    activeRadioMode = activeRadioMode,
                    loopSectorChatter = loopSectorChatter,
                    audioRoutes = audioRoutes,
                    selectedAudioRouteId = selectedAudioRouteId,
                    onStartSimulatedAtc = onStartSimulatedAtc,
                    onStopSimulatedAtc = onStopSimulatedAtc,
                    onToggleLoopChatter = onToggleLoopChatter,
                    onSelectAudioRoute = onSelectAudioRoute
                )

                // 4. Mode A Card: Real Live ATC Stream (LiveATC.net / Optional Local SDR) + AI Real-Time Transcription
                val hasLocalSdrStream = aiConfig.localSdr.hasActiveAirbandStream
                val hasAnyRealAtcStream = (facilityContext?.isLiveAtcAvailable == true) || hasLocalSdrStream
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_atc_external_card")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Surface(
                            color = if (hasAnyRealAtcStream) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = CircleShape
                        ) {
                            Text(
                                text = if (hasLocalSdrStream) {
                                    tr(
                                        "REAL LIVE ATC · 実物無線 (LiveATC / Local SDR)",
                                        "REAL LIVE ATC · LIVE STREAM (LiveATC / Local SDR)"
                                    )
                                } else {
                                    tr(
                                        "REAL LIVE ATC · 実物無線 (LiveATC.net)",
                                        "REAL LIVE ATC · LIVE STREAM (LiveATC.net)"
                                    )
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (hasAnyRealAtcStream) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        if (facilityContext != null) {
                            val activeLiveAirportHub = liveAtcSession
                                ?.takeIf { activeRadioMode != ActiveRadioMode.LOCAL_SDR_STREAM }
                                ?.let { sess ->
                                    sess.airportHub ?: WorldAirportCatalog.findByIcao(sess.airportIcao)
                                }
                            val activeLocalAirportHub = if (
                                activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM && localSdrSession != null
                            ) {
                                localSdrSession.airportHub
                                    ?: localSdrSession.airportIcao.takeIf(String::isNotBlank)?.let(WorldAirportCatalog::findByIcao)
                            } else {
                                null
                            }
                            val activeRadioAirport = activeLocalAirportHub ?: activeLiveAirportHub
                            val primaryRunwayAndGuideAirport = activeRadioAirport ?: facilityContext.airport
                            val primaryBarHighlights = if (
                                highlightedRunwayAirportIcao == null ||
                                highlightedRunwayAirportIcao.equals(primaryRunwayAndGuideAirport.icao, ignoreCase = true)
                            ) {
                                highlightedRunwayIdents
                            } else {
                                emptySet()
                            }
                            val isRadioOnDifferentAirport = activeRadioAirport != null &&
                                !activeRadioAirport.icao.equals(facilityContext.airport.icao, ignoreCase = true)

                            Text(
                                text = when {
                                    isRadioOnDifferentAirport -> tr(
                                        "受信中の管制空港: ${activeRadioAirport.displayNameWithCodes(lang)}",
                                        "Active Radio Airport: ${activeRadioAirport.displayNameWithCodes(lang)}"
                                    )
                                    activeRadioAirport != null -> tr(
                                        "受信中の管制空港: ${facilityContext.airport.displayNameWithCodes(lang)} · 距離 ${"%.1f".format(facilityContext.distanceNm)} NM",
                                        "Active Radio Airport: ${facilityContext.airport.displayNameWithCodes(lang)} · ${"%.1f".format(facilityContext.distanceNm)} NM"
                                    )
                                    else -> tr(
                                        "最寄り管制空港: ${facilityContext.airport.displayNameWithCodes(lang)} · 距離 ${"%.1f".format(facilityContext.distanceNm)} NM",
                                        "Nearest ATC Airport: ${facilityContext.airport.displayNameWithCodes(lang)} · ${"%.1f".format(facilityContext.distanceNm)} NM"
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("live_atc_primary_airport_header")
                            )
                            AirportRunwaySummaryBar(
                                airport = primaryRunwayAndGuideAirport,
                                highlightedRunwayIdents = primaryBarHighlights,
                                onZoomToRunways = onFocusAirportRunways?.let { cb -> { cb(primaryRunwayAndGuideAirport) } }
                            )

                            val recHint = AtcPhraseologyEngine.recommendLiveAtcChannelHint(
                                selectedFlight,
                                facilityContext.distanceNm,
                                lang
                            )
                            val selectedSwitchHeader = if (isRadioOnDifferentAirport) {
                                tr(
                                    "選択機 (${selectedFlight.displayCallsign}) の最寄り管制: ${facilityContext.airport.displayNameWithCodes(lang)} · 距離 ${"%.1f".format(facilityContext.distanceNm)} NM",
                                    "Selected Aircraft (${selectedFlight.displayCallsign}) Nearest ATC: ${facilityContext.airport.displayNameWithCodes(lang)} · ${"%.1f".format(facilityContext.distanceNm)} NM"
                                )
                            } else {
                                null
                            }
                            var preferLocalSourceInDualCard by rememberSaveable(
                                facilityContext.airport.icao,
                                hasLocalSdrStream
                            ) {
                                mutableStateOf(activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM)
                            }
                            LaunchedEffect(activeRadioMode) {
                                if (activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM) {
                                    preferLocalSourceInDualCard = true
                                } else if (activeRadioMode == ActiveRadioMode.LIVE_ATC_EXTERNAL) {
                                    preferLocalSourceInDualCard = false
                                }
                            }

                            if (facilityContext.isLiveAtcAvailable && facilityContext.liveAtcUrl != null) {
                                if (hasLocalSdrStream) {
                                    RealAtcSourceSwitcherChips(
                                        isLocalSdrSelected = preferLocalSourceInDualCard,
                                        onSelectLiveAtcSource = { preferLocalSourceInDualCard = false },
                                        onSelectLocalSdrSource = { preferLocalSourceInDualCard = true }
                                    )
                                }
                                if (hasLocalSdrStream && preferLocalSourceInDualCard) {
                                    LocalSdrInPaneConsoleSection(
                                        localSdrConfig = aiConfig.localSdr,
                                        session = localSdrSession,
                                        fallbackAirport = facilityContext.airport,
                                        onStartStream = { hub ->
                                            liveAtcWebController?.setPlaybackPaused(true)
                                            onStartLocalSdrStream?.invoke(hub)
                                        },
                                        onStopStream = { close -> onStopLocalSdrStream?.invoke(close) }
                                    )
                                } else {
                                    LiveAtcInPaneConsoleSection(
                                        airport = facilityContext.airport,
                                        liveAtcUrl = facilityContext.liveAtcUrl,
                                        recommendedHintJa = recHint,
                                        session = liveAtcSession,
                                        controller = liveAtcWebController,
                                        selectedAircraftSwitchHeader = selectedSwitchHeader,
                                        onStartForAirport = { hub, url ->
                                            if (onOpenLiveAtcMiniPlayer != null) {
                                                onOpenLiveAtcMiniPlayer(hub, url)
                                            } else {
                                                onLaunchLiveAtcExternal(url)
                                            }
                                        },
                                        onSelectChannel = { chId -> onSelectLiveAtcChannel?.invoke(chId) },
                                        onSetPaused = { paused -> onSetLiveAtcPaused?.invoke(paused) },
                                        onToggleWebFrameDetails = { onToggleLiveAtcWebFrameDetails?.invoke() },
                                        onDisconnect = { onCloseLiveAtcSession?.invoke() },
                                        onOpenExternalBrowser = onLaunchLiveAtcExternal
                                    )
                                }
                                LiveAtcAiTranscriptionSection(
                                    aiConfig = aiConfig,
                                    transcriberState = aiTranscriberState,
                                    audioLevel = aiCaptureAudioLevel,
                                    recordingElapsedSec = aiRecordingElapsedSec,
                                    inFlightAiCount = aiInFlightCount,
                                    errorMessage = aiTranscriberError,
                                    lastActivityNote = aiLastActivityNote,
                                    transcripts = liveAtcTranscripts,
                                    activeThreadFilter = activeTranscriptFilter,
                                    activeRadioAirport = activeRadioAirport ?: facilityContext.airport,
                                    helicopterIcao24s = helicopterIcao24s,
                                    onToggleTranscriptThread = { onToggleTranscriptFilter?.invoke(it) },
                                    onClearTranscriptThread = { onClearTranscriptFilter?.invoke() },
                                    onToggleTranscription = { onToggleAiTranscription?.invoke() },
                                    onOpenAiSettings = { onOpenAiSettings?.invoke() },
                                    onClearTranscripts = { onClearLiveAtcTranscripts?.invoke() },
                                    onSelectFlightOnRadar = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) }
                                )
                            } else if (hasLocalSdrStream) {
                                LocalSdrInPaneConsoleSection(
                                    localSdrConfig = aiConfig.localSdr,
                                    session = localSdrSession,
                                    fallbackAirport = facilityContext.airport,
                                    onStartStream = { hub ->
                                        liveAtcWebController?.setPlaybackPaused(true)
                                        onStartLocalSdrStream?.invoke(hub)
                                    },
                                    onStopStream = { close -> onStopLocalSdrStream?.invoke(close) }
                                )
                                LiveAtcAiTranscriptionSection(
                                    aiConfig = aiConfig,
                                    transcriberState = aiTranscriberState,
                                    audioLevel = aiCaptureAudioLevel,
                                    recordingElapsedSec = aiRecordingElapsedSec,
                                    inFlightAiCount = aiInFlightCount,
                                    errorMessage = aiTranscriberError,
                                    lastActivityNote = aiLastActivityNote,
                                    transcripts = liveAtcTranscripts,
                                    activeThreadFilter = activeTranscriptFilter,
                                    activeRadioAirport = activeRadioAirport ?: facilityContext.airport,
                                    helicopterIcao24s = helicopterIcao24s,
                                    onToggleTranscriptThread = { onToggleTranscriptFilter?.invoke(it) },
                                    onClearTranscriptThread = { onClearTranscriptFilter?.invoke() },
                                    onToggleTranscription = { onToggleAiTranscription?.invoke() },
                                    onOpenAiSettings = { onOpenAiSettings?.invoke() },
                                    onClearTranscripts = { onClearLiveAtcTranscripts?.invoke() },
                                    onSelectFlightOnRadar = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) }
                                )
                            } else {
                                if (selectedSwitchHeader != null) {
                                    Text(
                                        text = selectedSwitchHeader,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = WorldAirportCatalog.restrictionNoticeForAirport(
                                        facilityContext.airport,
                                        lang
                                    ) ?: tr(
                                        "この空域では現在 LiveATC.net の実物無線ストリームが公開されていません。上の「再現ATC」をご利用ください。",
                                        "No public LiveATC.net radio stream is available in this airspace. Use Simulated ATC above."
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                // Keep background LiveATC stream Stop/Resume + AI Transcription accessible even when viewing restricted airspace
                                if (liveAtcSession != null) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("background_live_atc_active_banner")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.GraphicEq,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = if (liveAtcSession.isPausedByUser) {
                                                    tr(
                                                        "バックグラウンド一時停止中: ${liveAtcSession.airportIcao} (${liveAtcSession.activeChannelTitle ?: "LiveATC"})",
                                                        "Background LiveATC Paused: ${liveAtcSession.airportIcao} (${liveAtcSession.activeChannelTitle ?: "LiveATC"})"
                                                    )
                                                } else {
                                                    tr(
                                                        "バックグラウンド受信中: ${liveAtcSession.airportIcao} (${liveAtcSession.activeChannelTitle ?: "LiveATC"})",
                                                        "Background LiveATC Active: ${liveAtcSession.airportIcao} (${liveAtcSession.activeChannelTitle ?: "LiveATC"})"
                                                    )
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    val nextPaused = !liveAtcSession.isPausedByUser
                                                    onSetLiveAtcPaused?.invoke(nextPaused)
                                                    if (nextPaused) {
                                                        liveAtcWebController?.setPlaybackPaused(true)
                                                    } else {
                                                        val activeCh = liveAtcSession.channels.firstOrNull { it.id == liveAtcSession.activeChannelId }
                                                            ?: liveAtcSession.channels.firstOrNull { it.isUp }
                                                        if (activeCh != null) {
                                                            liveAtcWebController?.tuneToChannel(activeCh, autoPlay = true)
                                                        } else {
                                                            liveAtcWebController?.setPlaybackPaused(false)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .testTag("background_live_atc_pause_toggle_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (liveAtcSession.isPausedByUser) Icons.Default.PlayArrow else Icons.Default.Stop,
                                                    contentDescription = if (liveAtcSession.isPausedByUser) tr("再開", "Resume") else tr("一時停止", "Pause"),
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    liveAtcWebController?.stopAndReset()
                                                    onCloseLiveAtcSession?.invoke()
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .testTag("background_live_atc_close_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = tr("LiveATC接続を閉じる", "Close LiveATC session"),
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }

                                if (liveAtcSession != null ||
                                    aiTranscriberState != AiTranscriberState.OFF ||
                                    liveAtcTranscripts.isNotEmpty()
                                ) {
                                    LiveAtcAiTranscriptionSection(
                                        aiConfig = aiConfig,
                                        transcriberState = aiTranscriberState,
                                        audioLevel = aiCaptureAudioLevel,
                                        recordingElapsedSec = aiRecordingElapsedSec,
                                        inFlightAiCount = aiInFlightCount,
                                        errorMessage = aiTranscriberError,
                                        lastActivityNote = aiLastActivityNote,
                                        transcripts = liveAtcTranscripts,
                                        activeThreadFilter = activeTranscriptFilter,
                                        activeRadioAirport = activeRadioAirport,
                                        helicopterIcao24s = helicopterIcao24s,
                                        onToggleTranscriptThread = { onToggleTranscriptFilter?.invoke(it) },
                                        onClearTranscriptThread = { onClearTranscriptFilter?.invoke() },
                                        onToggleTranscription = { onToggleAiTranscription?.invoke() },
                                        onOpenAiSettings = { onOpenAiSettings?.invoke() },
                                        onClearTranscripts = { onClearLiveAtcTranscripts?.invoke() },
                                        onSelectFlightOnRadar = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) }
                                    )
                                }
                            }

                            NearbyRadioCallsignGuideSection(
                                referenceAirport = primaryRunwayAndGuideAirport,
                                selectedIcao24 = selectedFlight.icao24,
                                allFlights = allFlights,
                                onSelectFlight = { icao24 -> onSelectFlightFromGuide?.invoke(icao24) },
                                onTextFocusChanged = onTextFocusChanged
                            )
                        }
                    }
                }

                // 5. Bilingual Simulated ATC Transcript Card (Selectable & Copyable)
                if (transmissions.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = tr(
                                    "再現ATC 交信トランスクリプト（選択・コピー可）",
                                    "Simulated ATC Transcript (Selectable & Copyable)"
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            val fullTranscriptText = transmissions.joinToString("\n\n") { tx ->
                                val prefix = if (tx.id == activeTransmissionId) "▶ " else ""
                                if (lang == UiLanguage.EN) {
                                    "$prefix[${tx.speakerRole.badgeLabel(lang, tx.isHelicopterPilot)} · ${tx.stationOrCallsign} (${tx.frequencyMhz} MHz)]\n" +
                                        tx.englishText
                                } else {
                                    "$prefix[${tx.speakerRole.badgeLabel(lang, tx.isHelicopterPilot)} · ${tx.stationOrCallsign} (${tx.frequencyMhz} MHz)]\n" +
                                        "EN: ${tx.englishText}\n" +
                                        "訳: ${tx.japaneseTranslation}"
                                }
                            }
                            CopyableAtcTranscriptBox(
                                text = fullTranscriptText,
                                textStyle = MaterialTheme.typography.bodyMedium,
                                onTextFocusChanged = onTextFocusChanged
                            )
                        }
                    }
                }
            }

            VerticalColumnScrollbar(scrollState = scrollState)
        }
    }
}
