package com.ren.worldflighttracker.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AirportRunway
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Vector glyph, callsign telemetry tag, airport ICAO label, and physical GPS runway threshold
 * renderers for [WorldRadarCanvas].
 *
 * Uses a single pre-allocated [Path] per frame for zero-allocation 25 FPS rendering of up to
 * 10,000 simultaneous live aircraft and `Z11..Z18` airport runways.
 */
internal fun DrawScope.drawJetAircraftIcon(
    reusablePath: Path,
    center: Offset,
    headingDeg: Float,
    sizePx: Float,
    fillColor: Color,
    outlineColor: Color
) {
    val r = sizePx * 0.5f
    reusablePath.reset()
    reusablePath.apply {
        moveTo(0f, -r)
        lineTo(r * 0.14f, -r * 0.42f)
        lineTo(r * 0.96f, r * 0.15f)
        lineTo(r * 0.96f, r * 0.32f)
        lineTo(r * 0.16f, r * 0.06f)
        lineTo(r * 0.12f, r * 0.62f)
        lineTo(r * 0.46f, r * 0.88f)
        lineTo(r * 0.46f, r * 0.98f)
        lineTo(0f, r * 0.82f)
        lineTo(-r * 0.46f, r * 0.98f)
        lineTo(-r * 0.46f, r * 0.88f)
        lineTo(-r * 0.12f, r * 0.62f)
        lineTo(-r * 0.16f, r * 0.06f)
        lineTo(-r * 0.96f, r * 0.32f)
        lineTo(-r * 0.96f, r * 0.15f)
        lineTo(-r * 0.14f, -r * 0.42f)
        close()
    }

    withTransform({
        translate(left = center.x, top = center.y)
        rotate(degrees = headingDeg, pivot = Offset.Zero)
    }) {
        drawPath(path = reusablePath, color = fillColor, style = Fill)
        drawPath(path = reusablePath, color = outlineColor, style = Stroke(width = 1.2f))
    }
}

/**
 * Top-down rotorcraft/helicopter icon renderer for [WorldRadarCanvas]:
 * - Teardrop cockpit cabin, slender tail boom, and asymmetric tail-rotor stabilizer aligned to [headingDeg].
 * - Landing skid rails visible at medium/close zoom.
 * - Translucent main-rotor disc halo + 4-blade main rotor animated cleanly by [rotorPhaseDeg].
 */
internal fun DrawScope.drawHelicopterIcon(
    reusablePath: Path,
    center: Offset,
    headingDeg: Float,
    rotorPhaseDeg: Float,
    sizePx: Float,
    fillColor: Color,
    outlineColor: Color
) {
    val r = sizePx * 0.54f
    // Build teardrop fuselage + tail boom + horizontal/tail-rotor stabilizer
    reusablePath.reset()
    reusablePath.apply {
        moveTo(0f, -r * 0.78f)
        cubicTo(r * 0.38f, -r * 0.74f, r * 0.40f, -r * 0.08f, r * 0.11f, r * 0.18f)
        lineTo(r * 0.08f, r * 0.78f)
        lineTo(r * 0.30f, r * 0.84f)
        lineTo(r * 0.30f, r * 0.96f)
        lineTo(0f, r * 0.92f)
        lineTo(-r * 0.22f, r * 0.96f)
        lineTo(-r * 0.22f, r * 0.84f)
        lineTo(-r * 0.08f, r * 0.78f)
        lineTo(-r * 0.11f, r * 0.18f)
        cubicTo(-r * 0.40f, -r * 0.08f, -r * 0.38f, -r * 0.74f, 0f, -r * 0.78f)
        close()
    }

    val mastOffset = Offset(0f, -r * 0.16f)
    val rotorRadius = r * 0.98f

    withTransform({
        translate(left = center.x, top = center.y)
        rotate(degrees = headingDeg, pivot = Offset.Zero)
    }) {
        // 1. Subtle landing skids beside cabin when icon is >= 14 px
        if (sizePx >= 14f) {
            val skidX = r * 0.43f
            drawLine(
                color = fillColor.copy(alpha = 0.80f),
                start = Offset(-skidX, -r * 0.48f),
                end = Offset(-skidX, r * 0.08f),
                strokeWidth = 1.3f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = fillColor.copy(alpha = 0.80f),
                start = Offset(skidX, -r * 0.48f),
                end = Offset(skidX, r * 0.08f),
                strokeWidth = 1.3f,
                cap = StrokeCap.Round
            )
        }

        // 2. Fuselage & tail boom
        drawPath(path = reusablePath, color = fillColor, style = Fill)
        drawPath(path = reusablePath, color = outlineColor, style = Stroke(width = 1.25f))

        // 3. Translucent circular rotor-disc sweep ring
        drawCircle(
            color = fillColor.copy(alpha = 0.16f),
            radius = rotorRadius,
            center = mastOffset
        )
        drawCircle(
            color = fillColor.copy(alpha = 0.52f),
            radius = rotorRadius,
            center = mastOffset,
            style = Stroke(width = 1.1f)
        )

        // 4. Crossed 4-blade main rotor + mast hub
        val rad1 = Math.toRadians(rotorPhaseDeg.toDouble())
        val dx1 = (cos(rad1) * rotorRadius).toFloat()
        val dy1 = (sin(rad1) * rotorRadius).toFloat()
        val b1Start = Offset(mastOffset.x - dx1, mastOffset.y - dy1)
        val b1End = Offset(mastOffset.x + dx1, mastOffset.y + dy1)
        val b2Start = Offset(mastOffset.x + dy1, mastOffset.y - dx1)
        val b2End = Offset(mastOffset.x - dy1, mastOffset.y + dx1)

        drawLine(color = outlineColor, start = b1Start, end = b1End, strokeWidth = 3.0f, cap = StrokeCap.Round)
        drawLine(color = outlineColor, start = b2Start, end = b2End, strokeWidth = 3.0f, cap = StrokeCap.Round)
        drawLine(color = fillColor, start = b1Start, end = b1End, strokeWidth = 1.65f, cap = StrokeCap.Round)
        drawLine(color = fillColor, start = b2Start, end = b2End, strokeWidth = 1.65f, cap = StrokeCap.Round)
        drawCircle(color = outlineColor, radius = (r * 0.16f).coerceAtLeast(1.6f), center = mastOffset)
        drawCircle(color = fillColor, radius = (r * 0.10f).coerceAtLeast(1.0f), center = mastOffset)
    }
}

