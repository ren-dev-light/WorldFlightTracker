package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.domain.model.FlightState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * Avionics-aware (Mode-S EHS + ADS-B) Great-Circle & coordinated-turn kinematic anchor.
 *
 * Drives 25 FPS sub-pixel aircraft motion between 5-second ADS-B network refreshes without
 * rubber-banding, backwards jumps, or sudden speed bursts.
 */
data class FlightKinematicAnchor(
    val icao24: String,
    val startLat: Double,
    val startLon: Double,
    val lastServerLat: Double,
    val lastServerLon: Double,
    val lastPositionTimestampSec: Long,
    val guidedSpeedKnots: Double,
    val guidedHeadingDeg: Float,
    val trueSpeedKnots: Double,
    val trueHeadingDeg: Float,
    val startVisualHeadingDeg: Float,
    val onGround: Boolean,
    val anchorMonoMs: Long,
    val turnRateDegPerSec: Double = 0.0,
    val maxTurnAngleDeg: Double = 0.0,
    val speedAccelKtPerSec: Double = 0.0,
    val speedTargetBoundKt: Double = 0.0,
    val accelDurationSec: Double = 0.0,
    val fastSnapTargetLat: Double? = null,
    val fastSnapTargetLon: Double? = null,
    val fastSnapDurationSec: Double = 0.0
)

data class InterpolatedFlightPose(
    val latitude: Double,
    val longitude: Double,
    val headingDeg: Float
)

/**
 * Real-time C0-continuous dead-reckoning & 12-second predictive intercept engine.
 *
 * - Rejects stale/duplicate timestamps so multi-feed merges never jump backwards.
 * - Uses a 1.1-second cubic ease-out glide (`fastSnapDurationSec`) onto authoritative GPS fixes
 *   when an aircraft is newly selected or received an unpredicted ATC vector, and a bounded
 *   `[0.78x..1.22x]` 12-second predictive intercept during normal continuous polling.
 */
object FlightKinematics {
    private const val GUIDANCE_HORIZON_SEC = 12.0
    private const val FAST_SNAP_DURATION_SEC = 1.1
    private const val MAX_DEAD_RECKON_SEC = 210.0
    private const val HEADING_SMOOTH_TAU_SEC = 2.4

