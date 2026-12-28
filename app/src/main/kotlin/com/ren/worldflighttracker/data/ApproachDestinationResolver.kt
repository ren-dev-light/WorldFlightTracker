package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import kotlin.math.abs
import kotlin.math.sin

/**
 * Infers and dynamically re-evaluates an airborne aircraft's destination airport when schedule DBs
 * have no record (or report a stale metro/diversion airport), combining:
 * 1. **Physical Runway Extended-Centerline & Glideslope Alignment** (`world_runways.tsv`):
 *    Detects aircraft established on final approach (`< 9,500 ft`, aligned with a specific runway
 *    landing azimuth and within narrow cross-track lateral offset).
 * 2. **Terminal Approach Cone Scoring** (`< 16,000 ft` within `55 NM`):
 *    Rejects airports already passed behind the wing (`> 78°` off nose below `8,000 ft`) so
 *    downwind/STAR transit airports (e.g. `KSBD` on the way into `KONT`) are immediately dropped
 *    once passed.
 * 3. **High-Altitude Cruise Corridor Alignment** (`largeCommercialHubs`).
 */
internal object ApproachDestinationResolver {

    data class RunwayFinalLock(
        val airport: AirportHub,
        val runwayIdent: String,
        val distanceToThresholdNm: Double,
        val noseToRunwayDiffDeg: Double,
        val crossTrackNm: Double,
        val score: Double
    )

    /**
     * Checks whether [flight] is established on an extended runway centerline within [maxDistNm]
     * of any scheduled commercial airport in [candidateAirports].
     */
    fun findRunwayCenterlineFinalLock(
        flight: FlightState,
        candidateAirports: List<AirportHub>,
        originAirportIcao: String? = null,
        maxDistNm: Double = 22.0
    ): RunwayFinalLock? {
        if (flight.onGround || flight.altitudeFeet !in 40..9_500 || flight.verticalRateFpm > 300) {
            return null
        }
        val minRunwayLengthFt = if (flight.groundSpeedKnots >= 115) 4_500 else 2_400
        var bestLock: RunwayFinalLock? = null

        for (hub in candidateAirports) {
            if (originAirportIcao != null && hub.icao == originAirportIcao && flight.altitudeFeet > 3_500) {
                continue
            }
            val centerDist = FlightGeodesic.haversineNm(
                flight.latitude,
                flight.longitude,
                hub.latitude,
                hub.longitude
            )
            if (centerDist > maxDistNm + 3.0) continue

            val runways = WorldAirportCatalog.runwaysForAirport(hub.icao)
            for (rwy in runways) {
                if (rwy.lengthFeet < minRunwayLengthFt) continue
                // Check both landing directions: landing on LE (heading LE -> HE) and landing on HE (heading HE -> LE)
                evaluateThresholdAlignment(
                    flight = flight,
                    hub = hub,
                    ident = rwy.leIdent,
                    threshLat = rwy.leLat,
                    threshLon = rwy.leLon,
                    oppLat = rwy.heLat,
                    oppLon = rwy.heLon,
                    maxDistNm = maxDistNm
                )?.let { candidate ->
                    val curBest = bestLock
                    if (curBest == null || candidate.score < curBest.score) {
                        bestLock = candidate
                    }
                }

                evaluateThresholdAlignment(
                    flight = flight,
                    hub = hub,
                    ident = rwy.heIdent,
                    threshLat = rwy.heLat,
                    threshLon = rwy.heLon,
                    oppLat = rwy.leLat,
                    oppLon = rwy.leLon,
                    maxDistNm = maxDistNm
                )?.let { candidate ->
                    val curBest = bestLock
                    if (curBest == null || candidate.score < curBest.score) {
                        bestLock = candidate
                    }
                }
            }
        }
        return bestLock
    }

