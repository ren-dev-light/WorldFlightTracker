package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightEtaAndDelayAnalyzer
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.FlightKinematicAnchor
import com.ren.worldflighttracker.domain.geo.FlightKinematics
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AircraftRegistryProfile
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus
import com.ren.worldflighttracker.domain.model.LocalSdrPlaybackStatus
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TrackPoint
import kotlin.math.abs

/**
 * Pure, side-effect-free state transition functions for [FlightTrackerUiState] during:
 * 1. Periodic 5-second global ADS-B radar sweeps ([applyWorldFlightsRefresh])
 * 2. Aircraft selection & deselection ([applyInitialFlightSelection], [clearFlightSelection])
 * 3. Asynchronous route-schedule, historical GPS track, single-aircraft telemetry, and METAR
 *    reconciliation ([applyRemoteFlightDetails])
 */
internal object FlightSelectionAndRefreshReducer {

    private fun hasActiveLiveAtcAudio(prev: FlightTrackerUiState): Boolean {
        val s = prev.liveAtcSession ?: return false
        return !s.isPausedByUser &&
            s.playbackStatus != LiveAtcPlaybackStatus.PAUSED &&
            s.playbackStatus != LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT
    }

    private fun hasActiveLocalSdrAudio(prev: FlightTrackerUiState): Boolean {
        val s = prev.localSdrSession ?: return false
        return s.status == LocalSdrPlaybackStatus.CONNECTING ||
            s.status == LocalSdrPlaybackStatus.PLAYING
    }

    /**
     * Merges a periodic bulk refresh sample with a richer or fresher [existing] sample
     * (e.g. from single-flight avionics enrichment) so `fetchWorldFlights` never clobbers
     * newer GPS timestamps or FMS/EHS telemetry fields.
     */
    private fun mergeFlightTelemetry(existing: FlightState?, incoming: FlightState): FlightState {
        if (existing == null) return incoming
        val keepExistingPose = existing.positionTimestampSec > 0L &&
            incoming.positionTimestampSec > 0L &&
            existing.positionTimestampSec > incoming.positionTimestampSec
        val base = if (keepExistingPose) existing else incoming
        return base.copy(
            callsign = incoming.callsign.ifBlank { existing.callsign },
            originCountry = if (incoming.originCountry != "Unknown" && incoming.originCountry != "International") {
                incoming.originCountry
            } else {
                existing.originCountry
            },
            registration = incoming.registration ?: existing.registration,
            aircraftType = incoming.aircraftType ?: existing.aircraftType,
            aircraftDescription = incoming.aircraftDescription ?: existing.aircraftDescription,
            registeredOwner = incoming.registeredOwner ?: existing.registeredOwner,
            isMilitaryOrGovFlag = incoming.isMilitaryOrGovFlag || existing.isMilitaryOrGovFlag,
            squawk = incoming.squawk ?: existing.squawk,
            navTargetAltitudeFeet = incoming.navTargetAltitudeFeet ?: existing.navTargetAltitudeFeet,
            navTargetHeadingDeg = incoming.navTargetHeadingDeg ?: existing.navTargetHeadingDeg,
            navQnhHpa = incoming.navQnhHpa ?: existing.navQnhHpa,
            rollDeg = incoming.rollDeg ?: existing.rollDeg,
            trackRateDegPerSec = incoming.trackRateDegPerSec ?: existing.trackRateDegPerSec,
            magneticHeadingDeg = incoming.magneticHeadingDeg ?: existing.magneticHeadingDeg,
            trueNoseHeadingDeg = incoming.trueNoseHeadingDeg ?: existing.trueNoseHeadingDeg,
            trueAirspeedKnots = incoming.trueAirspeedKnots ?: existing.trueAirspeedKnots,
            indicatedAirspeedKnots = incoming.indicatedAirspeedKnots ?: existing.indicatedAirspeedKnots,
            originAirportIcao = incoming.originAirportIcao ?: existing.originAirportIcao,
            destinationAirportIcao = incoming.destinationAirportIcao ?: existing.destinationAirportIcao,
            lastContactSec = maxOf(existing.lastContactSec, incoming.lastContactSec),
            positionTimestampSec = maxOf(existing.positionTimestampSec, incoming.positionTimestampSec),
            recentWake = if (incoming.recentWake.isNotEmpty()) incoming.recentWake else existing.recentWake
        )
    }