    fun createOrUpdateAnchor(
        previousAnchor: FlightKinematicAnchor?,
        newFlight: FlightState,
        nowMonoMs: Long,
        isSelected: Boolean = false,
        referenceEpochSec: Long? = null
    ): FlightKinematicAnchor {
        val rawGs = newFlight.groundSpeedKnots.toDouble().coerceAtLeast(0.0)
        val normHdg = if (newFlight.headingDeg.isFinite()) ((newFlight.headingDeg % 360f) + 360f) % 360f else 0f
        val profile = AvionicsTrajectoryIntegrator.deriveAvionicsProfile(newFlight, previousAnchor)

        if (previousAnchor == null) {
            return FlightKinematicAnchor(
                icao24 = newFlight.icao24,
                startLat = newFlight.latitude,
                startLon = newFlight.longitude,
                lastServerLat = newFlight.latitude,
                lastServerLon = newFlight.longitude,
                lastPositionTimestampSec = newFlight.positionTimestampSec,
                guidedSpeedKnots = rawGs,
                guidedHeadingDeg = normHdg,
                trueSpeedKnots = rawGs,
                trueHeadingDeg = normHdg,
                startVisualHeadingDeg = normHdg,
                onGround = newFlight.onGround,
                anchorMonoMs = nowMonoMs,
                turnRateDegPerSec = profile.turnRateDegPerSec,
                maxTurnAngleDeg = profile.maxTurnAngleDeg,
                speedAccelKtPerSec = profile.speedAccelKtPerSec,
                speedTargetBoundKt = profile.speedTargetBoundKt,
                accelDurationSec = profile.accelDurationSec
            )
        }

        // 1. Reject older GPS fixes
        if (newFlight.positionTimestampSec > 0L &&
            previousAnchor.lastPositionTimestampSec > 0L &&
            newFlight.positionTimestampSec < previousAnchor.lastPositionTimestampSec
        ) {
            return previousAnchor
        }

        // 2. Ignore duplicate/unchanged GPS fixes from persistent carry-over polls
        val serverShiftNm = FlightGeodesic.haversineNm(
            previousAnchor.lastServerLat,
            previousAnchor.lastServerLon,
            newFlight.latitude,
            newFlight.longitude
        )
        val clockWentBackwards = nowMonoMs < previousAnchor.anchorMonoMs
        val sameTimestamp = newFlight.positionTimestampSec > 0L &&
            newFlight.positionTimestampSec == previousAnchor.lastPositionTimestampSec
        if (!clockWentBackwards) {
            if (!isSelected || previousAnchor.fastSnapTargetLat != null) {
                if (sameTimestamp || (newFlight.positionTimestampSec == 0L && serverShiftNm < 0.015)) {
                    return previousAnchor
                }
                if (serverShiftNm < 0.015 && (nowMonoMs - previousAnchor.anchorMonoMs) < 35_000L) {
                    return previousAnchor
                }
            } else if (sameTimestamp || serverShiftNm < 0.015) {
                val prevCheckVisual = evaluatePose(previousAnchor, nowMonoMs)
                val elapsedServerSec = (((nowMonoMs - previousAnchor.anchorMonoMs).coerceAtLeast(0L)) / 1000.0)
                    .coerceAtMost(MAX_DEAD_RECKON_SEC)
                val (expectedTruePose, _) = AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
                    lat = previousAnchor.lastServerLat,
                    lon = previousAnchor.lastServerLon,
                    headingDeg = normHdg,
                    speedKnots = rawGs,
                    durationSec = if (!newFlight.onGround && rawGs >= 20.0) elapsedServerSec else 0.0,
                    turnRateDegPerSec = previousAnchor.turnRateDegPerSec,
                    maxTurnAngleDeg = previousAnchor.maxTurnAngleDeg,
                    speedAccelKtPerSec = previousAnchor.speedAccelKtPerSec,
                    speedTargetBoundKt = previousAnchor.speedTargetBoundKt,
                    accelDurationSec = previousAnchor.accelDurationSec
                )
                if (FlightGeodesic.haversineNm(prevCheckVisual.latitude, prevCheckVisual.longitude, expectedTruePose.latitude, expectedTruePose.longitude) < 0.35) {
                    return previousAnchor
                }
            }
        }

        // 3. Evaluate exact current visual screen position for C0 continuity
        val prevVisual = evaluatePose(previousAnchor, nowMonoMs)

        // 4. Compensate for packet radio age along the curved avionics trajectory
        val nowWallSec = referenceEpochSec ?: (System.currentTimeMillis() / 1000L)
        val packetAgeSec = if (newFlight.positionTimestampSec in (nowWallSec - 45L)..nowWallSec) {
            (nowWallSec - newFlight.positionTimestampSec).coerceIn(0L, 35L).toDouble()
        } else {
            0.0
        }

