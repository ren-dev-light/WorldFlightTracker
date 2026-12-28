package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AircraftRegistryProfile
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TrackPoint
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Stateless JSON parsers and packet sanitizers for public aviation telemetry APIs:
 * - **OpenSky Network** (`/api/states/all` global state vectors & `/api/tracks/all` historical paths)
 * - **adsb.fi / adsb.lol v2** (`/api/v2/lat/...` & `/v2/icao/...` rich Mode-S / ADS-B / FMS fields)
 * - **NOAA / AviationWeather.gov** (`/api/data/metar` live airport wind & QNH pressure)
 * - **ADSBdb & HexDB** (callsign-to-schedule origin/destination route lookups)
 */
object FlightDataParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private const val METERS_TO_FEET = 3.28084
    private const val MPS_TO_KNOTS = 1.94384

    private fun JsonElement?.asDouble(): Double? =
        (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

    private fun JsonElement?.asFloat(): Float? =
        (this as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

    private fun JsonElement?.asInt(): Int? {
        val p = this as? JsonPrimitive ?: return null
        p.intOrNull?.let { return it }
        val d = p.doubleOrNull ?: return null
        return if (d.isFinite() && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) {
            d.roundToInt()
        } else {
            null
        }
    }

    private fun JsonElement?.asLong(): Long? {
        val p = this as? JsonPrimitive ?: return null
        p.longOrNull?.let { return it }
        val d = p.doubleOrNull ?: return null
        return if (d.isFinite() && d in Long.MIN_VALUE.toDouble()..Long.MAX_VALUE.toDouble()) {
            d.toLong()
        } else {
            null
        }
    }

    private fun JsonElement?.asBoolean(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

    private fun JsonElement?.asString(): String? {
        if (this == null || this is JsonNull) return null
        val p = this as? JsonPrimitive ?: return null
        return p.contentOrNull?.takeIf { !it.equals("null", ignoreCase = true) && it.isNotBlank() }
    }

    fun parseOpenSkyStates(jsonString: String): List<FlightState> {
        if (jsonString.isBlank()) return emptyList()
        val root = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val snapshotSec = root["time"].asLong() ?: (System.currentTimeMillis() / 1000L)
        val statesArray = root["states"] as? JsonArray ?: return emptyList()

        val result = ArrayList<FlightState>(statesArray.size.coerceAtMost(6000))
        for (item in statesArray) {
            val row = item as? JsonArray ?: continue
            if (row.size < 12) continue
            val icao24 = row[0].asString()?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: continue
            val lon = row[5].asDouble() ?: continue
            val lat = row[6].asDouble() ?: continue
            if (lat !in -89.999..89.999 || lon !in -180.0..180.0) continue

            val callsign = row[1].asString()?.trim().orEmpty()
            val originCountry = row[2].asString()?.trim().orEmpty().ifEmpty { "Unknown" }
            val posTimeSec = row[3].asLong() ?: row[4].asLong() ?: snapshotSec
            val lastContact = row[4].asLong() ?: posTimeSec
            val baroAltM = row[7].asDouble()?.takeIf { it >= -400.0 }
            val geoAltM = if (row.size > 13) row[13].asDouble()?.takeIf { it >= -400.0 } else null
            val onGround = row[8].asBoolean() ?: false
            val velocityMps = row[9].asDouble() ?: 0.0
            val heading = row[10].asFloat() ?: 0f
            val vertRateMps = row[11].asDouble() ?: 0.0
            val squawk = if (row.size > 14) row[14].asString()?.trim() else null

            val altFeet = if (onGround) {
                0
            } else {
                ((baroAltM ?: geoAltM ?: 0.0) * METERS_TO_FEET).roundToInt().coerceIn(0, 85_000)
            }

            result.add(
                FlightState(
                    icao24 = icao24,
                    callsign = callsign,
                    originCountry = originCountry,
                    latitude = lat,
                    longitude = lon,
                    altitudeFeet = altFeet,
                    groundSpeedKnots = (velocityMps * MPS_TO_KNOTS).roundToInt().coerceIn(0, 2_200),
                    headingDeg = ((heading % 360f) + 360f) % 360f,
                    verticalRateFpm = (vertRateMps * METERS_TO_FEET * 60.0).roundToInt().coerceIn(-30_000, 30_000),
                    onGround = onGround,
                    squawk = squawk,
                    lastContactSec = lastContact,
                    positionTimestampSec = posTimeSec
                )
            )
        }
        return result
    }

    fun parseOpenSkyTrack(jsonString: String): List<TrackPoint> {
        if (jsonString.isBlank()) return emptyList()
        val root = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val pathArray = root["path"] as? JsonArray ?: return emptyList()
        val points = ArrayList<TrackPoint>(pathArray.size)
        for (item in pathArray) {
            val wp = item as? JsonArray ?: continue
            if (wp.size < 4) continue
            val ts = wp[0].asLong() ?: continue
            val lat = wp[1].asDouble() ?: continue
            val lon = wp[2].asDouble() ?: continue
            val altM = wp[3].asDouble() ?: 0.0
            val trackHdg = if (wp.size > 4) wp[4].asFloat()?.let { ((it % 360f) + 360f) % 360f } else null
            val isOnGround = wp.size > 5 && (wp[5].asBoolean() == true)
            if (lat in -89.999..89.999 && lon in -180.0..180.0) {
                points.add(
                    TrackPoint(
                        timestampSec = ts,
                        latitude = lat,
                        longitude = lon,
                        altitudeFeet = if (isOnGround) 0 else (altM * METERS_TO_FEET).roundToInt().coerceIn(0, 85_000),
                        headingDeg = trackHdg
                    )
                )
            }
        }
        return points.sortedBy { it.timestampSec }
    }

    /**
     * Parses v2 ADS-B responses from both `opendata.adsb.fi` (`"aircraft": [...]`, `"now"` in sec)
     * and `api.adsb.lol` (`"ac": [...]`, `"now"` in ms), including Mode-S EHS / FMS autopilot
     * targets (`nav_altitude_mcp`, `nav_heading`, `roll`, `track_rate`, `tas`, `ias`).
     */
    fun parseAdsbLolStates(jsonString: String): List<FlightState> {
        if (jsonString.isBlank()) return emptyList()
        val root = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val acArray = (root["ac"] as? JsonArray) ?: (root["aircraft"] as? JsonArray) ?: return emptyList()
        val rawNow = root["now"].asDouble()
        val nowSec = if (rawNow != null && rawNow > 0.0) {
            if (rawNow > 1.0e11) (rawNow / 1000.0).toLong() else rawNow.toLong()
        } else {
            System.currentTimeMillis() / 1000L
        }

        val result = ArrayList<FlightState>(acArray.size)
        for (item in acArray) {
            val obj = item as? JsonObject ?: continue
            val hex = obj["hex"].asString()?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: continue
            val lat = obj["lat"].asDouble() ?: continue
            val lon = obj["lon"].asDouble() ?: continue
            if (lat !in -89.999..89.999 || lon !in -180.0..180.0) continue

            val rawSeenPos = obj["seen_pos"].asDouble() ?: obj["seen"].asDouble() ?: 0.0
            if (rawSeenPos > 300.0) continue

            val callsign = obj["flight"].asString()?.trim().orEmpty()
            val reg = obj["r"].asString()?.trim()
            val acType = obj["t"].asString()?.trim()
            val acDesc = obj["desc"].asString()?.trim()
            val ownOp = obj["ownOp"].asString()?.trim()
            val dbFlags = obj["dbFlags"].asInt() ?: 0
            val isMilOrGov = (dbFlags and 1) != 0
            val rawAltBaro = obj["alt_baro"] ?: obj["altitude"]
            val isGround = rawAltBaro.asString()?.trim()?.equals("ground", ignoreCase = true) == true
            val altFeet = if (isGround) {
                0
            } else {
                rawAltBaro.asInt() ?: obj["alt_geom"].asInt() ?: 0
            }
            val gsKnots = (obj["gs"].asDouble() ?: obj["speed"].asDouble() ?: 0.0).roundToInt().coerceIn(0, 2_200)
            val heading = obj["track"].asFloat()
                ?: obj["true_heading"].asFloat()
                ?: obj["mag_heading"].asFloat()
                ?: 0f
            val vertRate = (obj["baro_rate"].asInt() ?: obj["geom_rate"].asInt() ?: obj["vert_rate"].asInt() ?: 0)
                .coerceIn(-30_000, 30_000)
            val seenPosAgeSec = rawSeenPos.coerceIn(0.0, 300.0).roundToInt()
            val posTimeSec = (nowSec - seenPosAgeSec).coerceAtLeast(1L)

            result.add(
                FlightState(
                    icao24 = hex,
                    callsign = callsign,
                    originCountry = inferCountryFromRegistrationOrHex(reg, hex),
                    latitude = lat,
                    longitude = lon,
                    altitudeFeet = altFeet.coerceIn(0, 85_000),
                    groundSpeedKnots = gsKnots,
                    headingDeg = ((heading % 360f) + 360f) % 360f,
                    verticalRateFpm = vertRate,
                    onGround = isGround,
                    squawk = obj["squawk"].asString()?.trim(),
                    registration = reg,
                    aircraftType = acType,
                    aircraftDescription = acDesc,
                    registeredOwner = ownOp,
                    isMilitaryOrGovFlag = isMilOrGov,
                    navTargetAltitudeFeet = (obj["nav_altitude_mcp"].asInt() ?: obj["nav_altitude_fms"].asInt())
                        ?.takeIf { it in 0..85_000 },
                    navTargetHeadingDeg = obj["nav_heading"].asFloat()?.let { ((it % 360f) + 360f) % 360f },
                    navQnhHpa = obj["nav_qnh"].asDouble()?.takeIf { it in 850.0..1100.0 },
                    rollDeg = obj["roll"].asFloat()?.coerceIn(-60f, 60f),
                    trackRateDegPerSec = obj["track_rate"].asFloat()?.coerceIn(-6f, 6f),
                    magneticHeadingDeg = obj["mag_heading"].asFloat()?.let { ((it % 360f) + 360f) % 360f },
                    trueNoseHeadingDeg = obj["true_heading"].asFloat()?.let { ((it % 360f) + 360f) % 360f },
                    trueAirspeedKnots = obj["tas"].asInt()?.takeIf { it in 1..2_400 },
                    indicatedAirspeedKnots = obj["ias"].asInt()?.takeIf { it in 1..1_500 },
                    lastContactSec = nowSec,
                    positionTimestampSec = posTimeSec
                )
            )
        }
        return result
    }

    internal fun inferCountryFromRegistrationOrHex(reg: String?, hex: String): String {
        val r = reg?.trim()?.uppercase(Locale.US).orEmpty()
        val h = hex.trim().lowercase(Locale.US)
        val h3 = h.take(3)
        return when {
            r.startsWith("JA") || h.startsWith("84") || h.startsWith("85") || h.startsWith("86") || h.startsWith("87") -> "Japan"
            r.startsWith("N") || h.startsWith("a") -> "United States"
            r.startsWith("C-") || h.startsWith("c0") -> "Canada"
            r.startsWith("G-") || h.startsWith("40") -> "United Kingdom"
            r.startsWith("D-") || h.startsWith("3c") -> "Germany"
            r.startsWith("F-") || h.startsWith("39") -> "France"
            r.startsWith("OO-") || h3 in "448".."44f" -> "Belgium"
            r.startsWith("OE-") || h3 in "440".."447" -> "Austria"
            r.startsWith("PH-") || h3 in "480".."487" -> "Netherlands"
            r.startsWith("SP-") || h3 in "488".."48f" -> "Poland"
            r.startsWith("HB-") || h3 in "4b0".."4b7" -> "Switzerland"
            r.startsWith("TC-") || h3 in "4b8".."4bf" -> "Turkey"
            r.startsWith("EC-") || h.startsWith("34") -> "Spain"
            r.startsWith("I-") || h.startsWith("30") -> "Italy"
            r.startsWith("EI-") || h3 in "4ca".."4cf" || (h.startsWith("4c") && r.startsWith("EI")) -> "Ireland"
            r.startsWith("OY-") || h3 in "458".."45f" -> "Denmark"
            r.startsWith("OH-") || h3 in "460".."467" -> "Finland"
            r.startsWith("SX-") || h3 in "468".."46f" -> "Greece"
            r.startsWith("HA-") || h3 in "470".."477" -> "Hungary"
            r.startsWith("LN-") || h3 in "478".."47f" -> "Norway"
            r.startsWith("CS-") || h3 in "490".."497" -> "Portugal"
            r.startsWith("OK-") || h3 in "498".."49f" -> "Czechia"
            r.startsWith("YR-") || h3 in "4a0".."4a7" -> "Romania"
            r.startsWith("SE-") || h3 in "4a8".."4af" -> "Sweden"
            r.startsWith("LX-") || h.startsWith("4d0") -> "Luxembourg"
            r.startsWith("HL") || h3 in "718".."71f" || h.startsWith("71") && r.startsWith("HL") -> "South Korea"
            r.startsWith("HZ-") || h3 in "710".."717" -> "Saudi Arabia"
            r.startsWith("4X-") || h3 in "738".."73f" -> "Israel"
            r.startsWith("B-H") || r.startsWith("B-K") || r.startsWith("B-L") || h.startsWith("780") -> "Hong Kong"
            (r.startsWith("B-") && r.length == 7) || h.startsWith("899") -> "Taiwan"
            r.startsWith("B-") || h.startsWith("78") || h.startsWith("79") || h.startsWith("7a") -> "China"
            r.startsWith("VT-") || h.startsWith("80") -> "India"
            r.startsWith("PK-") || h.startsWith("8a") -> "Indonesia"
            r.startsWith("9V-") || h.startsWith("76") -> "Singapore"
            r.startsWith("HS-") || h.startsWith("880") || h.startsWith("881") -> "Thailand"
            r.startsWith("VN-") || h.startsWith("888") -> "Vietnam"
            r.startsWith("9M-") || h.startsWith("750") -> "Malaysia"
            r.startsWith("RP-") || h.startsWith("758") -> "Philippines"
            r.startsWith("A6-") || h.startsWith("896") -> "UAE"
            r.startsWith("A7-") || h.startsWith("06a") -> "Qatar"
            r.startsWith("VH-") || h.startsWith("7c") -> "Australia"
            r.startsWith("ZK-") || h.startsWith("c8") -> "New Zealand"
            r.startsWith("XA-") || r.startsWith("XB-") || r.startsWith("XC-") || h.startsWith("0d") -> "Mexico"
            r.startsWith("PR-") || r.startsWith("PP-") || r.startsWith("PT-") || r.startsWith("PS-") || h.startsWith("e4") -> "Brazil"
            r.startsWith("LV-") || h.startsWith("e0") -> "Argentina"
            r.startsWith("CC-") || h.startsWith("e80") -> "Chile"
            r.startsWith("ZS-") || r.startsWith("ZT-") || r.startsWith("ZU-") || h3 in "008".."00f" -> "South Africa"
            else -> "International"
        }
    }

    private val metarQnhRegex = Regex("\\bQ(\\d{4})\\b")
    private val metarAltimInHgRegex = Regex("\\bA(\\d{4})\\b")

    fun parseMetarJson(jsonString: String): MetarWeather? {
        if (jsonString.isBlank()) return null
        val parsed = runCatching { lenientJson.parseToJsonElement(jsonString) }.getOrNull() ?: return null
        val arr = when (parsed) {
            is JsonArray -> parsed
            is JsonObject -> parsed["data"] as? JsonArray
            else -> null
        } ?: return null
        val obj = arr.firstOrNull() as? JsonObject ?: return null
        val icao = obj["icaoId"].asString()?.trim()?.uppercase(Locale.US) ?: return null
        val rawOb = obj["rawOb"].asString().orEmpty()
        val rawAltim = obj["altim"].asDouble()
        val qnhHpa = when {
            rawAltim != null && rawAltim in 25.0..33.0 -> (rawAltim * 33.86389).roundToInt()
            rawAltim != null && rawAltim in 850.0..1100.0 -> rawAltim.roundToInt()
            else -> {
                metarQnhRegex.find(rawOb)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: metarAltimInHgRegex.find(rawOb)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        ((it / 100.0) * 33.86389).roundToInt()
                    }
            }
        }
        return MetarWeather(
            icao = icao,
            windDirDeg = obj["wdir"].asInt()?.takeIf { it in 0..360 },
            windSpeedKt = obj["wspd"].asInt()?.takeIf { it in 0..250 },
            tempCelsius = obj["temp"].asDouble()?.roundToInt()?.takeIf { it in -90..70 },
            qnhHpa = qnhHpa,
            rawMetar = rawOb
        )
    }

    data class ParsedAdsbDbRoute(
        val origin: AirportHub?,
        val destination: AirportHub?,
        val callsignIata: String?,
        val airlineNameEn: String?,
        val airlineIcao: String?,
        val airlineIata: String?
    )

    fun parseAdsbDbRouteFull(jsonString: String): ParsedAdsbDbRoute? {
        if (jsonString.isBlank()) return null
        val root = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return null
        val respObj = root["response"] as? JsonObject ?: return null
        val routeObj = respObj["flightroute"] as? JsonObject ?: return null

        fun cleanAirportName(rawName: String, city: String?): String {
            val baseName = rawName.substringBefore("/").trim()
            return if (!city.isNullOrBlank() && !baseName.contains(city, ignoreCase = true)) {
                "$baseName ($city)"
            } else {
                baseName
            }
        }

        fun parseEndpoint(ep: JsonObject?): AirportHub? {
            if (ep == null) return null
            val icao = ep["icao_code"].asString()?.trim()?.uppercase(Locale.US) ?: return null
            WorldAirportCatalog.findByIcao(icao)?.let { return it }
            val lat = ep["latitude"].asDouble() ?: return null
            val lon = ep["longitude"].asDouble() ?: return null
            if (lat !in -89.999..89.999 || lon !in -180.0..180.0 || (abs(lat) < 1e-4 && abs(lon) < 1e-4)) {
                return null
            }
            val iata = ep["iata_code"].asString()?.trim()?.uppercase(Locale.US).orEmpty()
            val rawName = ep["name"].asString() ?: icao
            val city = ep["municipality"].asString()
            val countryIso = ep["country_iso_name"].asString()?.trim()?.uppercase(Locale.US) ?: ""
            val displayJa = cleanAirportName(rawName, city)
            return AirportHub(
                icao = icao,
                iata = iata,
                nameEn = rawName.substringBefore("/").trim(),
                nameJa = displayJa,
                countryCode = countryIso,
                latitude = lat,
                longitude = lon,
                towerFreqMhz = "118.100",
                approachFreqMhz = "119.100",
                centerName = "${city ?: icao} Control",
                centerFreqMhz = "124.100",
                liveAtcFeedId = if (countryIso in setOf("US", "CA", "KR", "TW", "HK", "AU", "NZ", "NL", "CH", "IE", "SE")) icao.lowercase(Locale.US) else null
            )
        }

        val origin = parseEndpoint(routeObj["origin"] as? JsonObject)
        val dest = parseEndpoint(routeObj["destination"] as? JsonObject)
        if (origin == null && dest == null) return null
        val airlineObj = routeObj["airline"] as? JsonObject
        return ParsedAdsbDbRoute(
            origin = origin,
            destination = dest,
            callsignIata = routeObj["callsign_iata"].asString()?.trim()?.uppercase(Locale.US),
            airlineNameEn = airlineObj?.get("name").asString(),
            airlineIcao = airlineObj?.get("icao").asString()?.trim()?.uppercase(Locale.US),
            airlineIata = airlineObj?.get("iata").asString()?.trim()?.uppercase(Locale.US)
        )
    }

    fun parseAdsbDbRouteJson(jsonString: String): Pair<AirportHub?, AirportHub?>? {
        val full = parseAdsbDbRouteFull(jsonString) ?: return null
        return full.origin to full.destination
    }

    fun parseHexDbAirportJson(jsonString: String): AirportHub? {
        if (jsonString.isBlank()) return null
        val obj = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return null
        val icao = obj["icao"].asString()?.trim()?.uppercase(Locale.US) ?: return null
        WorldAirportCatalog.findByIcao(icao)?.let { return it }
        val lat = obj["latitude"].asDouble() ?: return null
        val lon = obj["longitude"].asDouble() ?: return null
        if (lat !in -89.999..89.999 || lon !in -180.0..180.0 || (abs(lat) < 1e-4 && abs(lon) < 1e-4)) {
            return null
        }
        val iata = obj["iata"].asString()?.trim()?.uppercase(Locale.US).orEmpty()
        val name = obj["airport"].asString() ?: icao
        val country = obj["country_code"].asString()?.trim()?.uppercase(Locale.US).orEmpty()
        return AirportHub(
            icao = icao,
            iata = iata,
            nameEn = name,
            nameJa = name,
            countryCode = country,
            latitude = lat,
            longitude = lon,
            towerFreqMhz = "118.100",
            approachFreqMhz = "119.100",
            centerName = "$icao Control",
            centerFreqMhz = "124.100",
            liveAtcFeedId = if (country in setOf("US", "CA", "KR", "TW", "HK", "AU", "NZ", "NL", "CH", "IE", "SE")) icao.lowercase(Locale.US) else null
        )
    }

    fun extractHexDbRouteIcaos(jsonString: String): Pair<String, String>? {
        if (jsonString.isBlank()) return null
        val obj = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull()
            ?: return null
        val route = obj["route"].asString()?.trim()?.uppercase(Locale.US) ?: return null
        val invalidTokens = setOf("NULL", "NONE", "UNKN", "ZZZZ")
        val parts = route.split("-")
            .map { it.trim() }
            .filter { it.length == 4 && it.all(Char::isLetterOrDigit) && it !in invalidTokens }
        if (parts.size < 2) return null
        if (parts.size >= 3 && parts.first() == parts.last() && parts[1] != parts.first()) {
            return parts.first() to parts[1]
        }
        return parts.first() to parts.last()
    }

    /**
     * Suppresses single-packet low-altitude MLAT / surface-airborne CPR transition velocity glitches
     * (e.g., an aircraft on final approach at 1,400 ft briefly reporting > 335 kt and a flipped heading).
     */
    fun sanitizeLowAltitudeMlatSpike(previous: FlightState?, incoming: FlightState): FlightState {
        if (previous == null || incoming.onGround) return incoming
        val isLowAltitude = incoming.altitudeFeet in 1..4500 || previous.altitudeFeet in 1..4500
        if (!isLowAltitude) return incoming

        val speedJumpKt = incoming.groundSpeedKnots - previous.groundSpeedKnots
        val headingFlipDeg = FlightGeodesic.angularHeadingDifference(
            previous.headingDeg.toDouble(),
            incoming.headingDeg.toDouble()
        )
        val isImpossibleLowAltSpeedSpike = incoming.altitudeFeet <= 4500 &&
            incoming.groundSpeedKnots >= 335 &&
            previous.groundSpeedKnots in 40..285 &&
            (speedJumpKt >= 95 || headingFlipDeg >= 75.0)

        return if (isImpossibleLowAltSpeedSpike) {
            incoming.copy(
                groundSpeedKnots = previous.groundSpeedKnots,
                headingDeg = previous.headingDeg,
                trackRateDegPerSec = 0f,
                rollDeg = 0f
            )
        } else {
            incoming
        }
    }

    /**
     * Merges global OpenSky states with enriched regional ADS-B states, keeping whichever packet
     * carries the newer authoritative `positionTimestampSec` while preserving registration, aircraft
     * type, and Mode-S FMS autopilot targets.
     */
    fun mergeFlightLists(
        primaryGlobal: List<FlightState>,
        enrichedRegional: List<FlightState>,
        preferEnrichedPoseGraceSec: Long = 0L
    ): List<FlightState> {
        val merged = LinkedHashMap<String, FlightState>(primaryGlobal.size + enrichedRegional.size)
        for (flight in primaryGlobal) {
            merged[flight.icao24] = flight
        }
        for (rich in enrichedRegional) {
            val existing = merged[rich.icao24]
            if (existing == null) {
                merged[rich.icao24] = rich
            } else {
                val useRichPosition = (rich.positionTimestampSec + preferEnrichedPoseGraceSec) >= existing.positionTimestampSec ||
                    existing.positionTimestampSec == 0L
                val posSource = if (useRichPosition) rich else existing
                merged[rich.icao24] = posSource.copy(
                    callsign = rich.callsign.ifBlank { existing.callsign },
                    originCountry = if (rich.originCountry != "Unknown" && rich.originCountry != "International") {
                        rich.originCountry
                    } else if (existing.originCountry.isNotBlank() && existing.originCountry != "Unknown") {
                        existing.originCountry
                    } else {
                        rich.originCountry
                    },
                    registration = rich.registration ?: existing.registration,
                    aircraftType = rich.aircraftType ?: existing.aircraftType,
                    aircraftDescription = rich.aircraftDescription ?: existing.aircraftDescription,
                    registeredOwner = rich.registeredOwner ?: existing.registeredOwner,
                    isMilitaryOrGovFlag = rich.isMilitaryOrGovFlag || existing.isMilitaryOrGovFlag,
                    navTargetAltitudeFeet = rich.navTargetAltitudeFeet ?: existing.navTargetAltitudeFeet,
                    navTargetHeadingDeg = rich.navTargetHeadingDeg ?: existing.navTargetHeadingDeg,
                    navQnhHpa = rich.navQnhHpa ?: existing.navQnhHpa,
                    rollDeg = if (useRichPosition) (rich.rollDeg ?: existing.rollDeg) else (existing.rollDeg ?: rich.rollDeg),
                    trackRateDegPerSec = if (useRichPosition) (rich.trackRateDegPerSec ?: existing.trackRateDegPerSec) else (existing.trackRateDegPerSec ?: rich.trackRateDegPerSec),
                    magneticHeadingDeg = if (useRichPosition) (rich.magneticHeadingDeg ?: existing.magneticHeadingDeg) else (existing.magneticHeadingDeg ?: rich.magneticHeadingDeg),
                    trueNoseHeadingDeg = if (useRichPosition) (rich.trueNoseHeadingDeg ?: existing.trueNoseHeadingDeg) else (existing.trueNoseHeadingDeg ?: rich.trueNoseHeadingDeg),
                    trueAirspeedKnots = rich.trueAirspeedKnots ?: existing.trueAirspeedKnots,
                    indicatedAirspeedKnots = rich.indicatedAirspeedKnots ?: existing.indicatedAirspeedKnots,
                    originAirportIcao = rich.originAirportIcao ?: existing.originAirportIcao,
                    destinationAirportIcao = rich.destinationAirportIcao ?: existing.destinationAirportIcao
                )
            }
        }
        return merged.values.toList()
    }

    /**
     * Parses `https://api.adsbdb.com/v0/aircraft/{icao24_or_reg}` responses into [AircraftRegistryProfile].
     */
    fun parseAdsbDbAircraftJson(jsonString: String, fallbackIcao24: String): AircraftRegistryProfile? {
        if (jsonString.isBlank()) return null
        val root = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull() ?: return null
        val resp = root["response"] as? JsonObject ?: return null
        val ac = resp["aircraft"] as? JsonObject ?: return null

        val modeS = ac["mode_s"].asString()?.trim()?.lowercase(Locale.US) ?: fallbackIcao24
        val reg = ac["registration"].asString()?.trim()
        val icaoType = ac["icao_type"].asString()?.trim()?.uppercase(Locale.US)
        val manufacturer = ac["manufacturer"].asString()?.trim()
        val model = ac["type"].asString()?.trim()
        val ownerRaw = ac["registered_owner"].asString()?.trim()
        val isRedacted = ownerRaw.isNullOrBlank() || ownerRaw.equals("Private", ignoreCase = true)
        val countryEn = ac["registered_owner_country_name"].asString()?.trim()

        return AircraftRegistryProfile(
            icao24 = modeS,
            registration = reg,
            icaoType = icaoType,
            manufacturer = manufacturer,
            modelName = model,
            registeredOwner = ownerRaw,
            isOwnerRedactedPrivate = isRedacted,
            countryNameEn = countryEn
        )
    }

    /**
     * Parses `https://hexdb.io/api/v1/aircraft/{icao24}` responses into [AircraftRegistryProfile].
     */
    fun parseHexDbAircraftJson(jsonString: String, fallbackIcao24: String): AircraftRegistryProfile? {
        if (jsonString.isBlank()) return null
        val ac = runCatching { lenientJson.parseToJsonElement(jsonString) as? JsonObject }.getOrNull() ?: return null
        if (ac["error"] != null) return null

        val modeS = ac["ModeS"].asString()?.trim()?.lowercase(Locale.US) ?: fallbackIcao24
        val reg = ac["Registration"].asString()?.trim()
        val icaoType = ac["ICAOTypeCode"].asString()?.trim()?.uppercase(Locale.US)
        val manufacturer = ac["Manufacturer"].asString()?.trim()
        val model = ac["Type"].asString()?.trim()
        val ownerRaw = ac["RegisteredOwners"].asString()?.trim()
        if (reg == null && icaoType == null && manufacturer == null && model == null && ownerRaw == null) {
            return null
        }
        val isRedacted = ownerRaw.isNullOrBlank() || ownerRaw.equals("Private", ignoreCase = true)

        return AircraftRegistryProfile(
            icao24 = modeS,
            registration = reg,
            icaoType = icaoType,
            manufacturer = manufacturer,
            modelName = model,
            registeredOwner = ownerRaw ?: "Private",
            isOwnerRedactedPrivate = isRedacted,
            countryNameEn = inferCountryFromRegistrationOrHex(reg, modeS).takeIf { it != "International" }
        )
    }
}
