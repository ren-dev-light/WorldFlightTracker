package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.geo.FlightGeodesic

/**
 * Viewport-priority 2-tier 52-hub global ADS-B coverage schedule.
 *
 * Each hub queries a 250 NM radius (500 NM diameter) circle on quota-free `opendata.adsb.fi`:
 * - **Tier 1 (22 Megahub Corridors)**: High-density terminal and turning airspaces refreshed at 2x
 *   background frequency.
 * - **Tier 2 (30 Extended Continental & Oceanic Gateways)**: Covers secondary continental airspaces
 *   plus trans-oceanic island stepping stones (Iceland, Newfoundland, Azores, Canary Islands, Hawaii,
 *   Guam, Fiji, Colombo/Malé) where coastal/island ADS-B receivers track oceanic airways.
 * - **Viewport Priority**: When zoomed into a region, reserves a slot for the stalest hub inside
 *   the user's active camera frustum so visible turning aircraft receive the freshest fixes.
 */
object GlobalHubSchedule {

    data class HubCircle(
        val id: String,
        val latitude: Double,
        val longitude: Double,
        val isPrimaryTier: Boolean = true
    )

    data class PriorityScheduleState(
        val tier1Cursor: Int = 0,
        val tier2Cursor: Int = 0,
        val backgroundStep: Int = 0
    )

