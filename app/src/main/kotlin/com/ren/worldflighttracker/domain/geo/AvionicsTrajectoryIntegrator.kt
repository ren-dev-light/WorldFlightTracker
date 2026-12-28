package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.domain.model.FlightState
import kotlin.math.abs
import kotlin.math.tan

/**
 * Derives physical turn rates, autopilot MCP heading rollouts, and climb/approach speed curves
 * from Mode-S EHS / ADS-B telemetry, and integrates curved Great-Circle aircraft trajectories.
 *
 * - **Turn Rate**: Uses Mode-S `track_rate`, coordinated bank physics $\dot{\psi} = g \tan(\phi) / V_{\text{TAS}}$,
 *   or conservative multi-packet heading change below FL240.
 * - **Autopilot Rollout**: Cancels magnetic variation and wind crab via `nav_heading - mag_heading`
 *   so banking jets level their wings smoothly onto their cleared MCP heading.
 */
internal object AvionicsTrajectoryIntegrator {

    // g / (1 kt in m/s) * (180 / pi) = (9.80665 / 0.514444) * 57.29578 = 1092.2
    private const val COORDINATED_TURN_G_CONST = 1092.2

    internal data class DerivedAvionicsProfile(
        val turnRateDegPerSec: Double,
        val maxTurnAngleDeg: Double,
        val speedAccelKtPerSec: Double,
        val speedTargetBoundKt: Double,
        val accelDurationSec: Double
    )

    internal fun wrapSignedDeg(diff: Double): Double {
        var d = diff % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return d
    }

    internal fun normalizeDegFloat(deg: Double): Float =
        (((deg % 360.0) + 360.0) % 360.0).toFloat()

