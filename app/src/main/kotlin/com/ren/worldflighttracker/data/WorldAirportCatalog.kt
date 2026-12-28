package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AirportRunway
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.TrackPoint
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos

/**
 * Offline global airport & GPS runway threshold catalog backed by a `5° x 5°` spatial grid index.
 *
 * - Loads **~5,800 commercial, regional, and executive 4-letter ICAO airports** (`world_airports.tsv`)
 *   and **~6,713 runway threshold pairs** (`world_runways.tsv`) once lazily in memory.
 * - Answers viewport queries and nearest-airport lookups in `< 0.05 ms` to sustain 25 FPS rendering
 *   with up to 10,000 simultaneous aircraft.
 * - Extracts spoken runway numbers (e.g. `"Runway 04R"`, `"滑走路4"`) from live ATC transcripts so
 *   instructed runways highlight automatically on zoomed-in airport maps.
 */
object WorldAirportCatalog {

    private const val JAPAN_RADIO_ACT_NOTICE =
        "日本国内の空域は電波法第59条（秘密の保護）により航空無線の第三者へのネット配信が制限されているため、" +
            "LiveATC.net での実物無線ストリームは提供されていません。上の「再現ATC」で現在の高度・針路・METAR気象に基づく交信を再生できます。"

    private const val KOREA_RADIO_ACT_NOTICE =
        "韓国空域は電波法および保安規制により航空無線の一般ネット配信が制限されているため、" +
            "LiveATC.net での実物無線ストリームは提供されていません。上の「再現ATC」をご利用ください。"

    private const val UK_TELECOM_NOTICE =
        "英国空域は Wireless Telegraphy Act（無線電信法）により航空無線の一般ネット配信が禁止されているため、" +
            "実物のLiveATC配信は対象外です。上の「再現ATC」をご利用ください。"

    private const val GERMANY_TELECOM_NOTICE =
        "ドイツ空域は電気通信法（TKG）により航空無線の一般ネット配信が制限されているため、" +
            "実物のLiveATC配信は対象外です。上の「再現ATC」をご利用ください。"

    private const val CHINA_NOTICE =
        "中国本土空域はLiveATC公開フィード対象外です。再現ATCをご利用ください。"

    private const val THAILAND_NOTICE =
        "タイ空域は現在LiveATC公開フィード対象外です。再現ATCをご利用ください。"

    private const val UAE_NOTICE =
        "UAE空域はLiveATC公開フィード対象外です。再現ATCをご利用ください。"

    fun restrictionNoticeForAirport(airport: AirportHub, lang: UiLanguage): String? {
        if (lang == UiLanguage.JA) return airport.radioRestrictionNoticeJa
        if (airport.radioRestrictionNoticeJa.isNullOrBlank()) return null
        return when (airport.countryCode.uppercase(Locale.US)) {
            "JP" -> "LiveATC streams are unavailable in Japanese airspace due to Radio Act Article 59 restrictions on third-party redistribution. Use Simulated ATC above to hear ICAO phraseology generated from live altitude, heading, and METAR weather."
            "KR" -> "LiveATC streams are unavailable in South Korean airspace due to radio and aviation security regulations. Use Simulated ATC above."
            "GB" -> "LiveATC streams are unavailable in UK airspace under the Wireless Telegraphy Act. Use Simulated ATC above."
            "DE" -> "LiveATC streams are unavailable in German airspace under the Telecommunications Act (TKG). Use Simulated ATC above."
            "CN" -> "Public LiveATC feeds are unavailable in Mainland China airspace. Use Simulated ATC above."
            "TH" -> "Public LiveATC feeds are currently unavailable in Thai airspace. Use Simulated ATC above."
            "AE" -> "Public LiveATC feeds are unavailable in UAE airspace. Use Simulated ATC above."
            else -> "Public LiveATC streams are not available in this airspace. Use Simulated ATC above."
        }
    }

    private fun resolveRestrictionNotice(code: String): String? = when (code) {
        "JP" -> JAPAN_RADIO_ACT_NOTICE
        "KR" -> KOREA_RADIO_ACT_NOTICE
        "GB" -> UK_TELECOM_NOTICE
        "DE" -> GERMANY_TELECOM_NOTICE
        "CN" -> CHINA_NOTICE
        "TH" -> THAILAND_NOTICE
        "AE" -> UAE_NOTICE
        else -> null
    }

