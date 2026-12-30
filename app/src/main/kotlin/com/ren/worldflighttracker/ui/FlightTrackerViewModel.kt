package com.ren.worldflighttracker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ren.worldflighttracker.audio.AtcAudioEngine
import com.ren.worldflighttracker.audio.LiveAtcCaptureBus
import com.ren.worldflighttracker.audio.LocalSdrAudioPlayer
import com.ren.worldflighttracker.audio.NoOpLocalSdrAudioPlayer
import com.ren.worldflighttracker.data.AiSettingsStore
import com.ren.worldflighttracker.data.AirLabsByokScheduleClient
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.data.FlightRepository
import com.ren.worldflighttracker.data.FlightScheduleProvider
import com.ren.worldflighttracker.data.InMemoryAiSettingsStore
import com.ren.worldflighttracker.data.LiveAdsbFlightRepository
import com.ren.worldflighttracker.data.LiveAtcAiTranscriber
import com.ren.worldflighttracker.data.LiveAtcConversationThreader
import com.ren.worldflighttracker.data.NetworkMonitor
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.data.maskApiKey
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightEtaAndDelayAnalyzer
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.FlightKinematics
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTargetLanguage
import com.ren.worldflighttracker.domain.model.AiTranscriberState
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightCollectionViewMode
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.LiveAtcChannelOption
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.LocalSdrConfig
import com.ren.worldflighttracker.domain.model.LocalSdrPlaybackStatus
import com.ren.worldflighttracker.domain.model.LocalSdrRadioSession
import com.ren.worldflighttracker.domain.model.NavTab
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.domain.model.SpokenFlightHighlight
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.map.EarthMapStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Central MVVM coordinator for **WorldFlightTracker**.
 *
 * Delegates domain-specific state transitions and background workers to dedicated single-responsibility
 * collaborators in `com.ren.worldflighttracker.ui`:
 * - [FlightSelectionAndRefreshReducer]: Pure state transitions for 5s global ADS-B sweeps, aircraft
 *   selection, and schedule/track/METAR reconciliation.
 * - [LiveAtcSessionReducer]: Pure state transitions for embedded `LiveATC.net` channel discovery & pause locks.
 * - [FlightTrackerAiStreamCoordinator]: Paced `>= 3.6s` single-flight 8 kHz smart-coalescing AI transcriber.
 * - [FlightFilterAndSnapshotCodec]: Region/query search filter & JSON flight-log import/export codec.
 */