    fun applyWorldFlightsRefresh(
        prev: FlightTrackerUiState,
        flights: List<FlightState>,
        nowSec: Long,
        nowMono: Long
    ): FlightTrackerUiState {
        val existingById = prev.allFlights.associateBy { it.icao24 }
        val mergedIncoming = flights.map { inc ->
            val prior = if (prev.selectedFlight?.icao24 == inc.icao24) {
                prev.selectedFlight
            } else {
                existingById[inc.icao24]
            }
            mergeFlightTelemetry(prior, inc)
        }
        val completeFlights = if (prev.selectedFlight != null &&
            mergedIncoming.none { it.icao24 == prev.selectedFlight.icao24 }
        ) {
            listOf(prev.selectedFlight) + mergedIncoming
        } else {
            mergedIncoming
        }

        val currentSelectedId = prev.selectedFlight?.icao24
        val nextAnchors = HashMap<String, FlightKinematicAnchor>(completeFlights.size)
        for (f in completeFlights) {
            nextAnchors[f.icao24] = FlightKinematics.createOrUpdateAnchor(
                previousAnchor = prev.kinematicAnchors[f.icao24],
                newFlight = f,
                nowMonoMs = nowMono,
                isSelected = (f.icao24 == currentSelectedId)
            )
        }

        val updatedSelected = prev.selectedFlight?.let { sel ->
            completeFlights.firstOrNull { it.icao24 == sel.icao24 } ?: sel
        }
        val nextFiltered = FlightFilterAndSnapshotCodec.applyFilters(
            completeFlights,
            prev.searchQuery,
            prev.regionFilter,
            updatedSelected?.icao24
        )

        val partitionedRefresh = if (updatedSelected != null) {
            FlightGeodesic.partitionTraveledTrackLegs(
                prev.fullTrackHistory.ifEmpty { prev.traveledTrack },
                updatedSelected
            )
        } else {
            null
        }
        val updatedTrack = partitionedRefresh?.activeLegPoints ?: prev.traveledTrack

        val (refreshedDestination, refreshedIsConfirmed) = if (updatedSelected != null) {
            val isUpdatedRotorcraft = AircraftCategoryCatalog.isHelicopter(updatedSelected)
            when {
                isUpdatedRotorcraft && updatedSelected.destinationAirportIcao == null ->
                    null to false
                updatedSelected.onGround &&
                    (!prev.selectedFlight.onGround || updatedTrack.any { it.altitudeFeet >= 1200 }) -> {
                    val rec = WorldAirportCatalog.reconcileRouteWithTrack(
                        flight = updatedSelected,
                        dbOrigin = prev.originAirport,
                        dbDestination = prev.destinationAirport,
                        hasConfirmedDbSource = prev.isRouteConfirmedSchedule,
                        recentTrack = updatedTrack
                    )
                    rec.destination to rec.isConfirmedSchedule
                }
                !prev.isRouteConfirmedSchedule -> {
                    val reEstimated = WorldAirportCatalog.refreshUnconfirmedDestination(
                        flight = updatedSelected,
                        previousEstimate = prev.destinationAirport,
                        originAirport = prev.originAirport
                    )
                    reEstimated to false
                }
                else -> {
                    val shortFinalOverride = WorldAirportCatalog.findShortFinalRunwayOverrideAirport(
                        flight = updatedSelected,
                        currentDestination = prev.destinationAirport
                    )
                    if (shortFinalOverride != null) {
                        shortFinalOverride to false
                    } else {
                        prev.destinationAirport to true
                    }
                }
            }
        } else {
            prev.destinationAirport to prev.isRouteConfirmedSchedule
        }

        val updatedPlanned = if (updatedSelected != null) {
            FlightGeodesic.computePlannedRouteSegments(
                flight = updatedSelected,
                destination = refreshedDestination,
                landingWindDirDeg = prev.currentMetar?.takeIf { it.icao == refreshedDestination?.icao }?.windDirDeg
            )
        } else {
            prev.plannedSegments
        }

        val updatedFacility = if (updatedSelected != null) {
            AtcPhraseologyEngine.resolveFacilityContext(
                flight = updatedSelected,
                destinationAirport = refreshedDestination,
                originAirport = prev.originAirport
            )
        } else {
            prev.facilityContext
        }

        val refreshedBriefing = if (updatedSelected != null) {
            val prevBriefing = prev.practicalBriefing
            val byok = prevBriefing?.byokSchedule
            val targetDestOrLocalIcao = refreshedDestination?.icao ?: updatedFacility?.airport?.icao
            val matchingDestMetar = prevBriefing?.destinationMetar?.takeIf {
                targetDestOrLocalIcao != null && it.icao.equals(targetDestOrLocalIcao, ignoreCase = true)
            } ?: prev.currentMetar?.takeIf {
                targetDestOrLocalIcao != null && it.icao.equals(targetDestOrLocalIcao, ignoreCase = true)
            }
            FlightEtaAndDelayAnalyzer.analyze(
                selectedFlight = updatedSelected,
                queryCallsign = updatedSelected.displayCallsign,
                originAirport = prev.originAirport,
                destinationAirport = refreshedDestination,
                originMetar = prevBriefing?.originMetar?.takeIf { it.icao == prev.originAirport?.icao }
                    ?: prev.currentMetar?.takeIf { it.icao == prev.originAirport?.icao },
                destinationMetar = matchingDestMetar,
                byokSchedule = byok,
                allFlights = completeFlights,
                isLookupLoading = prev.isRouteLookupInProgress,
                nowEpochSec = nowSec
            )
        } else {
            prev.practicalBriefing
        }

        val headingShifted = prev.selectedFlight != null && updatedSelected != null &&
            FlightGeodesic.angularHeadingDifference(
                prev.selectedFlight.headingDeg.toDouble(),
                updatedSelected.headingDeg.toDouble()
            ) >= 5.0
        val altShifted = prev.selectedFlight != null && updatedSelected != null &&
            abs(prev.selectedFlight.altitudeFeet - updatedSelected.altitudeFeet) >= 1000
        val transitionedToGround = prev.selectedFlight != null && updatedSelected != null &&
            !prev.selectedFlight.onGround && updatedSelected.onGround
        val destChanged = refreshedDestination?.icao != prev.destinationAirport?.icao
        val isLandedAtDest = updatedSelected != null && updatedSelected.onGround && (
            (refreshedDestination != null &&
                FlightGeodesic.haversineNm(
                    updatedSelected.latitude,
                    updatedSelected.longitude,
                    refreshedDestination.latitude,
                    refreshedDestination.longitude
                ) <= 6.0) ||
                updatedTrack.any { it.altitudeFeet >= 1200 }
            )
        val facilityChanged = updatedFacility?.airport?.icao != prev.facilityContext?.airport?.icao
        val refreshedDialogue = if (
            updatedSelected != null &&
            updatedFacility != null &&
            prev.activeRadioMode != ActiveRadioMode.SIMULATED_ATC &&
            (headingShifted || altShifted || transitionedToGround || facilityChanged || destChanged)
        ) {
            AtcPhraseologyEngine.generateDialogue(
                selectedFlight = updatedSelected,
                facility = updatedFacility,
                metar = prev.currentMetar?.takeIf { it.icao == updatedFacility.airport.icao },
                nearbyFlights = completeFlights,
                isPostLandingGround = isLandedAtDest
            )
        } else {
            prev.atcTransmissions
        }

        return prev.copy(
            isLoading = false,
            errorMessage = null,
            allFlights = completeFlights,
            filteredFlights = nextFiltered,
            kinematicAnchors = nextAnchors,
            selectedFlight = updatedSelected,
            destinationAirport = refreshedDestination,
            isRouteConfirmedSchedule = refreshedIsConfirmed,
            facilityContext = updatedFacility,
            fullTrackHistory = partitionedRefresh?.allCleanPoints ?: prev.fullTrackHistory,
            traveledTrack = updatedTrack,
            traveledSegments = if (updatedSelected != null) {
                FlightGeodesic.splitTrackAcrossAntimeridian(
                    updatedTrack,
                    isHelicopter = AircraftCategoryCatalog.isHelicopter(updatedSelected)
                )
            } else {
                prev.traveledSegments
            },
            priorTraveledSegments = if (updatedSelected != null && partitionedRefresh != null) {
                FlightGeodesic.splitPriorLegTracksAcrossAntimeridian(
                    partitionedRefresh.priorLegTracks,
                    isHelicopter = AircraftCategoryCatalog.isHelicopter(updatedSelected)
                )
            } else {
                prev.priorTraveledSegments
            },
            flightStopovers = partitionedRefresh?.stopoverBreaks ?: prev.flightStopovers,
            plannedSegments = updatedPlanned,
            practicalBriefing = refreshedBriefing,
            atcTransmissions = refreshedDialogue,
            lastUpdatedEpochSec = nowSec
        )
    }