    private fun evaluateThresholdAlignment(
        flight: FlightState,
        hub: AirportHub,
        ident: String,
        threshLat: Double,
        threshLon: Double,
        oppLat: Double,
        oppLon: Double,
        maxDistNm: Double
    ): RunwayFinalLock? {
        val distNm = FlightGeodesic.haversineNm(flight.latitude, flight.longitude, threshLat, threshLon)
        if (distNm !in 0.12..maxDistNm) return null

        val rwyLandingAzimuth = FlightGeodesic.initialBearingDeg(threshLat, threshLon, oppLat, oppLon)
        val bearingPlaneToThresh = FlightGeodesic.initialBearingDeg(
            flight.latitude,
            flight.longitude,
            threshLat,
            threshLon
        )
        // Aircraft must be flying toward the threshold (never away from it after passing!)
        val planeToThreshDiff = FlightGeodesic.angularHeadingDifference(
            flight.headingDeg.toDouble(),
            bearingPlaneToThresh
        )
        if (planeToThreshDiff > 24.0) return null

        // Aircraft nose must align with the runway landing direction
        val noseToRunwayDiff = FlightGeodesic.angularHeadingDifference(
            flight.headingDeg.toDouble(),
            rwyLandingAzimuth
        )
        if (noseToRunwayDiff > 20.0) return null

        // Lateral cross-track distance from the extended runway centerline behind the threshold
        val reciprocalApproachCourse = (rwyLandingAzimuth + 180.0) % 360.0
        val bearingThreshToPlane = FlightGeodesic.initialBearingDeg(
            threshLat,
            threshLon,
            flight.latitude,
            flight.longitude
        )
        val centerlineOffDeg = FlightGeodesic.angularHeadingDifference(
            bearingThreshToPlane,
            reciprocalApproachCourse
        )
        if (centerlineOffDeg > 22.0) return null

        val crossTrackNm = distNm * sin(Math.toRadians(centerlineOffDeg))
        val maxAllowedCrossTrackNm = if (distNm <= 8.0) 0.95 else 1.75
        if (crossTrackNm > maxAllowedCrossTrackNm) return null

        // Prefer thresholds matching typical 3-degree approach altitude (~320 ft/NM + field elevation margin)
        // so an airliner at 1,950 ft MSL 4.4 NM from KONT never prefers a runway 20 NM further downrange.
        val expectedAglFeet = distNm * 320.0
        val altGapPenalty = (abs(flight.altitudeFeet - (expectedAglFeet + 600.0)) / 1200.0).coerceAtMost(6.0)
        val tierBonus = if (hub.tier >= 3) -1.2 else 0.0
        val score = distNm * 0.85 +
            crossTrackNm * 9.0 +
            noseToRunwayDiff * 0.55 +
            planeToThreshDiff * 0.45 +
            altGapPenalty +
            tierBonus

        return RunwayFinalLock(
            airport = hub,
            runwayIdent = ident,
            distanceToThresholdNm = distNm,
            noseToRunwayDiffDeg = noseToRunwayDiff,
            crossTrackNm = crossTrackNm,
            score = score
        )
    }