    fun deriveAvionicsProfile(
        flight: FlightState,
        previousAnchor: FlightKinematicAnchor?
    ): DerivedAvionicsProfile {
        val rawGs = flight.groundSpeedKnots.toDouble().coerceAtLeast(0.0)
        if (flight.onGround || rawGs < 35.0) {
            return DerivedAvionicsProfile(0.0, 0.0, 0.0, rawGs, 0.0)
        }

        val tasKt = (flight.trueAirspeedKnots?.takeIf { it >= 80 } ?: flight.groundSpeedKnots)
            .coerceAtLeast(110)
            .toDouble()

        var usedMultiPacketFallback = false
        val rawTurnRate: Double = when {
            flight.trackRateDegPerSec != null -> {
                val r = flight.trackRateDegPerSec.toDouble()
                if (flight.rollDeg != null && abs(flight.rollDeg) < 1.8f && abs(r) < 0.35) {
                    0.0
                } else if (abs(r) < 0.07) {
                    0.0
                } else {
                    r.coerceIn(-3.5, 3.5)
                }
            }
            flight.rollDeg != null -> {
                val bank = flight.rollDeg.toDouble().coerceIn(-45.0, 45.0)
                if (abs(bank) < 2.2) {
                    0.0
                } else {
                    ((COORDINATED_TURN_G_CONST * tan(Math.toRadians(bank))) / tasKt).coerceIn(-3.5, 3.5)
                }
            }
            previousAnchor != null &&
                flight.altitudeFeet < 24000 &&
                flight.positionTimestampSec > previousAnchor.lastPositionTimestampSec -> {
                val dtPkt = (flight.positionTimestampSec - previousAnchor.lastPositionTimestampSec).toDouble()
                if (dtPkt in 3.0..35.0) {
                    val dHdg = wrapSignedDeg(flight.headingDeg.toDouble() - previousAnchor.trueHeadingDeg.toDouble())
                    if (abs(dHdg) in 4.5..65.0) {
                        usedMultiPacketFallback = true
                        ((dHdg / dtPkt) * 0.55).coerceIn(-1.8, 1.8)
                    } else {
                        0.0
                    }
                } else {
                    0.0
                }
            }
            else -> 0.0
        }

        val noseHeading = flight.magneticHeadingDeg ?: flight.trueNoseHeadingDeg
        val mcpTarget = flight.navTargetHeadingDeg
        val maxTurnDeg: Double = if (abs(rawTurnRate) < 0.05) {
            0.0
        } else if (mcpTarget != null && noseHeading != null) {
            val mcpRemaining = wrapSignedDeg(mcpTarget.toDouble() - noseHeading.toDouble())
            when {
                abs(mcpRemaining) <= 2.5 -> 2.0
                mcpRemaining * rawTurnRate > 0.0 -> abs(mcpRemaining).coerceIn(2.5, 165.0)
                else -> if (flight.altitudeFeet >= 22000) 30.0 else 48.0
            }
        } else if (usedMultiPacketFallback) {
            24.0
        } else {
            if (flight.altitudeFeet >= 22000) 32.0 else 55.0
        }

        val vRateFpm = flight.verticalRateFpm
        val mcpAlt = flight.navTargetAltitudeFeet
        val levelOffSec: Double = if (mcpAlt != null && abs(vRateFpm) >= 300) {
            val remAlt = (mcpAlt - flight.altitudeFeet).toDouble()
            if (remAlt * vRateFpm.toDouble() > 0.0) {
                (abs(remAlt) / (abs(vRateFpm).toDouble() / 60.0)).coerceIn(0.0, 150.0)
            } else {
                0.0
            }
        } else {
            90.0
        }

        val (accelKtPerSec, speedBoundKt) = when {
            vRateFpm >= 650 && flight.altitudeFeet in 1500..28000 && levelOffSec >= 5.0 -> {
                val climbGainRate = ((vRateFpm.toDouble() / 60000.0) * 0.017 * rawGs).coerceIn(0.05, 0.22)
                climbGainRate to (rawGs + 36.0).coerceAtMost(485.0)
            }
            vRateFpm <= -450 && flight.altitudeFeet in 1200..11000 && rawGs > 152.0 && levelOffSec >= 5.0 -> {
                val decelRate = -((abs(vRateFpm).toDouble() / 60000.0) * 0.022 * rawGs).coerceIn(0.06, 0.24)
                val floorKt = if (flight.altitudeFeet > 6000) 210.0.coerceAtMost(rawGs) else 142.0
                decelRate to floorKt
            }
            else -> 0.0 to rawGs
        }

        return DerivedAvionicsProfile(
            turnRateDegPerSec = if (maxTurnDeg <= 0.0) 0.0 else rawTurnRate,
            maxTurnAngleDeg = maxTurnDeg,
            speedAccelKtPerSec = accelKtPerSec,
            speedTargetBoundKt = speedBoundKt,
            accelDurationSec = if (abs(accelKtPerSec) < 0.01) 0.0 else levelOffSec
        )
    }