    fun clearFlightSelection(prev: FlightTrackerUiState): FlightTrackerUiState =
        prev.copy(
            selectedFlight = null,
            isFollowingSelectedFlight = false,
            fullTrackHistory = emptyList(),
            traveledTrack = emptyList(),
            traveledSegments = emptyList(),
            priorTraveledSegments = emptyList(),
            flightStopovers = emptyList(),
            plannedSegments = emptyList(),
            originAirport = null,
            destinationAirport = null,
            isRouteConfirmedSchedule = false,
            isRouteLookupInProgress = false,
            selectedAirlineDisplay = null,
            selectedCallsignIata = null,
            practicalBriefing = null,
            facilityContext = null,
            currentMetar = null,
            atcTransmissions = emptyList(),
            filteredFlights = FlightFilterAndSnapshotCodec.applyFilters(
                prev.allFlights,
                prev.searchQuery,
                prev.regionFilter,
                selectedIcao24 = null
            ),
            activeRadioMode = when {
                hasActiveLocalSdrAudio(prev) -> ActiveRadioMode.LOCAL_SDR_STREAM
                hasActiveLiveAtcAudio(prev) -> ActiveRadioMode.LIVE_ATC_EXTERNAL
                else -> ActiveRadioMode.NONE
            }
        )

    fun applyInitialFlightSelection(
        prev: FlightTrackerUiState,
        flight: FlightState,
        nowSelectMono: Long
    ): FlightTrackerUiState {
        val isRotorcraft = AircraftCategoryCatalog.isHelicopter(flight)
        val embeddedOrigin = WorldAirportCatalog.findByIcao(flight.originAirportIcao)
        val embeddedDest = WorldAirportCatalog.findByIcao(flight.destinationAirportIcao)
        val initialDest = if (isRotorcraft) {
            embeddedDest
        } else {
            embeddedDest ?: WorldAirportCatalog.inferDestinationAirport(flight)
        }
        val hasEmbeddedConfirmed = embeddedDest != null

        val catalogAirline = AirlineCatalog.resolveFromCallsign(flight.displayCallsign, flight.registration)
        val facility = AtcPhraseologyEngine.resolveFacilityContext(
            flight = flight,
            destinationAirport = initialDest,
            originAirport = embeddedOrigin
        )
        val initialTraveled = FlightGeodesic.mergeTraveledTrack(emptyList(), flight)
        val initialPlanned = FlightGeodesic.computePlannedRouteSegments(flight, initialDest)
        val initialDialogue = AtcPhraseologyEngine.generateDialogue(
            selectedFlight = flight,
            facility = facility,
            metar = null,
            nearbyFlights = prev.allFlights
        )
        val updatedSelectedAnchor = FlightKinematics.createOrUpdateAnchor(
            previousAnchor = prev.kinematicAnchors[flight.icao24],
            newFlight = flight,
            nowMonoMs = nowSelectMono,
            isSelected = true
        )

        val initialDestOrLocalIcao = (initialDest ?: facility.airport).icao
        val initialBriefing = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = flight,
            queryCallsign = flight.displayCallsign,
            originAirport = embeddedOrigin,
            destinationAirport = initialDest,
            originMetar = prev.currentMetar?.takeIf { it.icao == embeddedOrigin?.icao },
            destinationMetar = prev.currentMetar?.takeIf { it.icao.equals(initialDestOrLocalIcao, ignoreCase = true) },
            byokSchedule = null,
            allFlights = prev.allFlights,
            isLookupLoading = true
        )

