package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.TrackPoint

/**
 * Reconciles community schedule/route-DB origin & destination lookups against physical GPS flight
 * history and real-time flight kinematics.
 *
 * Handles reversed return legs, short-haul (< 100 NM) sectors, multi-leg turnarounds, air-turnback
 * diversions (`A -> 60 NM out -> A`), missed approaches (go-arounds), and airborne holding patterns.
 */
internal object RouteTrackReconciler {

    private data class CurrentLegSlice(
        val points: List<TrackPoint>,
        val hadCompletedPriorLegAndNowPreDeparture: Boolean
    )

    /**
     * Slices a multi-hour [recentTrack] to the active flight leg so turnaround aircraft starting
     * Leg 2 (`B -> C` or `B -> A`) after landing on Leg 1 (`A -> B`) never inherit Leg 1's origin `A`.
     */
    private fun extractCurrentLegTrack(
        flight: FlightState,
        dbOrigin: AirportHub?,
        dbDestination: AirportHub?,
        recentTrack: List<TrackPoint>
    ): CurrentLegSlice {
        if (recentTrack.size < 3) return CurrentLegSlice(recentTrack, false)

        // Locate the latest intermediate ground-dwell / touchdown transition
        var firstAirborneIdx = -1
        for (i in recentTrack.indices) {
            if (recentTrack[i].altitudeFeet >= 1200) {
                firstAirborneIdx = i
                break
            }
        }
        if (firstAirborneIdx < 0) return CurrentLegSlice(recentTrack, false)

        var lastTouchdownIdx = -1
        var subsequentTakeoffStartIdx = -1
        var i = firstAirborneIdx + 1
        while (i < recentTrack.size) {
            if (recentTrack[i].altitudeFeet <= 220) {
                val tdStart = i
                var tdEnd = i
                while (tdEnd + 1 < recentTrack.size && recentTrack[tdEnd + 1].altitudeFeet <= 280) {
                    tdEnd++
                }
                // Check if aircraft climbed airborne (>= 900 ft) again AFTER this ground stop
                var climbedAgain = !flight.onGround && flight.altitudeFeet >= 600
                if (!climbedAgain) {
                    for (k in (tdEnd + 1) until recentTrack.size) {
                        if (recentTrack[k].altitudeFeet >= 900) {
                            climbedAgain = true
                            break
                        }
                    }
                }
                if (climbedAgain) {
                    lastTouchdownIdx = tdStart
                    subsequentTakeoffStartIdx = tdEnd
                } else {
                    lastTouchdownIdx = tdStart
                }
                i = tdEnd + 1
            } else {
                i++
            }
        }

        if (subsequentTakeoffStartIdx >= 0) {
            return CurrentLegSlice(recentTrack.subList(subsequentTakeoffStartIdx, recentTrack.size), false)
        }

        // If on the ground after a prior airborne leg, only slice to a new pre-departure turnaround leg
        // once the aircraft has dwelled on the ground for >= 30 minutes after touchdown (never right upon landing!).
        if (flight.onGround && lastTouchdownIdx >= 0) {
            val tdStartPt = recentTrack[lastTouchdownIdx]
            val groundDwellSec = (recentTrack.last().timestampSec - tdStartPt.timestampSec).coerceAtLeast(0L)
            if (groundDwellSec >= 1_800L) {
                return CurrentLegSlice(recentTrack.subList(lastTouchdownIdx, recentTrack.size), true)
            }
        }

        return CurrentLegSlice(recentTrack, false)
    }

