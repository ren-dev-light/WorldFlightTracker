package com.ren.worldflighttracker.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.geo.SolarTerminator
import com.ren.worldflighttracker.domain.geo.WorldMapVectorData
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.ui.map.EarthMapStyle
import com.ren.worldflighttracker.ui.map.EarthNightTileManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Multi-mode Web Mercator Earth map renderer for [WorldRadarCanvas].
 *
 * Renders 4 watermark-free Earth & Space layers up to `Z18` airport-runway resolution:
 * - Instant offline night base texture (`0 ms` startup latency, with vector continent outline fallback)
 * - NASA Black Marble city lights / daily NOAA-21 VIIRS Nighttime Radiance (tinted warm starlight gold)
 * - Real-time solar-terminator day/night blending (`REALTIME_DAY_NIGHT`, default)
 * - High-resolution Esri `World_Imagery` (tinted sleek night-vision on the night hemisphere at `Z >= 9`)
 * - Transparent country, city, and boundary labels (`ESRI_PLACE_LABELS`)
 */
private val NoaaNightGoldColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.28f, 0f, 0f, 0f, 4f,
            0f, 1.02f, 0f, 0f, 8f,
            0f, 0f, 0.72f, 0f, 18f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

private val NightVisionSatelliteColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.34f, 0.08f, 0.04f, 0f, 4f,
            0.06f, 0.40f, 0.08f, 0f, 8f,
            0.08f, 0.14f, 0.56f, 0f, 16f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

