package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot
import com.ren.worldflighttracker.domain.model.ByokScheduleSource
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Optional BYOK schedule & gate lookup abstraction.
 *
 * Returns `null` immediately when no schedule API key is configured, preserving 100% free Zero-Key
 * operation without network calls.
 */
interface FlightScheduleProvider {
    suspend fun fetchScheduleOrTimetable(
        callsignOrFlightNumber: String,
        apiKey: String,
        isCurrentlyAirborne: Boolean
    ): ByokFlightScheduleSnapshot?
}

/**
 * Free-tier BYOK client for **AirLabs API v9** (`https://airlabs.co/api/v9/`):
 *
 * - **Quota-Safe 10-Minute Cache**: Caches lookups per flight designator for 10 minutes (`600_000 ms`)
 *   so 5-second ADS-B radar refreshes never consume the user's 1,000 req/month free quota.
 * - **Automatic Today -> 1-Month-Ahead Fallback**:
 *   1. When [isCurrentlyAirborne] is `true`, queries `/api/v9/flight` first (provides live `reg_number`,
 *      terminals, gates, baggage belt, scheduled/estimated times, and delay minutes in 1 call),
 *      falling back to `/api/v9/schedules` if needed.
 *   2. When [isCurrentlyAirborne] is `false` (unflown flight search), queries `/api/v9/schedules`
 *      first to detect flights departing later today (~10h window -> **Live Today Pre-Departure Mode**),
 *      and if not found today (e.g. **1-month-ahead trip search**), automatically falls back to
 *      `/api/v9/routes` (**Pre-Flight Planning Mode** with regular departure/arrival times,
 *      operating days of week, and standard terminals).
 */
class AirLabsByokScheduleClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val monoClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val httpsFetcher: suspend (String) -> String? = ::defaultHttpsGet
) : FlightScheduleProvider {

    private data class CachedEntry(
        val snapshot: ByokFlightScheduleSnapshot?,
        val fetchedAtMonoMs: Long
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    override suspend fun fetchScheduleOrTimetable(
        callsignOrFlightNumber: String,
        apiKey: String,
        isCurrentlyAirborne: Boolean
    ): ByokFlightScheduleSnapshot? = withContext(ioDispatcher) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext null

        val parsed = FlightCallsignNormalizer.parse(callsignOrFlightNumber)
        val rawClean = callsignOrFlightNumber.trim().uppercase(Locale.US)
        val icaoCode = parsed?.canonicalIcaoCallsign ?: rawClean.takeIf { it.length >= 4 }
        val iataCode = parsed?.canonicalIataFlight ?: rawClean.takeIf { it.length in 3..6 }
        val cacheKey = "${icaoCode ?: iataCode ?: return@withContext null}|$isCurrentlyAirborne"

        val nowMono = monoClockMs()
        val cached = cache[cacheKey]
        if (cached != null) {
            val ttl = if (cached.snapshot != null) CACHE_HIT_TTL_MS else CACHE_MISS_TTL_MS
            if ((nowMono - cached.fetchedAtMonoMs) in 0L..ttl) {
                return@withContext cached.snapshot
            }
        }

        val queryParamPair = when {
            !iataCode.isNullOrBlank() -> "flight_iata" to iataCode
            !icaoCode.isNullOrBlank() -> "flight_icao" to icaoCode
            else -> return@withContext null
        }
        val secondaryParamPair = if (queryParamPair.first == "flight_iata" && !icaoCode.isNullOrBlank()) {
            "flight_icao" to icaoCode
        } else {
            null
        }

        var resolved: ByokFlightScheduleSnapshot? = null

        if (isCurrentlyAirborne) {
            resolved = queryEndpoint("flight", queryParamPair, cleanKey) {
                parseFlightOrSchedulesJson(it)
            } ?: secondaryParamPair?.let { alt ->
                queryEndpoint("flight", alt, cleanKey) { parseFlightOrSchedulesJson(it) }
            }
            if (resolved == null) {
                resolved = queryEndpoint("schedules", queryParamPair, cleanKey) {
                    parseFlightOrSchedulesJson(it)
                }
            }
        } else {
            // 1. Check today's operational window (~10h ahead) via /schedules
            resolved = queryEndpoint("schedules", queryParamPair, cleanKey) {
                parseFlightOrSchedulesJson(it)
            } ?: secondaryParamPair?.let { alt ->
                queryEndpoint("schedules", alt, cleanKey) { parseFlightOrSchedulesJson(it) }
            }
            // 2. Fallback to recurring regular airline timetable via /routes (works 1+ months ahead!)
            if (resolved == null) {
                resolved = queryEndpoint("routes", queryParamPair, cleanKey) {
                    parseRoutesJson(it)
                } ?: secondaryParamPair?.let { alt ->
                    queryEndpoint("routes", alt, cleanKey) { parseRoutesJson(it) }
                }
            }
        }

        if (cache.size > 500) cache.clear()
        cache[cacheKey] = CachedEntry(resolved, monoClockMs())
        resolved
    }

    private suspend fun queryEndpoint(
        endpoint: String,
        param: Pair<String, String>,
        apiKey: String,
        parser: (String) -> ByokFlightScheduleSnapshot?
    ): ByokFlightScheduleSnapshot? {
        val encodedVal = URLEncoder.encode(param.second, "UTF-8")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
        val url = "https://airlabs.co/api/v9/$endpoint?${param.first}=$encodedVal&api_key=$encodedKey"
        val body = httpsFetcher(url) ?: return null
        return parser(body)
    }

    companion object {
        private const val CACHE_HIT_TTL_MS = 600_000L // 10 minutes
        private const val CACHE_MISS_TTL_MS = 180_000L // 3 minutes

        private val lenientJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private fun defaultHttpsGet(urlString: String): String? {
            val conn = (URL(urlString).openConnection() as? HttpsURLConnection) ?: return null
            return try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 6_500
                conn.readTimeout = 6_500
                conn.setRequestProperty("User-Agent", "WorldFlightTracker/1.0.1 (Android Space Radar)")
                conn.setRequestProperty("Accept", "application/json")
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                conn.disconnect()
            }
        }

        private fun JsonElement?.asCleanString(): String? {
            if (this == null || this is JsonNull) return null
            if (this is JsonArray) {
                return this.mapNotNull { it.asCleanString() }
                    .filter { it.isNotBlank() }
                    .joinToString("/")
                    .takeIf { it.isNotBlank() }
            }
            val p = this as? JsonPrimitive ?: return null
            return p.contentOrNull?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        }

        private fun JsonElement?.asCleanInt(): Int? {
            val p = this as? JsonPrimitive ?: return null
            return p.intOrNull ?: p.doubleOrNull?.takeIf { it.isFinite() }?.toInt()
        }

        private fun JsonElement?.asCleanLong(): Long? {
            val p = this as? JsonPrimitive ?: return null
            return p.longOrNull ?: p.doubleOrNull?.takeIf { it.isFinite() }?.toLong()
        }

        /**
         * Parses AirLabs `/api/v9/flight` (`response: {...}`) and `/api/v9/schedules` (`response: [{...}]`).
         */
        fun parseFlightOrSchedulesJson(rawJson: String): ByokFlightScheduleSnapshot? {
            if (rawJson.isBlank()) return null
            val root = runCatching { lenientJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
                ?: return null
            if (root["error"] is JsonObject) return null

            val itemObj: JsonObject = when (val resp = root["response"]) {
                is JsonObject -> resp
                is JsonArray -> {
                    // Prefer an active or scheduled entry over an older landed leg when multiple rows exist
                    val objects = resp.mapNotNull { it as? JsonObject }
                    objects.firstOrNull {
                        val st = it["status"].asCleanString()?.lowercase(Locale.US)
                        st == "active" || st == "en-route" || st == "scheduled"
                    } ?: objects.firstOrNull()
                }
                else -> null
            } ?: return null

            val depIcao = itemObj["dep_icao"].asCleanString()?.uppercase(Locale.US)
            val depIata = itemObj["dep_iata"].asCleanString()?.uppercase(Locale.US)
            val arrIcao = itemObj["arr_icao"].asCleanString()?.uppercase(Locale.US)
            val arrIata = itemObj["arr_iata"].asCleanString()?.uppercase(Locale.US)
            if (depIcao == null && depIata == null && arrIcao == null && arrIata == null) return null

            return ByokFlightScheduleSnapshot(
                source = ByokScheduleSource.LIVE_TODAY_SCHEDULE,
                flightIata = itemObj["flight_iata"].asCleanString()?.uppercase(Locale.US),
                flightIcao = itemObj["flight_icao"].asCleanString()?.uppercase(Locale.US),
                airlineIata = itemObj["airline_iata"].asCleanString()?.uppercase(Locale.US),
                airlineIcao = itemObj["airline_icao"].asCleanString()?.uppercase(Locale.US),
                depIcao = depIcao,
                depIata = depIata,
                arrIcao = arrIcao,
                arrIata = arrIata,
                depTerminal = itemObj["dep_terminal"].asCleanString(),
                depGate = itemObj["dep_gate"].asCleanString(),
                arrTerminal = itemObj["arr_terminal"].asCleanString(),
                arrGate = itemObj["arr_gate"].asCleanString(),
                arrBaggage = itemObj["arr_baggage"].asCleanString(),
                scheduledDepLocal = itemObj["dep_time"].asCleanString(),
                estimatedDepLocal = itemObj["dep_estimated"].asCleanString() ?: itemObj["dep_actual"].asCleanString(),
                scheduledArrLocal = itemObj["arr_time"].asCleanString(),
                estimatedArrLocal = itemObj["arr_estimated"].asCleanString() ?: itemObj["arr_actual"].asCleanString(),
                scheduledDepEpochSec = itemObj["dep_time_ts"].asCleanLong(),
                estimatedDepEpochSec = itemObj["dep_estimated_ts"].asCleanLong() ?: itemObj["dep_actual_ts"].asCleanLong(),
                scheduledArrEpochSec = itemObj["arr_time_ts"].asCleanLong(),
                estimatedArrEpochSec = itemObj["arr_estimated_ts"].asCleanLong() ?: itemObj["arr_actual_ts"].asCleanLong(),
                delayMinutes = itemObj["delayed"].asCleanInt(),
                depDelayMinutes = itemObj["dep_delayed"].asCleanInt(),
                arrDelayMinutes = itemObj["arr_delayed"].asCleanInt(),
                statusRaw = itemObj["status"].asCleanString(),
                assignedAircraftReg = itemObj["reg_number"].asCleanString()?.uppercase(Locale.US),
                aircraftIcaoType = itemObj["aircraft_icao"].asCleanString()?.uppercase(Locale.US),
                durationMinutes = itemObj["duration"].asCleanInt()
            )
        }

        /**
         * Parses AirLabs `/api/v9/routes` (`response: [{...}]`) for recurring regular timetables
         * (applicable to future flights such as 1-month-ahead travel planning).
         */
        fun parseRoutesJson(rawJson: String): ByokFlightScheduleSnapshot? {
            if (rawJson.isBlank()) return null
            val root = runCatching { lenientJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
                ?: return null
            if (root["error"] is JsonObject) return null

            val itemObj: JsonObject = when (val resp = root["response"]) {
                is JsonArray -> resp.firstOrNull() as? JsonObject
                is JsonObject -> resp
                else -> null
            } ?: return null

            val depIcao = itemObj["dep_icao"].asCleanString()?.uppercase(Locale.US)
            val depIata = itemObj["dep_iata"].asCleanString()?.uppercase(Locale.US)
            val arrIcao = itemObj["arr_icao"].asCleanString()?.uppercase(Locale.US)
            val arrIata = itemObj["arr_iata"].asCleanString()?.uppercase(Locale.US)
            if (depIcao == null && depIata == null && arrIcao == null && arrIata == null) return null

            val daysList = when (val dElem = itemObj["days"]) {
                is JsonArray -> dElem.mapNotNull { it.asCleanString() }
                is JsonPrimitive -> dElem.contentOrNull?.split(',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                else -> emptyList()
            }

            return ByokFlightScheduleSnapshot(
                source = ByokScheduleSource.RECURRING_TIMETABLE,
                flightIata = itemObj["flight_iata"].asCleanString()?.uppercase(Locale.US),
                flightIcao = itemObj["flight_icao"].asCleanString()?.uppercase(Locale.US),
                airlineIata = itemObj["airline_iata"].asCleanString()?.uppercase(Locale.US),
                airlineIcao = itemObj["airline_icao"].asCleanString()?.uppercase(Locale.US),
                depIcao = depIcao,
                depIata = depIata,
                arrIcao = arrIcao,
                arrIata = arrIata,
                depTerminal = itemObj["dep_terminals"].asCleanString() ?: itemObj["dep_terminal"].asCleanString(),
                arrTerminal = itemObj["arr_terminals"].asCleanString() ?: itemObj["arr_terminal"].asCleanString(),
                scheduledDepLocal = itemObj["dep_time"].asCleanString(),
                scheduledArrLocal = itemObj["arr_time"].asCleanString(),
                operatingDays = daysList,
                durationMinutes = itemObj["duration"].asCleanInt()
            )
        }
    }
}