    val hubs: List<HubCircle> = listOf(
        // Tier 1: 22 High-Density Global Megahubs (interleaved across continents)
        HubCircle("JP_CENTER", 35.20, 137.40, true),     // Tokyo HND/NRT, Osaka KIX/ITM, Nagoya NGO
        HubCircle("US_EAST", 40.30, -74.50, true),       // New York JFK/EWR, Boston BOS, Washington IAD, Philadelphia
        HubCircle("EU_WEST", 50.70, 2.30, true),         // London LHR, Paris CDG, Amsterdam AMS, Brussels, Frankfurt FRA
        HubCircle("CN_EAST", 31.20, 120.80, true),       // Shanghai PVG/SHA, Hangzhou HGH, Nanjing NKG
        HubCircle("US_WEST", 35.60, -119.60, true),      // Los Angeles LAX, San Francisco SFO, Las Vegas LAS, San Diego
        HubCircle("KR_KYUSHU", 35.80, 128.00, true),     // Seoul ICN/GMP, Busan PUS, Jeju CJU, Fukuoka FUK
        HubCircle("US_MIDWEST", 41.60, -86.80, true),    // Chicago ORD, Detroit DTW, St. Louis STL
        HubCircle("HK_CAN_TPE", 23.80, 117.30, true),    // Hong Kong HKG, Guangzhou CAN, Shenzhen SZX, Taipei TPE
        HubCircle("US_SOUTHEAST", 33.80, -83.50, true),  // Atlanta ATL, Charlotte CLT, Nashville BNA
        HubCircle("CN_NORTH", 39.30, 116.80, true),      // Beijing PEK/PKX, Tianjin TSN
        HubCircle("EU_CENTRAL", 46.80, 11.20, true),     // Zurich ZRH, Munich MUC, Milan MXP, Vienna VIE
        HubCircle("US_TEXAS", 31.50, -96.50, true),      // Dallas DFW, Houston IAH, Austin AUS
        HubCircle("SEA_SOUTH", 4.50, 102.50, true),      // Singapore SIN, Kuala Lumpur KUL
        HubCircle("US_NORTHWEST", 47.50, -122.40, true), // Seattle SEA, Vancouver YVR, Portland PDX
        HubCircle("ME_GULF", 25.25, 55.36, true),        // Dubai DXB, Abu Dhabi AUH, Doha DOH
        HubCircle("AU_EAST", -35.60, 148.20, true),      // Sydney SYD, Melbourne MEL, Canberra
        HubCircle("US_FLORIDA", 26.20, -80.40, true),    // Miami MIA, Orlando MCO, Tampa TPA
        HubCircle("SEA_NORTH", 14.00, 101.00, true),     // Bangkok BKK, Indochina
        HubCircle("CA_EAST", 44.50, -77.50, true),       // Toronto YYZ, Montreal YUL, Ottawa YOW
        HubCircle("EU_IBERIA", 40.80, -0.80, true),      // Madrid MAD, Barcelona BCN
        HubCircle("IN_NORTH", 28.56, 77.10, true),       // New Delhi DEL / North India
        HubCircle("SA_BRAZIL", -23.10, -45.00, true),    // Sao Paulo GRU/CGH, Rio de Janeiro GIG

        // Tier 2: 23 Extended Continental & Corridor Hubs
        HubCircle("JP_NORTH", 41.40, 141.20, false),         // Sapporo CTS, Hakodate HKD, Tohoku
        HubCircle("US_MOUNTAIN", 39.86, -104.67, false),     // Denver DEN / Rocky Mountains
        HubCircle("TR_ISTANBUL", 40.90, 28.90, false),       // Istanbul IST/SAW, Bosphorus gateway
        HubCircle("CN_SW_CHENGDU", 30.30, 105.20, false),    // Chengdu CTU/TFU, Chongqing CKG
        HubCircle("EU_NORDIC", 58.50, 14.50, false),         // Stockholm ARN, Copenhagen CPH, Oslo OSL
        HubCircle("JP_OKINAWA", 26.20, 127.65, false),       // Okinawa Naha OKA, Miyako, Ishigaki
        HubCircle("US_SOUTHWEST", 33.43, -112.01, false),    // Phoenix PHX / US Southwest
        HubCircle("EU_EAST", 51.20, 18.20, false),           // Warsaw WAW, Prague PRG, Budapest BUD
        HubCircle("CN_CENTRAL_WUHAN", 29.60, 113.60, false), // Wuhan WUH, Changsha CSX
        HubCircle("MX_CENTRAL", 19.90, -100.80, false),      // Mexico City MEX, Guadalajara GDL
        HubCircle("IN_SOUTH_WEST", 16.20, 75.20, false),     // Mumbai BOM, Bengaluru BLR, Hyderabad HYD
        HubCircle("EU_SOUTH_ROME", 41.80, 13.20, false),     // Rome FCO, Naples NAP
        HubCircle("SEA_MANILA", 14.51, 121.02, false),       // Manila MNL, Luzon
        HubCircle("US_ALASKA", 61.17, -150.00, false),       // Anchorage ANC Trans-Pacific Polar Hub
        HubCircle("ME_WEST", 30.80, 33.20, false),           // Cairo CAI, Tel Aviv TLV, Amman AMM
        HubCircle("SEA_JAKARTA", -6.13, 106.66, false),      // Jakarta CGK, Java
        HubCircle("SA_ANDES_NORTH", 4.70, -74.15, false),    // Bogota BOG, Northern Andes
        HubCircle("EU_GREECE", 37.94, 23.94, false),         // Athens ATH, Aegean
        HubCircle("SEA_VIETNAM", 16.05, 107.80, false),      // Da Nang / Ho Chi Minh / Hanoi airway
        HubCircle("SA_SOUTH_CONE", -34.20, -58.40, false),   // Buenos Aires EZE, Montevideo
        HubCircle("AF_SOUTH", -26.14, 28.24, false),         // Johannesburg JNB, Southern Africa
        HubCircle("OC_NEW_ZEALAND", -38.80, 174.80, false),  // Auckland AKL, Wellington WLG
        HubCircle("US_HAWAII", 21.32, -157.92, false),       // Honolulu HNL / Mid-Pacific

        // Oceanic Island & Stepping-Stone Gateways
        HubCircle("NA_ICELAND", 63.98, -22.60, false),       // Keflavik/Reykjavik — North Atlantic Polar Route
        HubCircle("NA_NEWFOUNDLAND", 48.94, -54.57, false),  // Gander/St. John's — Trans-Atlantic Gateway
        HubCircle("NA_AZORES", 38.76, -27.09, false),        // Lajes/Ponta Delgada — Mid-Atlantic Stepping Stone
        HubCircle("AT_CANARY", 27.93, -15.39, false),        // Gran Canaria/Tenerife — Europe–South America Route
        HubCircle("PA_GUAM", 13.48, 144.80, false),          // Guam/Mariana Islands — Western Pacific Corridor
        HubCircle("PA_FIJI", -17.75, 177.44, false),         // Nadi Fiji — South Pacific Corridor
        HubCircle("IO_COLOMBO_MALE", 6.20, 76.50, false)     // Colombo/Malé — Central Indian Ocean Corridor
    )

    private val tier1Hubs: List<HubCircle> = hubs.filter { it.isPrimaryTier }
    private val tier2Hubs: List<HubCircle> = hubs.filter { !it.isPrimaryTier }

    /**
     * Picks up to [count] next distinct round-robin hubs starting at [cursor], skipping any hub
     * within [skipRadiusNm] of ([avoidLat], [avoidLon]).
     */
    fun nextHubs(
        cursor: Int,
        count: Int,
        avoidLat: Double = Double.NaN,
        avoidLon: Double = Double.NaN,
        skipRadiusNm: Double = 165.0
    ): Pair<List<HubCircle>, Int> {
        if (count <= 0 || hubs.isEmpty()) return emptyList<HubCircle>() to cursor
        val hasAvoid = !avoidLat.isNaN() && !avoidLon.isNaN()
        val picked = ArrayList<HubCircle>(count)
        var idx = ((cursor % hubs.size) + hubs.size) % hubs.size
        var scanned = 0
        while (picked.size < count && scanned < hubs.size) {
            val candidate = hubs[idx]
            idx = (idx + 1) % hubs.size
            scanned++
            val overlapsViewport = hasAvoid &&
                FlightGeodesic.haversineNm(avoidLat, avoidLon, candidate.latitude, candidate.longitude) < skipRadiusNm
            if (!overlapsViewport) {
                picked.add(candidate)
            }
        }
        return picked to idx
    }