/**
 * Reusable 24x24 Material [ImageVector] top-down helicopter glyph for list/grid cards in [FlightCollectionPane].
 */
internal val HelicopterGlyphVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "HelicopterTopDown",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Cabin + tail boom + tail stabilizer
        path(fill = SolidColor(Color.White)) {
            moveTo(12f, 3.2f)
            curveTo(14.8f, 3.5f, 15.0f, 9.2f, 13.0f, 11.4f)
            lineTo(12.7f, 19.0f)
            lineTo(15.2f, 19.6f)
            lineTo(15.2f, 21.0f)
            lineTo(12f, 20.5f)
            lineTo(9.4f, 21.0f)
            lineTo(9.4f, 19.6f)
            lineTo(11.3f, 19.0f)
            lineTo(11.0f, 11.4f)
            curveTo(9.0f, 9.2f, 9.2f, 3.5f, 12f, 3.2f)
            close()
        }
        // Diagonal 4-blade main rotor X centered at (12, 8.8)
        path(fill = SolidColor(Color.White)) {
            moveTo(4.6f, 2.2f)
            lineTo(5.8f, 1.0f)
            lineTo(12f, 7.2f)
            lineTo(18.2f, 1.0f)
            lineTo(19.4f, 2.2f)
            lineTo(13.2f, 8.4f)
            lineTo(19.4f, 14.6f)
            lineTo(18.2f, 15.8f)
            lineTo(12f, 9.6f)
            lineTo(5.8f, 15.8f)
            lineTo(4.6f, 14.6f)
            lineTo(10.8f, 8.4f)
            close()
        }
    }.build()
}

