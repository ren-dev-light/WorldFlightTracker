package com.ren.worldflighttracker.data

import android.content.Context
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AircraftRegistryProfile
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TrackPoint
import java.io.File
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Abstraction over live ADS-B flight feeds, historical flight tracks, schedule routes, and METAR weather.
 */
interface FlightRepository {
    suspend fun fetchWorldFlights(
        focusLat: Double,
        focusLon: Double,
        zoom: Float = 1.6f,
        selectedIcao24: String? = null
    ): Result<List<FlightState>>

    suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint>
    suspend fun fetchAirportMetar(icao: String): MetarWeather?
    suspend fun fetchFlightRoute(callsign: String): FlightRouteInfo? = null
    suspend fun fetchSingleFlightLive(icao24: String): FlightState? = null
    suspend fun fetchAircraftRegistryProfile(flight: FlightState): AircraftRegistryProfile? = null
}

/**
 * Production multi-source live ADS-B repository:
 * - **1-Shot OpenSky Global Bootstrap**: Queries `/api/states/all` strictly once per process launch
 *   (~1% of anonymous daily quota) so all continents populate immediately on startup, preserving
 *   remaining OpenSky credits for on-demand historical flight tracks (`/api/tracks/all`).
 * - **Quota-Free 52-Hub `opendata.adsb.fi` Scanner**: Drives all subsequent 5-second updates through
 *   a serialized rate-limiter (`>= 1.75s` spacing, zero HTTP 429s) prioritized by [GlobalHubSchedule].
 * - **Authoritative Rolling Track & Disk Cache**: Maintains per-aircraft wake trails and a fresh
 *   (<= 180s) disk snapshot fallback across multi-window sessions.
 */
class LiveAdsbFlightRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : FlightRepository {

    private data class PersistentEntry(
        val flight: FlightState,
        val lastUpdatedMonoMs: Long
    )

    private data class CachedOpenSkyTrack(
        val points: List<TrackPoint>,
        val fetchedAtMonoMs: Long
    )

    private data class HttpResult(
        val code: Int,
        val body: String?
    )

    private val bootNano = System.nanoTime()
    private fun monoMs(): Long = ((System.nanoTime() - bootNano) / 1_000_000L) + 1_000L