    /**
     * Selects up to [count] hubs for the next background ADS-B polling cycle:
     * 1. When zoomed into a continent/region ([zoom] >= 1.75f), prioritizes the stalest hub inside
     *    the user's active camera frustum (not polled within 28s).
     * 2. Uses remaining slot(s) for a 2:1 interleaved global rotation (2 Tier-1 Megahubs : 1 Tier-2 Hub).
     */
    fun selectPriorityHubs(
        state: PriorityScheduleState,
        count: Int,
        focusLat: Double,
        focusLon: Double,
        zoom: Float,
        nowMonoMs: Long,
        lastPolledByHubId: Map<String, Long>,
        avoidLat: Double = Double.NaN,
        avoidLon: Double = Double.NaN,
        skipRadiusNm: Double = 165.0
    ): Pair<List<HubCircle>, PriorityScheduleState> {
        if (count <= 0 || hubs.isEmpty()) return emptyList<HubCircle>() to state
        val hasAvoid = !avoidLat.isNaN() && !avoidLon.isNaN()
        val picked = ArrayList<HubCircle>(count)
        val pickedIds = HashSet<String>(count * 2)

        fun isEligible(hub: HubCircle, minAgeMs: Long): Boolean {
            if (hub.id in pickedIds) return false
            if (hasAvoid && FlightGeodesic.haversineNm(avoidLat, avoidLon, hub.latitude, hub.longitude) < skipRadiusNm) {
                return false
            }
            val lastMs = lastPolledByHubId[hub.id]
            return lastMs == null || (nowMonoMs - lastMs) >= minAgeMs
        }

        var bgStep = state.backgroundStep
        if (zoom.isFinite() && focusLat.isFinite() && focusLon.isFinite() &&
            zoom >= 1.75f && (count >= 2 || bgStep % 2 == 0)
        ) {
            val visibleRadiusNm = (2450.0 / zoom.toDouble()).coerceIn(320.0, 1600.0)
            val visibleCandidate = hubs
                .filter { hub ->
                    isEligible(hub, minAgeMs = 28_000L) &&
                        FlightGeodesic.haversineNm(focusLat, focusLon, hub.latitude, hub.longitude) <= visibleRadiusNm
                }
                .minWithOrNull(
                    compareBy<HubCircle> { lastPolledByHubId[it.id]?.let { ms -> ms / 20_000L } ?: Long.MIN_VALUE }
                        .thenBy { FlightGeodesic.haversineNm(focusLat, focusLon, it.latitude, it.longitude) }
                )
            if (visibleCandidate != null) {
                picked.add(visibleCandidate)
                pickedIds.add(visibleCandidate.id)
                // When count == 1, the while-loop below does not run; advance bgStep so the next
                // single-slot poll alternates cleanly to global Tier-1 / Tier-2 rotation!
                if (count == 1) {
                    bgStep++
                }
            }
        }

        var t1Idx = ((state.tier1Cursor % tier1Hubs.size) + tier1Hubs.size) % tier1Hubs.size
        var t2Idx = ((state.tier2Cursor % tier2Hubs.size) + tier2Hubs.size) % tier2Hubs.size
        var safetyCounter = 0

        while (picked.size < count && safetyCounter < hubs.size + 6) {
            safetyCounter++
            val useTier2 = (bgStep % 3 == 2) && tier2Hubs.isNotEmpty()
            bgStep++
            if (useTier2) {
                var scanned = 0
                while (scanned < tier2Hubs.size) {
                    val cand = tier2Hubs[t2Idx]
                    t2Idx = (t2Idx + 1) % tier2Hubs.size
                    scanned++
                    if (isEligible(cand, minAgeMs = 20_000L)) {
                        picked.add(cand)
                        pickedIds.add(cand.id)
                        break
                    }
                }
            } else if (tier1Hubs.isNotEmpty()) {
                var scanned = 0
                while (scanned < tier1Hubs.size) {
                    val cand = tier1Hubs[t1Idx]
                    t1Idx = (t1Idx + 1) % tier1Hubs.size
                    scanned++
                    if (isEligible(cand, minAgeMs = 20_000L)) {
                        picked.add(cand)
                        pickedIds.add(cand.id)
                        break
                    }
                }
            }
        }

        return picked to PriorityScheduleState(
            tier1Cursor = t1Idx,
            tier2Cursor = t2Idx,
            backgroundStep = bgStep
        )
    }
}