        return prev.copy(
            selectedFlight = flight,
            filteredFlights = FlightFilterAndSnapshotCodec.applyFilters(
                prev.allFlights,
                prev.searchQuery,
                prev.regionFilter,
                flight.icao24
            ),
            kinematicAnchors = prev.kinematicAnchors + (flight.icao24 to updatedSelectedAnchor),
            isFollowingSelectedFlight = true,
            originAirport = embeddedOrigin,
            destinationAirport = initialDest,
            isRouteConfirmedSchedule = hasEmbeddedConfirmed,
            isRouteLookupInProgress = !hasEmbeddedConfirmed && !isRotorcraft && flight.callsign.isNotBlank(),
            selectedAirlineDisplay = catalogAirline?.displayLabel(prev.uiLanguage),
            selectedCallsignIata = null,
            practicalBriefing = initialBriefing,
            facilityContext = facility,
            currentMetar = prev.currentMetar?.takeIf { it.icao == facility.airport.icao },
            fullTrackHistory = initialTraveled,
            traveledTrack = initialTraveled,
            traveledSegments = FlightGeodesic.splitTrackAcrossAntimeridian(
                initialTraveled,
                isHelicopter = AircraftCategoryCatalog.isHelicopter(flight)
            ),
            priorTraveledSegments = emptyList(),
            flightStopovers = emptyList(),
            plannedSegments = initialPlanned,
            atcTransmissions = initialDialogue,
            liveAtcSession = prev.liveAtcSession?.let { existing ->
                if (existing.airportIcao == facility.airport.icao) {
                    val newRole = AtcPhraseologyEngine.recommendLiveAtcSectorRole(flight, facility.distanceNm)
                    val reranked = if (existing.channels.isNotEmpty()) {
                        AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(existing.channels, newRole)
                    } else {
                        existing.channels
                    }
                    existing.copy(
                        recommendedChannelHintJa = AtcPhraseologyEngine.recommendLiveAtcChannelHint(
                            flight,
                            facility.distanceNm,
                            prev.uiLanguage
                        ),
                        targetSectorRole = newRole,
                        channels = reranked
                    )
                } else {
                    existing
                }
            },
            activeRadioMode = when {
                hasActiveLocalSdrAudio(prev) -> ActiveRadioMode.LOCAL_SDR_STREAM
                hasActiveLiveAtcAudio(prev) -> ActiveRadioMode.LIVE_ATC_EXTERNAL
                else -> ActiveRadioMode.NONE
            }
        )
    }

    /**
     * Immediately applies a fast schedule-DB route lookup (`~200-350 ms`) to the selected aircraft's
     * destination, planned route, and ATC facility/switch button without waiting 3-5 seconds for
     * historical OpenSky track points to finish downloading.
     */
    fun applyEarlyRouteResolution(
        prev: FlightTrackerUiState,
        targetIcao24: String,
        rawRoute: FlightRouteInfo?
    ): FlightTrackerUiState {
        val curSel = prev.selectedFlight
        if (curSel == null || curSel.icao24 != targetIcao24 || rawRoute == null) return prev
        if (AircraftCategoryCatalog.isHelicopter(curSel)) {
            return prev.copy(isRouteLookupInProgress = false)
        }

        val candidateOrigin = rawRoute.origin ?: prev.originAirport
        val candidateDest = rawRoute.destination
            ?: prev.destinationAirport?.takeIf { prev.isRouteConfirmedSchedule }
        val hasDbConfirmed = rawRoute.isConfirmedSchedule ||
            prev.isRouteConfirmedSchedule ||
            curSel.destinationAirportIcao != null

        val reconciled = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = curSel,
            dbOrigin = candidateOrigin,
            dbDestination = candidateDest,
            hasConfirmedDbSource = hasDbConfirmed,
            recentTrack = prev.traveledTrack
        )
        val updatedFacility = AtcPhraseologyEngine.resolveFacilityContext(
            flight = curSel,
            destinationAirport = reconciled.destination,
            originAirport = reconciled.origin
        )
        val alignedMetar = prev.currentMetar?.takeIf {
            it.icao.equals(updatedFacility.airport.icao, ignoreCase = true)
        }
        val updatedPlanned = FlightGeodesic.computePlannedRouteSegments(
            flight = curSel,
            destination = reconciled.destination,
            landingWindDirDeg = alignedMetar?.windDirDeg
        )
        val catalogAirline = AirlineCatalog.resolveFromCallsign(
            curSel.displayCallsign,
            curSel.registration
        ) ?: AirlineCatalog.resolveByCode(rawRoute.airlineIcao ?: rawRoute.airlineIata)
        val airlineLabel = when {
            catalogAirline != null -> catalogAirline.displayLabel(prev.uiLanguage)
            !rawRoute.airlineNameEn.isNullOrBlank() -> {
                val code = rawRoute.airlineIata ?: rawRoute.airlineIcao ?: ""
                if (code.isNotBlank()) "${rawRoute.airlineNameEn} ($code)" else rawRoute.airlineNameEn
            }
            else -> prev.selectedAirlineDisplay
        }

        return prev.copy(
            originAirport = reconciled.origin,
            destinationAirport = reconciled.destination,
            isRouteConfirmedSchedule = reconciled.isConfirmedSchedule,
            isRouteLookupInProgress = false,
            selectedAirlineDisplay = airlineLabel,
            selectedCallsignIata = rawRoute.callsignIata ?: prev.selectedCallsignIata,
            facilityContext = updatedFacility,
            currentMetar = alignedMetar,
            plannedSegments = updatedPlanned
        )
    }

    fun applyRemoteFlightDetails(
        prev: FlightTrackerUiState,
        targetIcao24: String,
        liveSingleFlight: FlightState?,
        rawRoute: FlightRouteInfo?,
        trackPoints: List<TrackPoint>,
        metar: MetarWeather?,
        nowDetailMono: Long,
        registryProfile: AircraftRegistryProfile? = null
    ): FlightTrackerUiState {
        val curSel = prev.selectedFlight
        if (curSel == null || curSel.icao24 != targetIcao24) return prev

        val candidateFromLive = if (liveSingleFlight != null &&
            (curSel.positionTimestampSec <= 0L || liveSingleFlight.positionTimestampSec >= curSel.positionTimestampSec)
        ) {
            curSel.copy(
                latitude = liveSingleFlight.latitude,
                longitude = liveSingleFlight.longitude,
                altitudeFeet = liveSingleFlight.altitudeFeet,
                groundSpeedKnots = liveSingleFlight.groundSpeedKnots,
                headingDeg = liveSingleFlight.headingDeg,
                verticalRateFpm = liveSingleFlight.verticalRateFpm,
                onGround = liveSingleFlight.onGround,
                originCountry = if (liveSingleFlight.originCountry != "Unknown" && liveSingleFlight.originCountry != "International") {
                    liveSingleFlight.originCountry
                } else {
                    curSel.originCountry
                },
                registration = liveSingleFlight.registration ?: curSel.registration,
                aircraftType = liveSingleFlight.aircraftType ?: curSel.aircraftType,
                aircraftDescription = liveSingleFlight.aircraftDescription ?: curSel.aircraftDescription,
                registeredOwner = liveSingleFlight.registeredOwner ?: curSel.registeredOwner,
                isMilitaryOrGovFlag = liveSingleFlight.isMilitaryOrGovFlag || curSel.isMilitaryOrGovFlag,
                navTargetAltitudeFeet = liveSingleFlight.navTargetAltitudeFeet ?: curSel.navTargetAltitudeFeet,
                navTargetHeadingDeg = liveSingleFlight.navTargetHeadingDeg ?: curSel.navTargetHeadingDeg,
                navQnhHpa = liveSingleFlight.navQnhHpa ?: curSel.navQnhHpa,
                rollDeg = liveSingleFlight.rollDeg ?: curSel.rollDeg,
                trackRateDegPerSec = liveSingleFlight.trackRateDegPerSec ?: curSel.trackRateDegPerSec,
                magneticHeadingDeg = liveSingleFlight.magneticHeadingDeg ?: curSel.magneticHeadingDeg,
                trueNoseHeadingDeg = liveSingleFlight.trueNoseHeadingDeg ?: curSel.trueNoseHeadingDeg,
                trueAirspeedKnots = liveSingleFlight.trueAirspeedKnots ?: curSel.trueAirspeedKnots,
                indicatedAirspeedKnots = liveSingleFlight.indicatedAirspeedKnots ?: curSel.indicatedAirspeedKnots,
                lastContactSec = maxOf(curSel.lastContactSec, liveSingleFlight.lastContactSec),
                positionTimestampSec = maxOf(curSel.positionTimestampSec, liveSingleFlight.positionTimestampSec)
            )
        } else {
            curSel
        }

        val trackTip = trackPoints.lastOrNull()
        val baseActiveFlight = if (trackTip != null &&
            trackTip.timestampSec > candidateFromLive.positionTimestampSec &&
            candidateFromLive.positionTimestampSec > 0L
        ) {
            candidateFromLive.copy(
                latitude = trackTip.latitude,
                longitude = trackTip.longitude,
                altitudeFeet = if (trackTip.altitudeFeet > 0) trackTip.altitudeFeet else candidateFromLive.altitudeFeet,
                headingDeg = trackTip.headingDeg ?: candidateFromLive.headingDeg,
                positionTimestampSec = trackTip.timestampSec,
                lastContactSec = maxOf(candidateFromLive.lastContactSec, trackTip.timestampSec)
            )
        } else {
            candidateFromLive
        }

        val activeFlight = if (registryProfile != null) {
            val liveType = baseActiveFlight.aircraftType
            val regType = registryProfile.icaoType
            val typeConsistent = liveType.isNullOrBlank() ||
                regType.isNullOrBlank() ||
                regType.equals(liveType, ignoreCase = true) ||
                (AircraftCategoryCatalog.isRotorcraftType(regType) == AircraftCategoryCatalog.isRotorcraftType(liveType))
            val enrichedDesc = AircraftCategoryCatalog.formatCleanModelDescription(
                aircraftType = liveType ?: regType?.takeIf { typeConsistent },
                rawDescription = baseActiveFlight.aircraftDescription,
                manufacturer = registryProfile.manufacturer?.takeIf { typeConsistent },
                modelName = registryProfile.modelName?.takeIf { typeConsistent }
            )
            val enrichedOwner = baseActiveFlight.registeredOwner
                ?: registryProfile.registeredOwner?.takeIf { typeConsistent || registryProfile.isOwnerRedactedPrivate }
            val enrichedCountry = if (
                (baseActiveFlight.originCountry == "International" || baseActiveFlight.originCountry == "Unknown") &&
                !registryProfile.countryNameEn.isNullOrBlank()
            ) {
                registryProfile.countryNameEn
            } else {
                baseActiveFlight.originCountry
            }
            baseActiveFlight.copy(
                originCountry = enrichedCountry,
                registration = baseActiveFlight.registration ?: registryProfile.registration,
                aircraftType = liveType ?: regType?.takeIf { typeConsistent },
                aircraftDescription = enrichedDesc ?: baseActiveFlight.aircraftDescription,
                registeredOwner = enrichedOwner
            )
        } else {
            baseActiveFlight
        }

        val snappedSelectedAnchor = FlightKinematics.createOrUpdateAnchor(
            previousAnchor = prev.kinematicAnchors[activeFlight.icao24],
            newFlight = activeFlight,
            nowMonoMs = nowDetailMono,
            isSelected = true
        )
        val updatedAllFlights = prev.allFlights.map {
            if (it.icao24 == activeFlight.icao24) activeFlight else it
        }
        val updatedFilteredFlights = prev.filteredFlights.map {
            if (it.icao24 == activeFlight.icao24) activeFlight else it
        }

        val mergedHistoryInput = if (trackPoints.isNotEmpty()) {
            val earliestRemoteTs = trackPoints.minOf { it.timestampSec }
            val retainedLocal = prev.fullTrackHistory.filter { localPt ->
                localPt.timestampSec > 10L && (earliestRemoteTs - localPt.timestampSec) <= 28_800L
            }
            retainedLocal + trackPoints
        } else {
            prev.fullTrackHistory
        }
        val partitionedTrack = FlightGeodesic.partitionTraveledTrackLegs(
            mergedHistoryInput,
            activeFlight
        )
        val mergedTrack = partitionedTrack.activeLegPoints
        val isRotorcraft = AircraftCategoryCatalog.isHelicopter(activeFlight)
        // Crowdsourced airline route DBs can collide 2-letter police/tactical helicopter callsigns with
        // commercial IATA carrier prefixes (e.g. police "PD50" colliding with Porter Airlines "PD"):
        // never apply commercial schedule-DB routes or airline names to rotorcraft.
        val effectiveRawRoute = rawRoute?.takeUnless { isRotorcraft }
        val candidateDbOrigin = if (isRotorcraft) {
            WorldAirportCatalog.findByIcao(activeFlight.originAirportIcao)
        } else {
            effectiveRawRoute?.origin
                ?: prev.originAirport
                ?: WorldAirportCatalog.findByIcao(activeFlight.originAirportIcao)
        }
        val candidateDbDest = if (isRotorcraft) {
            WorldAirportCatalog.findByIcao(activeFlight.destinationAirportIcao)
        } else {
            effectiveRawRoute?.destination
                ?: prev.destinationAirport?.takeIf { prev.isRouteConfirmedSchedule }
                ?: WorldAirportCatalog.findByIcao(activeFlight.destinationAirportIcao)
        }
        val hasDbConfirmed = if (isRotorcraft) {
            activeFlight.destinationAirportIcao != null
        } else {
            effectiveRawRoute?.isConfirmedSchedule == true ||
                prev.isRouteConfirmedSchedule ||
                activeFlight.destinationAirportIcao != null
        }

        val reconciled = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = activeFlight,
            dbOrigin = candidateDbOrigin,
            dbDestination = candidateDbDest,
            hasConfirmedDbSource = hasDbConfirmed,
            recentTrack = mergedTrack
        )

        val catalogAirline = AirlineCatalog.resolveFromCallsign(
            activeFlight.displayCallsign,
            activeFlight.registration
        ) ?: effectiveRawRoute?.let { r ->
            AirlineCatalog.resolveByCode(r.airlineIcao ?: r.airlineIata)
        }
        val airlineLabel = when {
            catalogAirline != null -> catalogAirline.displayLabel(prev.uiLanguage)
            effectiveRawRoute != null && !effectiveRawRoute.airlineNameEn.isNullOrBlank() -> {
                val code = effectiveRawRoute.airlineIata ?: effectiveRawRoute.airlineIcao ?: ""
                if (code.isNotBlank()) "${effectiveRawRoute.airlineNameEn} ($code)" else effectiveRawRoute.airlineNameEn
            }
            isRotorcraft -> null
            else -> prev.selectedAirlineDisplay
        }

        val reconciledFacility = AtcPhraseologyEngine.resolveFacilityContext(
            flight = activeFlight,
            destinationAirport = reconciled.destination,
            originAirport = reconciled.origin
        )
        val alignedMetar = (metar ?: prev.currentMetar)?.takeIf {
            it.icao.equals(reconciledFacility.airport.icao, ignoreCase = true)
        }
        val updatedPlanned = FlightGeodesic.computePlannedRouteSegments(
            flight = activeFlight,
            destination = reconciled.destination,
            landingWindDirDeg = alignedMetar?.windDirDeg
        )
        val isLandedAtDestination = activeFlight.onGround && (
            (reconciled.destination != null &&
                FlightGeodesic.haversineNm(
                    activeFlight.latitude,
                    activeFlight.longitude,
                    reconciled.destination.latitude,
                    reconciled.destination.longitude
                ) <= 6.0) ||
                mergedTrack.any { it.altitudeFeet >= 1200 }
            )
        val dialogue = if (prev.activeRadioMode == ActiveRadioMode.SIMULATED_ATC && prev.atcTransmissions.isNotEmpty()) {
            prev.atcTransmissions
        } else {
            AtcPhraseologyEngine.generateDialogue(
                selectedFlight = activeFlight,
                facility = reconciledFacility,
                metar = alignedMetar,
                nearbyFlights = updatedAllFlights,
                isPostLandingGround = isLandedAtDestination
            )
        }

        return prev.copy(
            allFlights = updatedAllFlights,
            filteredFlights = updatedFilteredFlights,
            selectedFlight = activeFlight,
            kinematicAnchors = prev.kinematicAnchors + (activeFlight.icao24 to snappedSelectedAnchor),
            originAirport = reconciled.origin,
            destinationAirport = reconciled.destination,
            isRouteConfirmedSchedule = reconciled.isConfirmedSchedule,
            isRouteLookupInProgress = false,
            selectedAirlineDisplay = airlineLabel,
            selectedCallsignIata = if (isRotorcraft) null else (effectiveRawRoute?.callsignIata ?: prev.selectedCallsignIata),
            facilityContext = reconciledFacility,
            currentMetar = alignedMetar,
            fullTrackHistory = partitionedTrack.allCleanPoints,
            traveledTrack = mergedTrack,
            traveledSegments = FlightGeodesic.splitTrackAcrossAntimeridian(
                mergedTrack,
                isHelicopter = AircraftCategoryCatalog.isHelicopter(activeFlight)
            ),
            priorTraveledSegments = FlightGeodesic.splitPriorLegTracksAcrossAntimeridian(
                partitionedTrack.priorLegTracks,
                isHelicopter = AircraftCategoryCatalog.isHelicopter(activeFlight)
            ),
            flightStopovers = partitionedTrack.stopoverBreaks,
            plannedSegments = updatedPlanned,
            atcTransmissions = dialogue
        )
    }
}
