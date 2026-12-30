package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.data.FlightRepository
import com.ren.worldflighttracker.data.FlightScheduleProvider
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightEtaAndDelayAnalyzer
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot
import com.ren.worldflighttracker.domain.model.ByokScheduleSource
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.MetarWeather
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Coordinates practical flight & travel briefings across both:
 * 1. **Live Today Mode**: Enriches selected airborne/ground aircraft with destination & origin METAR
 *    weather, live landing ETA, taxiway departure queue diagnostics, and optional BYOK schedule/gate/tail data.
 * 2. **Pre-Flight Planning Mode**: Resolves unflown or 1-month-ahead flight number queries (e.g. `"JL6"`,
 *    `"NH110"`) into great-circle route previews, regular timetables, timezone differences, and
 *    airport terminal walking/transfer guides.
 */
internal object FlightPracticalBriefingCoordinator {

    data class LiveBriefingEnrichment(
        val originMetar: MetarWeather?,
        val destinationMetar: MetarWeather?,
        val byokSchedule: ByokFlightScheduleSnapshot?
    )

    data class UnflownRouteLookupOutcome(
        val queryDisplayCallsign: String,
        val originAirport: AirportHub?,
        val destinationAirport: AirportHub?,
        val airlineDisplay: String?,
        val plannedSegments: List<List<GeoPoint>>,
        val briefing: FlightPracticalBriefing
    )

    /**
     * Fetches origin METAR, destination METAR (deduplicating against [alreadyFetchedFacilityMetar]),
     * and optional BYOK schedule/gate data in parallel for a selected live aircraft.
     */
    suspend fun fetchLiveBriefingEnrichment(
        flight: FlightState,
        originAirport: AirportHub?,
        destinationAirport: AirportHub?,
        alreadyFetchedFacilityMetar: MetarWeather?,
        scheduleApiKey: String,
        repository: FlightRepository,
        scheduleProvider: FlightScheduleProvider
    ): LiveBriefingEnrichment = coroutineScope {
        val isCommercialScheduleCandidate = !AircraftCategoryCatalog.isHelicopter(flight) &&
            AirlineCatalog.resolveFromCallsign(flight.displayCallsign, flight.registration)?.code != "GA"
        val byokDeferred = async {
            if (scheduleApiKey.isNotBlank() && flight.callsign.isNotBlank() && isCommercialScheduleCandidate) {
                scheduleProvider.fetchScheduleOrTimetable(
                    callsignOrFlightNumber = flight.displayCallsign,
                    apiKey = scheduleApiKey,
                    isCurrentlyAirborne = !flight.onGround
                )
            } else {
                null
            }
        }

        val byok = byokDeferred.await()
        val effOrigin = originAirport
            ?: WorldAirportCatalog.findByIcaoOrIata(byok?.depIcao ?: byok?.depIata)
        val effDest = destinationAirport
            ?: WorldAirportCatalog.findByIcaoOrIata(byok?.arrIcao ?: byok?.arrIata)

        val originMetarDeferred = async {
            val icao = effOrigin?.icao ?: return@async null
            if (alreadyFetchedFacilityMetar?.icao.equals(icao, ignoreCase = true)) {
                alreadyFetchedFacilityMetar
            } else {
                repository.fetchAirportMetar(icao)
            }
        }
        val destMetarDeferred = async {
            val icao = effDest?.icao ?: return@async null
            when {
                alreadyFetchedFacilityMetar?.icao.equals(icao, ignoreCase = true) -> alreadyFetchedFacilityMetar
                icao.equals(effOrigin?.icao, ignoreCase = true) -> null // Shared with originMetarDeferred below
                else -> repository.fetchAirportMetar(icao)
            }
        }

        val origMetar = originMetarDeferred.await()
        val destMetar = destMetarDeferred.await()
            ?: origMetar?.takeIf { it.icao.equals(effDest?.icao, ignoreCase = true) }

        LiveBriefingEnrichment(
            originMetar = origMetar,
            destinationMetar = destMetar,
            byokSchedule = byok
        )
    }

