package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.PartitionedFlightTrack
import com.ren.worldflighttracker.domain.model.TrackPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class MapViewport(
    val centerLat: Double = 28.0,
    val centerLon: Double = 135.0,
    val zoom: Float = 1.65f
)

/**
 * Spherical Great-Circle geodesy and exact Web Mercator (`EPSG:3857`) screen projection math.
 *
 * Provides distance, forward azimuth, spherical Slerp interpolation, antimeridian-safe wrapping,
 * and focal-point-anchored zoom/pan (`0.0 px` Mercator drift under cursor or 2-finger pinch centroid).
 */
object FlightGeodesic {
    private const val EARTH_RADIUS_NM = 3440.065
    private const val WEB_MERCATOR_MAX_LAT = 85.05112878

    const val MIN_ZOOM = 0.85f
    const val MAX_ZOOM = 16384.0f

    fun normalizeLongitude(lon: Double): Double {
        var result = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (result == -180.0 && lon > 0) result = 180.0
        return result
    }

    fun wrapLongitudeDelta(deltaLon: Double): Double {
        var d = deltaLon % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return d
    }

    fun haversineNm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(wrapLongitudeDelta(lon2 - lon1))
        val a = sin(dPhi / 2.0) * sin(dPhi / 2.0) +
            cos(phi1) * cos(phi2) * sin(dLambda / 2.0) * sin(dLambda / 2.0)
        val c = 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_NM * c
    }

    fun initialBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(wrapLongitudeDelta(lon2 - lon1))
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun angularHeadingDifference(deg1: Double, deg2: Double): Double {
        val diff = abs(deg1 - deg2) % 360.0
        return if (diff > 180.0) 360.0 - diff else diff
    }

    fun projectPointByHeading(lat: Double, lon: Double, headingDeg: Float, distanceNm: Double): GeoPoint {
        if (!lat.isFinite() || !lon.isFinite() || !headingDeg.isFinite() || !distanceNm.isFinite()) {
            return GeoPoint(0.0, 0.0)
        }
        val angularDist = distanceNm / EARTH_RADIUS_NM
        val bearing = Math.toRadians(headingDeg.toDouble())
        val phi1 = Math.toRadians(lat.coerceIn(-89.999, 89.999))
        val lambda1 = Math.toRadians(lon)

        val sinPhi2 = sin(phi1) * cos(angularDist) + cos(phi1) * sin(angularDist) * cos(bearing)
        val phi2 = asin(sinPhi2.coerceIn(-1.0, 1.0))
        val y = sin(bearing) * sin(angularDist) * cos(phi1)
        val x = cos(angularDist) - sin(phi1) * sin(phi2)
        val lambda2 = lambda1 + atan2(y, x)

        return GeoPoint(
            latitude = Math.toDegrees(phi2).coerceIn(-89.999, 89.999),
            longitude = normalizeLongitude(Math.toDegrees(lambda2))
        )
    }

    /**
     * Advances ([lat], [lon]) along a spherical Great Circle by [distanceNm] starting at [headingDeg],
     * returning both the destination coordinate and the updated forward azimuth (accounting for
     * meridian convergence at high latitudes).
     */
    fun advanceGreatCirclePose(
        lat: Double,
        lon: Double,
        headingDeg: Float,
        distanceNm: Double
    ): InterpolatedFlightPose {
        val safeHdg = if (headingDeg.isFinite()) ((headingDeg % 360f) + 360f) % 360f else 0f
        if (!lat.isFinite() || !lon.isFinite() || !distanceNm.isFinite()) {
            return InterpolatedFlightPose(0.0, 0.0, safeHdg)
        }
        if (distanceNm <= 1e-6) {
            return InterpolatedFlightPose(lat.coerceIn(-89.999, 89.999), normalizeLongitude(lon), safeHdg)
        }
        val angularDist = distanceNm / EARTH_RADIUS_NM
        val bearing = Math.toRadians(safeHdg.toDouble())
        val phi1 = Math.toRadians(lat.coerceIn(-89.999, 89.999))
        val lambda1 = Math.toRadians(lon)

        val sinPhi1 = sin(phi1)
        val cosPhi1 = cos(phi1)
        val sinDist = sin(angularDist)
        val cosDist = cos(angularDist)
        val sinBrg = sin(bearing)
        val cosBrg = cos(bearing)

        val sinPhi2 = (sinPhi1 * cosDist + cosPhi1 * sinDist * cosBrg).coerceIn(-1.0, 1.0)
        val phi2 = asin(sinPhi2)
        val y = sinBrg * sinDist * cosPhi1
        val x = cosDist - sinPhi1 * sinPhi2
        val lambda2 = lambda1 + atan2(y, x)

        val fwdY = sinBrg * cosPhi1
        val fwdX = -sinPhi1 * sinDist + cosPhi1 * cosDist * cosBrg
        val finalHeading = ((Math.toDegrees(atan2(fwdY, fwdX)) % 360.0) + 360.0) % 360.0

        return InterpolatedFlightPose(
            latitude = Math.toDegrees(phi2).coerceIn(-89.999, 89.999),
            longitude = normalizeLongitude(Math.toDegrees(lambda2)),
            headingDeg = finalHeading.toFloat()
        )
    }

    internal fun computeRawGreatCirclePoints(
        start: GeoPoint,
        end: GeoPoint,
        steps: Int = 48
    ): List<GeoPoint> {
        if (!start.latitude.isFinite() || !start.longitude.isFinite() ||
            !end.latitude.isFinite() || !end.longitude.isFinite()
        ) {
            return emptyList()
        }
        val safeSteps = steps.coerceIn(4, 160)
        val lat1 = Math.toRadians(start.latitude.coerceIn(-89.999, 89.999))
        val lon1 = Math.toRadians(start.longitude)
        val lat2 = Math.toRadians(end.latitude.coerceIn(-89.999, 89.999))
        val lon2 = Math.toRadians(end.longitude)

        val x1 = cos(lat1) * cos(lon1)
        val y1 = cos(lat1) * sin(lon1)
        val z1 = sin(lat1)

        val x2 = cos(lat2) * cos(lon2)
        val y2 = cos(lat2) * sin(lon2)
        val z2 = sin(lat2)

        val dot = (x1 * x2 + y1 * y2 + z1 * z2).coerceIn(-1.0, 1.0)
        val omega = acos(dot)
        val sinOmega = sin(omega)

        // Orthogonal unit vector used only when endpoints are antipodal (dot < 0 and sin(omega) ~ 0)
        val eqLen = hypot(x1, y1)
        val (antiUx, antiUy, antiUz) = if (eqLen > 1e-6) {
            Triple(-y1 / eqLen, x1 / eqLen, 0.0)
        } else {
            Triple(1.0, 0.0, 0.0)
        }

        val rawPoints = ArrayList<GeoPoint>(safeSteps + 1)
        for (i in 0..safeSteps) {
            val t = i.toDouble() / safeSteps.toDouble()
            val (x, y, z) = when {
                abs(sinOmega) < 1e-6 && dot >= 0.0 -> {
                    Triple(
                        x1 + (x2 - x1) * t,
                        y1 + (y2 - y1) * t,
                        z1 + (z2 - z1) * t
                    )
                }
                abs(sinOmega) < 1e-6 -> {
                    val angle = t * PI
                    val c = cos(angle)
                    val s = sin(angle)
                    Triple(
                        c * x1 + s * antiUx,
                        c * y1 + s * antiUy,
                        c * z1 + s * antiUz
                    )
                }
                else -> {
                    val a = sin((1.0 - t) * omega) / sinOmega
                    val b = sin(t * omega) / sinOmega
                    Triple(
                        a * x1 + b * x2,
                        a * y1 + b * y2,
                        a * z1 + b * z2
                    )
                }
            }
            val lat = Math.toDegrees(atan2(z, hypot(x, y))).coerceIn(-89.999, 89.999)
            val lon = normalizeLongitude(Math.toDegrees(atan2(y, x)))
            rawPoints.add(GeoPoint(lat, lon))
        }
        return rawPoints
    }

    fun computeGreatCircleSegments(
        start: GeoPoint,
        end: GeoPoint,
        steps: Int = 48
    ): List<List<GeoPoint>> =
        PlannedAndTraveledRouteSolver.splitGeoPointsAcrossAntimeridian(
            computeRawGreatCirclePoints(start, end, steps)
        )

    fun computePlannedRouteSegments(
        flight: FlightState,
        destination: AirportHub?,
        steps: Int = 48,
        landingWindDirDeg: Int? = null
    ): List<List<GeoPoint>> =
        PlannedAndTraveledRouteSolver.computePlannedRouteSegments(flight, destination, steps, landingWindDirDeg)

    fun mergeTraveledTrack(
        historical: List<TrackPoint>,
        currentFlight: FlightState
    ): List<TrackPoint> =
        PlannedAndTraveledRouteSolver.mergeTraveledTrack(historical, currentFlight)

    fun densifyMeasuredTrackWithHermiteCurves(
        points: List<TrackPoint>,
        isHelicopter: Boolean = false
    ): List<GeoPoint> =
        PlannedAndTraveledRouteSolver.densifyMeasuredTrackWithHermiteCurves(points, isHelicopter)

    fun splitTrackAcrossAntimeridian(
        points: List<TrackPoint>,
        isHelicopter: Boolean = false
    ): List<List<GeoPoint>> =
        PlannedAndTraveledRouteSolver.splitTrackAcrossAntimeridian(points, isHelicopter)

    fun partitionTraveledTrackLegs(
        historical: List<TrackPoint>,
        currentFlight: FlightState
    ): PartitionedFlightTrack =
        PlannedAndTraveledRouteSolver.partitionTraveledTrackLegs(historical, currentFlight)

    fun splitPriorLegTracksAcrossAntimeridian(
        priorLegTracks: List<List<TrackPoint>>,
        isHelicopter: Boolean = false
    ): List<List<GeoPoint>> =
        priorLegTracks.flatMap { leg ->
            PlannedAndTraveledRouteSolver.splitTrackAcrossAntimeridian(leg, isHelicopter)
        }

    fun splitPointsAcrossAntimeridian(points: List<GeoPoint>): List<List<GeoPoint>> =
        PlannedAndTraveledRouteSolver.splitGeoPointsAcrossAntimeridian(points)

    fun connectAuthoritativeTrackToPose(
        segments: List<List<GeoPoint>>,
        pose: InterpolatedFlightPose,
        groundSpeedKnots: Int = 250
    ): List<List<GeoPoint>> =
        PlannedAndTraveledRouteSolver.connectAuthoritativeTrackToPose(segments, pose, groundSpeedKnots)

    private fun mercatorNormalizedY(lat: Double): Double {
        val clamped = lat.coerceIn(-WEB_MERCATOR_MAX_LAT, WEB_MERCATOR_MAX_LAT)
        val rad = Math.toRadians(clamped)
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) * 0.5
    }

    private fun worldSizePx(viewport: MapViewport, canvasWidthPx: Float, canvasHeightPx: Float): Double {
        val safeW = if (canvasWidthPx.isFinite()) canvasWidthPx.coerceAtLeast(1f) else 1f
        val safeH = if (canvasHeightPx.isFinite()) canvasHeightPx.coerceAtLeast(1f) else 1f
        val safeZoom = if (viewport.zoom.isFinite()) viewport.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else 1.65f
        val base = min(safeW, safeH).toDouble()
        return base * safeZoom.toDouble()
    }

    fun latLonToScreenOffset(
        lat: Double,
        lon: Double,
        viewport: MapViewport,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): Pair<Float, Float> {
        val safeW = if (canvasWidthPx.isFinite()) canvasWidthPx.coerceAtLeast(1f) else 1f
        val safeH = if (canvasHeightPx.isFinite()) canvasHeightPx.coerceAtLeast(1f) else 1f
        if (!lat.isFinite() || !lon.isFinite() || !viewport.centerLat.isFinite() || !viewport.centerLon.isFinite()) {
            return (safeW * 0.5f) to (safeH * 0.5f)
        }
        val worldSize = worldSizePx(viewport, safeW, safeH)
        val deltaLon = wrapLongitudeDelta(lon - viewport.centerLon)
        val x = safeW * 0.5f + ((deltaLon / 360.0) * worldSize).toFloat()
        val y = safeH * 0.5f +
            ((mercatorNormalizedY(lat) - mercatorNormalizedY(viewport.centerLat)) * worldSize).toFloat()
        return x to y
    }

    private fun mercatorYToLatitude(mercY: Double): Double {
        val clamped = mercY.coerceIn(0.000001, 0.999999)
        val n = PI * (1.0 - 2.0 * clamped)
        return Math.toDegrees(atan(sinh(n))).coerceIn(-WEB_MERCATOR_MAX_LAT, WEB_MERCATOR_MAX_LAT)
    }

    fun screenOffsetToLatLon(
        xPx: Float,
        yPx: Float,
        viewport: MapViewport,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): GeoPoint {
        val safeW = if (canvasWidthPx.isFinite()) canvasWidthPx.coerceAtLeast(1f) else 1f
        val safeH = if (canvasHeightPx.isFinite()) canvasHeightPx.coerceAtLeast(1f) else 1f
        if (!xPx.isFinite() || !yPx.isFinite() || !viewport.centerLat.isFinite() || !viewport.centerLon.isFinite()) {
            return GeoPoint(
                viewport.centerLat.takeIf { it.isFinite() } ?: 0.0,
                viewport.centerLon.takeIf { it.isFinite() } ?: 0.0
            )
        }
        val worldSize = worldSizePx(viewport, safeW, safeH)
        val deltaLon = ((xPx - safeW * 0.5f).toDouble() / worldSize) * 360.0
        val lon = normalizeLongitude(viewport.centerLon + deltaLon)

        val centerMercY = mercatorNormalizedY(viewport.centerLat)
        val targetMercY = (centerMercY + (yPx - safeH * 0.5f).toDouble() / worldSize)
            .coerceIn(0.001, 0.999)
        val lat = mercatorYToLatitude(targetMercY)
        return GeoPoint(lat, lon)
    }

    /**
     * Computes a new [MapViewport] at [targetZoom] keeping the geographic coordinate beneath
     * ([anchorXPx], [anchorYPx]) pinned to ([targetXPx], [targetYPx]) with zero Mercator drift.
     */
    fun zoomAndPanAnchored(
        viewport: MapViewport,
        targetZoom: Float,
        anchorXPx: Float,
        anchorYPx: Float,
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        targetXPx: Float = anchorXPx,
        targetYPx: Float = anchorYPx,
        minZoom: Float = MIN_ZOOM,
        maxZoom: Float = MAX_ZOOM
    ): MapViewport {
        if (!targetZoom.isFinite() || !anchorXPx.isFinite() || !anchorYPx.isFinite() ||
            !targetXPx.isFinite() || !targetYPx.isFinite() ||
            !canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() ||
            !viewport.centerLat.isFinite() || !viewport.centerLon.isFinite() || !viewport.zoom.isFinite()
        ) {
            return viewport
        }
        val w = canvasWidthPx.coerceAtLeast(1f)
        val h = canvasHeightPx.coerceAtLeast(1f)
        val safeMinZoom = if (minZoom.isFinite()) minZoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else MIN_ZOOM
        val safeMaxZoom = if (maxZoom.isFinite()) maxZoom.coerceIn(safeMinZoom, MAX_ZOOM) else MAX_ZOOM
        val clampedNextZoom = targetZoom.coerceIn(safeMinZoom, safeMaxZoom)

        val oldWorldSize = worldSizePx(viewport, w, h)
        val anchorDeltaLon = ((anchorXPx - w * 0.5f).toDouble() / oldWorldSize) * 360.0
        val anchorLon = normalizeLongitude(viewport.centerLon + anchorDeltaLon)
        val oldCenterMercY = mercatorNormalizedY(viewport.centerLat)
        val anchorMercY = oldCenterMercY + (anchorYPx - h * 0.5f).toDouble() / oldWorldSize

        val newWorldSize = min(w, h).toDouble() * clampedNextZoom.toDouble()
        val newCenterLon = normalizeLongitude(
            anchorLon - ((targetXPx - w * 0.5f).toDouble() / newWorldSize) * 360.0
        )

        val minCenterMercY = mercatorNormalizedY(84.5)
        val maxCenterMercY = mercatorNormalizedY(-84.5)
        val newCenterMercY = (anchorMercY - (targetYPx - h * 0.5f).toDouble() / newWorldSize)
            .coerceIn(minCenterMercY, maxCenterMercY)
        val newCenterLat = mercatorYToLatitude(newCenterMercY).coerceIn(-84.5, 84.5)

        return MapViewport(
            centerLat = newCenterLat,
            centerLon = newCenterLon,
            zoom = clampedNextZoom
        )
    }

    fun findNearestFlightAtTap(
        tapXPx: Float,
        tapYPx: Float,
        flights: List<FlightState>,
        viewport: MapViewport,
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        maxHitRadiusPx: Float
    ): FlightState? {
        var bestFlight: FlightState? = null
        var bestDistSq = maxHitRadiusPx * maxHitRadiusPx
        for (flight in flights) {
            val (fx, fy) = latLonToScreenOffset(
                flight.latitude,
                flight.longitude,
                viewport,
                canvasWidthPx,
                canvasHeightPx
            )
            val dx = fx - tapXPx
            val dy = fy - tapYPx
            val distSq = dx * dx + dy * dy
            if (distSq <= bestDistSq) {
                bestDistSq = distSq
                bestFlight = flight
            }
        }
        return bestFlight
    }
}
