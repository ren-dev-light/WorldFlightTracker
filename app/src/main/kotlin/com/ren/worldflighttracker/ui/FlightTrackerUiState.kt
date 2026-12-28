package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.audio.AudioRouteOption
import com.ren.worldflighttracker.data.AiTranscriptionConfig
import com.ren.worldflighttracker.data.LiveAtcConversationThreader
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightKinematicAnchor
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AiTranscriberState
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcFacilityContext
import com.ren.worldflighttracker.domain.model.AtcTransmission
import com.ren.worldflighttracker.domain.model.FlightCollectionViewMode
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.FlightStopoverBreak
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.LiveAtcMiniSession
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.LocalSdrRadioSession
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.NavTab
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.domain.model.SpokenFlightHighlight
import com.ren.worldflighttracker.domain.model.TrackPoint
import com.ren.worldflighttracker.domain.model.TranscriptThreadFilter
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.map.EarthMapStyle

/**
 * Single immutable UI state snapshot observed by all adaptive screens (Phone, Foldable, Tablet, Desktop).
 */
data class FlightTrackerUiState(
    val isLoading: Boolean = false,
    val isOnline: Boolean = true,
    val errorMessage: String? = null,
    val allFlights: List<FlightState> = emptyList(),
    val filteredFlights: List<FlightState> = emptyList(),
    val kinematicAnchors: Map<String, FlightKinematicAnchor> = emptyMap(),
    val selectedFlight: FlightState? = null,
    val isFollowingSelectedFlight: Boolean = false,
    val fullTrackHistory: List<TrackPoint> = emptyList(),
    val traveledTrack: List<TrackPoint> = emptyList(),
    val traveledSegments: List<List<GeoPoint>> = emptyList(),
    val priorTraveledSegments: List<List<GeoPoint>> = emptyList(),
    val flightStopovers: List<FlightStopoverBreak> = emptyList(),
    val showPriorFlightLegs: Boolean = true,
    val plannedSegments: List<List<GeoPoint>> = emptyList(),
    val originAirport: AirportHub? = null,
    val destinationAirport: AirportHub? = null,
    val isRouteConfirmedSchedule: Boolean = false,
    val isRouteLookupInProgress: Boolean = false,
    val selectedAirlineDisplay: String? = null,
    val selectedCallsignIata: String? = null,
    val practicalBriefing: FlightPracticalBriefing? = null,
    val isTerminalGuideExpanded: Boolean = false,
    val facilityContext: AtcFacilityContext? = null,
    val currentMetar: MetarWeather? = null,
    val atcTransmissions: List<AtcTransmission> = emptyList(),
    val activeTransmissionId: String? = null,
    val activeRadioMode: ActiveRadioMode = ActiveRadioMode.NONE,
    val liveAtcSession: LiveAtcMiniSession? = null,
    val localSdrSession: LocalSdrRadioSession? = null,
    val loopSectorChatter: Boolean = false,
    val availableAudioRoutes: List<AudioRouteOption> = emptyList(),
    val selectedAudioRouteId: Int? = null,
    val searchQuery: String = "",
    val regionFilter: RegionFilter = RegionFilter.WORLD,
    val activeTab: NavTab = NavTab.RADAR,
    val collectionViewMode: FlightCollectionViewMode = FlightCollectionViewMode.LIST,
    val viewport: MapViewport = MapViewport(),
    val earthMapStyle: EarthMapStyle = EarthMapStyle.REALTIME_DAY_NIGHT,
    val showAllFlightVectors: Boolean = true,
    val isShortcutsDialogOpen: Boolean = false,
    val isAiSettingsDialogOpen: Boolean = false,
    val aiConfig: AiTranscriptionConfig = AiTranscriptionConfig(),
    val aiTranscriberState: AiTranscriberState = AiTranscriberState.OFF,
    val aiCaptureAudioLevel: Float = 0f,
    val aiRecordingElapsedSec: Float = 0f,
    val aiInFlightCount: Int = 0,
    val aiTranscriberError: String? = null,
    val aiLastActivityNote: String? = null,
    val liveAtcTranscripts: List<LiveAtcTranscriptEntry> = emptyList(),
    val activeTranscriptFilter: TranscriptThreadFilter? = null,
    val spokenFlightHighlight: SpokenFlightHighlight? = null,
    val statusBannerMessage: String? = null,
    val uiLanguage: UiLanguage = UiLanguage.JA,
    val lastUpdatedEpochSec: Long = 0L
) {
    /**
     * Resolves `(airportIcao, highlightedRunwayIdents)` from the most recent LiveATC AI radio
     * transcripts (or active Simulated ATC transmission) so any runway instructed by ATC
     * (e.g. `"Runway 04"` / `"滑走路4"`) lights up automatically on the zoomed-in airport map.
     */
    fun resolveHighlightedRunwayContext(): Pair<String?, Set<String>> {
        // 1. Active Simulated ATC playback takes immediate priority for the selected aircraft's airport
        if (activeRadioMode == ActiveRadioMode.SIMULATED_ATC && atcTransmissions.isNotEmpty()) {
            val activeTx = activeTransmissionId?.let { id -> atcTransmissions.firstOrNull { it.id == id } }
            val sourceTxs = if (activeTx != null) listOf(activeTx) else atcTransmissions.take(2)
            val primaryRwy = sourceTxs.firstNotNullOfOrNull { tx ->
                WorldAirportCatalog.extractMentionedRunwayIdents(
                    listOf(tx.englishText, tx.japaneseTranslation)
                ).firstOrNull()
            }
            val targetIcao = facilityContext?.airport?.icao ?: destinationAirport?.icao
            if (!targetIcao.isNullOrBlank() && primaryRwy != null) {
                return targetIcao to setOf(primaryRwy)
            }
        }
        // 2. LiveATC / Local SDR AI radio transcripts scoped strictly to their originating airport (1 runway at a time)
        if (liveAtcTranscripts.isNotEmpty()) {
            val activeLocalIcao = if (activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM) {
                localSdrSession?.airportIcao?.takeIf { it.isNotBlank() }
            } else {
                null
            }
            val targetIcao = activeLocalIcao
                ?: liveAtcSession?.airportIcao
                ?: liveAtcTranscripts.firstOrNull()?.airportIcao
                ?: facilityContext?.airport?.icao
                ?: destinationAirport?.icao
            if (!targetIcao.isNullOrBlank()) {
                val airportScoped = liveAtcTranscripts.filter { entry ->
                    entry.airportIcao == null || entry.airportIcao.equals(targetIcao, ignoreCase = true)
                }
                // If user clicked a conversation thread card, highlight that thread's runway 1-to-1
                val threadFilter = activeTranscriptFilter
                if (threadFilter != null) {
                    val anchorRwy = WorldAirportCatalog.extractMentionedRunwayIdents(
                        listOf(threadFilter.anchorSnapshot.englishText, threadFilter.anchorSnapshot.translatedText)
                    ).firstOrNull()
                    if (anchorRwy != null) {
                        return targetIcao to setOf(anchorRwy)
                    }
                    val threadEntries = LiveAtcConversationThreader.filterConversation(airportScoped, threadFilter).entries
                    val threadRwy = threadEntries.firstNotNullOfOrNull { entry ->
                        WorldAirportCatalog.extractMentionedRunwayIdents(
                            listOf(entry.englishText, entry.translatedText)
                        ).firstOrNull()
                    }
                    if (threadRwy != null) {
                        return targetIcao to setOf(threadRwy)
                    }
                }

                // Default live stream: inspect newest entry first (falling back 1 turn only if newest was a bare "Roger"),
                // never merging two separate transmissions onto two parallel runways simultaneously.
                val latestSingleRwy = airportScoped.take(2).firstNotNullOfOrNull { entry ->
                    WorldAirportCatalog.extractMentionedRunwayIdents(
                        listOf(entry.englishText, entry.translatedText)
                    ).firstOrNull()
                }
                if (latestSingleRwy != null) {
                    return targetIcao to setOf(latestSingleRwy)
                }
            }
        }
        return null to emptySet()
    }
}