internal fun DrawScope.drawMultiModeEarthMap(
    tileManager: EarthNightTileManager,
    mapStyle: EarthMapStyle,
    viewport: MapViewport,
    subsolar: GeoPoint,
    epochMillis: Long,
    w: Float,
    h: Float,
    worldPx: Float,
    fallbackStrokeColor: Color
) {
    val centerU = (viewport.centerLon + 180.0) / 360.0
    val clampedCenterLat = viewport.centerLat.coerceIn(-85.05112878, 85.05112878)
    val rad = Math.toRadians(clampedCenterLat)
    val centerV = (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) * 0.5
    val rawTileZ = floor(log2((worldPx / 256.0).coerceAtLeast(1.0))).toInt()

    // 1. Instant Bundled Night Base Texture (0ms latency)
    val nightBase = tileManager.baseNightEarthBitmap
    if (nightBase != null) {
        drawWebMercatorBaseTextureSafe(nightBase, centerU, centerV, w, h, worldPx)
    } else {
        val shifts = if (worldPx < w * 1.3f) listOf(-worldPx, 0f, worldPx) else listOf(0f)
        for (shiftX in shifts) {
            for (poly in WorldMapVectorData.landPolygons) {
                drawContinentPolygonFallback(poly, viewport, w, h, worldPx, shiftX, fallbackStrokeColor)
            }
        }
    }

    when (mapStyle) {
        EarthMapStyle.SPACE_CITY_LIGHTS -> {
            if (rawTileZ >= 4) {
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.NASA_CITY_LIGHTS,
                    z = rawTileZ.coerceIn(4, 8),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = 1.0f
                )
            }
            // Cross-fade into night-vision high-res satellite photography at z >= 8 (up to z = 18 airport runways)
            if (rawTileZ >= 8) {
                val crossfadeAlpha = ((rawTileZ - 7).toFloat() / 3.0f).coerceIn(0.32f, 0.88f)
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.ESRI_WORLD_IMAGERY,
                    z = rawTileZ.coerceIn(8, 18),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = crossfadeAlpha,
                    colorFilter = NightVisionSatelliteColorFilter
                )
            }
        }

        EarthMapStyle.NEAR_REALTIME_NOAA_NIGHT -> {
            // Daily updated NOAA-21 VIIRS Gap-Filled Nighttime Radiance (city lights + live offshore fishing fleets)
            if (rawTileZ >= 2) {
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.NOAA21_DAILY_NIGHT,
                    z = rawTileZ.coerceIn(2, 8),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = 0.96f,
                    colorFilter = NoaaNightGoldColorFilter
                )
            }
            if (rawTileZ >= 9) {
                val crossfadeAlpha = ((rawTileZ - 8).toFloat() / 3.0f).coerceIn(0.35f, 0.88f)
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.ESRI_WORLD_IMAGERY,
                    z = rawTileZ.coerceIn(9, 18),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = crossfadeAlpha,
                    colorFilter = NightVisionSatelliteColorFilter
                )
            }
        }

        EarthMapStyle.REALTIME_DAY_NIGHT -> {
            // Night side uses latest daily NOAA-21 VIIRS Nighttime Radiance (with bundled city-lights fallback underneath);
            // Day side overlays real-time sunlit Blue Marble & live World_Imagery.
            if (rawTileZ >= 1) {
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.NOAA21_DAILY_NIGHT,
                    z = rawTileZ.coerceIn(2, 8),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = 0.96f,
                    colorFilter = NoaaNightGoldColorFilter
                )
            }
            val sunlitBase = tileManager.getRealtimeSunlitEarthBitmap(epochMillis, subsolar)
            if (sunlitBase != null && rawTileZ <= 8) {
                drawWebMercatorBaseTextureSafe(sunlitBase, centerU, centerV, w, h, worldPx)
            }
            if (rawTileZ >= 5) {
                drawVisibleTileGrid(
                    tileManager = tileManager,
                    layer = EarthNightTileManager.TileLayer.ESRI_WORLD_IMAGERY,
                    z = rawTileZ.coerceIn(5, 18),
                    centerU = centerU,
                    centerV = centerV,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    alpha = 1.0f,
                    subsolarForDayNight = subsolar
                )
            }
        }

        EarthMapStyle.HIGH_RES_SATELLITE -> {
            val sunlitBase = tileManager.getRealtimeSunlitEarthBitmap(epochMillis, subsolar)
            if (sunlitBase != null && rawTileZ <= 3) {
                drawWebMercatorBaseTextureSafe(sunlitBase, centerU, centerV, w, h, worldPx, alpha = 0.6f)
            }
            drawVisibleTileGrid(
                tileManager = tileManager,
                layer = EarthNightTileManager.TileLayer.ESRI_WORLD_IMAGERY,
                z = rawTileZ.coerceIn(2, 18),
                centerU = centerU,
                centerV = centerV,
                w = w,
                h = h,
                worldPx = worldPx,
                alpha = 1.0f
            )
        }
    }

    // Watermark-free transparent Country, City & Place Labels (Esri World_Boundaries_and_Places)
    if (rawTileZ >= 3) {
        drawVisibleTileGrid(
            tileManager = tileManager,
            layer = EarthNightTileManager.TileLayer.ESRI_PLACE_LABELS,
            z = rawTileZ.coerceIn(3, 16),
            centerU = centerU,
            centerV = centerV,
            w = w,
            h = h,
            worldPx = worldPx,
            alpha = 0.90f
        )
    }
}