    /**
     * Integrates spherical Great-Circle motion + coordinated turn rollout over [durationSec].
     * Fast-paths wings-level constant-speed cruise in a single closed-form spherical trig evaluation.
     */
    fun advanceCurvedTrajectory(
        lat: Double,
        lon: Double,
        headingDeg: Float,
        speedKnots: Double,
        durationSec: Double,
        turnRateDegPerSec: Double,
        maxTurnAngleDeg: Double,
        speedAccelKtPerSec: Double = 0.0,
        speedTargetBoundKt: Double = speedKnots,
        accelDurationSec: Double = 0.0,
        initialTurnConsumedDeg: Double = 0.0,
        timeOffsetForAccelSec: Double = 0.0
    ): Pair<InterpolatedFlightPose, Double> {
        if (durationSec <= 1e-4 || (speedKnots < 1.0 && abs(speedAccelKtPerSec) < 0.01)) {
            return InterpolatedFlightPose(lat.coerceIn(-89.999, 89.999), FlightGeodesic.normalizeLongitude(lon), headingDeg) to initialTurnConsumedDeg
        }

        val remInitialTurn = (maxTurnAngleDeg - abs(initialTurnConsumedDeg)).coerceAtLeast(0.0)
        if ((abs(turnRateDegPerSec) < 0.05 || remInitialTurn < 0.05) && abs(speedAccelKtPerSec) < 0.01) {
            val pose = FlightGeodesic.advanceGreatCirclePose(
                lat = lat,
                lon = lon,
                headingDeg = headingDeg,
                distanceNm = (speedKnots * durationSec) / 3600.0
            )
            return pose to initialTurnConsumedDeg
        }

        // Fixed 1.5s integration sub-step + exact fractional remainder eliminates step-count boundary pops
        val maxSubStepSec = 1.5
        val fullSteps = (durationSec / maxSubStepSec).toInt().coerceIn(0, 160)
        val coveredSec = fullSteps * maxSubStepSec
        val remSec = (durationSec - coveredSec).coerceAtLeast(0.0)
        val totalSubSteps = fullSteps + if (remSec > 1e-5) 1 else 0

        var curLat = lat
        var curLon = lon
        var curHdg = headingDeg.toDouble()
        var turnedAbs = abs(initialTurnConsumedDeg)
        var elapsedLocalSec = 0.0
        val effectiveBoundKt = if (speedAccelKtPerSec >= 0.0) {
            maxOf(speedTargetBoundKt, speedKnots)
        } else {
            minOf(speedTargetBoundKt, speedKnots)
        }

        for (i in 0 until totalSubSteps) {
            val stepSec = if (i < fullSteps) maxSubStepSec else remSec
            if (stepSec <= 1e-6) continue
            val remTurn = (maxTurnAngleDeg - turnedAbs).coerceAtLeast(0.0)
            val taper = when {
                remTurn <= 0.0 -> 0.0
                remTurn >= 6.0 -> 1.0
                else -> remTurn / 6.0
            }
            val effRate = turnRateDegPerSec * taper
            val stepTurn = (effRate * stepSec).coerceIn(-remTurn, remTurn)
            val midHdg = normalizeDegFloat(curHdg + stepTurn * 0.5)

            val tGlobalMid = timeOffsetForAccelSec + elapsedLocalSec + stepSec * 0.5
            val effSpd = if (abs(speedAccelKtPerSec) >= 0.01 && accelDurationSec > 0.0) {
                val activeAccelSec = tGlobalMid.coerceIn(0.0, accelDurationSec)
                val rawSpd = speedKnots + speedAccelKtPerSec * activeAccelSec
                if (speedAccelKtPerSec >= 0.0) rawSpd.coerceAtMost(effectiveBoundKt) else rawSpd.coerceAtLeast(effectiveBoundKt)
            } else {
                speedKnots
            }

            val prevMidHdgDouble = midHdg.toDouble()
            val steppedPose = FlightGeodesic.advanceGreatCirclePose(
                lat = curLat,
                lon = curLon,
                headingDeg = midHdg,
                distanceNm = (effSpd.coerceAtLeast(0.0) * stepSec) / 3600.0
            )
            val gcDelta = wrapSignedDeg(steppedPose.headingDeg.toDouble() - prevMidHdgDouble)
            curLat = steppedPose.latitude
            curLon = steppedPose.longitude
            curHdg = ((curHdg + stepTurn + gcDelta) % 360.0 + 360.0) % 360.0
            turnedAbs += abs(stepTurn)
            elapsedLocalSec += stepSec
        }

        val signedTurnTotal = if (turnRateDegPerSec >= 0.0) turnedAbs else -turnedAbs
        return InterpolatedFlightPose(
            latitude = curLat.coerceIn(-89.999, 89.999),
            longitude = FlightGeodesic.normalizeLongitude(curLon),
            headingDeg = normalizeDegFloat(curHdg)
        ) to signedTurnTotal
    }
}