    private val cacheFile = File(context.filesDir, "live_flights_snapshot.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val rollingTracks = ConcurrentHashMap<String, MutableList<TrackPoint>>()
    private val openSkyTrackCache = ConcurrentHashMap<String, CachedOpenSkyTrack>()
    private val persistentFlights = ConcurrentHashMap<String, PersistentEntry>()
    private val routeCache = ConcurrentHashMap<String, FlightRouteInfo>()
    private val routeMissUntilMonoMs = ConcurrentHashMap<String, Long>()
    private val airportInfoCache = ConcurrentHashMap<String, AirportHub>()
    private val pollCounter = AtomicInteger(0)
    private val openSkyBootstrapAttempts = AtomicInteger(0)
    private val initialOpenSkyBootstrapClaimed = AtomicBoolean(false)
    private val pollMutex = Mutex()
    private val adsbFiGateMutex = Mutex()
    private val hubLastPolledMonoMs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var priorityScheduleState = GlobalHubSchedule.PriorityScheduleState()
    @Volatile
    private var lastPollCompletedMonoMs: Long = 0L
    @Volatile
    private var lastAdsbFiCompletedMonoMs: Long = 0L
    @Volatile
    private var adsbFiCooldownUntilMonoMs: Long = 0L
    @Volatile
    private var lastFocusLat: Double = Double.NaN
    @Volatile
    private var lastFocusLon: Double = Double.NaN
    @Volatile
    private var lastPolledZoom: Float = Float.NaN
    @Volatile
    private var lastSelectedKey: String? = null
    @Volatile
    private var lastViewportPolledLat: Double = Double.NaN
    @Volatile
    private var lastViewportPolledLon: Double = Double.NaN

    /**
     * Optional provider supplying an active local SDR `aircraft.json` URL (e.g., Raspberry Pi
     * `readsb` / `dump1090` over home Wi-Fi/LAN) when enabled by the user in Settings.
     */
    @Volatile
    var localAdsbUrlProvider: () -> String? = { null }

    internal var localSdrHttpGetOverride: ((String, Int) -> String?)? = null

    private fun readFreshDiskSnapshot(maxAgeSec: Long = 180L): List<FlightState> {
        return runCatching {
            if (!cacheFile.exists()) return emptyList()
            val cached = json.decodeFromString<List<FlightState>>(cacheFile.readText())
            if (cached.isEmpty()) return emptyList()
            val nowEpochSec = System.currentTimeMillis() / 1000L
            val newestTs = cached.maxOfOrNull { maxOf(it.positionTimestampSec, it.lastContactSec) } ?: 0L
            if (newestTs > 0L && (nowEpochSec - newestTs) in -60L..maxAgeSec) cached else emptyList()
        }.getOrDefault(emptyList())
    }

    init {
        val freshCached = readFreshDiskSnapshot(maxAgeSec = 180L)
        if (freshCached.size >= 10) {
            val bootMono = monoMs()
            for (f in freshCached) {
                persistentFlights[f.icao24] = PersistentEntry(f, bootMono)
            }
        }
    }

    companion object {
        private const val MIN_ADSFI_GAP_MS = 1_750L
        private const val OPENSKY_TRACK_CACHE_TTL_MS = 1_800_000L // 30 min cache
        private const val OPENSKY_TRACK_EMPTY_COOLDOWN_MS = 90_000L

        @Volatile
        private var sharedInstance: LiveAdsbFlightRepository? = null

        fun getSharedInstance(context: Context): LiveAdsbFlightRepository {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: LiveAdsbFlightRepository(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }

    private fun httpsGetWithStatus(urlString: String, timeoutMs: Int = 6500): HttpResult {
        val conn = (URL(urlString).openConnection() as? HttpsURLConnection) ?: return HttpResult(-1, null)
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "WorldFlightTracker/1.0.1 (Android Space Radar)")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                HttpResult(code, text)
            } else {
                HttpResult(code, null)
            }
        } catch (_: Exception) {
            HttpResult(-1, null)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpsGet(urlString: String, timeoutMs: Int = 6500): String? =
        httpsGetWithStatus(urlString, timeoutMs).body

    /**
     * Serialized rate-limited fetcher for `opendata.adsb.fi` enforcing >= 1.75s inter-request spacing.
     */
    private suspend fun adsbFiSerializedGet(urlString: String, timeoutMs: Int = 5500): String? {
        adsbFiGateMutex.lock()
        try {
            val nowMono = monoMs()
            if (nowMono < adsbFiCooldownUntilMonoMs) return null
            if (lastAdsbFiCompletedMonoMs > 0L) {
                val elapsed = nowMono - lastAdsbFiCompletedMonoMs
                if (elapsed in 0L until MIN_ADSFI_GAP_MS) {
                    delay(MIN_ADSFI_GAP_MS - elapsed)
                }
            }
            val res = httpsGetWithStatus(urlString, timeoutMs)
            val finishMono = monoMs()
            lastAdsbFiCompletedMonoMs = finishMono
            if (res.code == 429) {
                adsbFiCooldownUntilMonoMs = finishMono + 8_000L
                return null
            }
            return res.body
        } finally {
            adsbFiGateMutex.unlock()
        }
    }

    private suspend fun fetchAdsbPoint250Nm(
        lat: Double,
        lon: Double,
        allowAdsbLolFallback: Boolean
    ): List<FlightState> {
        val fiUrl = String.format(
            Locale.US,
            "https://opendata.adsb.fi/api/v2/lat/%.2f/lon/%.2f/dist/250",
            lat,
            lon
        )
        val fiList = adsbFiSerializedGet(fiUrl, timeoutMs = 5500)
            ?.let { FlightDataParser.parseAdsbLolStates(it) }
            .orEmpty()
        if (fiList.isNotEmpty() || !allowAdsbLolFallback) {
            return fiList
        }
        val lolUrl = String.format(
            Locale.US,
            "https://api.adsb.lol/v2/point/%.2f/%.2f/250",
            lat,
            lon
        )
        return httpsGet(lolUrl, timeoutMs = 5500)
            ?.let { FlightDataParser.parseAdsbLolStates(it) }
            .orEmpty()
    }

    private fun enrichFlightWithPrevious(
        prev: FlightState?,
        incoming: FlightState,
        isStaleFix: Boolean
    ): FlightState {
        if (prev == null) return incoming
        val basePosFlight = if (isStaleFix) prev else incoming
        val originCountry = if (incoming.originCountry == "Unknown" || incoming.originCountry == "International") {
            prev.originCountry
        } else {
            incoming.originCountry
        }
        return basePosFlight.copy(
            callsign = incoming.callsign.ifBlank { prev.callsign },
            originCountry = originCountry,
            registration = incoming.registration ?: prev.registration,
            aircraftType = incoming.aircraftType ?: prev.aircraftType,
            aircraftDescription = incoming.aircraftDescription ?: prev.aircraftDescription,
            registeredOwner = incoming.registeredOwner ?: prev.registeredOwner,
            isMilitaryOrGovFlag = incoming.isMilitaryOrGovFlag || prev.isMilitaryOrGovFlag,
            navTargetAltitudeFeet = incoming.navTargetAltitudeFeet ?: prev.navTargetAltitudeFeet,
            navTargetHeadingDeg = incoming.navTargetHeadingDeg ?: prev.navTargetHeadingDeg,
            navQnhHpa = incoming.navQnhHpa ?: prev.navQnhHpa,
            rollDeg = if (isStaleFix) (prev.rollDeg ?: incoming.rollDeg) else (incoming.rollDeg ?: prev.rollDeg),
            trackRateDegPerSec = if (isStaleFix) (prev.trackRateDegPerSec ?: incoming.trackRateDegPerSec) else (incoming.trackRateDegPerSec ?: prev.trackRateDegPerSec),
            magneticHeadingDeg = if (isStaleFix) (prev.magneticHeadingDeg ?: incoming.magneticHeadingDeg) else (incoming.magneticHeadingDeg ?: prev.magneticHeadingDeg),
            trueNoseHeadingDeg = if (isStaleFix) (prev.trueNoseHeadingDeg ?: incoming.trueNoseHeadingDeg) else (incoming.trueNoseHeadingDeg ?: prev.trueNoseHeadingDeg),
            trueAirspeedKnots = incoming.trueAirspeedKnots ?: prev.trueAirspeedKnots,
            indicatedAirspeedKnots = incoming.indicatedAirspeedKnots ?: prev.indicatedAirspeedKnots,
            originAirportIcao = incoming.originAirportIcao ?: prev.originAirportIcao,
            destinationAirportIcao = incoming.destinationAirportIcao ?: prev.destinationAirportIcao
        )
    }

    private fun appendRollingWakePoint(
        icao24: String,
        flight: FlightState,
        nowEpochSec: Long,
        minStepNm: Double,
        skipAppend: Boolean = false
    ): List<GeoPoint> {
        val history = rollingTracks.getOrPut(icao24) { mutableListOf() }
        synchronized(history) {
            val pointTs = flight.positionTimestampSec.takeIf { it > 0 } ?: nowEpochSec
            val last = history.lastOrNull()
            // Retain up to 8 hours (28,800s) of multi-shift flight history so landing / refueling / shift
            // breaks recorded during an app session can be rendered as color-coded prior legs.
            if (last != null && (pointTs - last.timestampSec) > 28_800L) {
                history.clear()
            } else if (history.isNotEmpty()) {
                val cutoffSec = pointTs - 28_800L
                while (history.isNotEmpty() && history.first().timestampSec < cutoffSec) {
                    history.removeAt(0)
                }
            }
            val freshLast = history.lastOrNull()
            if (!skipAppend && (freshLast == null ||
                    (pointTs - freshLast.timestampSec) >= 600L ||
                    FlightGeodesic.haversineNm(freshLast.latitude, freshLast.longitude, flight.latitude, flight.longitude) > minStepNm)
            ) {
                history.add(
                    TrackPoint(
                        timestampSec = pointTs,
                        latitude = flight.latitude,
                        longitude = flight.longitude,
                        altitudeFeet = flight.altitudeFeet,
                        headingDeg = flight.headingDeg
                    )
                )
                if (history.size > 600) {
                    history.removeAt(0)
                }
            }
            // For unselected mini-wake trails, only connect contiguous recent points (no jump across >= 5m ground stops)
            val contiguousTail = ArrayList<GeoPoint>(7)
            var idx = history.lastIndex
            while (idx >= 0 && contiguousTail.size < 7) {
                val curr = history[idx]
                contiguousTail.add(GeoPoint(curr.latitude, curr.longitude))
                if (idx > 0 && (curr.timestampSec - history[idx - 1].timestampSec) > 300L) {
                    break
                }
                idx--
            }
            contiguousTail.reverse()
            return contiguousTail
        }
    }

    override suspend fun fetchWorldFlights(
        focusLat: Double,
        focusLon: Double,
        zoom: Float,
        selectedIcao24: String?
    ): Result<List<FlightState>> =
        withContext(ioDispatcher) {
            pollMutex.lock()
            try {
                val safeFocusLat = if (focusLat.isFinite()) focusLat else 28.0
                val safeFocusLon = if (focusLon.isFinite()) focusLon else 135.0
                val safeZoom = if (zoom.isFinite()) zoom else 1.6f
                val selectedKey = selectedIcao24?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }

                val activeLocalAdsbUrl = localAdsbUrlProvider()?.trim()?.takeIf { it.isNotEmpty() }
                val entryMonoMs = monoMs()
                val movedLittle = !lastFocusLat.isNaN() &&
                    FlightGeodesic.haversineNm(lastFocusLat, lastFocusLon, safeFocusLat, safeFocusLon) < 40.0
                val zoomUnchanged = !lastPolledZoom.isNaN() && kotlin.math.abs(safeZoom - lastPolledZoom) < 0.8f
                val selectionUnchanged = selectedKey == lastSelectedKey
                if (activeLocalAdsbUrl == null &&
                    persistentFlights.size >= 10 && movedLittle && zoomUnchanged && selectionUnchanged &&
                    lastPollCompletedMonoMs > 0L && (entryMonoMs - lastPollCompletedMonoMs) < 3200L
                ) {
                    val sortedCached = persistentFlights.values
                        .map { it.flight }
                        .sortedWith(
                            compareByDescending<FlightState> { it.icao24 == selectedKey }
                                .thenBy {
                                    (FlightGeodesic.haversineNm(safeFocusLat, safeFocusLon, it.latitude, it.longitude) / 250.0).toInt()
                                }
                                .thenByDescending { it.callsign.isNotBlank() }
                        )
                        .take(10000)
                    return@withContext Result.success(sortedCached)
                }

                coroutineScope {
                    val cycle = pollCounter.getAndIncrement()
                    val clampedLat = safeFocusLat.coerceIn(-78.0, 78.0)
                    val normLon = FlightGeodesic.normalizeLongitude(safeFocusLon)

                    // 0. Optional home-LAN / VPN local SDR `aircraft.json` poll (non-blocking 2.2s timeout)
                    val localSdrDeferred = async {
                        if (activeLocalAdsbUrl != null) {
                            LocalSdrAdsbClient.fetchLocalAircraftStates(
                                rawUrl = activeLocalAdsbUrl,
                                httpGetOverride = localSdrHttpGetOverride
                            )
                        } else {
                            emptyList()
                        }
                    }

                    // 1. Startup-only 1-shot OpenSky global bootstrap (allows up to 2 retries on cold-start offline code == -1)
                    val runOneShotOpenSkyBootstrap = initialOpenSkyBootstrapClaimed.compareAndSet(false, true)
                    val openSkyDeferred = async {
                        if (!runOneShotOpenSkyBootstrap) {
                            emptyList()
                        } else {
                            val res = httpsGetWithStatus("https://opensky-network.org/api/states/all", timeoutMs = 7500)
                            if (res.code == -1 && openSkyBootstrapAttempts.incrementAndGet() <= 2) {
                                initialOpenSkyBootstrapClaimed.set(false)
                            }
                            res.body
                                ?.let { FlightDataParser.parseOpenSkyStates(it) }
                                .orEmpty()
                        }
                    }

                    // 2. Active camera center 250 NM ADS-B poll
                    val viewportShiftNm = if (lastViewportPolledLat.isNaN()) {
                        Double.MAX_VALUE
                    } else {
                        FlightGeodesic.haversineNm(lastViewportPolledLat, lastViewportPolledLon, clampedLat, normLon)
                    }
                    val pollViewportThisCycle = safeZoom >= 2.1f ||
                        cycle == 0 ||
                        viewportShiftNm >= 60.0 ||
                        (cycle % 3 == 0)

                    val viewportFlights = if (pollViewportThisCycle) {
                        val list = fetchAdsbPoint250Nm(
                            lat = clampedLat,
                            lon = normLon,
                            allowAdsbLolFallback = persistentFlights.size < 15
                        )
                        lastViewportPolledLat = clampedLat
                        lastViewportPolledLon = normLon
                        list
                    } else {
                        emptyList()
                    }

                    val openSkyList = openSkyDeferred.await()

                    // 3. Dedicated off-viewport selected-aircraft refresh (>= 12s since last packet; skip TIS-B '~' targets)
                    val selectedPrevAgeMs = selectedKey?.let { key ->
                        persistentFlights[key]?.let { monoMs() - it.lastUpdatedMonoMs }
                    }
                    val needSelectedRefresh = selectedKey != null &&
                        !selectedKey.startsWith("~") &&
                        viewportFlights.none { it.icao24 == selectedKey } &&
                        openSkyList.none { it.icao24 == selectedKey } &&
                        (selectedPrevAgeMs == null || selectedPrevAgeMs >= 12_000L)

                    val selectedExtraList = if (needSelectedRefresh) {
                        adsbFiSerializedGet("https://opendata.adsb.fi/api/v2/icao/$selectedKey", timeoutMs = 4500)
                            ?.let { FlightDataParser.parseAdsbLolStates(it) }
                            ?.takeIf { it.isNotEmpty() }
                            ?: httpsGet("https://api.adsb.lol/v2/icao/$selectedKey", timeoutMs = 4500)
                                ?.let { FlightDataParser.parseAdsbLolStates(it) }
                                .orEmpty()
                    } else {
                        emptyList()
                    }

                    // 4. Viewport-priority 2-tier global hub rotation
                    val remainingAdsbFiSlots = (2 - (if (pollViewportThisCycle) 1 else 0) - (if (needSelectedRefresh) 1 else 0))
                        .coerceAtLeast(0)
                    val hubsToPollCount = when {
                        safeZoom >= 8.0f -> 0
                        safeZoom >= 3.5f && (cycle % 2 == 1) -> 0
                        else -> remainingAdsbFiSlots
                    }

                    val roundRobinFlights = if (hubsToPollCount > 0) {
                        val schedNowMono = monoMs()
                        val (pickedHubs, nextSchedState) = GlobalHubSchedule.selectPriorityHubs(
                            state = priorityScheduleState,
                            count = hubsToPollCount,
                            focusLat = clampedLat,
                            focusLon = normLon,
                            zoom = safeZoom,
                            nowMonoMs = schedNowMono,
                            lastPolledByHubId = hubLastPolledMonoMs,
                            avoidLat = if (pollViewportThisCycle) clampedLat else Double.NaN,
                            avoidLon = if (pollViewportThisCycle) normLon else Double.NaN,
                            skipRadiusNm = 165.0
                        )
                        priorityScheduleState = nextSchedState
                        val acc = ArrayList<FlightState>(pickedHubs.size * 220)
                        for (hub in pickedHubs) {
                            val list = fetchAdsbPoint250Nm(
                                lat = hub.latitude,
                                lon = hub.longitude,
                                allowAdsbLolFallback = false
                            )
                            hubLastPolledMonoMs[hub.id] = monoMs()
                            acc.addAll(list)
                        }
                        acc
                    } else {
                        emptyList()
                    }

                    val localSdrFlights = localSdrDeferred.await()
                    val regionalAndGlobalCount = viewportFlights.size + openSkyList.size + roundRobinFlights.size
                    val networkBatch = FlightDataParser.mergeFlightLists(
                        openSkyList,
                        viewportFlights + roundRobinFlights + selectedExtraList
                    )
                    val freshBatch = if (localSdrFlights.isEmpty()) {
                        networkBatch
                    } else {
                        FlightDataParser.mergeFlightLists(
                            primaryGlobal = networkBatch,
                            enrichedRegional = localSdrFlights,
                            preferEnrichedPoseGraceSec = 15L
                        )
                    }

                    val nowMonoMs = monoMs()
                    val nowEpochSec = System.currentTimeMillis() / 1000L
                    lastPollCompletedMonoMs = nowMonoMs
                    lastFocusLat = safeFocusLat
                    lastFocusLon = safeFocusLon
                    lastPolledZoom = safeZoom
                    lastSelectedKey = selectedKey

                    for (f in freshBatch) {
                        val prevEntry = persistentFlights[f.icao24]
                        val prev = prevEntry?.flight
                        val isStaleFix = prev != null &&
                            prev.positionTimestampSec > 0L &&
                            f.positionTimestampSec > 0L &&
                            f.positionTimestampSec < prev.positionTimestampSec

                        val sanitizedIncoming = FlightDataParser.sanitizeLowAltitudeMlatSpike(prev, f)
                        val enriched = enrichFlightWithPrevious(prev, sanitizedIncoming, isStaleFix)
                        val wakeSnapshot = appendRollingWakePoint(
                            icao24 = enriched.icao24,
                            flight = enriched,
                            nowEpochSec = nowEpochSec,
                            minStepNm = 0.12,
                            skipAppend = isStaleFix
                        )

                        persistentFlights[enriched.icao24] = PersistentEntry(
                            flight = enriched.copy(recentWake = wakeSnapshot),
                            lastUpdatedMonoMs = if (isStaleFix) prevEntry.lastUpdatedMonoMs else nowMonoMs
                        )
                    }

                    if (regionalAndGlobalCount >= 5) {
                        val ttlMs = if (safeZoom >= 8.0f) 720_000L else 540_000L
                        val iterator = persistentFlights.entries.iterator()
                        while (iterator.hasNext()) {
                            val entry = iterator.next()
                            if (entry.key != selectedKey && (nowMonoMs - entry.value.lastUpdatedMonoMs) > ttlMs) {
                                val evictedHex = entry.key
                                iterator.remove()
                                rollingTracks.remove(evictedHex)
                                openSkyTrackCache.remove(evictedHex)
                            }
                        }
                    }

                    val activeList = persistentFlights.values
                        .map { it.flight }
                        .sortedWith(
                            compareByDescending<FlightState> { it.icao24 == selectedKey }
                                .thenBy {
                                    val d = FlightGeodesic.haversineNm(safeFocusLat, safeFocusLon, it.latitude, it.longitude)
                                    (d / 250.0).toInt()
                                }
                                .thenByDescending { it.callsign.isNotBlank() }
                        )
                        .take(10000)

                    if (activeList.isNotEmpty()) {
                        if (activeList.size >= 30 && (cycle % 4 == 0)) {
                            runCatching {
                                val tmpFile = File(cacheFile.parentFile, "live_flights_snapshot.json.tmp")
                                tmpFile.writeText(json.encodeToString(activeList.take(3500)))
                                tmpFile.renameTo(cacheFile)
                            }
                        }
                        Result.success(activeList)
                    } else {
                        val cached = readFreshDiskSnapshot(maxAgeSec = 180L)
                        if (cached.isNotEmpty()) {
                            Result.success(cached)
                        } else {
                            Result.failure(
                                IllegalStateException("ライブADS-Bサーバーに接続できませんでした。通信状態を確認して再試行してください。")
                            )
                        }
                    }
                }
            } finally {
                pollMutex.unlock()
            }
        }

    override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> =
        withContext(ioDispatcher) {
            val hex = flight.icao24.trim().lowercase(Locale.US)
            val nowMono = monoMs()
            val cachedEntry = openSkyTrackCache[hex]
            val isCacheFresh = if (cachedEntry != null) {
                val ttl = if (cachedEntry.points.isNotEmpty()) OPENSKY_TRACK_CACHE_TTL_MS else OPENSKY_TRACK_EMPTY_COOLDOWN_MS
                (nowMono - cachedEntry.fetchedAtMonoMs) in 0L..ttl
            } else {
                false
            }

            val openSkyTrack = if (hex.startsWith("~")) {
                emptyList()
            } else if (isCacheFresh && cachedEntry != null) {
                cachedEntry.points
            } else {
                val fetched = httpsGet(
                    "https://opensky-network.org/api/tracks/all?icao24=$hex&time=0",
                    timeoutMs = 5500
                )?.let { FlightDataParser.parseOpenSkyTrack(it) }.orEmpty()
                if (openSkyTrackCache.size > 1500) {
                    openSkyTrackCache.clear()
                }
                openSkyTrackCache[hex] = CachedOpenSkyTrack(
                    points = fetched,
                    fetchedAtMonoMs = monoMs()
                )
                fetched
            }

            val localHistory = rollingTracks[hex]?.let { synchronized(it) { it.toList() } }.orEmpty()
            // Deliver full sanitized chronological GPS history (both prior legs and active leg) so the UI
            // can render prior shifts/turnarounds in a distinct color while isolating the active leg for origin checks.
            val combined = if (openSkyTrack.isNotEmpty()) {
                openSkyTrack + localHistory
            } else {
                localHistory
            }
            FlightGeodesic.partitionTraveledTrackLegs(combined, flight).allCleanPoints
        }

    override suspend fun fetchSingleFlightLive(icao24: String): FlightState? =
        withContext(ioDispatcher) {
            val hex = icao24.trim().lowercase(Locale.US)
            if (hex.isBlank() || hex.startsWith("~")) return@withContext null
            val activeLocalAdsbUrl = localAdsbUrlProvider()?.trim()?.takeIf { it.isNotEmpty() }
            val localDirect = activeLocalAdsbUrl?.let { url ->
                LocalSdrAdsbClient.fetchLocalAircraftStates(url, httpGetOverride = localSdrHttpGetOverride)
                    .firstOrNull { it.icao24 == hex }
            }
            val fresh = localDirect
                ?: adsbFiSerializedGet("https://opendata.adsb.fi/api/v2/icao/$hex", timeoutMs = 4500)
                ?.let { FlightDataParser.parseAdsbLolStates(it) }
                ?.firstOrNull()
                ?: httpsGet("https://api.adsb.lol/v2/icao/$hex", timeoutMs = 4500)
                    ?.let { FlightDataParser.parseAdsbLolStates(it) }
                    ?.firstOrNull()
                ?: return@withContext null

            val nowMonoMs = monoMs()
            val nowEpochSec = System.currentTimeMillis() / 1000L
            val prevEntry = persistentFlights[hex]
            val prev = prevEntry?.flight
            val isStaleFix = prev != null &&
                prev.positionTimestampSec > 0L &&
                fresh.positionTimestampSec > 0L &&
                fresh.positionTimestampSec < prev.positionTimestampSec
            val cleanFresh = FlightDataParser.sanitizeLowAltitudeMlatSpike(prev, fresh)
            val enriched = enrichFlightWithPrevious(prev, cleanFresh, isStaleFix = isStaleFix)
            val wakeSnapshot = appendRollingWakePoint(
                icao24 = hex,
                flight = enriched,
                nowEpochSec = nowEpochSec,
                minStepNm = 0.08,
                skipAppend = isStaleFix
            )
            val stored = enriched.copy(recentWake = wakeSnapshot)
            persistentFlights[hex] = PersistentEntry(
                flight = stored,
                lastUpdatedMonoMs = if (isStaleFix) prevEntry.lastUpdatedMonoMs else nowMonoMs
            )
            stored
        }

    override suspend fun fetchAirportMetar(icao: String): MetarWeather? =
        withContext(ioDispatcher) {
            httpsGet(
                "https://aviationweather.gov/api/data/metar?ids=${icao.trim().uppercase(Locale.US)}&format=json",
                timeoutMs = 5000
            )?.let { FlightDataParser.parseMetarJson(it) }
        }

    override suspend fun fetchFlightRoute(callsign: String): FlightRouteInfo? =
        withContext(ioDispatcher) {
            val clean = callsign.trim().uppercase(Locale.US)
            if (clean.length < 3 || clean.none { it.isDigit() }) return@withContext null
            val normalized = FlightCallsignNormalizer.parse(clean)
            val cacheKey = normalized?.canonicalIcaoCallsign ?: clean
            routeCache[cacheKey]?.let { return@withContext it }
            val nowMono = monoMs()
            val missUntil = routeMissUntilMonoMs[cacheKey]
            if (missUntil != null && nowMono < missUntil) return@withContext null

            val candidates = buildList {
                if (normalized != null) {
                    addAll(normalized.candidateIcaoCallsigns)
                }
                add(clean)
                if (clean.length >= 5 && clean.substring(0, 3).all { it.isLetter() } && clean[3] == '0') {
                    val stripped = clean.substring(0, 3) + clean.substring(4).trimStart('0')
                    if (stripped.length >= 4) add(stripped)
                }
            }.distinct()

            var sawDefinitive404 = false
            var sawNetworkError = false
            for (cand in candidates) {
                val res = httpsGetWithStatus("https://api.adsbdb.com/v0/callsign/$cand", timeoutMs = 5500)
                if (res.code == -1) sawNetworkError = true
                if (res.code == 404) sawDefinitive404 = true
                val parsed = res.body?.let { FlightDataParser.parseAdsbDbRouteFull(it) }
                if (parsed != null && parsed.destination != null) {
                    val info = FlightRouteInfo(
                        callsign = cacheKey,
                        callsignIata = parsed.callsignIata ?: normalized?.canonicalIataFlight,
                        airlineNameEn = parsed.airlineNameEn,
                        airlineIcao = parsed.airlineIcao ?: normalized?.airlineIcao,
                        airlineIata = parsed.airlineIata ?: normalized?.airlineIata,
                        origin = parsed.origin,
                        destination = parsed.destination,
                        isConfirmedSchedule = true
                    )
                    if (routeCache.size > 2000) routeCache.clear()
                    routeCache[cacheKey] = info
                    return@withContext info
                }
            }

            for (cand in candidates) {
                val res = httpsGetWithStatus("https://hexdb.io/api/v1/route/icao/$cand", timeoutMs = 4500)
                if (res.code == -1) sawNetworkError = true
                if (res.code == 404) sawDefinitive404 = true
                val icaos = res.body?.let { FlightDataParser.extractHexDbRouteIcaos(it) }
                if (icaos != null) {
                    val originHub = resolveAirportByIcaoOrRemote(icaos.first)
                    val destHub = resolveAirportByIcaoOrRemote(icaos.second)
                    if (destHub != null) {
                        val info = FlightRouteInfo(
                            callsign = cacheKey,
                            callsignIata = normalized?.canonicalIataFlight,
                            airlineIcao = normalized?.airlineIcao,
                            airlineIata = normalized?.airlineIata,
                            origin = originHub,
                            destination = destHub,
                            isConfirmedSchedule = true
                        )
                        if (routeCache.size > 2000) routeCache.clear()
                        routeCache[cacheKey] = info
                        return@withContext info
                    }
                }
            }

            if (sawDefinitive404 && !sawNetworkError) {
                if (routeMissUntilMonoMs.size > 2000) routeMissUntilMonoMs.clear()
                routeMissUntilMonoMs[cacheKey] = monoMs() + 900_000L
            }
            null
        }

    private val airportByIata: Map<String, AirportHub> by lazy {
        WorldAirportCatalog.airports
            .filter { it.iata.length == 3 }
            .associateBy { it.iata.uppercase(Locale.US) }
    }

    fun resolveAirportByIcaoOrIata(codeRaw: String?): AirportHub? {
        if (codeRaw.isNullOrBlank()) return null
        val code = codeRaw.trim().uppercase(Locale.US)
        if (code.length == 4) {
            resolveAirportByIcaoOrRemote(code)?.let { return it }
        }
        if (code.length == 3) {
            airportByIata[code]?.let { return it }
        }
        return WorldAirportCatalog.findByIcao(code)
    }

    private fun resolveAirportByIcaoOrRemote(icao: String): AirportHub? {
        val code = icao.trim().uppercase(Locale.US)
        WorldAirportCatalog.findByIcao(code)?.let { return it }
        airportInfoCache[code]?.let { return it }
        val raw = httpsGet("https://hexdb.io/api/v1/airport/icao/$code", timeoutMs = 4000) ?: return null
        val parsed = FlightDataParser.parseHexDbAirportJson(raw) ?: return null
        airportInfoCache[code] = parsed
        return parsed
    }

    private val aircraftRegistryCache = ConcurrentHashMap<String, AircraftRegistryProfile>()
    private val aircraftRegistryMissUntilMonoMs = ConcurrentHashMap<String, Long>()

    override suspend fun fetchAircraftRegistryProfile(flight: FlightState): AircraftRegistryProfile? =
        withContext(ioDispatcher) {
            val hex = flight.icao24.trim().lowercase(Locale.US)
            if (hex.isBlank() || hex.startsWith("~")) return@withContext null
            aircraftRegistryCache[hex]?.let { return@withContext it }
            val nowMono = monoMs()
            val missUntil = aircraftRegistryMissUntilMonoMs[hex]
            if (missUntil != null && nowMono < missUntil) return@withContext null

            val liveType = flight.aircraftType?.trim()?.uppercase(Locale.US)
            fun isTypeCompatible(candidateType: String?): Boolean {
                if (liveType.isNullOrBlank() || candidateType.isNullOrBlank()) return true
                if (candidateType.equals(liveType, ignoreCase = true)) return true
                return AircraftCategoryCatalog.isRotorcraftType(candidateType) ==
                    AircraftCategoryCatalog.isRotorcraftType(liveType)
            }

            var sawNetworkError = false
            var saw404 = false

            // 1. Primary lookup by Mode-S hex on ADSBdb (with registration fallback if hex not indexed)
            val adsbHexRes = httpsGetWithStatus("https://api.adsbdb.com/v0/aircraft/$hex", timeoutMs = 4500)
            if (adsbHexRes.code == -1) sawNetworkError = true
            if (adsbHexRes.code == 404) saw404 = true
            var adsbProfile = adsbHexRes.body?.let { FlightDataParser.parseAdsbDbAircraftJson(it, hex) }
            if (adsbProfile == null && !flight.registration.isNullOrBlank()) {
                val regClean = flight.registration.trim().uppercase(Locale.US)
                val adsbRegRes = httpsGetWithStatus("https://api.adsbdb.com/v0/aircraft/$regClean", timeoutMs = 4500)
                if (adsbRegRes.code == -1) sawNetworkError = true
                adsbProfile = adsbRegRes.body?.let { FlightDataParser.parseAdsbDbAircraftJson(it, hex) }
            }

            val adsbTypeMatches = adsbProfile != null && isTypeCompatible(adsbProfile.icaoType)

            // 2. Secondary lookup on HexDB when ADSBdb missed, lacked an explicit owner, or had a stale reused registration (e.g. SLG2 vs AS50)
            val needsHexDb = adsbProfile == null || !adsbTypeMatches || adsbProfile.isOwnerRedactedPrivate
            val hexDbProfile = if (needsHexDb) {
                val hexRes = httpsGetWithStatus("https://hexdb.io/api/v1/aircraft/${hex.uppercase(Locale.US)}", timeoutMs = 4500)
                if (hexRes.code == -1) sawNetworkError = true
                if (hexRes.code == 404) saw404 = true
                hexRes.body?.let { FlightDataParser.parseHexDbAircraftJson(it, hex) }
            } else {
                null
            }
            val hexTypeMatches = hexDbProfile != null && isTypeCompatible(hexDbProfile.icaoType)

            val resolved: AircraftRegistryProfile? = when {
                adsbProfile != null && adsbTypeMatches -> {
                    val bestOwner = when {
                        !adsbProfile.isOwnerRedactedPrivate -> adsbProfile.registeredOwner
                        hexDbProfile != null && hexTypeMatches && !hexDbProfile.isOwnerRedactedPrivate -> hexDbProfile.registeredOwner
                        else -> adsbProfile.registeredOwner
                    }
                    adsbProfile.copy(
                        manufacturer = adsbProfile.manufacturer ?: hexDbProfile?.takeIf { hexTypeMatches }?.manufacturer,
                        modelName = adsbProfile.modelName ?: hexDbProfile?.takeIf { hexTypeMatches }?.modelName,
                        registeredOwner = bestOwner,
                        isOwnerRedactedPrivate = bestOwner.isNullOrBlank() || bestOwner.equals("Private", ignoreCase = true)
                    )
                }
                hexDbProfile != null && hexTypeMatches -> {
                    hexDbProfile.copy(
                        countryNameEn = hexDbProfile.countryNameEn ?: adsbProfile?.countryNameEn
                    )
                }
                adsbProfile != null -> {
                    // Reused registration with mismatched airframe type (e.g. OO-STZ SLG2 vs live AS50):
                    // preserve country & redacted-private status while discarding stale fixed-wing model/owner.
                    AircraftRegistryProfile(
                        icao24 = hex,
                        registration = flight.registration ?: adsbProfile.registration,
                        icaoType = liveType,
                        manufacturer = null,
                        modelName = null,
                        registeredOwner = if (adsbProfile.isOwnerRedactedPrivate) "Private" else null,
                        isOwnerRedactedPrivate = adsbProfile.isOwnerRedactedPrivate,
                        countryNameEn = adsbProfile.countryNameEn
                    )
                }
                else -> null
            }

            if (resolved != null) {
                if (aircraftRegistryCache.size > 2000) aircraftRegistryCache.clear()
                aircraftRegistryCache[hex] = resolved
                return@withContext resolved
            }

            if (saw404 && !sawNetworkError) {
                if (aircraftRegistryMissUntilMonoMs.size > 2000) aircraftRegistryMissUntilMonoMs.clear()
                aircraftRegistryMissUntilMonoMs[hex] = monoMs() + 900_000L
            }
            null
        }
}