    /**
     * Infers the most likely destination airport for [flight] using runway extended-centerline locks,
     * terminal approach cones, and long-haul cruise bearings.
     */
    fun inferDestinationAirport(
        flight: FlightState,
        nearbyCommercialHubsProvider: (Double, Double, Double) -> List<AirportHub>,
        largeCommercialHubs: List<AirportHub>,
        originAirportIcao: String? = null
    ): AirportHub? {
        WorldAirportCatalog.findByIcao(flight.destinationAirportIcao)?.let { return it }

        if (flight.onGround) {
            return WorldAirportCatalog.findNearestAirport(
                flight.latitude,
                flight.longitude,
                includeNonScheduledGround = true
            )?.takeIf { it.second <= 5.5 }?.first
        }

        // Rotorcraft / helicopters without an explicit filed destination typically fly local patrol,
        // EMS, or point-to-point helipad missions: only infer an airport when directly approaching within 3.5 NM.
        if (AircraftCategoryCatalog.isHelicopter(flight)) {
            val nearHit = WorldAirportCatalog.findNearestAirport(
                lat = flight.latitude,
                lon = flight.longitude,
                includeNonScheduledGround = true
            )
            if (nearHit != null && nearHit.second <= 3.5 && flight.altitudeFeet <= 2_500 && flight.verticalRateFpm <= -150) {
                val brg = FlightGeodesic.initialBearingDeg(
                    flight.latitude,
                    flight.longitude,
                    nearHit.first.latitude,
                    nearHit.first.longitude
                )
                if (FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), brg) <= 32.0) {
                    return nearHit.first
                }
            }
            return null
        }

        // 1. Low-altitude runway extended-centerline lock (< 9,500 ft within 22 NM)
        if (flight.altitudeFeet < 9_500 && flight.verticalRateFpm <= 250) {
            val localCandidates = nearbyCommercialHubsProvider(flight.latitude, flight.longitude, 35.0)
            findRunwayCenterlineFinalLock(
                flight = flight,
                candidateAirports = localCandidates,
                originAirportIcao = originAirportIcao,
                maxDistNm = 22.0
            )?.let { lock ->
                return lock.airport
            }
        }

        // 2. Terminal approach cone (< 16,000 ft within 55 NM)
        if (flight.altitudeFeet < 16_000 && flight.verticalRateFpm < 650) {
            val candidates = nearbyCommercialHubsProvider(flight.latitude, flight.longitude, 75.0)
            // Below 5,000 ft on approach, tighten cone to <= 65° so airports already passed abeam/behind are dropped
            val maxConeAngleDeg = when {
                flight.altitudeFeet < 4_500 -> 62.0
                flight.altitudeFeet < 9_000 -> 78.0
                else -> 95.0
            }
            var bestTerminalHub: AirportHub? = null
            var bestTerminalScore = Double.MAX_VALUE

            for (hub in candidates) {
                if (originAirportIcao != null && hub.icao == originAirportIcao && flight.altitudeFeet > 4_000) {
                    continue
                }
                val dist = FlightGeodesic.haversineNm(
                    flight.latitude,
                    flight.longitude,
                    hub.latitude,
                    hub.longitude
                )
                if (dist > 55.0) continue
                val bearing = FlightGeodesic.initialBearingDeg(
                    flight.latitude,
                    flight.longitude,
                    hub.latitude,
                    hub.longitude
                )
                val hdgDiff = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearing)
                if (hdgDiff > maxConeAngleDeg) continue
                val tierBonus = when {
                    hub.tier >= 4 -> -3.2
                    hub.tier == 3 -> -2.2
                    else -> 0.0
                }
                val score = dist + (hdgDiff * 0.42) + tierBonus
                if (score < bestTerminalScore) {
                    bestTerminalScore = score
                    bestTerminalHub = hub
                }
            }
            if (bestTerminalHub != null) return bestTerminalHub
        }

        // 3. Cruise bearing alignment across major hubs
        var bestHub: AirportHub? = null
        var bestScore = Double.MAX_VALUE
        for (hub in largeCommercialHubs) {
            if (originAirportIcao != null && hub.icao == originAirportIcao) continue
            val dist = FlightGeodesic.haversineNm(
                flight.latitude,
                flight.longitude,
                hub.latitude,
                hub.longitude
            )
            if (dist < 25.0 || dist > 1_800.0) continue
            val bearing = FlightGeodesic.initialBearingDeg(
                flight.latitude,
                flight.longitude,
                hub.latitude,
                hub.longitude
            )
            val headingDiff = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), bearing)
            if (headingDiff <= 15.0) {
                val tierBonus = if (hub.tier >= 4) -35.0 else 0.0
                val score = headingDiff * 90.0 + dist * 0.45 + tierBonus
                if (score < bestScore) {
                    bestScore = score
                    bestHub = hub
                }
            }
        }
        return bestHub
    }

    /**
     * Dynamically refreshes an **unconfirmed** estimated destination on periodic 5-second radar
     * sweeps so any transit airport passed along a STAR/downwind leg (such as `KSBD` while descending
     * into `KONT`) immediately hands off to the airport ahead without drawing backward U-turn loops.
     */
    fun refreshUnconfirmedDestination(
        flight: FlightState,
        previousEstimate: AirportHub?,
        originAirport: AirportHub?,
        nearbyCommercialHubsProvider: (Double, Double, Double) -> List<AirportHub>,
        largeCommercialHubs: List<AirportHub>
    ): AirportHub? {
        if (flight.onGround) {
            return WorldAirportCatalog.findNearestAirport(
                flight.latitude,
                flight.longitude,
                includeNonScheduledGround = true
            )?.takeIf { it.second <= 5.5 }?.first ?: previousEstimate
        }

        val freshCandidate = inferDestinationAirport(
            flight = flight,
            nearbyCommercialHubsProvider = nearbyCommercialHubsProvider,
            largeCommercialHubs = largeCommercialHubs,
            originAirportIcao = originAirport?.icao
        )

        if (previousEstimate == null) return freshCandidate
        if (freshCandidate != null && freshCandidate.icao == previousEstimate.icao) return previousEstimate

        // Check whether previousEstimate has been passed behind the wing or turned away from
        val distToPrev = FlightGeodesic.haversineNm(
            flight.latitude,
            flight.longitude,
            previousEstimate.latitude,
            previousEstimate.longitude
        )
        val bearingToPrev = FlightGeodesic.initialBearingDeg(
            flight.latitude,
            flight.longitude,
            previousEstimate.latitude,
            previousEstimate.longitude
        )
        val hdgDiffToPrev = FlightGeodesic.angularHeadingDifference(
            flight.headingDeg.toDouble(),
            bearingToPrev
        )

        val previousIsBehindOrAbandoned =
            (distToPrev <= 45.0 && hdgDiffToPrev > 65.0) ||
                (flight.altitudeFeet < 8_000 && hdgDiffToPrev > 50.0) ||
                (hdgDiffToPrev > 95.0)

        if (freshCandidate != null) {
            if (previousIsBehindOrAbandoned) return freshCandidate
            // Also switch immediately if aircraft locked onto a physical runway centerline of freshCandidate!
            if (flight.altitudeFeet < 9_500 && flight.verticalRateFpm <= 250) {
                val localCandidates = nearbyCommercialHubsProvider(flight.latitude, flight.longitude, 30.0)
                val lock = findRunwayCenterlineFinalLock(
                    flight = flight,
                    candidateAirports = localCandidates,
                    originAirportIcao = originAirport?.icao,
                    maxDistNm = 20.0
                )
                if (lock != null && lock.airport.icao == freshCandidate.icao) {
                    return freshCandidate
                }
            }
            val bearingToFresh = FlightGeodesic.initialBearingDeg(
                flight.latitude,
                flight.longitude,
                freshCandidate.latitude,
                freshCandidate.longitude
            )
            val hdgDiffToFresh = FlightGeodesic.angularHeadingDifference(
                flight.headingDeg.toDouble(),
                bearingToFresh
            )
            if (hdgDiffToFresh + 18.0 < hdgDiffToPrev) {
                return freshCandidate
            }
        }

        // If previousEstimate is directly behind the aircraft on low-altitude approach and no commercial
        // airport matched yet, clear the stale behind-the-tail airport rather than drawing a 180° loop!
        return if (flight.altitudeFeet < 6_000 && distToPrev > 3.5 && hdgDiffToPrev > 105.0) {
            null
        } else {
            previousEstimate
        }
    }
}