    /**
     * Recomputes the live [FlightPracticalBriefing] on periodic 5-second radar sweeps so remaining
     * distance, landing ETA, and taxiway congestion stay live without re-fetching BYOK APIs.
     */
    fun refreshBriefingForSelectedFlight(
        state: FlightTrackerUiState,
        enrichment: LiveBriefingEnrichment?,
        isLookupLoading: Boolean,
        nowEpochSec: Long
    ): FlightPracticalBriefing? {
        val sel = state.selectedFlight ?: return null
        val byok = enrichment?.byokSchedule ?: state.practicalBriefing?.byokSchedule
        val effOrigin = state.originAirport
            ?: WorldAirportCatalog.findByIcaoOrIata(byok?.depIcao ?: byok?.depIata)
        val effDest = state.destinationAirport
            ?: WorldAirportCatalog.findByIcaoOrIata(byok?.arrIcao ?: byok?.arrIata)

        val targetDestOrLocalIcao = effDest?.icao ?: state.facilityContext?.airport?.icao
        val origMetar = enrichment?.originMetar
            ?: state.practicalBriefing?.originMetar?.takeIf { it.icao == effOrigin?.icao }
            ?: state.currentMetar?.takeIf { it.icao == effOrigin?.icao }
        val destMetar = enrichment?.destinationMetar
            ?: state.practicalBriefing?.destinationMetar?.takeIf {
                targetDestOrLocalIcao == null || it.icao.equals(targetDestOrLocalIcao, ignoreCase = true)
            }
            ?: state.currentMetar?.takeIf {
                targetDestOrLocalIcao == null || it.icao.equals(targetDestOrLocalIcao, ignoreCase = true)
            }

        return FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = sel,
            queryCallsign = sel.displayCallsign,
            originAirport = effOrigin,
            destinationAirport = effDest,
            originMetar = origMetar,
            destinationMetar = destMetar,
            byokSchedule = byok,
            allFlights = state.allFlights,
            isLookupLoading = isLookupLoading,
            nowEpochSec = nowEpochSec
        )
    }

    /**
     * Resolves an unflown or future-date (e.g. 1-month-ahead) flight query such as `"JL6"` or `"NH110"`.
     *
     * Combines free route databases (`ADSBdb` / `HexDB`) with optional free-tier BYOK AirLabs
     * (`/schedules` for today's pre-departure window -> `/routes` fallback for 1-month-ahead timetables).
     */
    suspend fun resolveUnflownFlightQuery(
        rawQuery: String,
        scheduleApiKey: String,
        allFlights: List<FlightState>,
        uiLanguage: com.ren.worldflighttracker.domain.model.UiLanguage,
        repository: FlightRepository,
        scheduleProvider: FlightScheduleProvider,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): UnflownRouteLookupOutcome? = coroutineScope {
        val normalized = FlightCallsignNormalizer.parse(rawQuery) ?: return@coroutineScope null

        val routeDeferred = async {
            repository.fetchFlightRoute(normalized.canonicalIcaoCallsign)
        }
        val byokDeferred = async {
            if (scheduleApiKey.isNotBlank()) {
                scheduleProvider.fetchScheduleOrTimetable(
                    callsignOrFlightNumber = normalized.canonicalIataFlight ?: normalized.canonicalIcaoCallsign,
                    apiKey = scheduleApiKey,
                    isCurrentlyAirborne = false
                )
            } else {
                null
            }
        }

        val rawRoute: FlightRouteInfo? = routeDeferred.await()
        val byok: ByokFlightScheduleSnapshot? = byokDeferred.await()

        val originHub = WorldAirportCatalog.findByIcaoOrIata(byok?.depIcao ?: byok?.depIata)
            ?: rawRoute?.origin
        val destHub = WorldAirportCatalog.findByIcaoOrIata(byok?.arrIcao ?: byok?.arrIata)
            ?: rawRoute?.destination

        // When BYOK confirms this flight is scheduled in today's window, also fetch live airport METARs
        // so Live Today Pre-Departure Mode can display "順調（定刻出発予定）" or weather delay causes!
        val fetchTodayMetars = byok?.source == ByokScheduleSource.LIVE_TODAY_SCHEDULE
        val origMetarDeferred = async {
            if (fetchTodayMetars && originHub != null) repository.fetchAirportMetar(originHub.icao) else null
        }
        val destMetarDeferred = async {
            if (fetchTodayMetars && destHub != null && destHub.icao != originHub?.icao) {
                repository.fetchAirportMetar(destHub.icao)
            } else {
                null
            }
        }
        val origMetar = origMetarDeferred.await()
        val destMetar = destMetarDeferred.await()
            ?: origMetar?.takeIf { it.icao == destHub?.icao }

        val plannedSegments = if (originHub != null && destHub != null) {
            FlightGeodesic.computeGreatCircleSegments(
                start = GeoPoint(originHub.latitude, originHub.longitude),
                end = GeoPoint(destHub.latitude, destHub.longitude),
                steps = 56
            )
        } else {
            emptyList()
        }

        val airlineLabel = AirlineCatalog.resolveFromCallsign(normalized.canonicalIcaoCallsign)
            ?.displayLabel(uiLanguage)
            ?: AirlineCatalog.resolveByCode(
                byok?.airlineIcao ?: rawRoute?.airlineIcao ?: byok?.airlineIata ?: rawRoute?.airlineIata
            )?.displayLabel(uiLanguage)
            ?: rawRoute?.airlineNameEn

        val briefing = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = null,
            queryCallsign = normalized.canonicalIcaoCallsign,
            originAirport = originHub,
            destinationAirport = destHub,
            originMetar = origMetar,
            destinationMetar = destMetar,
            byokSchedule = byok,
            allFlights = allFlights,
            isLookupLoading = false,
            nowEpochSec = nowEpochSec
        ) ?: return@coroutineScope null

        UnflownRouteLookupOutcome(
            queryDisplayCallsign = normalized.dualDisplayLabel,
            originAirport = originHub,
            destinationAirport = destHub,
            airlineDisplay = airlineLabel,
            plannedSegments = plannedSegments,
            briefing = briefing
        )
    }

    /**
     * Computes a comfortable [MapViewport] framing both [origin] and [destination] (handling
     * trans-Pacific antimeridian crossings cleanly).
     */
    fun computeRouteFramingViewport(origin: AirportHub?, destination: AirportHub?): MapViewport? {
        if (origin == null && destination == null) return null
        if (origin != null && destination == null) {
            return MapViewport(origin.latitude.coerceIn(-80.0, 80.0), origin.longitude, 5.5f)
        }
        if (origin == null && destination != null) {
            return MapViewport(destination.latitude.coerceIn(-80.0, 80.0), destination.longitude, 5.5f)
        }
        val orig = origin!!
        val dest = destination!!
        val dLon = FlightGeodesic.wrapLongitudeDelta(dest.longitude - orig.longitude)
        val midLon = FlightGeodesic.normalizeLongitude(orig.longitude + dLon * 0.5)
        val midLat = ((orig.latitude + dest.latitude) * 0.5).coerceIn(-72.0, 72.0)
        val spanDeg = max(abs(dLon), abs(dest.latitude - orig.latitude) * 1.45)
        val fitZoom = when {
            spanDeg >= 120.0 -> 1.35f
            spanDeg >= 75.0 -> 1.75f
            spanDeg >= 40.0 -> 2.45f
            spanDeg >= 18.0 -> 3.8f
            spanDeg >= 8.0 -> 6.2f
            else -> 9.5f
        }
        return MapViewport(centerLat = midLat, centerLon = midLon, zoom = fitZoom)
    }
}