private fun DrawScope.drawWebMercatorBaseTextureSafe(
    bitmap: ImageBitmap,
    centerU: Double,
    centerV: Double,
    w: Float,
    h: Float,
    worldPx: Float,
    alpha: Float = 1f
) {
    if (worldPx <= 8192f) {
        val worldTop = (h * 0.5 - centerV * worldPx).roundToInt()
        val worldSizeInt = worldPx.roundToInt().coerceAtLeast(1)
        for (wrap in -1..1) {
            val worldLeft = (w * 0.5 + (-centerU + wrap) * worldPx).toFloat()
            if (worldLeft + worldPx < 0f || worldLeft > w) continue
            drawImage(
                image = bitmap,
                dstOffset = IntOffset(worldLeft.roundToInt(), worldTop),
                dstSize = IntSize(worldSizeInt, worldSizeInt),
                alpha = alpha,
                filterQuality = FilterQuality.Medium
            )
        }
    } else {
        // At deep zoom (worldPx up to 14,000,000 px), crop visible texels from baseBitmap to avoid GPU int overflow
        val uSpan = w.toDouble() / worldPx
        val vSpan = h.toDouble() / worldPx
        val u0 = (centerU - uSpan * 0.5).coerceIn(0.0, 0.9995)
        val u1 = (centerU + uSpan * 0.5).coerceIn(u0 + 0.0004, 1.0)
        val v0 = (centerV - vSpan * 0.5).coerceIn(0.0, 0.9995)
        val v1 = (centerV + vSpan * 0.5).coerceIn(v0 + 0.0004, 1.0)

        val srcX = (u0 * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val srcY = (v0 * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val srcW = ((u1 - u0) * bitmap.width).roundToInt().coerceIn(1, bitmap.width - srcX)
        val srcH = ((v1 - v0) * bitmap.height).roundToInt().coerceIn(1, bitmap.height - srcY)

        drawImage(
            image = bitmap,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
            alpha = alpha,
            filterQuality = FilterQuality.Low
        )
    }
}

private fun DrawScope.drawVisibleTileGrid(
    tileManager: EarthNightTileManager,
    layer: EarthNightTileManager.TileLayer,
    z: Int,
    centerU: Double,
    centerV: Double,
    w: Float,
    h: Float,
    worldPx: Float,
    alpha: Float,
    colorFilter: ColorFilter? = null,
    subsolarForDayNight: GeoPoint? = null
) {
    val n = 1 shl z
    val tileSpanPx = worldPx / n.toFloat()
    if (tileSpanPx < 32f) return

    val uMin = centerU - (w * 0.5) / worldPx
    val uMax = centerU + (w * 0.5) / worldPx
    val vMin = (centerV - (h * 0.5) / worldPx).coerceIn(0.0, 1.0)
    val vMax = (centerV + (h * 0.5) / worldPx).coerceIn(0.0, 1.0)

    val xStart = floor(uMin * n).toInt()
    val xEnd = floor(uMax * n).toInt()
    val yStart = floor(vMin * n).toInt().coerceIn(0, n - 1)
    val yEnd = floor(vMax * n).toInt().coerceIn(0, n - 1)

    if ((xEnd - xStart + 1) * (yEnd - yStart + 1) > 72) return

    for (ty in yStart..yEnd) {
        val dstTop = (h * 0.5 + (ty.toDouble() / n - centerV) * worldPx).roundToInt()
        val dstBottom = (h * 0.5 + ((ty + 1).toDouble() / n - centerV) * worldPx).roundToInt()
        val dstH = (dstBottom - dstTop).coerceAtLeast(1)

        val tileCenterLat = if (subsolarForDayNight != null) {
            val mercY = (ty + 0.5) / n.toDouble()
            Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * mercY))))
        } else 0.0

        for (tx in xStart..xEnd) {
            val dstLeft = (w * 0.5 + (tx.toDouble() / n - centerU) * worldPx).roundToInt()
            val dstRight = (w * 0.5 + ((tx + 1).toDouble() / n - centerU) * worldPx).roundToInt()
            val dstW = (dstRight - dstLeft).coerceAtLeast(1)

            var effectiveAlpha = alpha
            var effectiveFilter = colorFilter
            if (subsolarForDayNight != null) {
                val wrappedTx = ((tx % n) + n) % n
                val tileCenterLon = ((wrappedTx + 0.5) / n.toDouble()) * 360.0 - 180.0
                val dayFactor = SolarTerminator.smoothDaylightFactor(tileCenterLat, tileCenterLon, subsolarForDayNight)
                if (dayFactor >= 0.15f) {
                    effectiveAlpha = dayFactor.coerceIn(0.25f, 1.0f)
                    effectiveFilter = null
                } else if (z >= 9) {
                    // On the night side at deep airport/runway zoom, render dark night-vision runway imagery
                    effectiveAlpha = 0.78f
                    effectiveFilter = NightVisionSatelliteColorFilter
                } else {
                    continue
                }
            }

            val tileBmp = tileManager.getOrRequestTile(layer, z, tx, ty)
            if (tileBmp != null) {
                drawImage(
                    image = tileBmp,
                    dstOffset = IntOffset(dstLeft, dstTop),
                    dstSize = IntSize(dstW, dstH),
                    alpha = effectiveAlpha,
                    colorFilter = effectiveFilter,
                    filterQuality = FilterQuality.Medium
                )
            } else if (layer != EarthNightTileManager.TileLayer.ESRI_PLACE_LABELS) {
                val ancestor = tileManager.findBestCachedAncestor(layer, z, tx, ty)
                if (ancestor != null) {
                    val (ancBmp, ancZ, ancXY) = ancestor
                    val shift = z - ancZ
                    val scale = 1 shl shift
                    val wrappedTx = ((tx % n) + n) % n
                    val subX = wrappedTx - (ancXY.first shl shift)
                    val subY = ty - (ancXY.second shl shift)
                    val srcW = (ancBmp.width / scale).coerceAtLeast(1)
                    val srcH = (ancBmp.height / scale).coerceAtLeast(1)
                    drawImage(
                        image = ancBmp,
                        srcOffset = IntOffset((subX * srcW).coerceAtLeast(0), (subY * srcH).coerceAtLeast(0)),
                        srcSize = IntSize(srcW, srcH),
                        dstOffset = IntOffset(dstLeft, dstTop),
                        dstSize = IntSize(dstW, dstH),
                        alpha = effectiveAlpha,
                        colorFilter = effectiveFilter,
                        filterQuality = FilterQuality.Medium
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawContinentPolygonFallback(
    points: List<GeoPoint>,
    viewport: MapViewport,
    w: Float,
    h: Float,
    worldPx: Float,
    shiftX: Float,
    strokeColor: Color
) {
    if (points.size < 3 || worldPx <= 1f) return
    val path = Path()
    val firstPt = points.first()
    val (firstSxRaw, firstSy) = FlightGeodesic.latLonToScreenOffset(firstPt.latitude, firstPt.longitude, viewport, w, h)
    var prevUnwrappedLon = firstPt.longitude
    var prevX = firstSxRaw + shiftX
    path.moveTo(prevX, firstSy)

    for (idx in 1 until points.size) {
        val pt = points[idx]
        var lon = pt.longitude
        while (lon - prevUnwrappedLon > 180.0) lon -= 360.0
        while (prevUnwrappedLon - lon > 180.0) lon += 360.0
        val dxPx = ((lon - prevUnwrappedLon) / 360.0 * worldPx).toFloat()
        val sx = prevX + dxPx
        val (_, sy) = FlightGeodesic.latLonToScreenOffset(pt.latitude, pt.longitude, viewport, w, h)
        path.lineTo(sx, sy)
        prevUnwrappedLon = lon
        prevX = sx
    }
    drawPath(path = path, color = strokeColor, style = Stroke(width = 1.1f))
}

/**
 * Draws a world-coordinate geographic polyline (`List<GeoPoint>`) cleanly across the Web Mercator
 * viewport while automatically breaking antimeridian wrap jumps (`> 0.45 * worldPx`).
 */
internal fun DrawScope.drawGeoPolyline(
    points: List<GeoPoint>,
    viewport: MapViewport,
    w: Float,
    h: Float,
    worldPx: Float,
    color: Color,
    strokeWidthPx: Float,
    pathEffect: PathEffect?
) {
    if (points.size < 2) return
    val path = Path()
    var started = false
    var prevX = 0f
    for (pt in points) {
        val (sx, sy) = FlightGeodesic.latLonToScreenOffset(pt.latitude, pt.longitude, viewport, w, h)
        if (!started) {
            path.moveTo(sx, sy)
            prevX = sx
            started = true
        } else {
            if (abs(sx - prevX) > worldPx * 0.45f) {
                path.moveTo(sx, sy)
            } else {
                path.lineTo(sx, sy)
            }
            prevX = sx
        }
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = pathEffect
        )
    )
}
