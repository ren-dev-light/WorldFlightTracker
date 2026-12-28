package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.FlightKinematicAnchor
import com.ren.worldflighttracker.domain.geo.FlightKinematics
import com.ren.worldflighttracker.domain.geo.InterpolatedFlightPose
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.geo.SolarTerminator
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.FlightStopoverBreak
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.SpokenFlightHighlight
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.map.EarthMapStyle
import com.ren.worldflighttracker.ui.map.EarthNightTileManager
import com.ren.worldflighttracker.ui.tr
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Interactive 25 FPS global ADS-B radar canvas and multi-input gesture surface.
 *
 * Architectural layers (delegated to dedicated companion modules in `ui.components`):
 * 1. **Earth & Space Base Map** (`RadarEarthTileRenderer.kt`): Watermark-free real-time day/night,
 *    NOAA-21 VIIRS night lights, and `Z18` runway satellite tiles.
 * 2. **Solar Terminator & Graticules**: Real-time astronomical twilight curve and subsolar sun marker.
 * 3. **Airports & Physical GPS Runways** (`RadarAircraftAndRunwayRenderer.kt`): `5° x 5°` spatial-grid
 *    airport query (`< 0.05 ms`) plus `Z11..Z18` runway thresholds (`RWY 04/22`, `16R/34L`) with ATC-spoken
 *    runway highlighting.
 * 4. **Selected Flight Paths**: Solid cyan authoritative GPS traveled track (`実線`) + dashed amber
 *    G1-tangent planned route (`破線`).
 * 5. **Simultaneous Live Aircraft**: Up to 10,000 smooth-interpolated jet icons, zoom-proportional wake
 *    trails, and VHF radio sonar pulse rings when an aircraft speaks on LiveATC.
 * 6. **HUD Overlay Controls** (`RadarOverlayControls.kt`): Map style chip, auto-follow chip, off-screen
 *    bearing locator, and deep-zoom controls (`>= 48.dp` targets).
 */
