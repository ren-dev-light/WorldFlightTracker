package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.FlightStopoverBreak
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.PartitionedFlightTrack
import com.ren.worldflighttracker.domain.model.TrackPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Solves tangent-continuous (G1) planned aircraft trajectories and non-destructive traveled GPS tracks.
 *
 * - **Planned Route ([computePlannedRouteSegments])**: Exits smoothly along the aircraft's live nose
 *   heading using a physically banked aviation turn radius $R = V^2 / (g \tan \phi)$ (with optional
 *   METAR wind-aligned Final Approach Fix intercept) before transitioning onto Earth's Great Circle.
 * - **Traveled Track ([mergeTraveledTrack], [densifyMeasuredTrackWithHermiteCurves],
 *   [connectAuthoritativeTrackToPose])**: Preserves 100% of measured server GPS waypoints without
 *   trimming or warping, reconstructing smooth Cubic Hermite turn arcs across sparse oceanic polling
 *   gaps and splitting cleanly across the $\pm 180^\circ$ antimeridian.
 */
internal object PlannedAndTraveledRouteSolver {

    fun computePlannedRouteSegments(
        flight: FlightState,
        destination: AirportHub?,
        steps: Int = 48,
        landingWindDirDeg: Int? = null
    ): List<List<GeoPoint>> {
        if (!flight.latitude.isFinite() || !flight.longitude.isFinite()) return emptyList()
        val start = GeoPoint(flight.latitude, flight.longitude)
        if (destination == null) {
            if (flight.onGround) return emptyList()
            if (AircraftCategoryCatalog.isHelicopter(flight)) {
                if (flight.groundSpeedKnots < 18) return emptyList()
                val heliLookaheadNm = (flight.groundSpeedKnots * 0.05).coerceIn(1.5, 8.0)
                val target = FlightGeodesic.projectPointByHeading(
                    flight.latitude,
                    flight.longitude,
                    flight.headingDeg,
                    heliLookaheadNm
                )
                return FlightGeodesic.computeGreatCircleSegments(start, target, 12)
            }
            val lookaheadNm = (flight.groundSpeedKnots.coerceAtLeast(140) * 0.25).coerceIn(35.0, 130.0)
            val target = FlightGeodesic.projectPointByHeading(flight.latitude, flight.longitude, flight.headingDeg, lookaheadNm)
            return FlightGeodesic.computeGreatCircleSegments(start, target, steps.coerceAtLeast(16))
        }

        val destPoint = GeoPoint(destination.latitude, destination.longitude)
        val totalDistNm = FlightGeodesic.haversineNm(start.latitude, start.longitude, destPoint.latitude, destPoint.longitude)

        if (flight.onGround) {
            return if (totalDistNm <= 6.0) {
                emptyList()
            } else {
                FlightGeodesic.computeGreatCircleSegments(start, destPoint, steps)
            }
        }

        if (totalDistNm <= 1.2) {
            return splitGeoPointsAcrossAntimeridian(listOf(start, destPoint))
        }

        val directBearing = FlightGeodesic.initialBearingDeg(start.latitude, start.longitude, destPoint.latitude, destPoint.longitude)
        val initialTurnNeeded = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), directBearing)

        val speedKt = flight.groundSpeedKnots.coerceAtLeast(135).toDouble()
        val minTurnRadiusNm = if (totalDistNm <= 4.0 && flight.altitudeFeet < 3500) 0.45 else 1.6
        val maxTurnRadiusNm = if (totalDistNm <= 4.0 && flight.altitudeFeet < 3500) (totalDistNm * 0.42).coerceAtLeast(0.55) else 18.0
        val nominalTurnRadiusNm = ((speedKt * speedKt) / 16500.0).coerceIn(minTurnRadiusNm, maxTurnRadiusNm)

        val fafPoint: GeoPoint? = if (!flight.onGround &&
            totalDistNm in 6.5..48.0 &&
            flight.altitudeFeet < 16500 &&
            landingWindDirDeg != null
        ) {
            val runwayLandingHeading = ((landingWindDirDeg % 360) + 360) % 360
            val approachAlignDiff = FlightGeodesic.angularHeadingDifference(directBearing, runwayLandingHeading.toDouble())
            if (approachAlignDiff <= 95.0) {
                val reciprocal = ((runwayLandingHeading + 180) % 360).toFloat()
                val fafDistNm = (totalDistNm * 0.26).coerceIn(2.4, 6.2)
                FlightGeodesic.projectPointByHeading(destPoint.latitude, destPoint.longitude, reciprocal, fafDistNm)
            } else {
                null
            }
        } else {
            null
        }

        if (initialTurnNeeded < 4.0 && fafPoint == null) {
            return FlightGeodesic.computeGreatCircleSegments(start, destPoint, steps)
        }

        val waypoints = ArrayList<GeoPoint>(64)
        waypoints.add(start)

        var currentHeading = ((flight.headingDeg.toDouble() % 360.0) + 360.0) % 360.0
        val rollInNm = ((speedKt * 14.0) / 3600.0).coerceIn(0.35, 2.6).coerceAtMost(totalDistNm * 0.10)
        var currentPos = FlightGeodesic.projectPointByHeading(start.latitude, start.longitude, currentHeading.toFloat(), rollInNm)
        waypoints.add(currentPos)

        val fafGateRadiusNm = if (fafPoint != null) {
            FlightGeodesic.haversineNm(fafPoint.latitude, fafPoint.longitude, destPoint.latitude, destPoint.longitude) * 1.18
        } else {
            0.0
        }

        val maxTurnSteps = 32
        for (stepIdx in 0 until maxTurnSteps) {
            val remToDestNm = FlightGeodesic.haversineNm(currentPos.latitude, currentPos.longitude, destPoint.latitude, destPoint.longitude)
            if (remToDestNm <= 0.8) break

            val activeTarget = if (fafPoint != null && remToDestNm > fafGateRadiusNm) fafPoint else destPoint
            val remToTargetNm = FlightGeodesic.haversineNm(currentPos.latitude, currentPos.longitude, activeTarget.latitude, activeTarget.longitude)
            val targetBearing = FlightGeodesic.initialBearingDeg(currentPos.latitude, currentPos.longitude, activeTarget.latitude, activeTarget.longitude)

            var signedDiff = (targetBearing - currentHeading) % 360.0
            if (signedDiff > 180.0) signedDiff -= 360.0
            if (signedDiff < -180.0) signedDiff += 360.0

            if (activeTarget === destPoint && abs(signedDiff) <= 2.5) break

            val stepTurnDeg = signedDiff.coerceIn(-8.5, 8.5)
            val effectiveRadiusNm = min(nominalTurnRadiusNm, (remToTargetNm * 0.28).coerceAtLeast(0.45))
            val arcStepNm = if (abs(stepTurnDeg) >= 1.5) {
                (effectiveRadiusNm * Math.toRadians(abs(stepTurnDeg))).coerceIn(0.25, remToDestNm * 0.35)
            } else {
                (remToTargetNm * 0.35).coerceIn(0.35, 3.0)
            }

            val midHeading = ((currentHeading + stepTurnDeg * 0.5) % 360.0 + 360.0) % 360.0
            currentPos = FlightGeodesic.projectPointByHeading(currentPos.latitude, currentPos.longitude, midHeading.toFloat(), arcStepNm)
            currentHeading = ((currentHeading + stepTurnDeg) % 360.0 + 360.0) % 360.0
            waypoints.add(currentPos)
        }

        val remCruiseSteps = (steps - waypoints.size / 2).coerceIn(12, 48)
        val tailRaw = FlightGeodesic.computeRawGreatCirclePoints(currentPos, destPoint, steps = remCruiseSteps)
        if (tailRaw.size > 1) {
            waypoints.addAll(tailRaw.drop(1))
        } else {
            waypoints.add(destPoint)
        }

        return splitGeoPointsAcrossAntimeridian(waypoints)
    }

    fun mergeTraveledTrack(
        historical: List<TrackPoint>,
        currentFlight: FlightState
    ): List<TrackPoint> =
        partitionTraveledTrackLegs(historical, currentFlight).activeLegPoints

    /**
     * Cleans, deduplicates, and partitions a multi-leg historical ADS-B GPS stream into:
     * - [PartitionedFlightTrack.priorLegTracks]: Completed earlier flight legs before a landing,
     *   helipad shift change, refueling break, or airport turnaround.
     * - [PartitionedFlightTrack.stopoverBreaks]: Exact stopover coordinates, start/end epochs, and
     *   rest/turnaround durations in minutes.
     * - [PartitionedFlightTrack.activeLegPoints]: The current active leg from the most recent liftoff
     *   onward (preserving high-altitude transoceanic receiver gaps uninterrupted).
     */
    fun partitionTraveledTrackLegs(
        historical: List<TrackPoint>,
        currentFlight: FlightState
    ): PartitionedFlightTrack {
        val rawSorted = historical
            .filter {
                it.latitude.isFinite() && it.longitude.isFinite() &&
                    it.latitude in -89.999..89.999 && it.longitude in -180.0..180.0
            }
            .sortedBy { it.timestampSec }

        val validSorted = ArrayList<TrackPoint>(rawSorted.size + 1)
        for (pt in rawSorted) {
            val prev = validSorted.lastOrNull()
            if (prev != null &&
                abs(pt.timestampSec - prev.timestampSec) <= 2L &&
                FlightGeodesic.haversineNm(prev.latitude, prev.longitude, pt.latitude, pt.longitude) < 0.06
            ) {
                if (prev.headingDeg == null && pt.headingDeg != null) {
                    validSorted[validSorted.lastIndex] = prev.copy(headingDeg = pt.headingDeg)
                }
                continue
            }
            validSorted.add(pt)
        }

        val currentValid = currentFlight.latitude.isFinite() &&
            currentFlight.longitude.isFinite() &&
            currentFlight.latitude in -89.999..89.999 &&
            currentFlight.longitude in -180.0..180.0
        if (currentValid) {
            val last = validSorted.lastOrNull()
            val flightTs = currentFlight.positionTimestampSec.takeIf { it > 0L }
                ?: currentFlight.lastContactSec.takeIf { it > 0L }
                ?: ((last?.timestampSec ?: 0L) + 1L)
            val nowTs = max((last?.timestampSec ?: 0L) + 1L, flightTs)
            if (last == null ||
                abs(last.latitude - currentFlight.latitude) > 0.0003 ||
                abs(last.longitude - currentFlight.longitude) > 0.0003 ||
                (nowTs - last.timestampSec) >= 600L
            ) {
                validSorted.add(
                    TrackPoint(
                        timestampSec = nowTs,
                        latitude = currentFlight.latitude,
                        longitude = currentFlight.longitude,
                        altitudeFeet = if (currentFlight.onGround) 0 else currentFlight.altitudeFeet,
                        headingDeg = currentFlight.headingDeg
                    )
                )
            }
        }

        val cappedAll = if (validSorted.size > 2_000) {
            validSorted.subList(validSorted.size - 2_000, validSorted.size).toList()
        } else {
            validSorted.toList()
        }
        if (cappedAll.size < 3) {
            return PartitionedFlightTrack(
                allCleanPoints = cappedAll,
                activeLegPoints = cappedAll,
                priorLegTracks = emptyList(),
                stopoverBreaks = emptyList()
            )
        }

        // Pass 1: Split into coarse sub-tracks across low-altitude transponder-off / helipad stopover gaps
        // while keeping high-altitude transoceanic receiver gaps (> 1,800..2,200 ft) completely intact.
        data class CoarseChunk(
            val points: List<TrackPoint>,
            val breakAfter: FlightStopoverBreak?
        )
        val coarseChunks = mutableListOf<CoarseChunk>()
        var chunkStart = 0
        for (i in 1 until cappedAll.size) {
            val prev = cappedAll[i - 1]
            val curr = cappedAll[i]
            val dtSec = curr.timestampSec - prev.timestampSec
            if (dtSec >= 600L && prev.altitudeFeet <= 1_800 && curr.altitudeFeet <= 1_800) {
                val distNm = FlightGeodesic.haversineNm(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
                val isLongLowAltShutdown = dtSec >= 1_500L
                val isSameSitePadStopover = dtSec >= 600L &&
                    prev.altitudeFeet <= 650 &&
                    curr.altitudeFeet <= 650 &&
                    distNm <= 0.65
                if (isLongLowAltShutdown || isSameSitePadStopover) {
                    val padPt = if (curr.altitudeFeet < prev.altitudeFeet) curr else prev
                    val mins = ((dtSec + 30L) / 60L).toInt().coerceAtLeast(1)
                    coarseChunks += CoarseChunk(
                        points = cappedAll.subList(chunkStart, i).toList(),
                        breakAfter = FlightStopoverBreak(
                            latitude = padPt.latitude,
                            longitude = padPt.longitude,
                            startEpochSec = prev.timestampSec,
                            endEpochSec = curr.timestampSec,
                            durationMinutes = mins
                        )
                    )
                    chunkStart = i
                }
            }
        }
        coarseChunks += CoarseChunk(
            points = cappedAll.subList(chunkStart, cappedAll.size).toList(),
            breakAfter = null
        )

        // Pass 2: Within each coarse chunk, split on intermediate touchdown -> >= 2 min ground stay -> new climb
        // (for aircraft whose transponder remained powered during a hospital pad stop or airport turnaround).
        val allLegs = mutableListOf<List<TrackPoint>>()
        val allBreaks = mutableListOf<FlightStopoverBreak>()

        for (chunk in coarseChunks) {
            val sub = chunk.points
            var legStart = 0
            var scanIdx = 0
            while (scanIdx < sub.size) {
                var firstAirborneIdx = -1
                for (a in legStart until sub.size) {
                    if (sub[a].altitudeFeet >= 700) {
                        firstAirborneIdx = a
                        break
                    }
                }
                if (firstAirborneIdx < 0) break

                var splitDone = false
                var i = firstAirborneIdx + 1
                while (i < sub.size) {
                    if (sub[i].altitudeFeet <= 220) {
                        val tdStart = i
                        var tdEnd = i
                        while (tdEnd + 1 < sub.size && sub[tdEnd + 1].altitudeFeet <= 280) {
                            tdEnd++
                        }
                        var climbedAgain = false
                        for (k in (tdEnd + 1) until sub.size) {
                            if (sub[k].altitudeFeet >= 600) {
                                climbedAgain = true
                                break
                            }
                        }
                        val stopStartSec = sub[tdStart].timestampSec
                        val stopEndSec = if (tdEnd > tdStart) {
                            sub[tdEnd].timestampSec
                        } else {
                            sub[(tdEnd + 1).coerceAtMost(sub.lastIndex)].timestampSec
                        }
                        val dwellSec = stopEndSec - stopStartSec
                        if (climbedAgain && dwellSec >= 120L) {
                            val candidatePrior = sub.subList(legStart, tdStart + 1).toList()
                            if (candidatePrior.size >= 2) {
                                val padPt = sub.subList(tdStart, tdEnd + 1).minByOrNull { it.altitudeFeet } ?: sub[tdStart]
                                allLegs += candidatePrior
                                allBreaks += FlightStopoverBreak(
                                    latitude = padPt.latitude,
                                    longitude = padPt.longitude,
                                    startEpochSec = stopStartSec,
                                    endEpochSec = stopEndSec,
                                    durationMinutes = ((dwellSec + 30L) / 60L).toInt().coerceAtLeast(2)
                                )
                                legStart = tdEnd
                                scanIdx = tdEnd + 1
                                splitDone = true
                                break
                            }
                        }
                        i = tdEnd + 1
                    } else {
                        i++
                    }
                }
                if (!splitDone) break
            }

            val tailLeg = sub.subList(legStart, sub.size).toList()
            allLegs += tailLeg
            if (chunk.breakAfter != null) {
                allBreaks += chunk.breakAfter
            }
        }

        val activeLeg = allLegs.lastOrNull().orEmpty()
        val rawPriorLegs = if (allLegs.size > 1) allLegs.dropLast(1) else emptyList()
        val validPriorLegs = ArrayList<List<TrackPoint>>(rawPriorLegs.size)
        val validBreaks = ArrayList<FlightStopoverBreak>(allBreaks.size)
        for (idx in rawPriorLegs.indices) {
            val leg = rawPriorLegs[idx]
            if (leg.size >= 2) {
                validPriorLegs += leg
                allBreaks.getOrNull(idx)?.let { validBreaks += it }
            }
        }

        return PartitionedFlightTrack(
            allCleanPoints = cappedAll,
            activeLegPoints = activeLeg,
            priorLegTracks = validPriorLegs,
            stopoverBreaks = validBreaks
        )
    }

    fun densifyMeasuredTrackWithHermiteCurves(
        points: List<TrackPoint>,
        isHelicopter: Boolean = false
    ): List<GeoPoint> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1 || isHelicopter) {
            // Helicopters execute tight low-speed orbits and sudden agile turns: preserve exact measured
            // GPS coordinates directly without multi-mile fixed-wing Hermite tangent projections.
            return points.map { GeoPoint(it.latitude, it.longitude) }
        }

        val out = ArrayList<GeoPoint>(points.size * 2)
        out.add(GeoPoint(points[0].latitude, points[0].longitude))

        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val distNm = FlightGeodesic.haversineNm(a.latitude, a.longitude, b.latitude, b.longitude)
            val hdgA = a.headingDeg
            val hdgB = b.headingDeg

            if (distNm in 1.5..180.0 && (hdgA != null || hdgB != null)) {
                val chordBearing = FlightGeodesic.initialBearingDeg(a.latitude, a.longitude, b.latitude, b.longitude)
                val effHdgA = hdgA ?: chordBearing.toFloat()
                val effHdgB = hdgB ?: chordBearing.toFloat()
                val diffA = FlightGeodesic.angularHeadingDifference(effHdgA.toDouble(), chordBearing)
                val diffB = FlightGeodesic.angularHeadingDifference(effHdgB.toDouble(), chordBearing)

                if (diffA <= 75.0 && diffB <= 75.0 && (diffA >= 3.0 || diffB >= 3.0)) {
                    val aFwd = FlightGeodesic.projectPointByHeading(a.latitude, a.longitude, effHdgA, distNm)
                    val bBwd = FlightGeodesic.projectPointByHeading(b.latitude, b.longitude, ((effHdgB + 180f) % 360f + 360f) % 360f, distNm)

                    val bLonRel = a.longitude + FlightGeodesic.wrapLongitudeDelta(b.longitude - a.longitude)
                    val aFwdLonRel = a.longitude + FlightGeodesic.wrapLongitudeDelta(aFwd.longitude - a.longitude)
                    val bBwdLonRel = bLonRel + FlightGeodesic.wrapLongitudeDelta(bBwd.longitude - b.longitude)

                    val tLatA = aFwd.latitude - a.latitude
                    val tLonA = aFwdLonRel - a.longitude
                    val tLatB = b.latitude - bBwd.latitude
                    val tLonB = bLonRel - bBwdLonRel

                    val steps = (distNm / 2.2).toInt().coerceIn(4, 16)
                    for (s in 1 until steps) {
                        val u = s.toDouble() / steps.toDouble()
                        val u2 = u * u
                        val u3 = u2 * u
                        val h00 = 2.0 * u3 - 3.0 * u2 + 1.0
                        val h10 = u3 - 2.0 * u2 + u
                        val h01 = -2.0 * u3 + 3.0 * u2
                        val h11 = u3 - u2

                        val latU = h00 * a.latitude + h10 * tLatA + h01 * b.latitude + h11 * tLatB
                        val lonU = FlightGeodesic.normalizeLongitude(h00 * a.longitude + h10 * tLonA + h01 * bLonRel + h11 * tLonB)
                        out.add(GeoPoint(latU.coerceIn(-89.999, 89.999), lonU))
                    }
                }
            }
            out.add(GeoPoint(b.latitude, b.longitude))
        }
        return out
    }

    fun splitTrackAcrossAntimeridian(
        points: List<TrackPoint>,
        isHelicopter: Boolean = false
    ): List<List<GeoPoint>> =
        splitGeoPointsAcrossAntimeridian(densifyMeasuredTrackWithHermiteCurves(points, isHelicopter))

    fun connectAuthoritativeTrackToPose(
        segments: List<List<GeoPoint>>,
        pose: InterpolatedFlightPose,
        groundSpeedKnots: Int = 250
    ): List<List<GeoPoint>> {
        if (!pose.latitude.isFinite() || !pose.longitude.isFinite()) return segments
        val posePoint = GeoPoint(pose.latitude, FlightGeodesic.normalizeLongitude(pose.longitude))
        if (segments.isEmpty()) {
            val tailHeading = ((pose.headingDeg + 180f) % 360f + 360f) % 360f
            val stubNm = (groundSpeedKnots.coerceAtLeast(120) * 0.004).coerceIn(0.45, 2.4)
            val tailStub = FlightGeodesic.projectPointByHeading(pose.latitude, posePoint.longitude, tailHeading, stubNm)
            return splitGeoPointsAcrossAntimeridian(listOf(tailStub, posePoint))
        }

        val lastSeg = segments.last()
        val serverTip = lastSeg.lastOrNull() ?: return segments
        val distNm = FlightGeodesic.haversineNm(serverTip.latitude, serverTip.longitude, posePoint.latitude, posePoint.longitude)
        if (distNm < 0.02) return segments

        val bearingFromTipToPose = FlightGeodesic.initialBearingDeg(
            serverTip.latitude,
            serverTip.longitude,
            posePoint.latitude,
            posePoint.longitude
        )
        val diffFromHeading = FlightGeodesic.angularHeadingDifference(bearingFromTipToPose, pose.headingDeg.toDouble())
        return if (diffFromHeading <= 82.0 && distNm <= 20.0) {
            val splitConnector = splitGeoPointsAcrossAntimeridian(listOf(serverTip, posePoint))
            if (splitConnector.size <= 1) {
                segments.mapIndexed { idx, seg ->
                    if (idx == segments.lastIndex) seg + posePoint else seg
                }
            } else {
                val updated = ArrayList<List<GeoPoint>>(segments.size + 1)
                for (i in 0 until segments.lastIndex) updated.add(segments[i])
                updated.add(lastSeg + splitConnector[0].drop(1))
                updated.addAll(splitConnector.drop(1))
                updated
            }
        } else {
            segments
        }
    }

    internal fun splitGeoPointsAcrossAntimeridian(points: List<GeoPoint>): List<List<GeoPoint>> {
        if (points.isEmpty()) return emptyList()
        val segments = mutableListOf<MutableList<GeoPoint>>()
        var currentSegment = mutableListOf(points.first())

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val rawDiff = curr.longitude - prev.longitude
            if (abs(rawDiff) > 180.0) {
                val prevLon = prev.longitude
                val adjustedCurrLon = if (rawDiff > 180.0) curr.longitude - 360.0 else curr.longitude + 360.0
                val boundaryLon = if (prevLon >= 0.0) 180.0 else -180.0
                val denom = adjustedCurrLon - prevLon
                val frac = if (abs(denom) > 1e-6) ((boundaryLon - prevLon) / denom).coerceIn(0.0, 1.0) else 0.5
                val crossLat = prev.latitude + (curr.latitude - prev.latitude) * frac

                currentSegment.add(GeoPoint(crossLat, boundaryLon))
                if (currentSegment.size >= 2) {
                    segments.add(currentSegment)
                }
                currentSegment = mutableListOf(GeoPoint(crossLat, -boundaryLon), curr)
            } else {
                currentSegment.add(curr)
            }
        }
        if (currentSegment.isNotEmpty()) {
            segments.add(currentSegment)
        }
        return segments
    }
}