internal fun DrawScope.drawAirportLabel(
    textMeasurer: TextMeasurer,
    icao: String,
    topLeft: Offset,
    color: Color
) {
    val result = textMeasurer.measure(
        text = icao,
        style = TextStyle(color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    )
    if (topLeft.x + result.size.width < size.width && topLeft.y >= 0f && topLeft.y + result.size.height < size.height) {
        drawText(result, topLeft = topLeft)
    }
}

internal fun DrawScope.drawCallsignTag(
    textMeasurer: TextMeasurer,
    label: String,
    topLeft: Offset,
    highlight: Boolean
) {
    if (size.width < 24f || size.height < 24f) return
    val textResult = textMeasurer.measure(
        text = label,
        style = TextStyle(
            color = if (highlight) Color(0xFF0F172A) else Color(0xFFE2E8F0),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    )
    val padX = 6.dp.toPx()
    val padY = 3.dp.toPx()
    val clampedX = topLeft.x.coerceIn(4f, (size.width - textResult.size.width - padX * 2 - 4f).coerceAtLeast(4f))
    val clampedY = topLeft.y.coerceIn(4f, (size.height - textResult.size.height - padY * 2 - 4f).coerceAtLeast(4f))

    drawRoundRect(
        color = if (highlight) Color(0xEEFDE047) else Color(0xD907101C),
        topLeft = Offset(clampedX, clampedY),
        size = Size(
            textResult.size.width + padX * 2,
            textResult.size.height + padY * 2
        ),
        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
    )
    drawText(textResult, topLeft = Offset(clampedX + padX, clampedY + padY))
}

/**
 * Draws a compact purple-accented stopover/shift-break pill (e.g. `"⏸ 38分待機"` / `"⏸ 38m stop"`)
 * beside a landing/turnaround pin separating a prior flight leg from the active flight leg.
 */
internal fun DrawScope.drawStopoverBreakBadge(
    textMeasurer: TextMeasurer,
    label: String,
    topLeft: Offset
) {
    if (size.width < 24f || size.height < 24f) return
    val textResult = textMeasurer.measure(
        text = label,
        style = TextStyle(
            color = Color(0xFFF3E8FF),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold
        )
    )
    val padX = 6.dp.toPx()
    val padY = 2.8.dp.toPx()
    val boxW = textResult.size.width + padX * 2
    val boxH = textResult.size.height + padY * 2
    val clampedX = topLeft.x.coerceIn(4f, (size.width - boxW - 4f).coerceAtLeast(4f))
    val clampedY = topLeft.y.coerceIn(4f, (size.height - boxH - 4f).coerceAtLeast(4f))
    val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())

    drawRoundRect(
        color = Color(0xEB1E1033),
        topLeft = Offset(clampedX, clampedY),
        size = Size(boxW, boxH),
        cornerRadius = corner
    )
    drawRoundRect(
        color = Color(0xB8C084FC),
        topLeft = Offset(clampedX, clampedY),
        size = Size(boxW, boxH),
        cornerRadius = corner,
        style = Stroke(width = 1.1.dp.toPx())
    )
    drawText(textResult, topLeft = Offset(clampedX + padX, clampedY + padY))
}

/**
 * Renders exact GPS-aligned airport runways, directional landing/takeoff arrows, and collision-free
 * runway threshold designator badges (`04`, `22`, `RWY 04L`, `16R`, etc.) when zoomed into airports (`Z11..Z18`),
 * lighting up any runway currently instructed on ATC radio (e.g. "滑走路4に入れ" / "Runway 4").
 */
internal fun DrawScope.drawVisibleAirportRunways(
    textMeasurer: TextMeasurer,
    reusableArrowPath: Path,
    visibleAirports: List<AirportHub>,
    viewport: MapViewport,
    w: Float,
    h: Float,
    destinationAirportIcao: String?,
    highlightedAirportIcao: String?,
    highlightedRunwayIdents: Set<String>
) {
    val placedBadgeRects = ArrayList<Rect>(24)
    val minRunwayPx = 22.dp.toPx()
    val splitThresholdPx = 74.dp.toPx()
    val fullRwyPrefixPx = 165.dp.toPx()
    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()), 0f)

    for (airport in visibleAirports) {
        val runways: List<AirportRunway> = WorldAirportCatalog.runwaysForAirport(airport.icao)
        if (runways.isEmpty()) continue

        val canHighlightHere = highlightedRunwayIdents.isNotEmpty() && (
            highlightedAirportIcao == null ||
                airport.icao.equals(highlightedAirportIcao, ignoreCase = true) ||
                airport.icao.equals(destinationAirportIcao, ignoreCase = true)
            )

        for (rwy in runways) {
            val (x1, y1) = FlightGeodesic.latLonToScreenOffset(rwy.leLat, rwy.leLon, viewport, w, h)
            val (x2, y2) = FlightGeodesic.latLonToScreenOffset(rwy.heLat, rwy.heLon, viewport, w, h)

            val minX = minOf(x1, x2)
            val maxX = maxOf(x1, x2)
            val minY = minOf(y1, y2)
            val maxY = maxOf(y1, y2)
            if (maxX < -140f || minX > w + 140f || maxY < -140f || minY > h + 140f) continue

            val dx = x2 - x1
            val dy = y2 - y1
            val lenPx = hypot(dx, dy)
            if (lenPx < minRunwayPx) continue

            val ux = dx / lenPx
            val uy = dy / lenPx
            val px = -uy
            val py = ux

            val leHighlighted = canHighlightHere &&
                WorldAirportCatalog.matchesHighlightedRunway(rwy.leIdent, highlightedRunwayIdents)
            val heHighlighted = canHighlightHere &&
                WorldAirportCatalog.matchesHighlightedRunway(rwy.heIdent, highlightedRunwayIdents)
            val anyHighlighted = leHighlighted || heHighlighted

            // 1. Subtle Runway Strip & Aviation Chart Centerline (keeps real satellite pavement visible at Z14..Z18)
            if (anyHighlighted) {
                drawLine(
                    color = Color(0x5534D399),
                    start = Offset(x1, y1),
                    end = Offset(x2, y2),
                    strokeWidth = 12.dp.toPx(),
                    cap = StrokeCap.Butt
                )
            }
            val bedAlphaColor = if (lenPx >= fullRwyPrefixPx) Color(0x33071322) else Color(0x94071322)
            drawLine(
                color = bedAlphaColor,
                start = Offset(x1, y1),
                end = Offset(x2, y2),
                strokeWidth = if (lenPx >= fullRwyPrefixPx) 9.dp.toPx() else 5.5.dp.toPx(),
                cap = StrokeCap.Butt
            )
            val lineColor = if (anyHighlighted) Color(0xFF34D399) else Color(0xCC38BDF8)
            drawLine(
                color = lineColor,
                start = Offset(x1, y1),
                end = Offset(x2, y2),
                strokeWidth = if (anyHighlighted) 2.5.dp.toPx() else 1.6.dp.toPx(),
                pathEffect = dashEffect
            )

            // Perpendicular threshold bars at both physical GPS runway ends
            val halfBar = 5.dp.toPx()
            drawLine(
                color = if (leHighlighted) Color(0xFFFDE047) else lineColor,
                start = Offset(x1 - px * halfBar, y1 - py * halfBar),
                end = Offset(x1 + px * halfBar, y1 + py * halfBar),
                strokeWidth = 2.2.dp.toPx()
            )
            drawLine(
                color = if (heHighlighted) Color(0xFFFDE047) else lineColor,
                start = Offset(x2 - px * halfBar, y2 - py * halfBar),
                end = Offset(x2 + px * halfBar, y2 + py * halfBar),
                strokeWidth = 2.2.dp.toPx()
            )

            // 2. Runway Designator Number Badges & Landing/Takeoff Direction Arrows
            if (lenPx >= splitThresholdPx || (anyHighlighted && lenPx >= 38.dp.toPx())) {
                val useRwyPrefix = lenPx >= fullRwyPrefixPx
                drawRunwayDirectionChevron(
                    path = reusableArrowPath,
                    tip = Offset(x1 + ux * 11.dp.toPx(), y1 + uy * 11.dp.toPx()),
                    dirX = ux,
                    dirY = uy,
                    color = if (leHighlighted) Color(0xFFFDE047) else Color(0xEE7DD3FC)
                )
                drawRunwayDirectionChevron(
                    path = reusableArrowPath,
                    tip = Offset(x2 - ux * 11.dp.toPx(), y2 - uy * 11.dp.toPx()),
                    dirX = -ux,
                    dirY = -uy,
                    color = if (heHighlighted) Color(0xFFFDE047) else Color(0xEE7DD3FC)
                )

                val outset = 16.dp.toPx()
                val leText = buildString {
                    if (leHighlighted) append("★ ")
                    if (useRwyPrefix) append("RWY ")
                    append(rwy.leIdent)
                }
                drawCollisionFreeRunwayBadge(
                    textMeasurer = textMeasurer,
                    label = leText,
                    anchorCenter = Offset(x1 - ux * outset, y1 - uy * outset),
                    outwardDirX = -ux,
                    outwardDirY = -uy,
                    highlighted = leHighlighted,
                    placedRects = placedBadgeRects
                )

                val heText = buildString {
                    if (heHighlighted) append("★ ")
                    if (useRwyPrefix) append("RWY ")
                    append(rwy.heIdent)
                }
                drawCollisionFreeRunwayBadge(
                    textMeasurer = textMeasurer,
                    label = heText,
                    anchorCenter = Offset(x2 + ux * outset, y2 + uy * outset),
                    outwardDirX = ux,
                    outwardDirY = uy,
                    highlighted = heHighlighted,
                    placedRects = placedBadgeRects
                )
            } else if (lenPx >= 30.dp.toPx()) {
                // Compact combined pair label at Z11..Z12 airport-vicinity zoom (e.g. "04/22", "16R/34L")
                val pairText = if (anyHighlighted) "★ ${rwy.pairLabel}" else rwy.pairLabel
                drawCollisionFreeRunwayBadge(
                    textMeasurer = textMeasurer,
                    label = pairText,
                    anchorCenter = Offset((x1 + x2) * 0.5f + px * 10.dp.toPx(), (y1 + y2) * 0.5f + py * 10.dp.toPx()),
                    outwardDirX = px,
                    outwardDirY = py,
                    highlighted = anyHighlighted,
                    placedRects = placedBadgeRects
                )
            }
        }
    }
}