@Composable
fun WorldRadarCanvas(
    flights: List<FlightState>,
    kinematicAnchors: Map<String, FlightKinematicAnchor>,
    selectedFlight: FlightState?,
    spokenFlightHighlight: SpokenFlightHighlight? = null,
    isFollowingSelected: Boolean,
    earthMapStyle: EarthMapStyle,
    traveledSegments: List<List<GeoPoint>>,
    priorTraveledSegments: List<List<GeoPoint>> = emptyList(),
    flightStopovers: List<FlightStopoverBreak> = emptyList(),
    showPriorFlightLegs: Boolean = true,
    plannedSegments: List<List<GeoPoint>>,
    originAirport: AirportHub? = null,
    destinationAirport: AirportHub?,
    landingWindDirDeg: Int? = null,
    highlightedRunwayAirportIcao: String? = null,
    highlightedRunwayIdents: Set<String> = emptySet(),
    viewport: MapViewport,
    showAllVectors: Boolean,
    enableRealtimeMotion: Boolean = true,
    onSelectFlight: (String?) -> Unit,
    onViewportChanged: (Double, Double, Float, Boolean) -> Unit,
    onFocusSelected: () -> Unit,
    onToggleFollowSelected: () -> Unit,
    onTogglePriorFlightLegs: (() -> Unit)? = null,
    onCycleEarthMapStyle: () -> Unit,
    onResetWorld: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lang = LocalUiLanguage.current
    val speakingTagPrefix = tr(lang, "交信中:", "TX:")
    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 36.dp.toPx() }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var hoveredCallsign by remember { mutableStateOf<String?>(null) }
    var hoveredMouseOffset by remember { mutableStateOf<Offset?>(null) }

    val tileManager = remember(context) { EarthNightTileManager(context) }
    DisposableEffect(tileManager) {
        onDispose { tileManager.close() }
    }
    val tileGeneration by tileManager.tileGeneration.collectAsState()

    var nowMonoMs by remember { mutableLongStateOf(System.nanoTime() / 1_000_000L) }
    var wallClockEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(flights, kinematicAnchors, spokenFlightHighlight) {
        nowMonoMs = System.nanoTime() / 1_000_000L
    }

    LaunchedEffect(enableRealtimeMotion) {
        if (!enableRealtimeMotion) return@LaunchedEffect
        var tick = 0
        while (isActive) {
            delay(40L)
            nowMonoMs = System.nanoTime() / 1_000_000L
            if (++tick % 250 == 0) {
                wallClockEpochMs = System.currentTimeMillis()
            }
        }
    }

    val selectedPose: InterpolatedFlightPose? = remember(selectedFlight, kinematicAnchors, nowMonoMs) {
        selectedFlight?.let { sel ->
            kinematicAnchors[sel.icao24]?.let { anchor ->
                FlightKinematics.evaluatePose(anchor, nowMonoMs)
            } ?: InterpolatedFlightPose(sel.latitude, sel.longitude, sel.headingDeg)
        }
    }

    val effectiveViewport = remember(viewport, isFollowingSelected, selectedPose) {
        if (isFollowingSelected && selectedPose != null) {
            viewport.copy(
                centerLat = selectedPose.latitude.coerceIn(-84.5, 84.5),
                centerLon = FlightGeodesic.normalizeLongitude(selectedPose.longitude)
            )
        } else {
            viewport
        }
    }

    val currentViewport by rememberUpdatedState(effectiveViewport)
    val currentFlights by rememberUpdatedState(flights)
    val currentAnchors by rememberUpdatedState(kinematicAnchors)
    val currentOnSelect by rememberUpdatedState(onSelectFlight)
    val currentOnVpChange by rememberUpdatedState(onViewportChanged)

    val textMeasurer = rememberTextMeasurer()
    val reusableJetPath = remember { Path() }
    val spaceDeepColor = Color(0xFF030812)
    val graticuleColor = Color(0x2238BDF8)
    val landStrokeFallbackColor = Color(0x44386694)
    val airportDotColor = Color(0xFF94A3B8)
    val traveledSolidColor = Color(0xFF22D3EE)
    val priorTraveledColor = Color(0xFFC084FC)
    val plannedDashedColor = Color(0xFFFBBF24)

    val currentSlippyZ = remember(effectiveViewport.zoom, canvasSize) {
        val base = min(canvasSize.width, canvasSize.height).coerceAtLeast(256)
        val worldPx = base * effectiveViewport.zoom
        floor(log2((worldPx / 256.0).coerceAtLeast(1.0))).toInt().coerceIn(1, 18)
    }

    val zoomStageLabel = remember(currentSlippyZ, lang) {
        when {
            currentSlippyZ <= 3 -> tr(lang, "Z$currentSlippyZ 地球全域", "Z$currentSlippyZ Global")
            currentSlippyZ <= 6 -> tr(lang, "Z$currentSlippyZ 広域・大陸", "Z$currentSlippyZ Continental")
            currentSlippyZ <= 10 -> tr(lang, "Z$currentSlippyZ 都市圏・進入路", "Z$currentSlippyZ Metro & Approach")
            currentSlippyZ <= 12 -> tr(lang, "Z$currentSlippyZ 空港周辺 (滑走路表示)", "Z$currentSlippyZ Airport & Runways")
            else -> tr(lang, "Z$currentSlippyZ 滑走路・駐機場 (RWY番号表示)", "Z$currentSlippyZ Runways & Apron (RWY IDs)")
        }
    }

    val offScreenSelectedInfo: Triple<String, Float, Int>? = remember(
        selectedFlight,
        selectedPose,
        effectiveViewport,
        canvasSize
    ) {
        if (selectedFlight == null || selectedPose == null || canvasSize.width <= 10 || canvasSize.height <= 10) {
            null
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val (sx, sy) = FlightGeodesic.latLonToScreenOffset(
                selectedPose.latitude,
                selectedPose.longitude,
                effectiveViewport,
                w,
                h
            )
            val margin = 24f
            if (sx < margin || sx > w - margin || sy < margin || sy > h - margin) {
                val angleRad = atan2((sy - h * 0.5f).toDouble(), (sx - w * 0.5f).toDouble())
                val angleDeg = ((Math.toDegrees(angleRad) + 90.0 + 360.0) % 360.0).toFloat()
                val distNm = FlightGeodesic.haversineNm(
                    effectiveViewport.centerLat,
                    effectiveViewport.centerLon,
                    selectedPose.latitude,
                    selectedPose.longitude
                ).roundToInt()
                Triple(selectedFlight.displayCallsign, angleDeg, distNm)
            } else {
                null
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .clipToBounds()
            .background(spaceDeepColor)
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("world_radar_canvas")
                .pointerHoverIcon(if (hoveredCallsign != null) PointerIcon.Hand else PointerIcon.Crosshair)
                // Single-tap selects aircraft; Double-tap zooms deeply (2.4x) onto tapped location
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            val snapNow = System.nanoTime() / 1_000_000L
                            val livePositionedFlights = currentFlights.map { f ->
                                val pose = currentAnchors[f.icao24]?.let { FlightKinematics.evaluatePose(it, snapNow) }
                                if (pose != null) f.copy(latitude = pose.latitude, longitude = pose.longitude) else f
                            }
                            val hit = FlightGeodesic.findNearestFlightAtTap(
                                tapXPx = offset.x,
                                tapYPx = offset.y,
                                flights = livePositionedFlights,
                                viewport = currentViewport,
                                canvasWidthPx = w,
                                canvasHeightPx = h,
                                maxHitRadiusPx = hitRadiusPx
                            )
                            if (hit != null) {
                                currentOnSelect(hit.icao24)
                            } else {
                                // Tapping empty ocean/land on the map cancels current aircraft selection
                                currentOnSelect(null)
                            }
                        },
                        onDoubleTap = { offset ->
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            val vp = currentViewport
                            // Keep the exact double-clicked / double-tapped point pinned beneath the cursor/finger
                            val nextVp = FlightGeodesic.zoomAndPanAnchored(
                                viewport = vp,
                                targetZoom = vp.zoom * 2.4f,
                                anchorXPx = offset.x,
                                anchorYPx = offset.y,
                                canvasWidthPx = w,
                                canvasHeightPx = h
                            )
                            val releaseFollow = hypot(offset.x - w * 0.5f, offset.y - h * 0.5f) > hitRadiusPx
                            currentOnVpChange(nextVp.centerLat, nextVp.centerLon, nextVp.zoom, releaseFollow)
                        }
                    )
                }
                // Cursor-anchored scroll wheel / trackpad scroll zoom & hover callsign lookup
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            when (event.type) {
                                PointerEventType.Enter,
                                PointerEventType.Move -> {
                                    val firstChange = event.changes.firstOrNull()
                                    val pos = firstChange?.position
                                    if (pos != null && pos.x.isFinite() && pos.y.isFinite()) {
                                        if (firstChange.type == PointerType.Mouse) {
                                            hoveredMouseOffset = pos
                                        }
                                        val snapNow = System.nanoTime() / 1_000_000L
                                        val liveHoverFlights = currentFlights.map { f ->
                                            val pose = currentAnchors[f.icao24]?.let { FlightKinematics.evaluatePose(it, snapNow) }
                                            if (pose != null) f.copy(latitude = pose.latitude, longitude = pose.longitude) else f
                                        }
                                        val near = FlightGeodesic.findNearestFlightAtTap(
                                            tapXPx = pos.x,
                                            tapYPx = pos.y,
                                            flights = liveHoverFlights,
                                            viewport = currentViewport,
                                            canvasWidthPx = w,
                                            canvasHeightPx = h,
                                            maxHitRadiusPx = hitRadiusPx * 0.7f
                                        )
                                        hoveredCallsign = near?.displayCallsign
                                    }
                                }
                                PointerEventType.Exit -> {
                                    hoveredMouseOffset = null
                                    hoveredCallsign = null
                                }
                                PointerEventType.Scroll -> {
                                    val change = event.changes.firstOrNull()
                                    if (change != null && change.position.x.isFinite() && change.position.y.isFinite()) {
                                        hoveredMouseOffset = change.position
                                        val scrollY = change.scrollDelta.y
                                        if (scrollY.isFinite() && abs(scrollY) > 0.005f) {
                                            val vp = currentViewport
                                            // Smooth proportional exponential zoom anchored at exact cursor pixel
                                            val zoomFactor = 2.0.pow((-scrollY.toDouble()).coerceIn(-1.6, 1.6) * 0.45).toFloat()
                                            val anchor = change.position
                                            val nextVp = FlightGeodesic.zoomAndPanAnchored(
                                                viewport = vp,
                                                targetZoom = vp.zoom * zoomFactor,
                                                anchorXPx = anchor.x,
                                                anchorYPx = anchor.y,
                                                canvasWidthPx = w,
                                                canvasHeightPx = h
                                            )
                                            // Disengage auto-follow when user points cursor away from center to zoom
                                            val releaseFollow = hypot(anchor.x - w * 0.5f, anchor.y - h * 0.5f) > hitRadiusPx
                                            currentOnVpChange(nextVp.centerLat, nextVp.centerLon, nextVp.zoom, releaseFollow)
                                            change.consume()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Unified pan + 2-finger pinch-centroid zoom (touchscreen fingers AND laptop trackpad pinch at cursor)
                .pointerInput(Unit) {
                    val touchSlopPx = viewConfiguration.touchSlop
                    awaitEachGesture {
                        var stylusSeen = false
                        var gestureUnlocked = false
                        var accumulatedPan = Offset.Zero
                        var accumulatedZoom = 1f

                        do {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.any { it.type == PointerType.Stylus || it.type == PointerType.Eraser }) {
                                stylusSeen = true
                            }
                            if (activeChanges.isNotEmpty()) {
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                val rawPan = event.calculatePan()
                                val pan = if (rawPan.x.isFinite() && rawPan.y.isFinite()) rawPan else Offset.Zero
                                val nonStylusCount = activeChanges.count {
                                    it.type != PointerType.Stylus && it.type != PointerType.Eraser
                                }
                                val isPinch = !stylusSeen && nonStylusCount >= 2
                                val rawZoom = if (isPinch) event.calculateZoom() else 1f
                                val zoomChange = if (rawZoom.isFinite() && rawZoom > 0f) {
                                    rawZoom.coerceIn(0.5f, 2.0f)
                                } else {
                                    1f
                                }
                                val prevCentroid = event.calculateCentroid(useCurrent = false)
                                val currCentroid = event.calculateCentroid(useCurrent = true)
                                val centroidsFinite = prevCentroid != Offset.Unspecified &&
                                    currCentroid != Offset.Unspecified &&
                                    prevCentroid.x.isFinite() && prevCentroid.y.isFinite() &&
                                    currCentroid.x.isFinite() && currCentroid.y.isFinite()

                                if (!gestureUnlocked) {
                                    accumulatedPan += pan
                                    accumulatedZoom = (accumulatedZoom * zoomChange).coerceIn(0.1f, 10f)
                                    if (accumulatedPan.getDistance() > touchSlopPx * 0.45f ||
                                        abs(accumulatedZoom - 1f) > 0.012f
                                    ) {
                                        gestureUnlocked = true
                                    }
                                }

                                if (gestureUnlocked &&
                                    centroidsFinite &&
                                    (pan != Offset.Zero || abs(zoomChange - 1f) > 0.0005f)
                                ) {
                                    val vp = currentViewport
                                    val nextVp = if (isPinch) {
                                        FlightGeodesic.zoomAndPanAnchored(
                                            viewport = vp,
                                            targetZoom = vp.zoom * zoomChange,
                                            anchorXPx = prevCentroid.x,
                                            anchorYPx = prevCentroid.y,
                                            targetXPx = currCentroid.x,
                                            targetYPx = currCentroid.y,
                                            canvasWidthPx = w,
                                            canvasHeightPx = h
                                        )
                                    } else {
                                        FlightGeodesic.zoomAndPanAnchored(
                                            viewport = vp,
                                            targetZoom = vp.zoom,
                                            anchorXPx = w * 0.5f - pan.x,
                                            anchorYPx = h * 0.5f - pan.y,
                                            targetXPx = w * 0.5f,
                                            targetYPx = h * 0.5f,
                                            canvasWidthPx = w,
                                            canvasHeightPx = h
                                        )
                                    }
                                    val releaseFollow = !isPinch ||
                                        hypot(currCentroid.x - w * 0.5f, currCentroid.y - h * 0.5f) > hitRadiusPx
                                    currentOnVpChange(
                                        nextVp.centerLat,
                                        nextVp.centerLon,
                                        nextVp.zoom,
                                        releaseFollow
                                    )
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            if (size.width <= 2f || size.height <= 2f) return@Canvas
            val _gen = tileGeneration
            val vp = effectiveViewport
            val w = size.width
            val h = size.height
            val worldPx = min(w, h) * vp.zoom
            val subsolar = SolarTerminator.computeSubsolarPoint(wallClockEpochMs)

            // 1. Watermark-Free Space Night / Real-Time Day-Night / High-Res Runway Satellite Map
            drawMultiModeEarthMap(
                tileManager = tileManager,
                mapStyle = earthMapStyle,
                viewport = vp,
                subsolar = subsolar,
                epochMillis = wallClockEpochMs,
                w = w,
                h = h,
                worldPx = worldPx,
                fallbackStrokeColor = landStrokeFallbackColor
            )

            // 2. Real-Time Solar Terminator Twilight Curve & Sun Subsolar Marker in REALTIME_DAY_NIGHT mode
            if (earthMapStyle == EarthMapStyle.REALTIME_DAY_NIGHT) {
                val termCurve = SolarTerminator.computeTerminatorPolyline(subsolar, steps = 144)
                drawGeoPolyline(
                    points = termCurve,
                    viewport = vp,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    color = Color(0x55FBBF24),
                    strokeWidthPx = 3.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                )
                val (sunX, sunY) = FlightGeodesic.latLonToScreenOffset(subsolar.latitude, subsolar.longitude, vp, w, h)
                if (sunX in -20f..(w + 20f) && sunY in -20f..(h + 20f)) {
                    drawCircle(Color(0x44FDE047), radius = 12.dp.toPx(), center = Offset(sunX, sunY))
                    drawCircle(Color(0xFFFDE047), radius = 5.dp.toPx(), center = Offset(sunX, sunY))
                }
            }

            // 3. Subtle Graticules at Global/Continental Zoom
            if (vp.zoom < 40f) {
                for (lat in listOf(-60.0, -30.0, 0.0, 30.0, 60.0)) {
                    val (_, y) = FlightGeodesic.latLonToScreenOffset(lat, vp.centerLon, vp, w, h)
                    if (y in 0f..h) {
                        drawLine(graticuleColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    }
                }
            }

            // 4. Zoom-Adaptive World & Regional Airports (Spatial Grid Query < 0.05 ms for 25 FPS)
            val topEdgeLat = FlightGeodesic.screenOffsetToLatLon(w * 0.5f, -30f, vp, w, h).latitude
            val bottomEdgeLat = FlightGeodesic.screenOffsetToLatLon(w * 0.5f, h + 30f, vp, w, h).latitude
            val halfLonSpanDeg = (((w * 0.5f + 40f).toDouble() / worldPx.coerceAtLeast(1f)) * 360.0).coerceAtMost(180.0)
            val visibleAirports = WorldAirportCatalog.queryVisibleAirportsForRadar(
                minLat = bottomEdgeLat,
                maxLat = topEdgeLat,
                centerLon = vp.centerLon,
                halfLonSpanDeg = halfLonSpanDeg,
                zoom = vp.zoom,
                pinnedDestination = destinationAirport
            )
            var drawnAirportLabels = 0
            for (airport in visibleAirports) {
                val (ax, ay) = FlightGeodesic.latLonToScreenOffset(
                    airport.latitude,
                    airport.longitude,
                    vp,
                    w,
                    h
                )
                if (ax in -30f..(w + 30f) && ay in -30f..(h + 30f)) {
                    val isDest = destinationAirport?.icao == airport.icao
                    val dotColor = if (isDest) plannedDashedColor else airportDotColor
                    val dotRadius = when {
                        isDest -> 5.dp.toPx()
                        airport.tier >= 4 -> 2.6.dp.toPx()
                        else -> 2.0.dp.toPx()
                    }
                    drawCircle(
                        color = dotColor,
                        radius = dotRadius,
                        center = Offset(ax, ay)
                    )
                    val showLabel = isDest ||
                        (vp.zoom >= 4.0f && airport.tier >= 4) ||
                        (vp.zoom >= 6.2f && airport.tier >= 3 && drawnAirportLabels < 45) ||
                        (vp.zoom >= 8.8f && drawnAirportLabels < 60)
                    if (showLabel) {
                        if (!isDest) drawnAirportLabels++
                        drawAirportLabel(textMeasurer, airport.icao, Offset(ax + 6.dp.toPx(), ay - 7.dp.toPx()), dotColor)
                    }
                }
            }

            // 4.5. Zoom-Adaptive GPS Runway Strips, Directional Threshold Arrows & Runway Numbers (Z11..Z18)
            if (currentSlippyZ >= 11) {
                drawVisibleAirportRunways(
                    textMeasurer = textMeasurer,
                    reusableArrowPath = reusableJetPath,
                    visibleAirports = visibleAirports,
                    viewport = vp,
                    w = w,
                    h = h,
                    destinationAirportIcao = destinationAirport?.icao,
                    highlightedAirportIcao = highlightedRunwayAirportIcao,
                    highlightedRunwayIdents = highlightedRunwayIdents
                )
            }

            // 4.8. Selected Aircraft Prior Flight Legs (着陸・シフト休憩前の前フライト航跡 = 半透明パープル細線)
            if (showPriorFlightLegs && priorTraveledSegments.isNotEmpty()) {
                for (priorSegment in priorTraveledSegments) {
                    drawGeoPolyline(
                        points = priorSegment,
                        viewport = vp,
                        w = w,
                        h = h,
                        worldPx = worldPx,
                        color = priorTraveledColor.copy(alpha = 0.18f),
                        strokeWidthPx = 5.5.dp.toPx(),
                        pathEffect = null
                    )
                    drawGeoPolyline(
                        points = priorSegment,
                        viewport = vp,
                        w = w,
                        h = h,
                        worldPx = worldPx,
                        color = priorTraveledColor.copy(alpha = 0.70f),
                        strokeWidthPx = 2.2.dp.toPx(),
                        pathEffect = null
                    )
                }
            }

            // 5. Selected Aircraft Traveled Path (今回の離陸以降 = 青色実線 Solid Line, pure authoritative GPS waypoints)
            val liveTraveledSegments = if (selectedPose != null) {
                FlightGeodesic.connectAuthoritativeTrackToPose(
                    segments = traveledSegments,
                    pose = selectedPose,
                    groundSpeedKnots = selectedFlight?.groundSpeedKnots ?: 250
                )
            } else {
                traveledSegments
            }
            for (segment in liveTraveledSegments) {
                drawGeoPolyline(
                    points = segment,
                    viewport = vp,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    color = traveledSolidColor.copy(alpha = 0.30f),
                    strokeWidthPx = 8.dp.toPx(),
                    pathEffect = null
                )
                drawGeoPolyline(
                    points = segment,
                    viewport = vp,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    color = traveledSolidColor,
                    strokeWidthPx = 3.2.dp.toPx(),
                    pathEffect = null
                )
            }

            // 5.2. Stopover / Helipad Shift-Break Pin & Duration Pill ("⏸ 38分待機")
            if (showPriorFlightLegs && flightStopovers.isNotEmpty()) {
                for (stopover in flightStopovers) {
                    val (sx, sy) = FlightGeodesic.latLonToScreenOffset(
                        stopover.latitude,
                        stopover.longitude,
                        vp,
                        w,
                        h
                    )
                    if (sx in -40f..(w + 40f) && sy in -40f..(h + 40f)) {
                        drawCircle(
                            color = Color(0x55A855F7),
                            radius = 8.5.dp.toPx(),
                            center = Offset(sx, sy)
                        )
                        drawCircle(
                            color = Color(0xFF2E1065),
                            radius = 5.dp.toPx(),
                            center = Offset(sx, sy)
                        )
                        drawCircle(
                            color = priorTraveledColor,
                            radius = 5.dp.toPx(),
                            center = Offset(sx, sy),
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawStopoverBreakBadge(
                            textMeasurer = textMeasurer,
                            label = stopover.radarBadgeLabel(lang),
                            topLeft = Offset(sx + 9.dp.toPx(), sy - 10.dp.toPx())
                        )
                    }
                }
            }

            // 6. Selected Aircraft Planned Path (行く予定の進路 = 破線 Dashed Line, G1-tangent from nose heading)
            val dashPattern = PathEffect.dashPathEffect(
                floatArrayOf(11.dp.toPx(), 7.dp.toPx()),
                0f
            )
            val livePlannedSegments = if (selectedFlight != null && selectedPose != null) {
                FlightGeodesic.computePlannedRouteSegments(
                    flight = selectedFlight.copy(
                        latitude = selectedPose.latitude,
                        longitude = selectedPose.longitude,
                        headingDeg = selectedPose.headingDeg
                    ),
                    destination = destinationAirport,
                    steps = 44,
                    landingWindDirDeg = landingWindDirDeg
                )
            } else {
                plannedSegments
            }
            for (segment in livePlannedSegments) {
                drawGeoPolyline(
                    points = segment,
                    viewport = vp,
                    w = w,
                    h = h,
                    worldPx = worldPx,
                    color = plannedDashedColor,
                    strokeWidthPx = 2.8.dp.toPx(),
                    pathEffect = dashPattern
                )
            }

            if (selectedFlight == null && originAirport != null) {
                val (ox, oy) = FlightGeodesic.latLonToScreenOffset(
                    originAirport.latitude,
                    originAirport.longitude,
                    vp,
                    w,
                    h
                )
                if (ox in -30f..(w + 30f) && oy in -30f..(h + 30f)) {
                    drawCircle(
                        color = traveledSolidColor,
                        radius = 10.dp.toPx(),
                        center = Offset(ox, oy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawAirportLabel(
                        textMeasurer,
                        originAirport.icao,
                        Offset(ox + 8.dp.toPx(), oy - 9.dp.toPx()),
                        traveledSolidColor
                    )
                }
            }

            if (destinationAirport != null) {
                val (dx, dy) = FlightGeodesic.latLonToScreenOffset(
                    destinationAirport.latitude,
                    destinationAirport.longitude,
                    vp,
                    w,
                    h
                )
                if (dx in -30f..(w + 30f) && dy in -30f..(h + 30f)) {
                    drawCircle(
                        color = plannedDashedColor,
                        radius = 10.dp.toPx(),
                        center = Offset(dx, dy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }

            // 7. All Simultaneous Moving Aircraft Icons + Zoom-Proportional Wake Trails
            val iconScale = when {
                vp.zoom >= 120f -> 1.32f
                vp.zoom >= 6.0f -> 1.18f
                vp.zoom >= 2.8f -> 1.04f
                else -> 0.90f
            }
            val pulsePhase = ((nowMonoMs % 2000L).toFloat() / 2000f)
            val maxVectorNmForZoom = (95.0 / vp.zoom.toDouble()).coerceIn(0.18, 26.0)

            for (flight in flights) {
                val isSelected = selectedFlight?.icao24 == flight.icao24
                val pose = if (isSelected && selectedPose != null) {
                    selectedPose
                } else {
                    kinematicAnchors[flight.icao24]?.let { anchor ->
                        FlightKinematics.evaluatePose(anchor, nowMonoMs)
                    } ?: InterpolatedFlightPose(flight.latitude, flight.longitude, flight.headingDeg)
                }

                val (fx, fy) = FlightGeodesic.latLonToScreenOffset(
                    pose.latitude,
                    pose.longitude,
                    vp,
                    w,
                    h
                )
                if (fx < -32f || fx > w + 32f || fy < -32f || fy > h + 32f) continue

                val isSpeakingOnRadio = spokenFlightHighlight != null &&
                    spokenFlightHighlight.icao24 == flight.icao24 &&
                    (nowMonoMs - spokenFlightHighlight.triggeredAtMonoMs).coerceAtLeast(0L) <= 14_000L

                val planeColor = when {
                    isSelected -> Color(0xFFFDE047)
                    isSpeakingOnRadio -> Color(0xFF34D399)
                    flight.onGround -> Color(0xFFF8FAFC)
                    flight.altitudeFeet >= 28000 -> Color(0xFF5EEAD4)
                    flight.altitudeFeet >= 12000 -> Color(0xFF38BDF8)
                    else -> Color(0xFFC084FC)
                }

                if (showAllVectors && !isSelected && (!flight.onGround || vp.zoom >= 150f)) {
                    if (flight.recentWake.size >= 2 && vp.zoom < 120f) {
                        var prevWx = fx
                        var prevWy = fy
                        for (wIdx in flight.recentWake.size - 1 downTo 0) {
                            val wp = flight.recentWake[wIdx]
                            val (wx, wy) = FlightGeodesic.latLonToScreenOffset(wp.latitude, wp.longitude, vp, w, h)
                            if (abs(wx - prevWx) < worldPx * 0.35f) {
                                val fade = ((wIdx + 1).toFloat() / (flight.recentWake.size + 1).toFloat()) * 0.55f
                                drawLine(
                                    color = planeColor.copy(alpha = fade),
                                    start = Offset(prevWx, prevWy),
                                    end = Offset(wx, wy),
                                    strokeWidth = 1.8.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                            }
                            prevWx = wx
                            prevWy = wy
                        }
                    } else if (flight.groundSpeedKnots >= 15) {
                        val tailNm = (flight.groundSpeedKnots * 0.035).coerceAtMost(maxVectorNmForZoom)
                        val tailPoint = FlightGeodesic.projectPointByHeading(
                            pose.latitude,
                            pose.longitude,
                            (pose.headingDeg + 180f) % 360f,
                            distanceNm = tailNm
                        )
                        val (tx, ty) = FlightGeodesic.latLonToScreenOffset(tailPoint.latitude, tailPoint.longitude, vp, w, h)
                        if (abs(tx - fx) < worldPx * 0.35f) {
                            drawLine(
                                color = planeColor.copy(alpha = 0.45f),
                                start = Offset(tx, ty),
                                end = Offset(fx, fy),
                                strokeWidth = 1.8.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    if (flight.groundSpeedKnots >= 40) {
                        val aheadNm = (flight.groundSpeedKnots * 0.045).coerceAtMost(maxVectorNmForZoom * 1.15)
                        val ahead = FlightGeodesic.projectPointByHeading(
                            pose.latitude,
                            pose.longitude,
                            pose.headingDeg,
                            distanceNm = aheadNm
                        )
                        val (vx, vy) = FlightGeodesic.latLonToScreenOffset(ahead.latitude, ahead.longitude, vp, w, h)
                        if (abs(vx - fx) < worldPx * 0.35f) {
                            drawLine(
                                color = planeColor.copy(alpha = 0.30f),
                                start = Offset(fx, fy),
                                end = Offset(vx, vy),
                                strokeWidth = 1.1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
                            )
                        }
                    }
                }

                // VHF Radio Transmission Sonar Pulse Glow when this aircraft speaks on ATC
                if (isSpeakingOnRadio) {
                    val radioWave1 = ((nowMonoMs % 1300L).toFloat() / 1300f)
                    val radioWave2 = (((nowMonoMs + 650L) % 1300L).toFloat() / 1300f)
                    drawCircle(
                        color = Color(0xFF34D399).copy(alpha = (1f - radioWave1) * 0.88f),
                        radius = (14f + 28f * radioWave1).dp.toPx(),
                        center = Offset(fx, fy),
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFF10B981).copy(alpha = (1f - radioWave2) * 0.72f),
                        radius = (14f + 28f * radioWave2).dp.toPx(),
                        center = Offset(fx, fy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(Color(0x4D10B981), radius = 19.dp.toPx(), center = Offset(fx, fy))
                }

                if (isSelected) {
                    val pulseRadius = (15f + 9f * pulsePhase).dp.toPx()
                    drawCircle(
                        color = Color(0xFFFDE047).copy(alpha = (1f - pulsePhase) * 0.48f),
                        radius = pulseRadius,
                        center = Offset(fx, fy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(Color(0x38FDE047), radius = 16.dp.toPx(), center = Offset(fx, fy))
                    drawCircle(
                        color = Color(0xFFFDE047),
                        radius = 14.dp.toPx(),
                        center = Offset(fx, fy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }

                val glyphSizePx = (when {
                    isSelected -> 18.dp
                    isSpeakingOnRadio -> 16.5.dp
                    else -> 12.5.dp
                }).toPx() * iconScale

                if (AircraftCategoryCatalog.isHelicopter(flight)) {
                    val rotorPhaseDeg = if (!flight.onGround && enableRealtimeMotion) {
                        ((nowMonoMs % 720L).toFloat() / 720f) * 360f
                    } else {
                        45f
                    }
                    drawHelicopterIcon(
                        reusablePath = reusableJetPath,
                        center = Offset(fx, fy),
                        headingDeg = pose.headingDeg,
                        rotorPhaseDeg = rotorPhaseDeg,
                        sizePx = glyphSizePx * 1.12f,
                        fillColor = planeColor,
                        outlineColor = Color(0xFF030711)
                    )
                } else {
                    drawJetAircraftIcon(
                        reusablePath = reusableJetPath,
                        center = Offset(fx, fy),
                        headingDeg = pose.headingDeg,
                        sizePx = glyphSizePx,
                        fillColor = planeColor,
                        outlineColor = Color(0xFF030711)
                    )
                }

                if (isSelected || isSpeakingOnRadio || hoveredCallsign == flight.displayCallsign || (vp.zoom >= 5.2f && flight.callsign.isNotBlank())) {
                    val tagText = when {
                        isSpeakingOnRadio -> "$speakingTagPrefix ${flight.displayCallsign}"
                        isSelected || vp.zoom >= 80f -> {
                            val altStr = if (flight.onGround) "GND" else "${"%,d".format(flight.altitudeFeet)}ft"
                            "${flight.displayCallsign} · $altStr · ${flight.groundSpeedKnots}kt"
                        }
                        else -> flight.displayCallsign
                    }
                    drawCallsignTag(
                        textMeasurer = textMeasurer,
                        label = tagText,
                        topLeft = Offset(fx + 12.dp.toPx(), fy - 10.dp.toPx()),
                        highlight = isSelected || isSpeakingOnRadio
                    )
                }
            }

            // Subtle mouse/trackpad focal reticle ring when hovering cursor over the map on Laptop/Desktop
            hoveredMouseOffset?.let { cursorPos ->
                if (cursorPos.x in 0f..w && cursorPos.y in 0f..h) {
                    drawCircle(
                        color = Color(0x4038BDF8),
                        radius = 10.dp.toPx(),
                        center = cursorPos,
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }
            }
        }

        RadarTopLeftLegendAndChips(
            zoomStageLabel = zoomStageLabel,
            earthMapStyle = earthMapStyle,
            selectedFlight = selectedFlight,
            isFollowingSelected = isFollowingSelected,
            traveledSolidColor = traveledSolidColor,
            plannedDashedColor = plannedDashedColor,
            priorTraveledColor = priorTraveledColor,
            hasPriorFlightLegs = priorTraveledSegments.isNotEmpty(),
            showPriorFlightLegs = showPriorFlightLegs,
            onCycleEarthMapStyle = onCycleEarthMapStyle,
            onToggleFollowSelected = onToggleFollowSelected,
            onTogglePriorFlightLegs = onTogglePriorFlightLegs,
            onDeselectFlight = { onSelectFlight(null) }
        )

        if (offScreenSelectedInfo != null) {
            RadarOffScreenLocatorButton(
                offScreenSelectedInfo = offScreenSelectedInfo,
                onFocusSelected = onFocusSelected
            )
        }

        RadarTopRightZoomControls(
            effectiveViewport = effectiveViewport,
            hasSelectedFlight = selectedFlight != null,
            onViewportChanged = onViewportChanged,
            onFocusSelected = onFocusSelected,
            onResetWorld = onResetWorld
        )
    }
}