    private const val GRID_LAT_BINS = 36 // 5° per bin (-90..+90)
    private const val GRID_LON_BINS = 72 // 5° per bin (-180..+180)

    private fun latToBin(lat: Double): Int =
        (((lat.coerceIn(-89.999, 89.999) + 90.0) / 5.0).toInt()).coerceIn(0, GRID_LAT_BINS - 1)

    private fun lonToBin(lon: Double): Int {
        val norm = FlightGeodesic.normalizeLongitude(lon)
        return (((norm + 180.0) / 5.0).toInt() % GRID_LON_BINS + GRID_LON_BINS) % GRID_LON_BINS
    }

    private val fallbackCoreAirports: List<AirportHub> = listOf(
        AirportHub("RJTT", "HND", "Tokyo Haneda", "東京国際空港 (羽田)", "JP", 35.5494, 139.7798, "118.100", "119.100", "Tokyo Control", "132.300", null, JAPAN_RADIO_ACT_NOTICE, 4),
        AirportHub("RJAA", "NRT", "Tokyo Narita", "成田国際空港", "JP", 35.7647, 140.3864, "118.200", "124.400", "Tokyo Control", "133.600", null, JAPAN_RADIO_ACT_NOTICE, 4),
        AirportHub("RKSI", "ICN", "Seoul Incheon", "仁川国際空港 (ソウル)", "KR", 37.4602, 126.4407, "118.200", "119.100", "Incheon Control", "128.400", null, KOREA_RADIO_ACT_NOTICE, 4),
        AirportHub("KJFK", "JFK", "New York JFK", "ニューヨーク JFK国際空港", "US", 40.6413, -73.7781, "119.100", "125.700", "New York Center", "132.150", "kjfk", null, 4),
        AirportHub("KSFO", "SFO", "San Francisco Intl", "サンフランシスコ国際空港", "US", 37.6213, -122.3790, "120.500", "135.100", "NorCal Approach", "128.350", "ksfo", null, 4),
        AirportHub("KOAK", "OAK", "Oakland San Francisco Bay Airport", "オークランド国際空港 (サンフランシスコ湾)", "US", 37.7201, -122.2212, "127.200", "135.100", "NorCal Approach", "128.350", "koak", null, 4),
        AirportHub("KPDX", "PDX", "Portland International Airport", "ポートランド国際空港", "US", 45.5887, -122.5980, "118.700", "124.350", "Seattle Center", "126.600", "kpdx", null, 4),
        AirportHub("PHNL", "HNL", "Honolulu Daniel K. Inouye", "ホノルル国際空港", "US", 21.3187, -157.9225, "118.100", "118.300", "Honolulu Control", "119.300", "phnl", null, 4),
        AirportHub("EGLL", "LHR", "London Heathrow", "ロンドン・ヒースロー空港", "GB", 51.4700, -0.4543, "118.500", "119.725", "London Control", "132.605", null, UK_TELECOM_NOTICE, 4),
        AirportHub("LFPG", "CDG", "Paris Charles de Gaulle", "パリ・シャルル・ド・ゴール空港", "FR", 49.0097, 2.5479, "119.250", "118.150", "Paris Control", "128.100", "lfpg", null, 4),
        AirportHub("SBFZ", "FOR", "Fortaleza Pinto Martins", "フォルタレザ国際空港 (ブラジル)", "BR", -3.7763, -38.5326, "129.000", "133.000", "Brasilia Center", "125.100", "sbfz", null, 4),
        AirportHub("OERK", "RUH", "Riyadh King Khaled", "リヤド・キングハーリド国際空港", "SA", 24.9576, 46.6988, "118.100", "120.200", "Riyadh Control", "126.900", null, null, 4)
    )

