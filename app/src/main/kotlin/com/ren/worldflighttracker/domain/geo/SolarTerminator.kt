package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.domain.model.GeoPoint
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Astronomical solar position & day/night terminator calculator for Real-Time Day & Night Earth rendering.
 */
object SolarTerminator {

    fun computeSubsolarPoint(epochMillis: Long): GeoPoint {
        val jd = epochMillis.toDouble() / 86_400_000.0 + 2440587.5
        val n = jd - 2451545.0

        val meanLonDeg = ((280.460 + 0.9856474 * n) % 360.0 + 360.0) % 360.0
        val meanAnomalyRad = Math.toRadians(((357.528 + 0.9856003 * n) % 360.0 + 360.0) % 360.0)

        val eclipticLonDeg = meanLonDeg + 1.915 * sin(meanAnomalyRad) + 0.020 * sin(2.0 * meanAnomalyRad)
        val eclipticLonRad = Math.toRadians(eclipticLonDeg)
        val obliquityRad = Math.toRadians(23.439 - 0.0000004 * n)

        val declinationRad = asin((sin(obliquityRad) * sin(eclipticLonRad)).coerceIn(-1.0, 1.0))
        val rightAscensionDeg = Math.toDegrees(
            atan2(cos(obliquityRad) * sin(eclipticLonRad), cos(eclipticLonRad))
        )

        val gmstDeg = ((280.46061837 + 360.98564736629 * n) % 360.0 + 360.0) % 360.0
        val subsolarLon = FlightGeodesic.normalizeLongitude(rightAscensionDeg - gmstDeg)
        val subsolarLat = Math.toDegrees(declinationRad).coerceIn(-23.45, 23.45)

        return GeoPoint(latitude = subsolarLat, longitude = subsolarLon)
    }

    fun solarElevationDeg(lat: Double, lon: Double, subsolar: GeoPoint): Double {
        val phi = Math.toRadians(lat)
        val dec = Math.toRadians(subsolar.latitude)
        val hourAngle = Math.toRadians(FlightGeodesic.wrapLongitudeDelta(lon - subsolar.longitude))
        val sinElev = (sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(hourAngle)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(asin(sinElev))
    }

    /**
     * Smooth Hermite daylight weight in [0.0 (deep night -> show city lights), 1.0 (full daylight)].
     */
    fun smoothDaylightFactor(lat: Double, lon: Double, subsolar: GeoPoint): Float {
        val elev = solarElevationDeg(lat, lon, subsolar)
        val t = ((elev + 7.0) / 13.0).coerceIn(0.0, 1.0).toFloat()
        return t * t * (3f - 2f * t)
    }

    /**
     * Computes the sunrise/sunset terminator curve (solar elevation = 0°) across -180°..+180° longitude.
     */
    fun computeTerminatorPolyline(subsolar: GeoPoint, steps: Int = 144): List<GeoPoint> {
        val safeSteps = steps.coerceIn(12, 720)
        val safeLat = if (subsolar.latitude.isFinite()) subsolar.latitude.coerceIn(-23.5, 23.5) else 0.0
        val safeLon = if (subsolar.longitude.isFinite()) subsolar.longitude else 0.0
        val decRad = Math.toRadians(safeLat)
        val rawTan = tan(decRad)
        val tanDec = if (kotlin.math.abs(rawTan) < 1e-4) {
            if (rawTan < 0.0) -1e-4 else 1e-4
        } else {
            rawTan
        }
        val points = ArrayList<GeoPoint>(safeSteps + 1)
        for (i in 0..safeSteps) {
            val lon = -180.0 + (360.0 * i.toDouble() / safeSteps.toDouble())
            val haRad = Math.toRadians(FlightGeodesic.wrapLongitudeDelta(lon - safeLon))
            val latRad = atan(-cos(haRad) / tanDec)
            val lat = Math.toDegrees(latRad).coerceIn(-84.5, 84.5)
            points.add(GeoPoint(lat, lon))
        }
        return points
    }
}