    /**
     * Validates and flips reversed origin/destination pairs returned by community route DBs using
     * the aircraft's live position, current-leg GPS history, descent/climb state, and nose heading.
     */
    fun orientRouteForLiveFlight(
        flight: FlightState,
        origin: AirportHub?,
        destination: AirportHub?,
        recentTrack: List<TrackPoint> = emptyList()
    ): Pair<AirportHub?, AirportHub?> {
        if (origin == null || destination == null || origin.icao == destination.icao) {
            return origin to destination
        }

        val legTrack = extractCurrentLegTrack(flight, origin, destination, recentTrack).points
        val routeDistNm = FlightGeodesic.haversineNm(origin.latitude, origin.longitude, destination.latitude, destination.longitude)
        if (routeDistNm < 12.0) return origin to destination

        val distToOrigin = FlightGeodesic.haversineNm(flight.latitude, flight.longitude, origin.latitude, origin.longitude)
        val distToDest = FlightGeodesic.haversineNm(flight.latitude, flight.longitude, destination.latitude, destination.longitude)
        val farThresholdNm = maxOf(20.0, minOf(150.0, routeDistNm * 0.58))

        // Anchor to measured current-leg departure airport whenever GPS track clearly starts at one endpoint
        val firstPt = legTrack.firstOrNull()
        val maxExcursionNm = if (firstPt != null) {
            legTrack.maxOfOrNull { FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, it.latitude, it.longitude) }
                ?.let { maxOf(it, FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, flight.latitude, flight.longitude)) }
                ?: 0.0
        } else {
            0.0
        }
        if (firstPt != null && maxExcursionNm >= 25.0 && firstPt.altitudeFeet <= 12_000) {
            val startToOrig = FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, origin.latitude, origin.longitude)
            val startToDest = FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, destination.latitude, destination.longitude)
            if (startToOrig <= 45.0 && startToDest > maxOf(35.0, startToOrig * 2.4)) {
                // Confirmed departure from `origin` -> never flip on go-around climb or holding outbound leg!
                return origin to destination
            }
            if (startToDest <= 45.0 && startToOrig > maxOf(35.0, startToDest * 2.4)) {
                return destination to origin
            }
        }

        // 0. Just-landed ground check: aircraft is now on the ground at nominal 'origin' (<= 8 NM)
        if (flight.onGround && distToOrigin <= 8.0 && distToDest > maxOf(20.0, minOf(80.0, routeDistNm * 0.55)) &&
            legTrack.any { it.altitudeFeet >= 1200 }
        ) {
            return destination to origin
        }

        // 1. Terminal arrival vs. departure check near one of the endpoints (< 18,500 ft)
        if (!flight.onGround && flight.altitudeFeet < 18500) {
            val bearingToOrig = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, origin.latitude, origin.longitude)
            val bearingToDest = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, destination.latitude, destination.longitude)
            val hdgDiffToOrig = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearingToOrig)
            val hdgDiffToDest = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearingToDest)

            if (distToOrigin <= minOf(95.0, routeDistNm * 0.45) && distToDest > farThresholdNm &&
                (flight.verticalRateFpm <= -200 ||
                    (flight.verticalRateFpm < 300 && hdgDiffToOrig <= 75.0 && hdgDiffToOrig + 22.0 < hdgDiffToDest))
            ) {
                return destination to origin
            }
            // Climbing away from nominal 'destination' right after takeoff (exclude low-speed/close-in missed-approach go-arounds if track showed arrival)
            if (distToDest <= minOf(70.0, routeDistNm * 0.42) && distToOrigin > farThresholdNm &&
                flight.verticalRateFpm >= 450 && hdgDiffToOrig + 25.0 < hdgDiffToDest
            ) {
                return destination to origin
            }
        }

        // 2. Mid-route heading vector check: flying clearly toward nominal 'origin' rather than 'destination'
        val minEndpointClearance = minOf(20.0, routeDistNm * 0.25)
        if (!flight.onGround && distToOrigin > minEndpointClearance && distToDest > minEndpointClearance) {
            val bearingToOrigin = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, origin.latitude, origin.longitude)
            val bearingToDest = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, destination.latitude, destination.longitude)
            val diffToOrigin = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearingToOrigin)
            val diffToDest = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearingToDest)

            if (diffToOrigin <= 50.0 && diffToDest >= diffToOrigin + 45.0) {
                return destination to origin
            }
        }

        return origin to destination
    }

    /**
     * Reconciles route-DB candidates ([dbOrigin], [dbDestination]) against measured GPS track
     * history ([recentTrack]) across post-landing, pre-departure, and airborne states.
     */
    fun reconcileRouteWithTrack(
        flight: FlightState,
        dbOrigin: AirportHub?,
        dbDestination: AirportHub?,
        hasConfirmedDbSource: Boolean,
        recentTrack: List<TrackPoint> = emptyList()
    ): WorldAirportCatalog.ReconciledRouteResult {
        val legSlice = extractCurrentLegTrack(flight, dbOrigin, dbDestination, recentTrack)
        val legTrack = legSlice.points
        val firstPt = legTrack.firstOrNull()
        val trackChordNm = if (firstPt != null) {
            FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, flight.latitude, flight.longitude)
        } else {
            0.0
        }
        val maxExcursionNm = if (firstPt != null) {
            legTrack.maxOfOrNull { FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, it.latitude, it.longitude) }
                ?.let { maxOf(it, trackChordNm) } ?: trackChordNm
        } else {
            0.0
        }
        val hasFlownAirborne = !legSlice.hadCompletedPriorLegAndNowPreDeparture &&
            (maxExcursionNm >= 25.0 || legTrack.any { it.altitudeFeet >= 1200 })

        val isHelicopter = AircraftCategoryCatalog.isHelicopter(flight)
        val trackStartAirport = if (firstPt != null && (maxExcursionNm >= 20.0 || (isHelicopter && maxExcursionNm >= 2.5))) {
            // Helicopters frequently lift off from city/hospital/police helipads away from airports:
            // only attribute an airport origin when the track genuinely started on/beside that airport (<= 2.0 NM & <= 1,500 ft).
            if (isHelicopter && firstPt.altitudeFeet > 1_500) {
                null
            } else {
                val maxStartRadiusNm = when {
                    isHelicopter -> 2.0
                    firstPt.altitudeFeet in 0..14_000 -> 75.0
                    else -> 45.0
                }
                WorldAirportCatalog.findNearestAirport(
                    lat = firstPt.latitude,
                    lon = firstPt.longitude,
                    includeNonScheduledGround = firstPt.altitudeFeet <= 1_500
                )?.takeIf { (_, dist) ->
                    dist <= maxStartRadiusNm
                }?.first
            }
        } else {
            null
        }

        if (isHelicopter && dbDestination == null) {
            return WorldAirportCatalog.ReconciledRouteResult(
                origin = trackStartAirport,
                destination = null,
                isConfirmedSchedule = false
            )
        }

        // 1. Post-landing ground aircraft
        if (flight.onGround && hasFlownAirborne) {
            val exactGroundAirport = WorldAirportCatalog.findNearestAirport(
                lat = flight.latitude,
                lon = flight.longitude,
                includeNonScheduledGround = true
            )?.takeIf { it.second <= 4.5 }?.first

            val landedDest = when {
                exactGroundAirport != null -> exactGroundAirport
                dbDestination != null && FlightGeodesic.haversineNm(flight.latitude, flight.longitude, dbDestination.latitude, dbDestination.longitude) <= 12.0 ->
                    dbDestination
                dbOrigin != null && FlightGeodesic.haversineNm(flight.latitude, flight.longitude, dbOrigin.latitude, dbOrigin.longitude) <= 12.0 ->
                    dbOrigin
                else ->
                    WorldAirportCatalog.findNearestAirport(flight.latitude, flight.longitude, includeNonScheduledGround = true)?.takeIf { it.second <= 12.0 }?.first
            }

            val candidateDbOrig = when {
                landedDest == null -> null
                dbOrigin != null && dbOrigin.icao != landedDest.icao -> dbOrigin
                dbDestination != null && dbDestination.icao != landedDest.icao -> dbDestination
                else -> null
            }

            val verifiedOrigin = if (candidateDbOrig != null && firstPt != null &&
                (maxExcursionNm >= 25.0 || firstPt.altitudeFeet <= 3500)
            ) {
                val distStartToCand = FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, candidateDbOrig.latitude, candidateDbOrig.longitude)
                val bearingBackToStart = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, firstPt.latitude, firstPt.longitude)
                val bearingBackToCand = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, candidateDbOrig.latitude, candidateDbOrig.longitude)
                val azimuthMismatch = FlightGeodesic.angularHeadingDifference(bearingBackToStart, bearingBackToCand)

                if (distStartToCand <= 140.0 ||
                    (firstPt.altitudeFeet > 3500 && trackChordNm >= 40.0 && azimuthMismatch <= 42.0 && distStartToCand <= trackChordNm + 1200.0)
                ) {
                    candidateDbOrig
                } else {
                    // Air-turnback return to origin (firstPt at KSFO, landed back at KSFO -> origin is KSFO, not RJTT!)
                    trackStartAirport
                }
            } else {
                candidateDbOrig ?: trackStartAirport?.takeIf { it.icao != landedDest?.icao }
            }

            return WorldAirportCatalog.ReconciledRouteResult(
                origin = verifiedOrigin,
                destination = landedDest,
                isConfirmedSchedule = landedDest != null && (hasConfirmedDbSource || verifiedOrigin != null)
            )
        }

        // 2. Pre-departure ground aircraft (parked / taxiing out before takeoff)
        if (flight.onGround && !hasFlownAirborne) {
            val exactGround = WorldAirportCatalog.findNearestAirport(flight.latitude, flight.longitude, includeNonScheduledGround = true)
                ?.takeIf { it.second <= 5.0 }?.first
            val distOrig = dbOrigin?.let { FlightGeodesic.haversineNm(flight.latitude, flight.longitude, it.latitude, it.longitude) }
            val distDest = dbDestination?.let { FlightGeodesic.haversineNm(flight.latitude, flight.longitude, it.latitude, it.longitude) }
            return when {
                distOrig != null && distOrig <= 6.0 ->
                    WorldAirportCatalog.ReconciledRouteResult(dbOrigin, dbDestination, hasConfirmedDbSource)
                distDest != null && distDest <= 6.0 ->
                    WorldAirportCatalog.ReconciledRouteResult(dbDestination, dbOrigin, hasConfirmedDbSource)
                exactGround != null ->
                    WorldAirportCatalog.ReconciledRouteResult(exactGround, null, false)
                else -> {
                    val localOrigin = WorldAirportCatalog.findNearestAirport(flight.latitude, flight.longitude, includeNonScheduledGround = true)
                        ?.takeIf { it.second <= 12.0 }?.first
                    WorldAirportCatalog.ReconciledRouteResult(localOrigin, null, false)
                }
            }
        }

        // 3. Airborne aircraft: orient return legs first, then validate destination & origin against current-leg track
        val (orientedOrig, orientedDest) = orientRouteForLiveFlight(flight, dbOrigin, dbDestination, legTrack)

        var validDest = orientedDest
        var destRemainedConfirmed = hasConfirmedDbSource && orientedDest != null
        if (validDest != null) {
            // Check short-final physical runway lock first (handles stale DB or metro diversion <= 110 NM, e.g. KSBD/KLAX -> KONT RWY 26L)
            val shortFinalOverride = WorldAirportCatalog.findShortFinalRunwayOverrideAirport(flight, validDest)
            if (shortFinalOverride != null) {
                validDest = shortFinalOverride
                destRemainedConfirmed = false
            } else if (!hasConfirmedDbSource) {
                validDest = WorldAirportCatalog.refreshUnconfirmedDestination(
                    flight = flight,
                    previousEstimate = validDest,
                    originAirport = orientedOrig ?: trackStartAirport
                )
            } else {
                val distNowToDest = FlightGeodesic.haversineNm(flight.latitude, flight.longitude, validDest.latitude, validDest.longitude)
                if (distNowToDest > 110.0) {
                    val bearingToDest = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, validDest.latitude, validDest.longitude)
                    val hdgDiffToDest = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearingToDest)
                    val flewAwayFromDest = firstPt != null && trackChordNm >= 90.0 &&
                        (distNowToDest > FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, validDest.latitude, validDest.longitude) + 85.0)

                    if ((flewAwayFromDest && hdgDiffToDest > 70.0) ||
                        (distNowToDest > 350.0 && trackChordNm >= 150.0 && hdgDiffToDest > 105.0)
                    ) {
                        validDest = WorldAirportCatalog.inferDestinationAirport(flight, (orientedOrig ?: trackStartAirport)?.icao)
                        destRemainedConfirmed = false
                    }
                }
            }
        } else {
            validDest = WorldAirportCatalog.inferDestinationAirport(flight, (orientedOrig ?: trackStartAirport)?.icao)
            destRemainedConfirmed = false
        }

        val validOrig = if (orientedOrig != null && firstPt != null && maxExcursionNm >= 50.0) {
            val distStartToOrig = FlightGeodesic.haversineNm(firstPt.latitude, firstPt.longitude, orientedOrig.latitude, orientedOrig.longitude)
            val bearingBackToStart = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, firstPt.latitude, firstPt.longitude)
            val bearingBackToOrig = FlightGeodesic.initialBearingDeg(flight.latitude, flight.longitude, orientedOrig.latitude, orientedOrig.longitude)
            val backAzimuthMismatch = FlightGeodesic.angularHeadingDifference(bearingBackToStart, bearingBackToOrig)

            val lowAltTakeoffElsewhere = firstPt.altitudeFeet in 0..10000 && distStartToOrig > 180.0
            val oppositeCorridorMismatch = trackChordNm >= 150.0 && distStartToOrig > 250.0 && backAzimuthMismatch > 48.0
            if (lowAltTakeoffElsewhere || oppositeCorridorMismatch) {
                trackStartAirport?.takeIf { it.icao != validDest?.icao }
            } else {
                orientedOrig
            }
        } else {
            orientedOrig ?: trackStartAirport?.takeIf { it.icao != validDest?.icao }
        }

        return WorldAirportCatalog.ReconciledRouteResult(
            origin = validOrig,
            destination = validDest,
            isConfirmedSchedule = destRemainedConfirmed && validDest != null
        )
    }
}