    /** Full global airport catalog (~5,800 airports) loaded lazily from packaged `world_airports.tsv`. */
    val airports: List<AirportHub> by lazy {
        val stream = WorldAirportCatalog::class.java.classLoader?.getResourceAsStream("world_airports.tsv")
            ?: WorldAirportCatalog::class.java.getResourceAsStream("/world_airports.tsv")
        if (stream == null) return@lazy fallbackCoreAirports

        val parsed = ArrayList<AirportHub>(6000)
        runCatching {
            stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank()) return@forEach
                    val cols = line.split('\t')
                    if (cols.size < 14) return@forEach
                    val icao = cols[0].trim()
                    val lat = cols[5].toDoubleOrNull() ?: return@forEach
                    val lon = cols[6].toDoubleOrNull() ?: return@forEach
                    val liveEnabled = cols[11] == "1"
                    val restrictionNotice = resolveRestrictionNotice(cols[12])
                    val tier = cols[13].toIntOrNull() ?: 2
                    parsed.add(
                        AirportHub(
                            icao = icao,
                            iata = cols[1],
                            nameEn = cols[2],
                            nameJa = cols[3],
                            countryCode = cols[4],
                            latitude = lat,
                            longitude = lon,
                            towerFreqMhz = cols[7],
                            approachFreqMhz = cols[8],
                            centerName = cols[9],
                            centerFreqMhz = cols[10],
                            liveAtcFeedId = if (liveEnabled) icao.lowercase(Locale.US) else null,
                            radioRestrictionNoticeJa = restrictionNotice,
                            tier = tier
                        )
                    )
                }
            }
        }
        if (parsed.isNotEmpty()) parsed else fallbackCoreAirports
    }

    /** Scheduled commercial passenger/cargo airports (~4,015 airports, tier >= 2). */
    val commercialAirports: List<AirportHub> by lazy { airports.filter { it.tier >= 2 } }

    /** Large commercial hubs (~1,152 airports, tier >= 3). */
    val largeCommercialHubs: List<AirportHub> by lazy { airports.filter { it.tier >= 3 } }

    /** Curated top global hubs (~114 airports, tier == 4) for zoomed-out world map overview. */
    val curatedTopHubs: List<AirportHub> by lazy { airports.filter { it.tier >= 4 } }

    private val byIcao: Map<String, AirportHub> by lazy {
        airports.associateBy { it.icao.uppercase(Locale.US) }
    }

    private val byIata: Map<String, AirportHub> by lazy {
        airports
            .filter { it.iata.length == 3 }
            .sortedByDescending { it.tier }
            .distinctBy { it.iata.uppercase(Locale.US) }
            .associateBy { it.iata.uppercase(Locale.US) }
    }

    private val fallbackCoreRunways: List<AirportRunway> = listOf(
        AirportRunway("RJTT", "16L", 35.565897, 139.786553, "34R", 35.539694, 139.805136, 11024, 200),
        AirportRunway("RJTT", "16R", 35.559986, 139.769067, "34L", 35.536600, 139.785669, 9843, 200),
        AirportRunway("RJTT", "04", 35.549015, 139.761274, "22", 35.567459, 139.777114, 8202, 200),
        AirportRunway("RJTT", "05", 35.524003, 139.803464, "23", 35.540598, 139.822125, 8202, 200),
        AirportRunway("KJFK", "13R", 40.648399, -73.816704, "31L", 40.627899, -73.771599, 14511, 200),
        AirportRunway("KJFK", "04L", 40.622002, -73.785599, "22R", 40.650509, -73.763322, 12079, 200),
        AirportRunway("KJFK", "13L", 40.657799, -73.790199, "31R", 40.643700, -73.759300, 10000, 200),
        AirportRunway("KJFK", "04R", 40.625401, -73.770302, "22L", 40.645199, -73.754898, 8400, 200),
        AirportRunway("KLGA", "04", 40.769199, -73.884102, "22", 40.785400, -73.870697, 7002, 150),
        AirportRunway("KLGA", "13", 40.782299, -73.878502, "31", 40.772099, -73.857101, 7002, 150),
        AirportRunway("KSEA", "16L", 47.463799, -122.307999, "34R", 47.431198, -122.307999, 11901, 150),
        AirportRunway("KSEA", "16C", 47.463799, -122.310997, "34C", 47.438000, -122.310997, 9426, 150),
        AirportRunway("KSEA", "16R", 47.463799, -122.318001, "34L", 47.440498, -122.318001, 8500, 150)
    )

    private val runwaysByIcao: Map<String, List<AirportRunway>> by lazy {
        val stream = WorldAirportCatalog::class.java.classLoader?.getResourceAsStream("world_runways.tsv")
            ?: WorldAirportCatalog::class.java.getResourceAsStream("/world_runways.tsv")
        val map = HashMap<String, MutableList<AirportRunway>>(5000)
        if (stream != null) {
            runCatching {
                stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.isBlank()) return@forEach
                        val cols = line.split('\t')
                        if (cols.size < 9) return@forEach
                        val icao = cols[0].trim().uppercase(Locale.US)
                        val leLat = cols[2].toDoubleOrNull() ?: return@forEach
                        val leLon = cols[3].toDoubleOrNull() ?: return@forEach
                        val heLat = cols[5].toDoubleOrNull() ?: return@forEach
                        val heLon = cols[6].toDoubleOrNull() ?: return@forEach
                        val lenFt = cols[7].toIntOrNull() ?: 6000
                        val widFt = cols[8].toIntOrNull() ?: 150
                        map.getOrPut(icao) { ArrayList(3) }.add(
                            AirportRunway(
                                airportIcao = icao,
                                leIdent = cols[1].trim().uppercase(Locale.US),
                                leLat = leLat,
                                leLon = leLon,
                                heIdent = cols[4].trim().uppercase(Locale.US),
                                heLat = heLat,
                                heLon = heLon,
                                lengthFeet = lenFt,
                                widthFeet = widFt
                            )
                        )
                    }
                }
            }
        }
        if (map.isEmpty()) fallbackCoreRunways.groupBy { it.airportIcao } else map
    }

    /** Returns exact GPS-threshold runways for [icao] (~6,713 runways across 4,751 airports; O(1) lookup). */
    fun runwaysForAirport(icao: String?): List<AirportRunway> {
        if (icao.isNullOrBlank()) return emptyList()
        return runwaysByIcao[icao.trim().uppercase(Locale.US)].orEmpty()
    }

    private val enRunwayRegex = Regex(
        "\\b(?:runways?|rwys?|ry)\\s*([0-3]?\\d)\\s*(left|right|center|centre|[lrc])?(?![0-9a-z])" +
            "(?:\\s*(?:and|&)\\s*(?:runways?|rwys?|ry)?\\s*([0-3]?\\d)\\s*(left|right|center|centre|[lrc])?(?![0-9a-z]))?",
        RegexOption.IGNORE_CASE
    )
    private val enSlashRunwayRegex = Regex(
        "\\b(?:runways?|rwys?|ry|cleared\\s+to\\s+land|cleared\\s+for\\s+takeoff|line\\s+up\\s+and\\s+wait|hold(?:ing)?\\s+short(?:\\s+of)?|short\\s+final)" +
            "\\s*([0-3]?\\d)\\s*([lrc])?\\s*/\\s*([0-3]?\\d)?\\s*([lrc])\\b",
        RegexOption.IGNORE_CASE
    )
    private val enActionRunwayRegex = Regex(
        "\\b(?:cleared\\s+to\\s+land|cleared\\s+for\\s+takeoff|line\\s+up\\s+and\\s+wait|hold(?:ing)?\\s+short(?:\\s+of)?|short\\s+final)" +
            "\\s+([0-3]?\\d)\\s*(left|right|center|centre|[lrc])?(?![0-9a-z])" +
            "(?!\\s*(?:miles?|nm|minutes?|mins?|secs?|seconds?|knots?|kts?|feet|ft|meters?|metres?|aircraft|traffic|planes?)\\b)",
        RegexOption.IGNORE_CASE
    )
    private val jaRunwayPrefixRegex = Regex(
        "(?:滑走路|ランウェイ)\\s*([0-3]?\\d)\\s*(左|右|中央|[LRC])?(?![0-9a-z]|メートル|フィート|ノット|マイル|分|秒|機)",
        RegexOption.IGNORE_CASE
    )
    private val jaRunwaySuffixRegex = Regex(
        "(?<![0-9a-z])([0-3]?\\d)\\s*([LRC]|左|右|中央)?\\s*滑走路",
        RegexOption.IGNORE_CASE
    )
    private val clauseSplitRegex = Regex("[,.;:?!、。！？]+")

    /**
     * Extracts canonical runway designators (e.g. `"04"`, `"04L"`, `"16R"`) from English or Japanese
     * ATC transcripts so instructed runways light up in emerald on the zoomed-in airport map.
     */
    fun extractMentionedRunwayIdents(texts: List<String>): Set<String> {
        if (texts.isEmpty()) return emptySet()
        val found = LinkedHashSet<String>(4)
        fun addMatch(numStr: String, sideRaw: String?) {
            val num = numStr.toIntOrNull() ?: return
            if (num !in 1..36) return
            val side = when (sideRaw?.trim()?.uppercase(Locale.US)) {
                "LEFT", "L", "左" -> "L"
                "RIGHT", "R", "右" -> "R"
                "CENTER", "CENTRE", "C", "中央" -> "C"
                else -> ""
            }
            found.add(String.format(Locale.US, "%02d%s", num, side))
        }

        for (rawInput in texts) {
            if (rawInput.isBlank()) continue
            val raw = Normalizer.normalize(rawInput, Normalizer.Form.NFKC)

            // Match explicit slash pairs (e.g. "Runways 04L/04R" or "RWY 16L/R") before punctuation splitting
            for (sm in enSlashRunwayRegex.findAll(raw)) {
                val n1 = sm.groupValues[1]
                val s1 = sm.groupValues.getOrNull(2)
                val n2 = sm.groupValues.getOrNull(3)?.ifBlank { n1 } ?: n1
                val s2 = sm.groupValues.getOrNull(4)
                addMatch(n1, s1)
                addMatch(n2, s2)
            }

            // Split clauses BEFORE normalizing spoken digits so commas/periods never merge adjacent phrases
            // (e.g., "Runway 04, left turn heading 310" or "short final. 12 miles")
            for (clause in raw.split(clauseSplitRegex)) {
                if (clause.isBlank()) continue
                val normalizedEn = AtcCallsignMatcher.normalizeSpokenDigitsToNumbers(clause)
                for (m in enRunwayRegex.findAll(normalizedEn)) {
                    addMatch(m.groupValues[1], m.groupValues.getOrNull(2))
                    val secondNum = m.groupValues.getOrNull(3).orEmpty()
                    if (secondNum.isNotBlank()) {
                        addMatch(secondNum, m.groupValues.getOrNull(4))
                    }
                }
                for (m in enActionRunwayRegex.findAll(normalizedEn)) {
                    addMatch(m.groupValues[1], m.groupValues.getOrNull(2))
                }
            }

            for (m in jaRunwayPrefixRegex.findAll(raw)) {
                addMatch(m.groupValues[1], m.groupValues.getOrNull(2))
            }
            for (m in jaRunwaySuffixRegex.findAll(raw)) {
                addMatch(m.groupValues[1], m.groupValues.getOrNull(2))
            }
        }
        return found
    }

    fun matchesHighlightedRunway(thresholdIdent: String, highlightedIdents: Set<String>): Boolean {
        if (highlightedIdents.isEmpty()) return false
        val clean = thresholdIdent.trim().uppercase(Locale.US)
        if (clean in highlightedIdents) return true
        val twoDigitBase = clean.take(2)
        return twoDigitBase.length == 2 && twoDigitBase in highlightedIdents
    }

    private val commercialSpatialGrid: Array<ArrayList<AirportHub>> by lazy {
        val grid = Array(GRID_LAT_BINS * GRID_LON_BINS) { ArrayList<AirportHub>() }
        for (hub in commercialAirports) {
            val idx = latToBin(hub.latitude) * GRID_LON_BINS + lonToBin(hub.longitude)
            grid[idx].add(hub)
        }
        grid
    }

    private val allSpatialGrid: Array<ArrayList<AirportHub>> by lazy {
        val grid = Array(GRID_LAT_BINS * GRID_LON_BINS) { ArrayList<AirportHub>() }
        for (hub in airports) {
            val idx = latToBin(hub.latitude) * GRID_LON_BINS + lonToBin(hub.longitude)
            grid[idx].add(hub)
        }
        grid
    }

    private fun lonBinSearchSpan(lat: Double, searchRadiusNm: Double): Int {
        val lonBinWidthNm = (300.0 * cos(Math.toRadians(lat.coerceIn(-85.0, 85.0)))).coerceAtLeast(18.0)
        return ceil(searchRadiusNm / lonBinWidthNm).toInt().coerceIn(1, GRID_LON_BINS / 2)
    }

    private fun queryNearestFromGrid(
        lat: Double,
        lon: Double,
        grid: Array<ArrayList<AirportHub>>,
        fallbackList: List<AirportHub>,
        minTier: Int = 1
    ): Pair<AirportHub, Double>? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        val centerLatBin = latToBin(lat)
        val centerLonBin = lonToBin(lon)
        var best: AirportHub? = null
        var bestDist = Double.MAX_VALUE
        val lonBinWidthNm = (300.0 * cos(Math.toRadians(lat.coerceIn(-85.0, 85.0)))).coerceAtLeast(18.0)

        for (radius in intArrayOf(1, 2)) {
            val guaranteedSearchedRadiusNm = minOf(220.0, lonBinWidthNm * 0.9)
            if (radius == 2 && best != null && bestDist <= guaranteedSearchedRadiusNm) break
            val minLatB = (centerLatBin - radius).coerceAtLeast(0)
            val maxLatB = (centerLatBin + radius).coerceAtMost(GRID_LAT_BINS - 1)
            val lonSpan = lonBinSearchSpan(lat, if (radius == 1) 260.0 else 560.0)
            for (lb in minLatB..maxLatB) {
                val rowBase = lb * GRID_LON_BINS
                for (dlon in -lonSpan..lonSpan) {
                    val lonB = ((centerLonBin + dlon) % GRID_LON_BINS + GRID_LON_BINS) % GRID_LON_BINS
                    val bucket = grid[rowBase + lonB]
                    for (i in 0 until bucket.size) {
                        val airport = bucket[i]
                        if (airport.tier < minTier) continue
                        val d = FlightGeodesic.haversineNm(lat, lon, airport.latitude, airport.longitude)
                        if (d < bestDist) {
                            bestDist = d
                            best = airport
                        }
                    }
                }
            }
        }
        if (best != null) return best to bestDist

        for (airport in fallbackList) {
            if (airport.tier < minTier) continue
            val d = FlightGeodesic.haversineNm(lat, lon, airport.latitude, airport.longitude)
            if (d < bestDist) {
                bestDist = d
                best = airport
            }
        }
        return best?.let { it to bestDist }
    }

    /**
     * Zoom-adaptive & viewport-bounded airport query for 25 FPS radar map rendering.
     */
    fun queryVisibleAirportsForRadar(
        minLat: Double,
        maxLat: Double,
        centerLon: Double,
        halfLonSpanDeg: Double,
        zoom: Float,
        pinnedDestination: AirportHub? = null
    ): List<AirportHub> {
        if (!minLat.isFinite() || !maxLat.isFinite() || !centerLon.isFinite() ||
            !halfLonSpanDeg.isFinite() || !zoom.isFinite()
        ) {
            return curatedTopHubs
        }
        val safeHalfSpan = abs(halfLonSpanDeg)
        if (zoom < 3.4f || safeHalfSpan >= 170.0) {
            return if (pinnedDestination != null && curatedTopHubs.none { it.icao == pinnedDestination.icao }) {
                curatedTopHubs + pinnedDestination
            } else {
                curatedTopHubs
            }
        }

        val minTier = when {
            zoom < 5.8f -> 3
            zoom < 9.2f -> 2
            else -> 1
        }
        val grid = if (minTier >= 2) commercialSpatialGrid else allSpatialGrid
        val lowLatBin = latToBin(minOf(minLat, maxLat))
        val highLatBin = latToBin(maxOf(minLat, maxLat))
        val lonBinsCount = (((safeHalfSpan * 2.0) / 5.0).toInt() + 4).coerceIn(1, GRID_LON_BINS)
        val startLonBin = (lonToBin(centerLon - safeHalfSpan) - 1 + GRID_LON_BINS) % GRID_LON_BINS

        val result = ArrayList<AirportHub>(128)
        var pinnedFound = pinnedDestination == null
        for (lb in lowLatBin..highLatBin) {
            val rowBase = lb * GRID_LON_BINS
            for (step in 0 until lonBinsCount) {
                val lonB = (startLonBin + step) % GRID_LON_BINS
                val bucket = grid[rowBase + lonB]
                for (i in 0 until bucket.size) {
                    val hub = bucket[i]
                    if (hub.tier >= minTier) {
                        result.add(hub)
                        if (!pinnedFound && hub.icao == pinnedDestination?.icao) {
                            pinnedFound = true
                        }
                    }
                }
            }
        }
        if (!pinnedFound && pinnedDestination != null) {
            result.add(pinnedDestination)
        }
        return result
    }

    data class ReconciledRouteResult(
        val origin: AirportHub?,
        val destination: AirportHub?,
        val isConfirmedSchedule: Boolean
    )

    fun orientRouteForLiveFlight(
        flight: FlightState,
        origin: AirportHub?,
        destination: AirportHub?,
        recentTrack: List<TrackPoint> = emptyList()
    ): Pair<AirportHub?, AirportHub?> =
        RouteTrackReconciler.orientRouteForLiveFlight(flight, origin, destination, recentTrack)

    fun reconcileRouteWithTrack(
        flight: FlightState,
        dbOrigin: AirportHub?,
        dbDestination: AirportHub?,
        hasConfirmedDbSource: Boolean,
        recentTrack: List<TrackPoint> = emptyList()
    ): ReconciledRouteResult =
        RouteTrackReconciler.reconcileRouteWithTrack(flight, dbOrigin, dbDestination, hasConfirmedDbSource, recentTrack)

    fun findByIcao(icao: String?): AirportHub? = icao?.trim()?.uppercase(Locale.US)?.let { byIcao[it] }

    fun findByIata(iata: String?): AirportHub? = iata?.trim()?.uppercase(Locale.US)?.let { byIata[it] }

    fun findByIcaoOrIata(code: String?): AirportHub? {
        val clean = code?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
        return if (clean.length == 3) byIata[clean] ?: byIcao[clean] else byIcao[clean] ?: byIata[clean]
    }

    /**
     * Spatial-grid nearest-airport lookup (`< 0.05 ms`).
     * Airborne queries search scheduled commercial airports (`tier >= 2`); ground queries also
     * recognize executive/cargo/military fields (`tier == 1`) when sitting directly on their apron.
     */
    fun findNearestAirport(
        lat: Double,
        lon: Double,
        includeNonScheduledGround: Boolean = false
    ): Pair<AirportHub, Double>? {
        val commercialHit = queryNearestFromGrid(lat, lon, commercialSpatialGrid, commercialAirports, minTier = 2)
        if (!includeNonScheduledGround) return commercialHit

        if (commercialHit != null && commercialHit.second <= 3.2) {
            return commercialHit
        }
        val anyHit = queryNearestFromGrid(lat, lon, allSpatialGrid, airports, minTier = 1)
        return if (anyHit != null && anyHit.second <= 2.2 && (commercialHit == null || anyHit.second + 1.2 < commercialHit.second)) {
            anyHit
        } else {
            commercialHit ?: anyHit
        }
    }

    /**
     * Finds the nearest major LiveATC-enabled hub (`tier >= 3`) within [maxDistNm] when a smaller
     * regional airport lacks its own dedicated LiveATC receiver.
     */
    fun findNearestMajorLiveAtcHub(
        lat: Double,
        lon: Double,
        excludeIcao: String? = null,
        maxDistNm: Double = 135.0
    ): Pair<AirportHub, Double>? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        val cLat = latToBin(lat)
        val cLon = lonToBin(lon)
        val lonSpan = lonBinSearchSpan(lat, maxDistNm + 30.0)
        var best: AirportHub? = null
        var bestDist = maxDistNm
        for (lb in (cLat - 1).coerceAtLeast(0)..(cLat + 1).coerceAtMost(GRID_LAT_BINS - 1)) {
            val rowBase = lb * GRID_LON_BINS
            for (dl in -lonSpan..lonSpan) {
                val lonB = ((cLon + dl) % GRID_LON_BINS + GRID_LON_BINS) % GRID_LON_BINS
                for (hub in commercialSpatialGrid[rowBase + lonB]) {
                    if (hub.tier < 3 || !hub.isLiveAtcAvailable || hub.icao == excludeIcao) continue
                    val d = FlightGeodesic.haversineNm(lat, lon, hub.latitude, hub.longitude)
                    if (d <= bestDist) {
                        bestDist = d
                        best = hub
                    }
                }
            }
        }
        return best?.let { it to bestDist }
    }

    internal fun queryCommercialAirportsNear(
        lat: Double,
        lon: Double,
        radiusNm: Double
    ): List<AirportHub> {
        if (!lat.isFinite() || !lon.isFinite()) return emptyList()
        val cLat = latToBin(lat)
        val cLon = lonToBin(lon)
        val latBins = ((radiusNm / 300.0).toInt() + 1).coerceIn(1, 3)
        val lonSpan = lonBinSearchSpan(lat, radiusNm)
        val out = ArrayList<AirportHub>(48)
        for (lb in (cLat - latBins).coerceAtLeast(0)..(cLat + latBins).coerceAtMost(GRID_LAT_BINS - 1)) {
            val rowBase = lb * GRID_LON_BINS
            for (dl in -lonSpan..lonSpan) {
                val lonB = ((cLon + dl) % GRID_LON_BINS + GRID_LON_BINS) % GRID_LON_BINS
                out.addAll(commercialSpatialGrid[rowBase + lonB])
            }
        }
        return out
    }

    /**
     * Infers a likely destination airport when schedule DBs have no record for the callsign,
     * combining physical runway centerline matching, terminal approach cones, and cruise bearings.
     */
    fun inferDestinationAirport(
        flight: FlightState,
        originAirportIcao: String? = null
    ): AirportHub? = ApproachDestinationResolver.inferDestinationAirport(
        flight = flight,
        nearbyCommercialHubsProvider = ::queryCommercialAirportsNear,
        largeCommercialHubs = largeCommercialHubs,
        originAirportIcao = originAirportIcao
    )

    internal fun refreshUnconfirmedDestination(
        flight: FlightState,
        previousEstimate: AirportHub?,
        originAirport: AirportHub?
    ): AirportHub? = ApproachDestinationResolver.refreshUnconfirmedDestination(
        flight = flight,
        previousEstimate = previousEstimate,
        originAirport = originAirport,
        nearbyCommercialHubsProvider = ::queryCommercialAirportsNear,
        largeCommercialHubs = largeCommercialHubs
    )

    internal fun findShortFinalRunwayOverrideAirport(
        flight: FlightState,
        currentDestination: AirportHub?
    ): AirportHub? {
        if (flight.onGround || flight.altitudeFeet !in 40..2_800 || flight.verticalRateFpm > -250) {
            return null
        }
        val lock = ApproachDestinationResolver.findRunwayCenterlineFinalLock(
            flight = flight,
            candidateAirports = queryCommercialAirportsNear(flight.latitude, flight.longitude, 15.0),
            maxDistNm = 8.0
        ) ?: return null
        if (lock.distanceToThresholdNm > 7.5 || lock.crossTrackNm > 0.55 || lock.noseToRunwayDiffDeg > 10.0) {
            return null
        }
        if (currentDestination == null) return lock.airport
        if (currentDestination.icao == lock.airport.icao) return null

        val distToCur = FlightGeodesic.haversineNm(
            flight.latitude,
            flight.longitude,
            currentDestination.latitude,
            currentDestination.longitude
        )
        val brgToCur = FlightGeodesic.initialBearingDeg(
            flight.latitude,
            flight.longitude,
            currentDestination.latitude,
            currentDestination.longitude
        )
        val hdgDiffToCur = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), brgToCur)
        return if (distToCur > lock.distanceToThresholdNm + 3.5 && (hdgDiffToCur > 38.0 || distToCur > 14.0)) {
            lock.airport
        } else {
            null
        }
    }
}