        val (authoritativeNowPose, turnUsedDuringAge) = if (!newFlight.onGround && rawGs >= 20.0 && packetAgeSec > 0.0) {
            AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
                lat = newFlight.latitude,
                lon = newFlight.longitude,
                headingDeg = normHdg,
                speedKnots = rawGs,
                durationSec = packetAgeSec,
                turnRateDegPerSec = profile.turnRateDegPerSec,
                maxTurnAngleDeg = profile.maxTurnAngleDeg,
                speedAccelKtPerSec = profile.speedAccelKtPerSec,
                speedTargetBoundKt = profile.speedTargetBoundKt,
                accelDurationSec = profile.accelDurationSec
            )
        } else {
            InterpolatedFlightPose(newFlight.latitude, newFlight.longitude, normHdg) to 0.0
        }

        val effectiveNowHeading = authoritativeNowPose.headingDeg
        val remainingMaxTurnAfterAge = (profile.maxTurnAngleDeg - abs(turnUsedDuringAge)).coerceAtLeast(0.0)
        val effectiveTurnRate = if (remainingMaxTurnAfterAge <= 0.05) 0.0 else profile.turnRateDegPerSec

        val discrepancyNm = FlightGeodesic.haversineNm(
            prevVisual.latitude,
            prevVisual.longitude,
            authoritativeNowPose.latitude,
            authoritativeNowPose.longitude
        )

        if (discrepancyNm > 45.0) {
            return FlightKinematicAnchor(
                icao24 = newFlight.icao24,
                startLat = authoritativeNowPose.latitude,
                startLon = authoritativeNowPose.longitude,
                lastServerLat = newFlight.latitude,
                lastServerLon = newFlight.longitude,
                lastPositionTimestampSec = newFlight.positionTimestampSec,
                guidedSpeedKnots = rawGs,
                guidedHeadingDeg = effectiveNowHeading,
                trueSpeedKnots = rawGs,
                trueHeadingDeg = effectiveNowHeading,
                startVisualHeadingDeg = effectiveNowHeading,
                onGround = newFlight.onGround,
                anchorMonoMs = nowMonoMs,
                turnRateDegPerSec = effectiveTurnRate,
                maxTurnAngleDeg = remainingMaxTurnAfterAge,
                speedAccelKtPerSec = profile.speedAccelKtPerSec,
                speedTargetBoundKt = profile.speedTargetBoundKt,
                accelDurationSec = profile.accelDurationSec
            )
        }

        val elapsedSinceLastAnchorMs = (nowMonoMs - previousAnchor.anchorMonoMs).coerceAtLeast(0L)
        val shouldFastSnapToGroundTruth = (isSelected && discrepancyNm >= 0.35) ||
            (elapsedSinceLastAnchorMs >= 25_000L && discrepancyNm >= 0.85)
        if (shouldFastSnapToGroundTruth) {
            val (snapTargetPose, turnDuringSnap) = if (!newFlight.onGround && rawGs >= 15.0) {
                AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
                    lat = authoritativeNowPose.latitude,
                    lon = authoritativeNowPose.longitude,
                    headingDeg = effectiveNowHeading,
                    speedKnots = rawGs,
                    durationSec = FAST_SNAP_DURATION_SEC,
                    turnRateDegPerSec = effectiveTurnRate,
                    maxTurnAngleDeg = remainingMaxTurnAfterAge,
                    speedAccelKtPerSec = profile.speedAccelKtPerSec,
                    speedTargetBoundKt = profile.speedTargetBoundKt,
                    accelDurationSec = profile.accelDurationSec
                )
            } else {
                authoritativeNowPose to 0.0
            }
            val remTurnPostSnap = (remainingMaxTurnAfterAge - abs(turnDuringSnap)).coerceAtLeast(0.0)
            return FlightKinematicAnchor(
                icao24 = newFlight.icao24,
                startLat = prevVisual.latitude,
                startLon = prevVisual.longitude,
                lastServerLat = newFlight.latitude,
                lastServerLon = newFlight.longitude,
                lastPositionTimestampSec = newFlight.positionTimestampSec,
                guidedSpeedKnots = rawGs,
                guidedHeadingDeg = snapTargetPose.headingDeg,
                trueSpeedKnots = rawGs,
                trueHeadingDeg = snapTargetPose.headingDeg,
                startVisualHeadingDeg = prevVisual.headingDeg,
                onGround = newFlight.onGround,
                anchorMonoMs = nowMonoMs,
                turnRateDegPerSec = if (remTurnPostSnap <= 0.05) 0.0 else effectiveTurnRate,
                maxTurnAngleDeg = remTurnPostSnap,
                speedAccelKtPerSec = profile.speedAccelKtPerSec,
                speedTargetBoundKt = profile.speedTargetBoundKt,
                accelDurationSec = profile.accelDurationSec,
                fastSnapTargetLat = snapTargetPose.latitude,
                fastSnapTargetLon = snapTargetPose.longitude,
                fastSnapDurationSec = FAST_SNAP_DURATION_SEC
            )
        }

        // Near-stationary aircraft (parked gate aircraft OR hovering helicopter with rawGs < 3.5 kt):
        // never project a synthetic 8 kt / 60 kt forward horizon that causes apron creep or hover sawtoothing.
        if (rawGs < 3.5) {
            if (discrepancyNm < 0.03) {
                return FlightKinematicAnchor(
                    icao24 = newFlight.icao24,
                    startLat = prevVisual.latitude,
                    startLon = prevVisual.longitude,
                    lastServerLat = newFlight.latitude,
                    lastServerLon = newFlight.longitude,
                    lastPositionTimestampSec = newFlight.positionTimestampSec,
                    guidedSpeedKnots = 0.0,
                    guidedHeadingDeg = effectiveNowHeading,
                    trueSpeedKnots = 0.0,
                    trueHeadingDeg = effectiveNowHeading,
                    startVisualHeadingDeg = prevVisual.headingDeg,
                    onGround = newFlight.onGround,
                    anchorMonoMs = nowMonoMs
                )
            }
            val bearingToAuth = FlightGeodesic.initialBearingDeg(
                prevVisual.latitude,
                prevVisual.longitude,
                authoritativeNowPose.latitude,
                authoritativeNowPose.longitude
            ).toFloat()
            val settleSpeedKt = ((discrepancyNm / GUIDANCE_HORIZON_SEC) * 3600.0).coerceIn(0.0, 18.0)
            return FlightKinematicAnchor(
                icao24 = newFlight.icao24,
                startLat = prevVisual.latitude,
                startLon = prevVisual.longitude,
                lastServerLat = newFlight.latitude,
                lastServerLon = newFlight.longitude,
                lastPositionTimestampSec = newFlight.positionTimestampSec,
                guidedSpeedKnots = settleSpeedKt,
                guidedHeadingDeg = bearingToAuth,
                trueSpeedKnots = if (rawGs < 1.0) 0.0 else rawGs,
                trueHeadingDeg = effectiveNowHeading,
                startVisualHeadingDeg = prevVisual.headingDeg,
                onGround = newFlight.onGround,
                anchorMonoMs = nowMonoMs
            )
        }

        // 5. 12-second curved avionics intercept with bounded [0.78x..1.22x] speed guidance
        val nominalSpeed = rawGs
        val (horizonPose, _) = AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
            lat = authoritativeNowPose.latitude,
            lon = authoritativeNowPose.longitude,
            headingDeg = effectiveNowHeading,
            speedKnots = nominalSpeed,
            durationSec = GUIDANCE_HORIZON_SEC,
            turnRateDegPerSec = effectiveTurnRate,
            maxTurnAngleDeg = remainingMaxTurnAfterAge,
            speedAccelKtPerSec = profile.speedAccelKtPerSec,
            speedTargetBoundKt = profile.speedTargetBoundKt,
            accelDurationSec = profile.accelDurationSec
        )

        val distToHorizonNm = FlightGeodesic.haversineNm(
            prevVisual.latitude,
            prevVisual.longitude,
            horizonPose.latitude,
            horizonPose.longitude
        )
        val bearingToHorizon = FlightGeodesic.initialBearingDeg(
            prevVisual.latitude,
            prevVisual.longitude,
            horizonPose.latitude,
            horizonPose.longitude
        )
        val nominalChordBearing = FlightGeodesic.initialBearingDeg(
            authoritativeNowPose.latitude,
            authoritativeNowPose.longitude,
            horizonPose.latitude,
            horizonPose.longitude
        )
        val crossTrackAdjustDeg = AvionicsTrajectoryIntegrator.wrapSignedDeg(bearingToHorizon - nominalChordBearing)
            .coerceIn(-20.0, 20.0)
        val clampedGuidedHeading = AvionicsTrajectoryIntegrator.normalizeDegFloat(
            effectiveNowHeading.toDouble() + crossTrackAdjustDeg
        )

        val requiredSpeedKt = (distToHorizonNm / GUIDANCE_HORIZON_SEC) * 3600.0
        val minAllowedSpeed = if (newFlight.onGround) (nominalSpeed * 0.65).coerceAtLeast(2.0) else nominalSpeed * 0.78
        val maxAllowedSpeed = if (newFlight.onGround) (nominalSpeed * 1.30).coerceAtLeast(25.0) else nominalSpeed * 1.22
        val clampedGuidedSpeed = requiredSpeedKt.coerceIn(minAllowedSpeed, maxAllowedSpeed)

        return FlightKinematicAnchor(
            icao24 = newFlight.icao24,
            startLat = prevVisual.latitude,
            startLon = prevVisual.longitude,
            lastServerLat = newFlight.latitude,
            lastServerLon = newFlight.longitude,
            lastPositionTimestampSec = newFlight.positionTimestampSec,
            guidedSpeedKnots = clampedGuidedSpeed,
            guidedHeadingDeg = clampedGuidedHeading,
            trueSpeedKnots = rawGs,
            trueHeadingDeg = effectiveNowHeading,
            startVisualHeadingDeg = prevVisual.headingDeg,
            onGround = newFlight.onGround,
            anchorMonoMs = nowMonoMs,
            turnRateDegPerSec = effectiveTurnRate,
            maxTurnAngleDeg = remainingMaxTurnAfterAge,
            speedAccelKtPerSec = profile.speedAccelKtPerSec,
            speedTargetBoundKt = profile.speedTargetBoundKt,
            accelDurationSec = profile.accelDurationSec
        )
    }

    fun evaluatePose(
        anchor: FlightKinematicAnchor,
        nowMonoMs: Long
    ): InterpolatedFlightPose {
        val dtSec = (((nowMonoMs - anchor.anchorMonoMs).coerceAtLeast(0L)) / 1000.0)
            .coerceAtMost(MAX_DEAD_RECKON_SEC)

        if (anchor.fastSnapTargetLat != null && anchor.fastSnapTargetLon != null && anchor.fastSnapDurationSec > 0.05) {
            if (dtSec <= 0.0) {
                return InterpolatedFlightPose(
                    latitude = anchor.startLat,
                    longitude = anchor.startLon,
                    headingDeg = anchor.startVisualHeadingDeg
                )
            }
            if (dtSec < anchor.fastSnapDurationSec) {
                val u = (dtSec / anchor.fastSnapDurationSec).coerceIn(0.0, 1.0)
                val om = 1.0 - u
                val ease = 1.0 - (om * om * om)
                val lat = anchor.startLat + (anchor.fastSnapTargetLat - anchor.startLat) * ease
                val dLon = FlightGeodesic.wrapLongitudeDelta(anchor.fastSnapTargetLon - anchor.startLon)
                val lon = FlightGeodesic.normalizeLongitude(anchor.startLon + dLon * ease)
                val hdgDelta = AvionicsTrajectoryIntegrator.wrapSignedDeg(
                    (anchor.trueHeadingDeg - anchor.startVisualHeadingDeg).toDouble()
                )
                val hdg = AvionicsTrajectoryIntegrator.normalizeDegFloat(
                    anchor.startVisualHeadingDeg.toDouble() + hdgDelta * ease
                )
                return InterpolatedFlightPose(
                    latitude = lat.coerceIn(-89.999, 89.999),
                    longitude = lon,
                    headingDeg = hdg
                )
            }
            val cruiseSec = dtSec - anchor.fastSnapDurationSec
            val (postSnapPose, _) = AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
                lat = anchor.fastSnapTargetLat,
                lon = anchor.fastSnapTargetLon,
                headingDeg = anchor.trueHeadingDeg,
                speedKnots = anchor.trueSpeedKnots,
                durationSec = cruiseSec,
                turnRateDegPerSec = anchor.turnRateDegPerSec,
                maxTurnAngleDeg = anchor.maxTurnAngleDeg,
                speedAccelKtPerSec = anchor.speedAccelKtPerSec,
                speedTargetBoundKt = anchor.speedTargetBoundKt,
                accelDurationSec = anchor.accelDurationSec
            )
            return postSnapPose
        }

        if (dtSec <= 0.0 || (anchor.guidedSpeedKnots < 1.0 && anchor.trueSpeedKnots < 1.0)) {
            return InterpolatedFlightPose(
                latitude = anchor.startLat,
                longitude = anchor.startLon,
                headingDeg = anchor.startVisualHeadingDeg
            )
        }

        val phase1Sec = min(dtSec, GUIDANCE_HORIZON_SEC)
        val (pose1, turnConsumed1) = AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
            lat = anchor.startLat,
            lon = anchor.startLon,
            headingDeg = anchor.guidedHeadingDeg,
            speedKnots = anchor.guidedSpeedKnots,
            durationSec = phase1Sec,
            turnRateDegPerSec = anchor.turnRateDegPerSec,
            maxTurnAngleDeg = anchor.maxTurnAngleDeg,
            speedAccelKtPerSec = anchor.speedAccelKtPerSec,
            speedTargetBoundKt = anchor.speedTargetBoundKt,
            accelDurationSec = anchor.accelDurationSec
        )

        val finalTrajPose = if (dtSec > GUIDANCE_HORIZON_SEC && anchor.trueSpeedKnots >= 1.0) {
            val phase2Sec = dtSec - GUIDANCE_HORIZON_SEC
            val crossTrackOffset = AvionicsTrajectoryIntegrator.wrapSignedDeg(
                (anchor.guidedHeadingDeg - anchor.trueHeadingDeg).toDouble()
            )
            val phase2StartHdg = AvionicsTrajectoryIntegrator.normalizeDegFloat(
                pose1.headingDeg.toDouble() - crossTrackOffset
            )
            val (pose2, _) = AvionicsTrajectoryIntegrator.advanceCurvedTrajectory(
                lat = pose1.latitude,
                lon = pose1.longitude,
                headingDeg = phase2StartHdg,
                speedKnots = anchor.trueSpeedKnots,
                durationSec = phase2Sec,
                turnRateDegPerSec = anchor.turnRateDegPerSec,
                maxTurnAngleDeg = anchor.maxTurnAngleDeg,
                speedAccelKtPerSec = anchor.speedAccelKtPerSec,
                speedTargetBoundKt = anchor.speedTargetBoundKt,
                accelDurationSec = anchor.accelDurationSec,
                initialTurnConsumedDeg = turnConsumed1,
                timeOffsetForAccelSec = GUIDANCE_HORIZON_SEC
            )
            pose2
        } else {
            val crossTrackOffset = AvionicsTrajectoryIntegrator.wrapSignedDeg(
                (anchor.guidedHeadingDeg - anchor.trueHeadingDeg).toDouble()
            )
            pose1.copy(
                headingDeg = AvionicsTrajectoryIntegrator.normalizeDegFloat(
                    pose1.headingDeg.toDouble() - crossTrackOffset
                )
            )
        }

        val initialHdgErr = AvionicsTrajectoryIntegrator.wrapSignedDeg(
            (anchor.startVisualHeadingDeg - anchor.trueHeadingDeg).toDouble()
        )
        val smoothHdg = AvionicsTrajectoryIntegrator.normalizeDegFloat(
            finalTrajPose.headingDeg.toDouble() + initialHdgErr * exp(-dtSec / HEADING_SMOOTH_TAU_SEC)
        )

        return InterpolatedFlightPose(
            latitude = finalTrajPose.latitude.coerceIn(-89.999, 89.999),
            longitude = FlightGeodesic.normalizeLongitude(finalTrajPose.longitude),
            headingDeg = smoothHdg
        )
    }
}