class FlightTrackerViewModel(
    private val repository: FlightRepository,
    private val audioEngine: AtcAudioEngine,
    private val networkMonitor: NetworkMonitor,
    private val monoClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val aiSettingsStore: AiSettingsStore = InMemoryAiSettingsStore(),
    aiTranscriber: LiveAtcAiTranscriber = LiveAtcAiTranscriber(),
    private val scheduleProvider: FlightScheduleProvider = AirLabsByokScheduleClient(),
    private val localSdrPlayer: LocalSdrAudioPlayer = NoOpLocalSdrAudioPlayer()
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        FlightTrackerUiState(
            aiConfig = aiSettingsStore.loadConfig(),
            uiLanguage = aiSettingsStore.loadUiLanguage()
        )
    )
    val uiState: StateFlow<FlightTrackerUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var selectedDetailFetchJob: Job? = null
    private var preFlightLookupJob: Job? = null
    private var routeCheckedForCallsign: String? = null
    private var pendingSelectIcao24: String? = null
    private var lastRemoteRouteInfo: FlightRouteInfo? = null
    private var autoRefreshLoopJob: Job? = null

    private val aiStreamCoordinator = FlightTrackerAiStreamCoordinator(
        scope = viewModelScope,
        aiSettingsStore = aiSettingsStore,
        aiTranscriber = aiTranscriber,
        monoClockMs = monoClockMs,
        readState = { _uiState.value },
        updateState = { transform -> _uiState.update(transform) },
        resolveTranscriberState = { resolveTranscriberState() },
        onEntriesTranscribed = { entries -> recordLiveAtcTranscriptEntries(entries) }
    )

    private fun resolveTranscriberState(): AiTranscriberState {
        if (!LiveAtcCaptureBus.isCaptureRunning.value) return AiTranscriberState.OFF
        if (LiveAtcCaptureBus.isSpeechDetected.value) return AiTranscriberState.CAPTURING_VOICE
        if (aiStreamCoordinator.totalActiveAndQueuedClips() > 0) return AiTranscriberState.TRANSCRIBING_AI
        return AiTranscriberState.LISTENING_SQUELCH
    }

    init {
        if (repository is LiveAdsbFlightRepository) {
            repository.localAdsbUrlProvider = {
                val sdr = aiSettingsStore.loadLocalSdrConfig()
                if (sdr.hasActiveAdsbJson) sdr.adsbJsonUrl else null
            }
        }
        observeSystemAndAudioStreams()
    }

    private fun observeSystemAndAudioStreams() {
        viewModelScope.launch {
            networkMonitor.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
            }
        }
        viewModelScope.launch {
            audioEngine.currentTransmissionId.collect { txId ->
                _uiState.update { prev ->
                    val speakingIcao24 = txId?.substringBefore('_')?.takeIf { id ->
                        prev.allFlights.any { it.icao24 == id }
                    }
                    val speakingFlight = speakingIcao24?.let { id -> prev.allFlights.firstOrNull { it.icao24 == id } }
                    val simHighlight = if (speakingFlight != null) {
                        val tx = prev.atcTransmissions.firstOrNull { it.id == txId }
                        SpokenFlightHighlight(
                            icao24 = speakingFlight.icao24,
                            callsign = speakingFlight.displayCallsign,
                            transcriptSnippet = tx?.englishText?.take(48).orEmpty(),
                            triggeredAtMonoMs = monoClockMs()
                        )
                    } else {
                        prev.spokenFlightHighlight
                    }
                    prev.copy(activeTransmissionId = txId, spokenFlightHighlight = simHighlight)
                }
            }
        }
        viewModelScope.launch {
            audioEngine.availableAudioRoutes.collect { routes ->
                _uiState.update { it.copy(availableAudioRoutes = routes) }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.isCaptureRunning.collect { running ->
                if (!running) {
                    aiStreamCoordinator.cancelAndResetQueue()
                }
                _uiState.update { prev ->
                    prev.copy(
                        aiTranscriberState = resolveTranscriberState(),
                        aiLastActivityNote = if (running) prev.aiLastActivityNote else null
                    )
                }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.isSpeechDetected.collect {
                _uiState.update { prev ->
                    if (!LiveAtcCaptureBus.isCaptureRunning.value) return@update prev
                    prev.copy(aiTranscriberState = resolveTranscriberState())
                }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.diagnosticNote.collect { note ->
                if (!note.isNullOrBlank() && aiStreamCoordinator.inFlightCount == 0) {
                    _uiState.update { it.copy(aiLastActivityNote = note) }
                }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.audioLevel.collect { lvl ->
                _uiState.update { it.copy(aiCaptureAudioLevel = lvl) }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.recordingElapsedSec.collect { sec ->
                _uiState.update { it.copy(aiRecordingElapsedSec = sec) }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.captureError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _uiState.update {
                        it.copy(aiTranscriberError = err, aiTranscriberState = AiTranscriberState.ERROR)
                    }
                }
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.utterancePcm8kFlow.collect { pcm8k ->
                if (_uiState.value.activeRadioMode == ActiveRadioMode.SIMULATED_ATC) return@collect
                aiStreamCoordinator.enqueueAndDrainPcm8k(pcm8k)
            }
        }
        viewModelScope.launch {
            LiveAtcCaptureBus.utteranceWavFlow.collect { wavBytes ->
                if (_uiState.value.activeRadioMode == ActiveRadioMode.SIMULATED_ATC) return@collect
                val clipSec = ((wavBytes.size - 44).coerceAtLeast(0)) / 32000.0
                aiStreamCoordinator.processCoalescedWav(wavBytes, clipSec, mergedClipCount = 1)
            }
        }
        viewModelScope.launch {
            localSdrPlayer.status.collect { sdrStatus ->
                _uiState.update { prev ->
                    val currentLocal = prev.localSdrSession ?: return@update prev
                    val nextMode = when (sdrStatus) {
                        LocalSdrPlaybackStatus.CONNECTING,
                        LocalSdrPlaybackStatus.PLAYING -> ActiveRadioMode.LOCAL_SDR_STREAM
                        LocalSdrPlaybackStatus.IDLE,
                        LocalSdrPlaybackStatus.PAUSED,
                        LocalSdrPlaybackStatus.ERROR -> {
                            if (prev.activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM) {
                                ActiveRadioMode.NONE
                            } else {
                                prev.activeRadioMode
                            }
                        }
                    }
                    prev.copy(
                        activeRadioMode = nextMode,
                        localSdrSession = currentLocal.copy(
                            status = sdrStatus,
                            errorDetail = localSdrPlayer.lastErrorDetail.value
                        )
                    )
                }
            }
        }
    }

    fun setAutoRefreshEnabled(enabled: Boolean) {
        autoRefreshLoopJob?.cancel()
        if (!enabled) return
        autoRefreshLoopJob = viewModelScope.launch {
            while (isActive) {
                delay(5_000L)
                refreshFlights(isManualTrigger = false)
            }
        }
    }

    fun refreshFlights(isManualTrigger: Boolean = true) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _uiState.update { prev ->
                prev.copy(isLoading = isManualTrigger || prev.allFlights.isEmpty(), errorMessage = null)
            }
            val snapshotState = _uiState.value
            val currentVp = snapshotState.viewport
            val result = repository.fetchWorldFlights(
                focusLat = currentVp.centerLat,
                focusLon = currentVp.centerLon,
                zoom = currentVp.zoom,
                selectedIcao24 = snapshotState.selectedFlight?.icao24
            )
            result.fold(
                onSuccess = { flights ->
                    val prevDestIcao = _uiState.value.destinationAirport?.icao
                    val prevFacilityIcao = _uiState.value.facilityContext?.airport?.icao
                    val nowSec = System.currentTimeMillis() / 1000L
                    val nowMono = monoClockMs()
                    _uiState.update { prev ->
                        FlightSelectionAndRefreshReducer.applyWorldFlightsRefresh(
                            prev = prev,
                            flights = flights,
                            nowSec = nowSec,
                            nowMono = nowMono
                        )
                    }

                    val deferredId = pendingSelectIcao24
                    if (deferredId != null && _uiState.value.selectedFlight == null) {
                        val matched = _uiState.value.allFlights.firstOrNull {
                            it.icao24.equals(deferredId, ignoreCase = true)
                        }
                        if (matched != null) {
                            pendingSelectIcao24 = null
                            selectFlight(matched.icao24)
                            return@fold
                        }
                    }

                    val postState = _uiState.value
                    val postSel = postState.selectedFlight
                    val newDestIcao = postState.destinationAirport?.icao
                    val newFacilityIcao = postState.facilityContext?.airport?.icao
                    val destinationOrSectorChanged = newDestIcao != prevDestIcao || newFacilityIcao != prevFacilityIcao

                    if (postSel != null &&
                        selectedDetailFetchJob?.isActive != true &&
                        (
                            (!postState.isRouteConfirmedSchedule &&
                                postSel.callsign.isNotBlank() &&
                                (isManualTrigger || routeCheckedForCallsign != postSel.displayCallsign)) ||
                                destinationOrSectorChanged
                            )
                    ) {
                        if (!postState.isRouteConfirmedSchedule &&
                            postSel.callsign.isNotBlank() &&
                            (isManualTrigger || routeCheckedForCallsign != postSel.displayCallsign)
                        ) {
                            launchSelectedFlightRemoteDetails(postSel)
                        } else if (destinationOrSectorChanged) {
                            refreshMetarForReEstimatedDestination(postSel.icao24)
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: tr(
                                it.uiLanguage,
                                "フライト情報の取得に失敗しました",
                                "Failed to fetch live flight data"
                            )
                        )
                    }
                }
            )
        }
    }

    fun selectFlight(icao24: String?) {
        selectedDetailFetchJob?.cancel()
        preFlightLookupJob?.cancel()
        routeCheckedForCallsign = null
        lastRemoteRouteInfo = null

        if (icao24 == null) {
            pendingSelectIcao24 = null
            if (_uiState.value.activeRadioMode == ActiveRadioMode.SIMULATED_ATC) {
                audioEngine.stop()
            }
            _uiState.update { prev -> FlightSelectionAndRefreshReducer.clearFlightSelection(prev) }
            return
        }

        val normalizedId = icao24.trim()
        if (normalizedId.isEmpty()) return
        val flight = _uiState.value.allFlights.firstOrNull {
            it.icao24.equals(normalizedId, ignoreCase = true)
        }
        if (flight == null) {
            pendingSelectIcao24 = normalizedId
            return
        }
        pendingSelectIcao24 = null
        if (_uiState.value.activeRadioMode == ActiveRadioMode.SIMULATED_ATC) {
            audioEngine.stop()
        }

        val nowSelectMono = monoClockMs()
        _uiState.update { prev ->
            FlightSelectionAndRefreshReducer.applyInitialFlightSelection(prev, flight, nowSelectMono)
        }

        launchSelectedFlightRemoteDetails(flight)
    }

    private fun launchSelectedFlightRemoteDetails(flight: FlightState) {
        selectedDetailFetchJob?.cancel()
        selectedDetailFetchJob = viewModelScope.launch {
            _uiState.update { prev ->
                if (prev.selectedFlight?.icao24 == flight.icao24 &&
                    !prev.isRouteConfirmedSchedule &&
                    !AircraftCategoryCatalog.isHelicopter(flight)
                ) {
                    prev.copy(isRouteLookupInProgress = flight.callsign.isNotBlank())
                } else {
                    prev
                }
            }

            val snapBeforeFetch = _uiState.value
            val initialFacility = AtcPhraseologyEngine.resolveFacilityContext(
                flight = flight,
                destinationAirport = snapBeforeFetch.destinationAirport,
                originAirport = snapBeforeFetch.originAirport
            )
            val liveFlightDeferred = async { repository.fetchSingleFlightLive(flight.icao24) }
            val routeDeferred = async {
                if (flight.callsign.isNotBlank() && !AircraftCategoryCatalog.isHelicopter(flight)) {
                    repository.fetchFlightRoute(flight.displayCallsign)
                } else {
                    null
                }
            }
            val trackDeferred = async { repository.fetchFlightTrack(flight) }
            val metarDeferred = async { repository.fetchAirportMetar(initialFacility.airport.icao) }
            val registryDeferred = async { repository.fetchAircraftRegistryProfile(flight) }

            // Apply route & ATC airport immediately when lightweight schedule DB responds (~0.2-0.4s),
            // without blocking behind slower 3-5s historical track downloads.
            val rawRoute = routeDeferred.await()
            lastRemoteRouteInfo = rawRoute
            // Mark callsign as checked even when schedule DBs return null so 5s sweeps don't hammer 404 endpoints
            routeCheckedForCallsign = flight.displayCallsign

            var earlyUpdatedFacilityIcao: String? = null
            if (rawRoute != null && !trackDeferred.isCompleted) {
                _uiState.update { prev ->
                    val early = FlightSelectionAndRefreshReducer.applyEarlyRouteResolution(
                        prev = prev,
                        targetIcao24 = flight.icao24,
                        rawRoute = rawRoute
                    )
                    earlyUpdatedFacilityIcao = early.facilityContext?.airport?.icao
                    early
                }
            }

            val shiftedFacilityMetarDeferred = earlyUpdatedFacilityIcao
                ?.takeIf { !it.equals(initialFacility.airport.icao, ignoreCase = true) }
                ?.let { newIcao -> async { repository.fetchAirportMetar(newIcao) } }

            val liveSingleFlight = liveFlightDeferred.await()
            val trackPoints = trackDeferred.await()
            val metar = shiftedFacilityMetarDeferred?.await() ?: metarDeferred.await()
            val registryProfile = registryDeferred.await()
            val nowDetailMono = monoClockMs()

            _uiState.update { prev ->
                val reduced = FlightSelectionAndRefreshReducer.applyRemoteFlightDetails(
                    prev = prev,
                    targetIcao24 = flight.icao24,
                    liveSingleFlight = liveSingleFlight,
                    rawRoute = rawRoute,
                    trackPoints = trackPoints,
                    metar = metar,
                    nowDetailMono = nowDetailMono,
                    registryProfile = registryProfile
                )
                reduced.copy(
                    practicalBriefing = FlightPracticalBriefingCoordinator.refreshBriefingForSelectedFlight(
                        state = reduced,
                        enrichment = null,
                        isLookupLoading = true,
                        nowEpochSec = System.currentTimeMillis() / 1000L
                    )
                )
            }

            // Enrich selected flight with Origin & Destination airport METARs + optional BYOK schedule/gate/tail
            val postRouteState = _uiState.value
            val activeSel = postRouteState.selectedFlight
            if (activeSel != null && AircraftCategoryCatalog.isHelicopter(activeSel)) {
                lastRemoteRouteInfo = null
            }
            if (activeSel != null && activeSel.icao24 == flight.icao24) {
                val reconciledFacilityIcao = postRouteState.facilityContext?.airport?.icao
                val refreshedFacilityMetar = if (
                    postRouteState.currentMetar == null && !reconciledFacilityIcao.isNullOrBlank()
                ) {
                    repository.fetchAirportMetar(reconciledFacilityIcao)
                } else {
                    postRouteState.currentMetar ?: metar
                }
                val enrichment = FlightPracticalBriefingCoordinator.fetchLiveBriefingEnrichment(
                    flight = activeSel,
                    originAirport = postRouteState.originAirport,
                    destinationAirport = postRouteState.destinationAirport,
                    alreadyFetchedFacilityMetar = refreshedFacilityMetar,
                    scheduleApiKey = aiSettingsStore.getScheduleApiKey(),
                    repository = repository,
                    scheduleProvider = scheduleProvider
                )
                val byokOrig = WorldAirportCatalog.findByIcaoOrIata(
                    enrichment.byokSchedule?.depIcao ?: enrichment.byokSchedule?.depIata
                )
                val byokDest = WorldAirportCatalog.findByIcaoOrIata(
                    enrichment.byokSchedule?.arrIcao ?: enrichment.byokSchedule?.arrIata
                )
                _uiState.update { prev ->
                    if (prev.selectedFlight?.icao24 != flight.icao24) return@update prev
                    val alignedFacMetar = refreshedFacilityMetar?.takeIf {
                        it.icao.equals(prev.facilityContext?.airport?.icao, ignoreCase = true)
                    }
                    val upgradedState = prev.copy(
                        originAirport = prev.originAirport ?: byokOrig,
                        destinationAirport = prev.destinationAirport ?: byokDest,
                        selectedCallsignIata = prev.selectedCallsignIata ?: enrichment.byokSchedule?.flightIata,
                        currentMetar = prev.currentMetar ?: alignedFacMetar
                    )
                    upgradedState.copy(
                        practicalBriefing = FlightPracticalBriefingCoordinator.refreshBriefingForSelectedFlight(
                            state = upgradedState,
                            enrichment = enrichment,
                            isLookupLoading = false,
                            nowEpochSec = System.currentTimeMillis() / 1000L
                        )
                    )
                }
            }
        }
    }

    private fun refreshMetarForReEstimatedDestination(targetIcao24: String) {
        viewModelScope.launch {
            val snap = _uiState.value
            val sel = snap.selectedFlight ?: return@launch
            if (sel.icao24 != targetIcao24) return@launch
            val destIcao = snap.destinationAirport?.icao
            val facIcao = snap.facilityContext?.airport?.icao

            val destMetar = destIcao?.let { repository.fetchAirportMetar(it) }
            val facMetar = when {
                facIcao == null -> null
                facIcao.equals(destIcao, ignoreCase = true) -> destMetar
                snap.currentMetar?.icao.equals(facIcao, ignoreCase = true) -> snap.currentMetar
                else -> repository.fetchAirportMetar(facIcao)
            }

            _uiState.update { prev ->
                if (prev.selectedFlight?.icao24 != targetIcao24) return@update prev
                val updatedWithMetar = prev.copy(
                    currentMetar = facMetar ?: prev.currentMetar
                )
                val enrichment = FlightPracticalBriefingCoordinator.LiveBriefingEnrichment(
                    originMetar = prev.practicalBriefing?.originMetar,
                    destinationMetar = destMetar,
                    byokSchedule = prev.practicalBriefing?.byokSchedule
                )
                updatedWithMetar.copy(
                    practicalBriefing = FlightPracticalBriefingCoordinator.refreshBriefingForSelectedFlight(
                        state = updatedWithMetar,
                        enrichment = enrichment,
                        isLookupLoading = false,
                        nowEpochSec = System.currentTimeMillis() / 1000L
                    )
                )
            }
        }
    }

    fun focusAirportRunwaysOnMap(airport: AirportHub) {
        _uiState.update { prev ->
            prev.copy(
                isFollowingSelectedFlight = false,
                viewport = prev.viewport.copy(
                    centerLat = airport.latitude.coerceIn(-84.5, 84.5),
                    centerLon = FlightGeodesic.normalizeLongitude(airport.longitude),
                    zoom = prev.viewport.zoom.coerceAtLeast(3200f).coerceAtMost(FlightGeodesic.MAX_ZOOM)
                ),
                activeTab = NavTab.RADAR
            )
        }
    }

    fun focusSelectedFlightOnMap() {
        val sel = _uiState.value.selectedFlight ?: return
        val nowMono = monoClockMs()
        val pose = _uiState.value.kinematicAnchors[sel.icao24]?.let {
            FlightKinematics.evaluatePose(it, nowMono)
        }
        val curZoom = _uiState.value.viewport.zoom
        val targetZoom = when {
            sel.onGround || sel.altitudeFeet < 2500 -> curZoom.coerceAtLeast(320f).coerceAtMost(FlightGeodesic.MAX_ZOOM)
            sel.altitudeFeet < 10000 -> curZoom.coerceAtLeast(24f)
            else -> curZoom.coerceAtLeast(6.0f)
        }
        _uiState.update { prev ->
            prev.copy(
                isFollowingSelectedFlight = true,
                viewport = prev.viewport.copy(
                    centerLat = pose?.latitude ?: sel.latitude,
                    centerLon = pose?.longitude ?: sel.longitude,
                    zoom = targetZoom
                ),
                activeTab = NavTab.RADAR
            )
        }
    }

    fun toggleFollowSelectedFlight() {
        if (_uiState.value.selectedFlight == null) return
        if (!_uiState.value.isFollowingSelectedFlight) {
            focusSelectedFlightOnMap()
        } else {
            _uiState.update { it.copy(isFollowingSelectedFlight = false) }
        }
    }

    fun cycleEarthMapStyle() {
        val styles = EarthMapStyle.entries
        val next = styles[(_uiState.value.earthMapStyle.ordinal + 1) % styles.size]
        _uiState.update { it.copy(earthMapStyle = next) }
    }

    fun updateSearchQuery(query: String) {
        preFlightLookupJob?.cancel()
        val parsedDesignator = FlightCallsignNormalizer.parse(query)
        var shouldTriggerUnflownLookup = false

        _uiState.update { prev ->
            val nextFiltered = FlightFilterAndSnapshotCodec.applyFilters(
                prev.allFlights,
                query,
                prev.regionFilter,
                prev.selectedFlight?.icao24
            )
            shouldTriggerUnflownLookup = prev.selectedFlight == null &&
                nextFiltered.isEmpty() &&
                parsedDesignator != null

            val clearStalePreFlight = prev.selectedFlight == null &&
                (query.isBlank() || nextFiltered.isNotEmpty() || parsedDesignator == null)

            prev.copy(
                searchQuery = query,
                filteredFlights = nextFiltered,
                practicalBriefing = if (clearStalePreFlight) null else prev.practicalBriefing,
                originAirport = if (clearStalePreFlight) null else prev.originAirport,
                destinationAirport = if (clearStalePreFlight) null else prev.destinationAirport,
                plannedSegments = if (clearStalePreFlight) emptyList() else prev.plannedSegments
            )
        }

        if (shouldTriggerUnflownLookup && parsedDesignator != null) {
            preFlightLookupJob = viewModelScope.launch {
                delay(360L)
                performPreFlightLookupInternal(parsedDesignator.rawInput, centerMapOnRoute = false)
            }
        }
    }

    /**
     * Explicitly looks up an unflown or 1-month-ahead flight number (e.g. `"JL6"` or `"NH110"`)
     * when the user presses Enter or taps the pre-flight preview action.
     */
    fun lookupPreFlightPlan(
        rawQuery: String = _uiState.value.searchQuery,
        centerMapOnRoute: Boolean = false
    ) {
        if (FlightCallsignNormalizer.parse(rawQuery) == null) return
        preFlightLookupJob?.cancel()
        preFlightLookupJob = viewModelScope.launch {
            performPreFlightLookupInternal(rawQuery, centerMapOnRoute = centerMapOnRoute)
        }
    }

    private suspend fun performPreFlightLookupInternal(
        rawQuery: String,
        centerMapOnRoute: Boolean
    ) {
        val parsed = FlightCallsignNormalizer.parse(rawQuery) ?: return
        if (_uiState.value.selectedFlight != null) return

        val loadingBriefing = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = null,
            queryCallsign = parsed.canonicalIcaoCallsign,
            originAirport = null,
            destinationAirport = null,
            originMetar = null,
            destinationMetar = null,
            byokSchedule = null,
            allFlights = _uiState.value.allFlights,
            isLookupLoading = true
        )
        _uiState.update { prev ->
            if (prev.selectedFlight != null) return@update prev
            prev.copy(practicalBriefing = loadingBriefing)
        }

        val outcome = FlightPracticalBriefingCoordinator.resolveUnflownFlightQuery(
            rawQuery = rawQuery,
            scheduleApiKey = aiSettingsStore.getScheduleApiKey(),
            allFlights = _uiState.value.allFlights,
            uiLanguage = _uiState.value.uiLanguage,
            repository = repository,
            scheduleProvider = scheduleProvider
        ) ?: return

        _uiState.update { prev ->
            if (prev.selectedFlight != null) return@update prev
            val framedVp = if (centerMapOnRoute) {
                FlightPracticalBriefingCoordinator.computeRouteFramingViewport(
                    outcome.originAirport,
                    outcome.destinationAirport
                )
            } else {
                null
            }
            prev.copy(
                practicalBriefing = outcome.briefing,
                originAirport = outcome.originAirport,
                destinationAirport = outcome.destinationAirport,
                selectedAirlineDisplay = outcome.airlineDisplay,
                plannedSegments = outcome.plannedSegments,
                viewport = framedVp ?: prev.viewport,
                activeTab = if (centerMapOnRoute) NavTab.RADAR else prev.activeTab
            )
        }
    }

    fun clearPreFlightBriefing() {
        preFlightLookupJob?.cancel()
        _uiState.update { prev ->
            if (prev.selectedFlight != null) return@update prev
            prev.copy(
                practicalBriefing = null,
                originAirport = null,
                destinationAirport = null,
                selectedAirlineDisplay = null,
                plannedSegments = emptyList()
            )
        }
    }

    fun focusPlannedRouteOnMap() {
        val state = _uiState.value
        val framedVp = FlightPracticalBriefingCoordinator.computeRouteFramingViewport(
            state.originAirport ?: state.practicalBriefing?.originAirport,
            state.destinationAirport ?: state.practicalBriefing?.destinationAirport
        ) ?: return
        _uiState.update { prev ->
            prev.copy(
                isFollowingSelectedFlight = false,
                viewport = framedVp,
                activeTab = NavTab.RADAR
            )
        }
    }

    fun toggleTerminalGuideExpanded() {
        _uiState.update { it.copy(isTerminalGuideExpanded = !it.isTerminalGuideExpanded) }
    }

    fun selectRegion(region: RegionFilter) {
        _uiState.update { prev ->
            prev.copy(
                regionFilter = region,
                isFollowingSelectedFlight = false,
                filteredFlights = FlightFilterAndSnapshotCodec.applyFilters(
                    prev.allFlights,
                    prev.searchQuery,
                    region,
                    prev.selectedFlight?.icao24
                ),
                viewport = MapViewport(
                    centerLat = region.centerLat,
                    centerLon = region.centerLon,
                    zoom = region.defaultZoom
                )
            )
        }
    }

    fun selectTab(tab: NavTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setCollectionViewMode(mode: FlightCollectionViewMode) {
        _uiState.update { it.copy(collectionViewMode = mode) }
    }

    fun toggleShowAllFlightVectors() {
        _uiState.update { it.copy(showAllFlightVectors = !it.showAllFlightVectors) }
    }

    fun toggleShowPriorFlightLegs() {
        _uiState.update { it.copy(showPriorFlightLegs = !it.showPriorFlightLegs) }
    }

    fun toggleLoopSectorChatter(enabled: Boolean) {
        _uiState.update { it.copy(loopSectorChatter = enabled) }
    }

    fun selectAudioOutputRoute(routeId: Int?) {
        audioEngine.selectAudioRoute(routeId)
        _uiState.update { it.copy(selectedAudioRouteId = routeId) }
    }

    fun startSimulatedAtc() {
        val state = _uiState.value
        if (state.atcTransmissions.isEmpty()) return
        localSdrPlayer.stop()
        _uiState.update {
            it.copy(
                activeRadioMode = ActiveRadioMode.SIMULATED_ATC,
                liveAtcSession = null,
                localSdrSession = null
            )
        }
        audioEngine.playSimulatedDialogue(state.atcTransmissions, loopSectorChatter = state.loopSectorChatter)
    }

    fun stopSimulatedAtc() {
        audioEngine.stop()
        _uiState.update { it.copy(activeRadioMode = ActiveRadioMode.NONE, liveAtcSession = null) }
    }

    fun openLiveAtcMiniPlayer(airport: AirportHub, url: String) {
        audioEngine.stop()
        localSdrPlayer.stop()
        _uiState.update { prev ->
            LiveAtcSessionReducer.openSession(prev.copy(localSdrSession = null), airport, url)
        }
    }

    fun onLiveAtcChannelsDiscovered(
        airportIcao: String,
        rawChannels: List<LiveAtcChannelOption>
    ): LiveAtcChannelOption? {
        var chosen: LiveAtcChannelOption? = null
        _uiState.update { prev ->
            val (nextState, target) = LiveAtcSessionReducer.onChannelsDiscovered(prev, airportIcao, rawChannels)
            chosen = target
            nextState
        }
        return chosen
    }

    fun selectLiveAtcChannel(channelId: String): LiveAtcChannelOption? {
        audioEngine.stop()
        localSdrPlayer.stop()
        val current = _uiState.value.liveAtcSession ?: return null
        val target = current.channels.firstOrNull { it.id == channelId } ?: return null
        _uiState.update { prev ->
            prev.copy(
                activeRadioMode = ActiveRadioMode.LIVE_ATC_EXTERNAL,
                localSdrSession = null,
                liveAtcSession = prev.liveAtcSession?.copy(
                    activeChannelId = target.id,
                    activeChannelTitle = target.title,
                    playbackStatus = LiveAtcPlaybackStatus.BUFFERING,
                    isPausedByUser = false
                )
            )
        }
        return target
    }

    fun setLiveAtcPaused(paused: Boolean) {
        if (!paused) {
            audioEngine.stop()
            localSdrPlayer.stop()
        }
        _uiState.update { prev ->
            val session = prev.liveAtcSession ?: return@update prev
            prev.copy(
                activeRadioMode = if (paused) {
                    if (prev.activeRadioMode == ActiveRadioMode.LIVE_ATC_EXTERNAL) ActiveRadioMode.NONE else prev.activeRadioMode
                } else {
                    ActiveRadioMode.LIVE_ATC_EXTERNAL
                },
                localSdrSession = if (paused) prev.localSdrSession else null,
                liveAtcSession = session.copy(
                    isPausedByUser = paused,
                    playbackStatus = if (paused) LiveAtcPlaybackStatus.PAUSED else LiveAtcPlaybackStatus.BUFFERING
                )
            )
        }
    }

    fun onLiveAtcVerificationRequired() {
        _uiState.update { prev ->
            val session = prev.liveAtcSession ?: return@update prev
            if (session.isPausedByUser) return@update prev
            prev.copy(
                liveAtcSession = session.copy(
                    playbackStatus = LiveAtcPlaybackStatus.VERIFICATION_REQUIRED,
                    showWebFrameDetails = true
                )
            )
        }
    }

    fun onLiveAtcPlaybackStatusChanged(status: LiveAtcPlaybackStatus) {
        _uiState.update { prev -> LiveAtcSessionReducer.onPlaybackStatusChanged(prev, status) }
    }

    fun toggleLiveAtcWebFrameDetails() {
        _uiState.update { prev ->
            val session = prev.liveAtcSession ?: return@update prev
            prev.copy(liveAtcSession = session.copy(showWebFrameDetails = !session.showWebFrameDetails))
        }
    }

    fun setLiveAtcMiniPlayerMinimized(minimized: Boolean) {
        _uiState.update { prev ->
            prev.copy(liveAtcSession = prev.liveAtcSession?.copy(isMinimized = minimized))
        }
    }

    fun closeLiveAtcMiniPlayer() {
        _uiState.update { prev ->
            prev.copy(
                liveAtcSession = null,
                activeRadioMode = if (prev.activeRadioMode == ActiveRadioMode.LIVE_ATC_EXTERNAL) {
                    ActiveRadioMode.NONE
                } else {
                    prev.activeRadioMode
                }
            )
        }
    }

    fun markLiveAtcExternalLaunched() {
        audioEngine.stop()
        localSdrPlayer.stop()
        _uiState.update { prev ->
            val pausedEmbedded = prev.liveAtcSession?.let { sess ->
                if (!sess.isPausedByUser) {
                    sess.copy(
                        isPausedByUser = true,
                        playbackStatus = LiveAtcPlaybackStatus.PAUSED
                    )
                } else {
                    sess
                }
            }
            prev.copy(
                activeRadioMode = ActiveRadioMode.LIVE_ATC_EXTERNAL,
                liveAtcSession = pausedEmbedded,
                localSdrSession = null
            )
        }
    }

    /**
     * Starts streaming the user's configured local SDR VHF airband URL (`RTLSDR-Airband` / Icecast)
     * while mutually stopping any active Simulated ATC or LiveATC.net playback so two radio sources
     * never overlap.
     */
    fun startLocalSdrStream(fallbackAirport: AirportHub? = null) {
        val snap = _uiState.value
        val sdr = snap.aiConfig.localSdr
        if (!sdr.hasActiveAirbandStream) return

        audioEngine.stop()
        val configuredHub = sdr.normalizedAirportIcao
            .takeIf { it.isNotEmpty() }
            ?.let { WorldAirportCatalog.findByIcao(it) }
        val resolvedHub = configuredHub
            ?: fallbackAirport
            ?: snap.facilityContext?.airport
            ?: snap.destinationAirport
        val resolvedIcao = resolvedHub?.icao ?: sdr.normalizedAirportIcao
        val resolvedName = resolvedHub?.displayNameWithCodes(snap.uiLanguage)
            ?: resolvedIcao.ifEmpty { "Local SDR" }

        _uiState.update { prev ->
            val pausedLiveAtc = prev.liveAtcSession?.let { sess ->
                if (!sess.isPausedByUser) {
                    sess.copy(isPausedByUser = true, playbackStatus = LiveAtcPlaybackStatus.PAUSED)
                } else {
                    sess
                }
            }
            prev.copy(
                activeRadioMode = ActiveRadioMode.LOCAL_SDR_STREAM,
                liveAtcSession = pausedLiveAtc,
                localSdrSession = LocalSdrRadioSession(
                    streamUrl = sdr.airbandStreamUrl.trim(),
                    airportIcao = resolvedIcao,
                    airportDisplayName = resolvedName,
                    airportHub = resolvedHub,
                    status = LocalSdrPlaybackStatus.CONNECTING
                )
            )
        }
        localSdrPlayer.playStream(sdr.airbandStreamUrl)
    }

    fun stopLocalSdrStream(closeSession: Boolean = false) {
        localSdrPlayer.stop()
        _uiState.update { prev ->
            prev.copy(
                activeRadioMode = if (prev.activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM) {
                    ActiveRadioMode.NONE
                } else {
                    prev.activeRadioMode
                },
                localSdrSession = if (closeSession) {
                    null
                } else {
                    prev.localSdrSession?.copy(
                        status = LocalSdrPlaybackStatus.PAUSED,
                        errorDetail = null
                    )
                }
            )
        }
    }

    fun panAndZoom(
        centerLat: Double,
        centerLon: Double,
        zoom: Float,
        userInitiatedPan: Boolean = false
    ) {
        if (!centerLat.isFinite() || !centerLon.isFinite() || !zoom.isFinite() || zoom <= 0f) return
        _uiState.update { prev ->
            prev.copy(
                isFollowingSelectedFlight = if (userInitiatedPan) false else prev.isFollowingSelectedFlight,
                viewport = MapViewport(
                    centerLat = centerLat.coerceIn(-84.5, 84.5),
                    centerLon = FlightGeodesic.normalizeLongitude(centerLon),
                    zoom = zoom.coerceIn(FlightGeodesic.MIN_ZOOM, FlightGeodesic.MAX_ZOOM)
                )
            )
        }
    }

    fun toggleUiLanguage() {
        val next = if (_uiState.value.uiLanguage == UiLanguage.JA) UiLanguage.EN else UiLanguage.JA
        setUiLanguage(next)
    }

    fun setUiLanguage(language: UiLanguage) {
        if (_uiState.value.uiLanguage == language) return
        aiSettingsStore.saveUiLanguage(language)
        val cachedRoute = lastRemoteRouteInfo
        _uiState.update { prev ->
            val updatedAirline = prev.selectedFlight?.let { sel ->
                AirlineCatalog.resolveFromCallsign(sel.displayCallsign, sel.registration)?.displayLabel(language)
                    ?: cachedRoute?.let { r ->
                        AirlineCatalog.resolveByCode(r.airlineIcao ?: r.airlineIata)?.displayLabel(language)
                    }
                    ?: prev.selectedAirlineDisplay
            }
            val updatedSession = prev.liveAtcSession?.let { sess ->
                val hub = sess.airportHub ?: WorldAirportCatalog.findByIcao(sess.airportIcao)
                sess.copy(
                    airportDisplayName = hub?.displayNameWithCodes(language) ?: sess.airportDisplayName,
                    recommendedChannelHintJa = AtcPhraseologyEngine.recommendLiveAtcChannelHintForRole(
                        sess.targetSectorRole,
                        language
                    )
                )
            }
            val updatedLocalSdr = prev.localSdrSession?.let { localSess ->
                val hub = localSess.airportHub
                    ?: localSess.airportIcao.takeIf { it.isNotBlank() }?.let { WorldAirportCatalog.findByIcao(it) }
                localSess.copy(
                    airportDisplayName = hub?.displayNameWithCodes(language) ?: localSess.airportDisplayName
                )
            }
            prev.copy(
                uiLanguage = language,
                selectedAirlineDisplay = updatedAirline,
                liveAtcSession = updatedSession,
                localSdrSession = updatedLocalSdr
            )
        }
    }

    fun setShortcutsDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isShortcutsDialogOpen = open) }
    }

    fun setAiSettingsDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isAiSettingsDialogOpen = open) }
    }

    fun hasApiKeyForProvider(provider: AiProvider): Boolean =
        aiSettingsStore.getApiKey(provider).isNotBlank()

    fun maskedKeyForProvider(provider: AiProvider): String =
        maskApiKey(aiSettingsStore.getApiKey(provider))

    fun saveAiTranscriptionSettings(
        provider: AiProvider,
        targetLanguage: AiTargetLanguage,
        newApiKeyIfEdited: String?,
        newScheduleApiKeyIfEdited: String? = null,
        newLocalSdrConfig: LocalSdrConfig? = null
    ) {
        val prevLocalSdr = _uiState.value.aiConfig.localSdr
        aiSettingsStore.saveSettings(provider, targetLanguage, newApiKeyIfEdited)
        if (!newScheduleApiKeyIfEdited.isNullOrBlank()) {
            aiSettingsStore.saveScheduleApiKey(newScheduleApiKeyIfEdited)
        }
        if (newLocalSdrConfig != null) {
            aiSettingsStore.saveLocalSdrConfig(newLocalSdrConfig)
        }
        val reloadedConfig = aiSettingsStore.loadConfig()
        val activeLocalStreamChangedOrDisabled = newLocalSdrConfig != null &&
            (!reloadedConfig.localSdr.hasActiveAirbandStream ||
                reloadedConfig.localSdr.airbandStreamUrl != prevLocalSdr.airbandStreamUrl ||
                reloadedConfig.localSdr.normalizedAirportIcao != prevLocalSdr.normalizedAirportIcao)
        if (activeLocalStreamChangedOrDisabled && _uiState.value.localSdrSession != null) {
            stopLocalSdrStream(closeSession = true)
        }
        _uiState.update {
            it.copy(
                aiConfig = reloadedConfig,
                aiTranscriberError = null,
                statusBannerMessage = tr(
                    it.uiLanguage,
                    "設定を保存しました",
                    "Saved settings"
                )
            )
        }
        if (newLocalSdrConfig != null &&
            reloadedConfig.localSdr.hasActiveAdsbJson &&
            reloadedConfig.localSdr.adsbJsonUrl != prevLocalSdr.adsbJsonUrl
        ) {
            refreshFlights(isManualTrigger = false)
        }
        // Re-enrich active live flight or active pre-flight plan immediately when a new schedule key is saved
        if (!newScheduleApiKeyIfEdited.isNullOrBlank()) {
            val sel = _uiState.value.selectedFlight
            if (sel != null) {
                launchSelectedFlightRemoteDetails(sel)
            } else if (_uiState.value.practicalBriefing != null && _uiState.value.searchQuery.isNotBlank()) {
                lookupPreFlightPlan(_uiState.value.searchQuery, centerMapOnRoute = false)
            }
        }
    }

    fun clearScheduleApiKey() {
        aiSettingsStore.clearScheduleApiKey()
        _uiState.update {
            it.copy(
                aiConfig = aiSettingsStore.loadConfig(),
                statusBannerMessage = tr(
                    it.uiLanguage,
                    "時刻表APIキーを削除しました（標準の無料モードで動作します）",
                    "Removed schedule API key (running in built-in free mode)"
                )
            )
        }
    }

    fun clearAiApiKey(provider: AiProvider) {
        aiSettingsStore.clearApiKey(provider)
        _uiState.update {
            it.copy(
                aiConfig = aiSettingsStore.loadConfig(),
                statusBannerMessage = tr(
                    it.uiLanguage,
                    "${provider.name} の保存済みAPIキーを削除しました",
                    "Removed saved ${provider.name} API key"
                )
            )
        }
    }

    fun clearLiveAtcTranscripts() {
        aiStreamCoordinator.cancelAndResetQueue()
        _uiState.update {
            it.copy(
                liveAtcTranscripts = emptyList(),
                activeTranscriptFilter = null,
                aiTranscriberError = null,
                aiLastActivityNote = null
            )
        }
    }

    fun toggleTranscriptConversationFilter(clickedEntry: LiveAtcTranscriptEntry) {
        val nowMono = monoClockMs()
        _uiState.update { prev ->
            if (LiveAtcConversationThreader.isSameThread(prev.activeTranscriptFilter, clickedEntry)) {
                prev.copy(activeTranscriptFilter = null)
            } else {
                val filter = LiveAtcConversationThreader.buildFilterForClickedEntry(
                    clicked = clickedEntry,
                    allEntriesNewestFirst = prev.liveAtcTranscripts
                )
                val highlight = if (!filter.targetIcao24.isNullOrBlank() && !filter.targetCallsign.isNullOrBlank()) {
                    SpokenFlightHighlight(
                        icao24 = filter.targetIcao24,
                        callsign = filter.targetCallsign,
                        transcriptSnippet = clickedEntry.translatedText.take(44),
                        triggeredAtMonoMs = nowMono
                    )
                } else {
                    prev.spokenFlightHighlight
                }
                prev.copy(activeTranscriptFilter = filter, spokenFlightHighlight = highlight)
            }
        }
    }

    fun clearTranscriptConversationFilter() {
        _uiState.update { it.copy(activeTranscriptFilter = null) }
    }

    fun recordLiveAtcTranscriptEntries(entries: List<LiveAtcTranscriptEntry>) {
        if (entries.isEmpty()) return
        val nowMono = monoClockMs()
        val matchedEntry = entries.lastOrNull { it.matchedIcao24 != null && !it.matchedCallsign.isNullOrBlank() }
        _uiState.update { prev ->
            val highlight = if (matchedEntry != null) {
                SpokenFlightHighlight(
                    icao24 = matchedEntry.matchedIcao24!!,
                    callsign = matchedEntry.matchedCallsign!!,
                    transcriptSnippet = matchedEntry.translatedText.take(44),
                    triggeredAtMonoMs = nowMono
                )
            } else {
                prev.spokenFlightHighlight
            }
            prev.copy(
                liveAtcTranscripts = (entries.reversed() + prev.liveAtcTranscripts).take(60),
                spokenFlightHighlight = highlight,
                aiTranscriberError = null
            )
        }
    }

    fun setStatusBannerMessage(msg: String?) {
        _uiState.update { it.copy(statusBannerMessage = msg) }
    }

    fun exportSnapshotJson(): String =
        FlightFilterAndSnapshotCodec.encodeSnapshot(_uiState.value)

    fun importSnapshotJson(rawJson: String): Boolean {
        val parsed = FlightFilterAndSnapshotCodec.decodeSnapshot(rawJson) ?: return false
        _uiState.update { prev ->
            val sel = prev.selectedFlight
            val isHeli = sel != null && com.ren.worldflighttracker.data.AircraftCategoryCatalog.isHelicopter(sel)
            val partitioned = if (sel != null) {
                FlightGeodesic.partitionTraveledTrackLegs(parsed.traveledTrack, sel)
            } else {
                null
            }
            val activePts = partitioned?.activeLegPoints ?: parsed.traveledTrack
            prev.copy(
                fullTrackHistory = partitioned?.allCleanPoints ?: parsed.traveledTrack,
                traveledTrack = activePts,
                traveledSegments = FlightGeodesic.splitTrackAcrossAntimeridian(activePts, isHelicopter = isHeli),
                priorTraveledSegments = if (partitioned != null) {
                    FlightGeodesic.splitPriorLegTracksAcrossAntimeridian(partitioned.priorLegTracks, isHelicopter = isHeli)
                } else {
                    emptyList()
                },
                flightStopovers = partitioned?.stopoverBreaks.orEmpty(),
                plannedSegments = if (parsed.plannedWaypoints.isNotEmpty()) {
                    FlightGeodesic.splitPointsAcrossAntimeridian(parsed.plannedWaypoints)
                } else {
                    prev.plannedSegments
                },
                atcTransmissions = parsed.transcripts.ifEmpty { prev.atcTransmissions },
                statusBannerMessage = tr(
                    prev.uiLanguage,
                    "フライトログ (${parsed.selectedCallsign ?: "Snapshot"}) を読み込みました",
                    "Imported flight log (${parsed.selectedCallsign ?: "Snapshot"})"
                )
            )
        }
        return true
    }

    override fun onCleared() {
        super.onCleared()
        aiStreamCoordinator.cancelAndResetQueue()
        localSdrPlayer.release()
        audioEngine.release()
    }

    class Factory private constructor(
        private val repository: FlightRepository,
        private val audioEngineProvider: () -> AtcAudioEngine,
        private val networkMonitorProvider: () -> NetworkMonitor,
        private val aiSettingsStoreProvider: () -> AiSettingsStore,
        private val localSdrPlayerProvider: () -> LocalSdrAudioPlayer
    ) : ViewModelProvider.Factory {
        constructor(
            repository: FlightRepository,
            audioEngine: AtcAudioEngine,
            networkMonitor: NetworkMonitor,
            aiSettingsStore: AiSettingsStore = InMemoryAiSettingsStore(),
            localSdrPlayer: LocalSdrAudioPlayer = NoOpLocalSdrAudioPlayer()
        ) : this(
            repository = repository,
            audioEngineProvider = { audioEngine },
            networkMonitorProvider = { networkMonitor },
            aiSettingsStoreProvider = { aiSettingsStore },
            localSdrPlayerProvider = { localSdrPlayer }
        )

        companion object {
            fun lazy(
                repository: FlightRepository,
                audioEngineProvider: () -> AtcAudioEngine,
                networkMonitorProvider: () -> NetworkMonitor,
                aiSettingsStoreProvider: () -> AiSettingsStore,
                localSdrPlayerProvider: () -> LocalSdrAudioPlayer = { NoOpLocalSdrAudioPlayer() }
            ): Factory = Factory(
                repository = repository,
                audioEngineProvider = audioEngineProvider,
                networkMonitorProvider = networkMonitorProvider,
                aiSettingsStoreProvider = aiSettingsStoreProvider,
                localSdrPlayerProvider = localSdrPlayerProvider
            )
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FlightTrackerViewModel(
                repository = repository,
                audioEngine = audioEngineProvider(),
                networkMonitor = networkMonitorProvider(),
                aiSettingsStore = aiSettingsStoreProvider(),
                localSdrPlayer = localSdrPlayerProvider()
            ) as T
        }
    }
}