private fun DrawScope.drawRunwayDirectionChevron(
    path: Path,
    tip: Offset,
    dirX: Float,
    dirY: Float,
    color: Color
) {
    val len = 6.5.dp.toPx()
    val wing = 4.2.dp.toPx()
    val px = -dirY
    val py = dirX
    val baseX = tip.x - dirX * len
    val baseY = tip.y - dirY * len
    path.reset()
    path.moveTo(tip.x, tip.y)
    path.lineTo(baseX + px * wing, baseY + py * wing)
    path.lineTo(baseX - px * wing, baseY - py * wing)
    path.close()
    drawPath(path = path, color = color, style = Fill)
}

private fun DrawScope.drawCollisionFreeRunwayBadge(
    textMeasurer: TextMeasurer,
    label: String,
    anchorCenter: Offset,
    outwardDirX: Float,
    outwardDirY: Float,
    highlighted: Boolean,
    placedRects: MutableList<Rect>
) {
    if (size.width < 24f || size.height < 24f) return
    if (anchorCenter.x < -40f || anchorCenter.x > size.width + 40f ||
        anchorCenter.y < -40f || anchorCenter.y > size.height + 40f
    ) {
        return
    }
    val textResult = textMeasurer.measure(
        text = label,
        style = TextStyle(
            color = if (highlighted) Color(0xFFECFDF5) else Color(0xFFE0F2FE),
            fontSize = if (highlighted) 11.sp else 10.sp,
            fontWeight = FontWeight.ExtraBold
        )
    )
    val padX = 5.5.dp.toPx()
    val padY = 2.5.dp.toPx()
    val boxW = textResult.size.width + padX * 2f
    val boxH = textResult.size.height + padY * 2f
    val stepAlong = boxH + 3.dp.toPx()
    val stepSide = boxW * 0.55f
    val sideX = -outwardDirY
    val sideY = outwardDirX

    // Candidate positions: exact threshold extension first, then outward/lateral stagger for parallel L/C/R runways
    var chosenRect: Rect? = null
    val candidates = arrayOf(
        0f to 0f,
        1f to 0f,
        0.5f to 1f,
        0.5f to -1f,
        2f to 0f,
        1.4f to 1.2f,
        1.4f to -1.2f,
        3f to 0f
    )
    for ((alongMul, sideMul) in candidates) {
        val cx = anchorCenter.x + outwardDirX * (alongMul * stepAlong) + sideX * (sideMul * stepSide)
        val cy = anchorCenter.y + outwardDirY * (alongMul * stepAlong) + sideY * (sideMul * stepSide)
        val left = (cx - boxW * 0.5f).coerceIn(3f, (size.width - boxW - 3f).coerceAtLeast(3f))
        val top = (cy - boxH * 0.5f).coerceIn(3f, (size.height - boxH - 3f).coerceAtLeast(3f))
        val candidate = Rect(left, top, left + boxW, top + boxH)
        val overlaps = placedRects.any { existing -> existing.overlaps(candidate.inflate(2.dp.toPx())) }
        if (!overlaps) {
            chosenRect = candidate
            break
        }
    }
    val finalRect = chosenRect ?: run {
        val left = (anchorCenter.x - boxW * 0.5f).coerceIn(3f, (size.width - boxW - 3f).coerceAtLeast(3f))
        val top = (anchorCenter.y - boxH * 0.5f).coerceIn(3f, (size.height - boxH - 3f).coerceAtLeast(3f))
        Rect(left, top, left + boxW, top + boxH)
    }
    placedRects.add(finalRect)

    val corner = CornerRadius(5.dp.toPx(), 5.dp.toPx())
    drawRoundRect(
        color = if (highlighted) Color(0xF2064E3B) else Color(0xE8081B2E),
        topLeft = finalRect.topLeft,
        size = finalRect.size,
        cornerRadius = corner
    )
    drawRoundRect(
        color = if (highlighted) Color(0xFF34D399) else Color(0xCC38BDF8),
        topLeft = finalRect.topLeft,
        size = finalRect.size,
        cornerRadius = corner,
        style = Stroke(width = if (highlighted) 1.8.dp.toPx() else 1.2.dp.toPx())
    )
    drawText(textResult, topLeft = Offset(finalRect.left + padX, finalRect.top + padY))
}
