package com.ren.worldflighttracker

import com.ren.worldflighttracker.data.FlightDataParser
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.model.FlightState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightRepositoryTest {

    @Test
    fun parseOpenSkyStates_extractsRealTelemetryAndConvertsUnits() {
        val sampleJson = """
            {
              "time": 1798261751,
              "states": [
                ["851936","JAL495  ","Japan",1798261750,1798261750,138.5412,35.0954,9136.38,false,158.58,255.92,-6.5,null,9044.94,"7352",false,0],
                ["a8320e","UPS58   ","United States",1798261750,1798261751,138.7376,35.928,11590.02,false,176.13,230.45,0.0,null,11460.48,"3252",false,0]
              ]
            }
        """.trimIndent()

        val flights = FlightDataParser.parseOpenSkyStates(sampleJson)
        assertEquals(2, flights.size)
        val jal = flights.first { it.icao24 == "851936" }
        assertEquals("JAL495", jal.displayCallsign)
        assertEquals(35.0954, jal.latitude, 0.0001)
        assertEquals(138.5412, jal.longitude, 0.0001)
        assertTrue("9136.38m should be ~29975ft, got ${jal.altitudeFeet}", jal.altitudeFeet in 29900..30050)
        assertTrue("158.58m/s should be ~308kt, got ${jal.groundSpeedKnots}", jal.groundSpeedKnots in 305..312)
        assertEquals(255.92f, jal.headingDeg, 0.1f)
    }

    @Test
    fun parseOpenSkyTrack_extractsChronologicalWaypoints() {
        val trackJson = """
            {
              "icao24": "851936",
              "callsign": "JAL495  ",
              "path": [
                [1798260696, 35.5374, 139.8186, 0, 43, false],
                [1798260709, 35.5434, 139.8271, 304, 55, false]
              ]
            }
        """.trimIndent()

        val points = FlightDataParser.parseOpenSkyTrack(trackJson)
        assertEquals(2, points.size)
        assertEquals(35.5374, points[0].latitude, 0.0001)
        assertTrue(points[1].altitudeFeet in 990..1010)
    }

    @Test
    fun parseAdsbLolAndMerge_enrichesRegistrationAircraftTypeAndAutopilotTargets() {
        val adsbLolJson = """
            {
              "ac": [
                {
                  "hex": "86e058",
                  "flight": "TZP46   ",
                  "r": "JA851J",
                  "t": "B788",
                  "lat": 35.62,
                  "lon": 140.25,
                  "alt_baro": 41000,
                  "gs": 611.9,
                  "track": 78.21,
                  "baro_rate": -544,
                  "squawk": "4346",
                  "nav_qnh": 1012.8,
                  "nav_altitude_mcp": 40992,
                  "nav_heading": 85.08
                }
              ]
            }
        """.trimIndent()

        val adsbFlights = FlightDataParser.parseAdsbLolStates(adsbLolJson)
        assertEquals(1, adsbFlights.size)
        assertEquals("JA851J", adsbFlights[0].registration)
        assertEquals("B788", adsbFlights[0].aircraftType)
        assertEquals(40992, adsbFlights[0].navTargetAltitudeFeet)

        val openSkySameHex = adsbFlights[0].copy(
            registration = null,
            aircraftType = null,
            originCountry = "Japan"
        )
        val merged = FlightDataParser.mergeFlightLists(listOf(openSkySameHex), adsbFlights)
        assertEquals(1, merged.size)
        assertEquals("Japan", merged[0].originCountry)
        assertEquals("B788", merged[0].aircraftType)
        assertEquals("JA851J", merged[0].registration)

        // Verify opendata.adsb.fi format ("aircraft": [...], "now" in seconds) + Mode-S EHS avionics fields parse identically!
        val adsbFiJson = """
            {
              "now": 1798271996.000,
              "aircraft": [
                {
                  "hex": "868428",
                  "flight": "ANA1159 ",
                  "r": "JA74AN",
                  "t": "B738",
                  "lat": 35.42,
                  "lon": 139.61,
                  "alt_baro": 25450,
                  "gs": 272.9,
                  "tas": 298,
                  "ias": 240,
                  "track": 257.08,
                  "track_rate": -1.45,
                  "roll": -21.2,
                  "mag_heading": 264.0,
                  "true_heading": 256.5,
                  "nav_heading": 230.0,
                  "nav_altitude_mcp": 18000,
                  "seen_pos": 0.4
                }
              ]
            }
        """.trimIndent()
        val fiParsed = FlightDataParser.parseAdsbLolStates(adsbFiJson)
        assertEquals(1, fiParsed.size)
        assertEquals("ANA1159", fiParsed[0].displayCallsign)
        assertEquals(1798271996L, fiParsed[0].positionTimestampSec)
        assertEquals(-21.2f, fiParsed[0].rollDeg ?: 0f, 0.05f)
        assertEquals(-1.45f, fiParsed[0].trackRateDegPerSec ?: 0f, 0.05f)
        assertEquals(264.0f, fiParsed[0].magneticHeadingDeg ?: 0f, 0.05f)
        assertEquals(230.0f, fiParsed[0].navTargetHeadingDeg ?: 0f, 0.05f)
        assertEquals(298, fiParsed[0].trueAirspeedKnots)
    }

    @Test
    fun parseMetarAndWorldCatalog_providesGlobalAirportsAndLiveWeather() {
        val metarJson = """
            [
              {
                "icaoId": "RJTT",
                "temp": 6,
                "wdir": 320,
                "wspd": 12,
                "altim": 1007,
                "rawOb": "METAR RJTT 260500Z 32012KT 9999 FEW020 Q1007"
              }
            ]
        """.trimIndent()
        val metar = FlightDataParser.parseMetarJson(metarJson)
        assertNotNull(metar)
        assertEquals("RJTT", metar?.icao)
        assertEquals(320, metar?.windDirDeg)
        assertEquals(12, metar?.windSpeedKt)
        assertEquals(1007, metar?.qnhHpa)

        assertTrue("Expected rich global airport catalog (>= 35 hubs)", WorldAirportCatalog.airports.size >= 35)
        assertNotNull(WorldAirportCatalog.findByIcao("RJTT"))
        assertNotNull(WorldAirportCatalog.findByIcao("KJFK"))
        assertNotNull(WorldAirportCatalog.findByIcao("LSZH"))
    }

    @Test
    fun parseRouteApisAndSeoulApproach_resolvesScheduleAndStabilizesLevelOffApproach() {
        val adsbDbSample = """
            {
              "response": {
                "flightroute": {
                  "callsign": "JAL611",
                  "origin": { "icao_code": "RJTT", "iata_code": "HND", "latitude": 35.5523, "longitude": 139.78, "name": "Tokyo Haneda", "municipality": "Tokyo", "country_iso_name": "JP" },
                  "destination": { "icao_code": "RJFU", "iata_code": "NGS", "latitude": 32.9169, "longitude": 129.914, "name": "Nagasaki Airport", "municipality": "Nagasaki", "country_iso_name": "JP" }
                }
              }
            }
        """.trimIndent()
        val routePair = FlightDataParser.parseAdsbDbRouteJson(adsbDbSample)
        assertNotNull(routePair)
        assertEquals("RJTT", routePair?.first?.icao)
        assertEquals("RJFU", routePair?.second?.icao)

        val hexRoute = FlightDataParser.extractHexDbRouteIcaos("""{"flight": "KAL702", "route": "RJAA-RKSI"}""")
        assertEquals("RJAA" to "RKSI", hexRoute)

        // Exact user screenshot scenario: JNA6354 approaching Seoul area at 7,650 ft leveled off (0 fpm) heading 331°
        val jna6354 = FlightState(
            icao24 = "71c123",
            callsign = "JNA6354",
            originCountry = "South Korea",
            latitude = 37.02,
            longitude = 127.25,
            altitudeFeet = 7650,
            groundSpeedKnots = 302,
            headingDeg = 331f,
            verticalRateFpm = 0, // Leveled off on STAR step-down!
            onGround = false
        )
        val inferred = WorldAirportCatalog.inferDestinationAirport(jna6354)
        assertNotNull("Leveled-off terminal approach must still infer Seoul airport", inferred)
        assertTrue(
            "Must resolve to Seoul Gimpo (RKSS) or Incheon (RKSI), got ${inferred?.icao}",
            inferred?.icao in setOf("RKSS", "RKSI")
        )
        assertEquals("Jin Air Six Three Five Four", AtcPhraseologyEngine.formatRadioCallsign("JNA6354"))

        // Exact KAL084 screenshot scenario: aircraft at 10,675 ft descending (-832 fpm) 35 NM SE of Incheon (RKSI)
        // when a community route DB mistakenly returned RKSI -> KJFK backwards!
        val kal084 = FlightState(
            icao24 = "71be08",
            callsign = "KAL084",
            originCountry = "South Korea",
            latitude = 37.18,
            longitude = 127.08,
            altitudeFeet = 10675,
            groundSpeedKnots = 276,
            headingDeg = 284f,
            verticalRateFpm = -832,
            onGround = false
        )
        val rksi = WorldAirportCatalog.findByIcao("RKSI")!!
        val kjfk = WorldAirportCatalog.findByIcao("KJFK")!!
        val (trueOrigin, trueDest) = WorldAirportCatalog.orientRouteForLiveFlight(
            flight = kal084,
            origin = rksi,
            destination = kjfk
        )
        assertEquals("KJFK", trueOrigin?.icao)
        assertEquals("RKSI", trueDest?.icao)
        assertTrue(rksi.displayNameWithCodes.contains("仁川国際空港"))
        assertTrue(rksi.displayNameWithCodes.contains("RKSI"))
    }

    @Test
    fun globalHubSchedule_interleavesContinentsAndSkipsOverlappingViewport() {
        // First 6 hubs must cover Japan, US East, Europe West, East China (Shanghai), US West, and Korea!
        val (firstSix, cursorAfterSix) = com.ren.worldflighttracker.data.GlobalHubSchedule.nextHubs(
            cursor = 0,
            count = 6
        )
        assertEquals(6, firstSix.size)
        val ids = firstSix.map { it.id }.toSet()
        assertTrue("Expected Japan in initial sweep: $ids", "JP_CENTER" in ids)
        assertTrue("Expected US East Coast in initial sweep: $ids", "US_EAST" in ids)
        assertTrue("Expected Western Europe in initial sweep: $ids", "EU_WEST" in ids)
        assertTrue("Expected Eastern China (Shanghai) in initial sweep: $ids", "CN_EAST" in ids)
        assertTrue("Expected US West Coast in initial sweep: $ids", "US_WEST" in ids)
        assertEquals(6, cursorAfterSix)

        // When viewport is already centered right on Tokyo (35.55, 139.78), JP_CENTER (118 NM away < 165 NM) must be skipped!
        val (deduped, _) = com.ren.worldflighttracker.data.GlobalHubSchedule.nextHubs(
            cursor = 0,
            count = 2,
            avoidLat = 35.55,
            avoidLon = 139.78,
            skipRadiusNm = 165.0
        )
        assertEquals(listOf("US_EAST", "EU_WEST"), deduped.map { it.id })

        // Expanded 52-hub 2-tier schedule covers all inhabited continents + oceanic island gateways!
        val allIds = com.ren.worldflighttracker.data.GlobalHubSchedule.hubs.map { it.id }.toSet()
        assertEquals(52, allIds.size)
        assertTrue(
            allIds.containsAll(
                setOf(
                    "CA_EAST", "EU_IBERIA", "IN_NORTH", "EU_NORDIC", "SA_BRAZIL",
                    "JP_NORTH", "JP_OKINAWA", "CN_SW_CHENGDU", "TR_ISTANBUL",
                    "US_MOUNTAIN", "US_ALASKA", "AF_SOUTH", "OC_NEW_ZEALAND",
                    "NA_ICELAND", "NA_NEWFOUNDLAND", "NA_AZORES", "PA_GUAM", "PA_FIJI"
                )
            )
        )

        // When zoomed into Japan/East Asia (zoom = 2.6f, focus near Sendai/Hokkaido 39.5°N, 140.5°E),
        // selectPriorityHubs must prioritize visible on-screen hubs (e.g. JP_NORTH / JP_CENTER) first while advancing background tier!
        val (priorityPick, nextState) = com.ren.worldflighttracker.data.GlobalHubSchedule.selectPriorityHubs(
            state = com.ren.worldflighttracker.data.GlobalHubSchedule.PriorityScheduleState(),
            count = 2,
            focusLat = 39.5,
            focusLon = 140.5,
            zoom = 2.6f,
            nowMonoMs = 100_000L,
            lastPolledByHubId = mapOf("JP_CENTER" to 95_000L) // JP_CENTER was polled 5s ago, JP_NORTH is unpolled!
        )
        assertEquals(2, priorityPick.size)
        assertEquals("Visible unpolled Hokkaido/Tohoku hub must be prioritized first!", "JP_NORTH", priorityPick[0].id)
        assertTrue(nextState.backgroundStep > 0)
    }

    @Test
    fun reconcileRouteWithTrack_afr489BrazilToParis_overridesStaleRiyadhDbBothLandedAndMidFlight() {
        val lfpg = WorldAirportCatalog.findByIcao("LFPG")!!
        val oerk = WorldAirportCatalog.findByIcao("OERK")!! // Stale ADSBdb Riyadh entry!

        // Real GPS track starting at Fortaleza, Brazil (SBFZ: -3.7763, -38.5326) -> Atlantic -> Spain -> Paris CDG (LFPG)
        val brazilToParisTrack = listOf(
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_330_000L, -3.76, -38.50, 1800, 38f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_345_000L, 20.50, -22.00, 36000, 35f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_360_000L, 41.20, -2.50, 37000, 27f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_366_000L, 48.99, 2.56, 0, 84f)
        )

        // 1) Post-landing on the ground at Paris CDG (exact AFR489 screenshot scenario!):
        val afr489Landed = FlightState(
            icao24 = "394c0b",
            callsign = "AFR489",
            originCountry = "France",
            latitude = 48.9905,
            longitude = 2.5650,
            altitudeFeet = 0,
            groundSpeedKnots = 24,
            headingDeg = 84f,
            verticalRateFpm = 0,
            onGround = true
        )
        val landedResult = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = afr489Landed,
            dbOrigin = lfpg,
            dbDestination = oerk, // Stale DB claimed Paris -> Riyadh!
            hasConfirmedDbSource = true,
            recentTrack = brazilToParisTrack
        )
        assertEquals("Destination must be Paris CDG (LFPG), NEVER Riyadh (OERK)!", "LFPG", landedResult.destination?.icao)
        assertEquals("Origin must be reconciled from real GPS track start in Fortaleza (SBFZ)!", "SBFZ", landedResult.origin?.icao)
        assertTrue(landedResult.isConfirmedSchedule)

        // 2) Mid-flight over Spain (41.20°N, -2.50°W, FL370, heading 27° NNE toward Paris) BEFORE landing:
        val afr489OverSpain = afr489Landed.copy(
            latitude = 41.20,
            longitude = -2.50,
            altitudeFeet = 37000,
            groundSpeedKnots = 485,
            headingDeg = 27f,
            onGround = false
        )
        val midFlightResult = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = afr489OverSpain,
            dbOrigin = lfpg,
            dbDestination = oerk,
            hasConfirmedDbSource = true,
            recentTrack = brazilToParisTrack.dropLast(1)
        )
        assertEquals("Mid-flight destination must also resolve to Paris CDG (LFPG)!", "LFPG", midFlightResult.destination?.icao)
        assertEquals("Mid-flight origin must also resolve to Fortaleza (SBFZ)!", "SBFZ", midFlightResult.origin?.icao)
    }

    @Test
    fun globalAirportCatalog_loads5000PlusAirportsResolvesOaklandGoAroundLandingAndIgnoresMilitaryStripsOnApproach() {
        assertTrue(
            "Expected >= 5,000 global 4-letter ICAO airports loaded offline, got ${WorldAirportCatalog.airports.size}",
            WorldAirportCatalog.airports.size >= 5000
        )
        val koak = WorldAirportCatalog.findByIcao("KOAK")
        val kpdx = WorldAirportCatalog.findByIcao("KPDX")
        val rjaf = WorldAirportCatalog.findByIcao("RJAF") // Matsumoto regional airport
        assertNotNull("Oakland KOAK must be present", koak)
        assertNotNull("Portland KPDX must be present", kpdx)
        assertNotNull("Matsumoto RJAF regional airport must be present", rjaf)
        assertTrue("Oakland KOAK must be LiveATC enabled", koak!!.isLiveAtcAvailable)

        // Exact SWA3351 screenshot scenario: Portland (KPDX) -> Oakland (KOAK) go-around + landing,
        // while stale ADSBdb claimed Phoenix (KPHX) -> Columbus (KCMH)!
        val swa3351Track = listOf(
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_366_148L, 45.5896, -122.5824, 997, 179f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_370_208L, 39.8188, -122.5938, 25000, 178f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_371_400L, 37.8256, -122.4092, 3000, 332f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1_798_371_971L, 37.7098, -122.2136, 0, 54f)
        )
        val swa3351LandedAtOakland = FlightState(
            icao24 = "ac813a",
            callsign = "SWA3351",
            originCountry = "United States",
            latitude = 37.7098,
            longitude = -122.2136,
            altitudeFeet = 0,
            groundSpeedKnots = 18,
            headingDeg = 54f,
            verticalRateFpm = 0,
            onGround = true
        )
        val reconciledOakland = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = swa3351LandedAtOakland,
            dbOrigin = WorldAirportCatalog.findByIcao("KPHX"),
            dbDestination = WorldAirportCatalog.findByIcao("KCMH"),
            hasConfirmedDbSource = true,
            recentTrack = swa3351Track
        )
        assertEquals("Must resolve landed airport to Oakland KOAK (NOT San Francisco KSFO!)", "KOAK", reconciledOakland.destination?.icao)
        assertEquals("Must resolve true origin to Portland KPDX!", "KPDX", reconciledOakland.origin?.icao)
        val plannedAfterOaklandLanding = com.ren.worldflighttracker.domain.geo.FlightGeodesic.computePlannedRouteSegments(
            flight = swa3351LandedAtOakland,
            destination = reconciledOakland.destination
        )
        assertTrue("No yellow dashed line across SF Bay after landing at KOAK!", plannedAfterOaklandLanding.isEmpty())

        // Verify airborne airliner over Kisarazu (35.40, 139.91) on final approach to Haneda (RJTT)
        // is NOT hijacked by non-scheduled Kisarazu JGSDF Airfield (RJTK)!
        val hanedaFinalOverKisarazu = FlightState(
            icao24 = "86d123",
            callsign = "ANA64",
            originCountry = "Japan",
            latitude = 35.4000,
            longitude = 139.9100,
            altitudeFeet = 2400,
            groundSpeedKnots = 155,
            headingDeg = 325f,
            verticalRateFpm = -750,
            onGround = false
        )
        val inferredHaneda = WorldAirportCatalog.inferDestinationAirport(hanedaFinalOverKisarazu)
        assertEquals("Airliner approaching over Kisarazu must resolve to Haneda RJTT, not RJTK", "RJTT", inferredHaneda?.icao)
    }

    @Test
    fun parseAdsbFiEdgeCases_handlesUppercaseGroundFloatIntsStaleSeenPosInHgMetarAndNullIslandRoutes() {
        val sample = """
            {
              "now": 1798400000.0,
              "aircraft": [
                {
                  "hex": "a11111",
                  "flight": "UAL101 ",
                  "lat": 37.619,
                  "lon": -122.375,
                  "alt_baro": "GROUND",
                  "gs": 14.2,
                  "track": 282.0,
                  "seen_pos": 1.2
                },
                {
                  "hex": "a22222",
                  "flight": "DAL202 ",
                  "lat": 37.80,
                  "lon": -122.40,
                  "alt_baro": 24500.0,
                  "baro_rate": -1250.0,
                  "tas": 430.0,
                  "gs": 410.5,
                  "track": 110.0,
                  "seen_pos": 2.0
                },
                {
                  "hex": "a33333",
                  "flight": "STALE99",
                  "lat": 37.90,
                  "lon": -122.50,
                  "alt_baro": 30000,
                  "gs": 450.0,
                  "track": 90.0,
                  "seen_pos": 420.0
                }
              ]
            }
        """.trimIndent()

        val parsed = FlightDataParser.parseAdsbLolStates(sample)
        assertEquals("Stale seen_pos=420s (>300s) aircraft must be dropped", 2, parsed.size)
        val ual = parsed.first { it.icao24 == "a11111" }
        assertTrue("Uppercase 'GROUND' must set onGround=true", ual.onGround)
        assertEquals(0, ual.altitudeFeet)

        val dal = parsed.first { it.icao24 == "a22222" }
        assertEquals(24500, dal.altitudeFeet)
        assertEquals(-1250, dal.verticalRateFpm)
        assertEquals(430, dal.trueAirspeedKnots)

        // US METAR altimeter in inHg (29.92 -> 1013 hPa) & rawOb A3012 fallback (1020 hPa)
        val usMetar = FlightDataParser.parseMetarJson(
            """[{"icaoId":"KJFK","wdir":"VRB","wspd":8,"altim":29.92,"rawOb":"KJFK 281251Z VRB08KT 10SM CLR A2992"}]"""
        )
        assertEquals(1013, usMetar?.qnhHpa)
        val rawFallbackMetar = FlightDataParser.parseMetarJson(
            """[{"icaoId":"KSEA","wdir":180,"wspd":10,"rawOb":"KSEA 281253Z 18010KT 10SM FEW040 A3012"}]"""
        )
        assertEquals(1020, rawFallbackMetar?.qnhHpa)

        // Reject ADSBdb Null-Island (0.0, 0.0) bogus airport coordinates
        val partialNullIslandRoute = FlightDataParser.parseAdsbDbRouteJson(
            """
            {"response":{"flightroute":{
              "origin":{"icao_code":"ZZZZ","iata_code":"ZZZ","latitude":0.0,"longitude":0.0,"name":"Invalid"},
              "destination":{"icao_code":"RJTT","iata_code":"HND","latitude":35.55,"longitude":139.78,"name":"Haneda"}
            }}}
            """.trimIndent()
        )
        assertEquals("Null-Island (0.0, 0.0) origin must be sanitized to null", null, partialNullIslandRoute?.first)
        assertEquals("Valid destination RJTT must be retained", "RJTT", partialNullIslandRoute?.second?.icao)

        val bothNullIslandRoute = FlightDataParser.parseAdsbDbRouteJson(
            """
            {"response":{"flightroute":{
              "origin":{"icao_code":"ZZZZ","iata_code":"ZZZ","latitude":0.0,"longitude":0.0,"name":"Invalid"},
              "destination":{"icao_code":"YYYY","iata_code":"YYY","latitude":0.0,"longitude":0.0,"name":"Invalid"}
            }}}
            """.trimIndent()
        )
        assertEquals(null, bothNullIslandRoute)

        // HexDB 3-leg round-trip "RJTT-RJFF-RJTT" must extract first leg "RJTT" to "RJFF", never "RJTT" to "RJTT"!
        val roundTripHex = FlightDataParser.extractHexDbRouteIcaos("""{"route":"RJTT-RJFF-RJTT"}""")
        assertEquals("RJTT" to "RJFF", roundTripHex)
    }

    @Test
    fun extractMentionedRunwayIdents_rejectsPunctuationClauseBleedAndMetricUnitsWhileParsingSlashPairs() {
        val trickyPhrases = listOf(
            "Cleared visual approach Runway 04, left turn heading 270.",
            "Report short final. 12 miles from touchdown, speed 160 knots.",
            "滑走路34R、視程10キロ、風向240度18ノット、残り15マイル。",
            "Expect Runway 16L/R, hold short of 04L/04R.",
            "ランウェイ０９Ｃへ地上走行、22L滑走路手前で待機。"
        )
        val rwys = WorldAirportCatalog.extractMentionedRunwayIdents(trickyPhrases)

        assertTrue("Runway 04 must be extracted cleanly without ', left' turning it into 04L: $rwys", "04" in rwys)
        assertTrue("34R must be extracted: $rwys", "34R" in rwys)
        assertTrue("Slash pair 16L/R must expand both 16L and 16R: $rwys", "16L" in rwys && "16R" in rwys)
        assertTrue("Slash pair 04L/04R must expand both 04L and 04R: $rwys", "04L" in rwys && "04R" in rwys)
        assertTrue("Full-width NFKC ０９Ｃ and 22L滑走路 must extract 09C and 22L: $rwys", "09C" in rwys && "22L" in rwys)
        assertTrue("Distance/speed/visibility numbers (12 miles, 10キロ, 18ノット, 15マイル) must NOT leak: $rwys",
            "12" !in rwys && "10" !in rwys && "18" !in rwys && "15" !in rwys
        )
    }

    @Test
    fun spatialGridAndPrioritySchedule_handlesAntimeridianHighLatitudeAndSingleHubRegionalZoom() {
        // 1) Antimeridian viewport straddling 180° (Fiji NFFN 177.4°E + Samoa NSFA -172.0°W)
        val pacificAirports = WorldAirportCatalog.queryVisibleAirportsForRadar(
            minLat = -25.0,
            maxLat = -10.0,
            centerLon = 179.0,
            halfLonSpanDeg = 14.0,
            zoom = 8.0f
        )
        val pacificIcaos = pacificAirports.map { it.icao }.toSet()
        assertTrue("Antimeridian query must include Fiji NFFN (177.4°E): $pacificIcaos", "NFFN" in pacificIcaos)
        assertTrue("Antimeridian query must include Samoa NSFA (-172.0°W): $pacificIcaos", "NSFA" in pacificIcaos)

        // 2) Regional zoom (zoom >= 1.75f) with count = 1 must still rotate background global hubs 50/50!
        var state = com.ren.worldflighttracker.data.GlobalHubSchedule.PriorityScheduleState()
        val pickedIds = mutableListOf<String>()
        val lastPolled = mutableMapOf("JP_CENTER" to 100_000L)
        for (step in 1..6) {
            val nowMs = 100_000L + step * 5_000L
            val (hubs, nextState) = com.ren.worldflighttracker.data.GlobalHubSchedule.selectPriorityHubs(
                state = state,
                count = 1,
                focusLat = 35.55,
                focusLon = 139.78,
                zoom = 3.2f,
                nowMonoMs = nowMs,
                lastPolledByHubId = lastPolled
            )
            state = nextState
            hubs.forEach {
                pickedIds += it.id
                lastPolled[it.id] = nowMs
            }
        }
        assertTrue("backgroundStep must advance when count == 1 (got ${state.backgroundStep})", state.backgroundStep >= 2)
        assertTrue("Single-slot regional polling must interleave global hubs too: $pickedIds", pickedIds.distinct().size >= 3)
    }

    @Test
    fun routeReconcilerAndAirlineCatalog_handlesMultiLegTurnaroundAirTurnbackMilitaryTailsAndTurkishLocale() {
        val rjff = WorldAirportCatalog.findByIcao("RJFF")!!
        val rjtt = WorldAirportCatalog.findByIcao("RJTT")!!
        val rjcc = WorldAirportCatalog.findByIcao("RJCC")!!
        val ksfo = WorldAirportCatalog.findByIcao("KSFO")!!

        // 1) Multi-leg turnaround track: Leg 1 (RJFF -> landed RJTT at t=2000) -> Leg 2 (departed RJTT -> climbing to RJCC)
        val multiLegTrack = listOf(
            com.ren.worldflighttracker.domain.model.TrackPoint(1000L, rjff.latitude, rjff.longitude, 500, 65f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1500L, 34.5, 135.0, 33000, 70f),
            com.ren.worldflighttracker.domain.model.TrackPoint(2000L, rjtt.latitude, rjtt.longitude, 0, 340f),
            com.ren.worldflighttracker.domain.model.TrackPoint(2900L, rjtt.latitude, rjtt.longitude, 0, 340f),
            com.ren.worldflighttracker.domain.model.TrackPoint(3200L, 36.2, 140.1, 14000, 15f),
            com.ren.worldflighttracker.domain.model.TrackPoint(3600L, 38.5, 140.8, 35000, 12f)
        )
        val leg2Flight = FlightState(
            icao24 = "861234",
            callsign = "JAL515",
            originCountry = "Japan",
            latitude = 38.5,
            longitude = 140.8,
            altitudeFeet = 35000,
            groundSpeedKnots = 470,
            headingDeg = 12f,
            verticalRateFpm = 0,
            onGround = false
        )
        val reconciledLeg2 = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = leg2Flight,
            dbOrigin = rjtt,
            dbDestination = rjcc,
            hasConfirmedDbSource = true,
            recentTrack = multiLegTrack
        )
        assertEquals("Current leg origin must be intermediate turnaround airport RJTT, not earlier RJFF!", "RJTT", reconciledLeg2.origin?.icao)
        assertEquals("RJCC", reconciledLeg2.destination?.icao)

        // 2) Air turnback: departed KSFO, flew 40 NM offshore, returned and landed back at KSFO (DB scheduled KSFO -> RJTT)
        val turnbackTrack = listOf(
            com.ren.worldflighttracker.domain.model.TrackPoint(1000L, ksfo.latitude, ksfo.longitude, 100, 280f),
            com.ren.worldflighttracker.domain.model.TrackPoint(1600L, 37.55, -123.15, 12000, 270f),
            com.ren.worldflighttracker.domain.model.TrackPoint(2400L, ksfo.latitude, ksfo.longitude, 0, 284f)
        )
        val landedTurnback = FlightState(
            icao24 = "a99999",
            callsign = "UAL837",
            originCountry = "United States",
            latitude = ksfo.latitude,
            longitude = ksfo.longitude,
            altitudeFeet = 0,
            groundSpeedKnots = 12,
            headingDeg = 284f,
            verticalRateFpm = 0,
            onGround = true
        )
        val turnbackResult = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = landedTurnback,
            dbOrigin = ksfo,
            dbDestination = rjtt,
            hasConfirmedDbSource = true,
            recentTrack = turnbackTrack
        )
        assertEquals("Air turnback must identify KSFO as true departure (NEVER Tokyo RJTT!)", "KSFO", turnbackResult.origin?.icao)
        assertEquals("Air turnback landing must resolve to KSFO", "KSFO", turnbackResult.destination?.icao)

        // 3) AirlineCatalog edge cases: military/state tails matching registration resolve to GA (never Peach MM or Aero K RF!),
        //    3-char IATA "JL1" resolves to JAL, N-number without reg resolves to GA, and Turkish locale resolves IBE
        assertEquals(
            "Italian military tail MM62243 (callsign == registration) must resolve to GA/State, NEVER Peach Aviation (MM)",
            "GA",
            com.ren.worldflighttracker.data.AirlineCatalog.resolveFromCallsign("MM62243", "MM62243")?.code
        )
        assertEquals(
            "Russian state tail RF76543 (registration RF-76543) must resolve to GA/State, NEVER Aero K (RF)",
            "GA",
            com.ren.worldflighttracker.data.AirlineCatalog.resolveFromCallsign("RF76543", "RF-76543")?.code
        )
        assertEquals(
            "JAL",
            com.ren.worldflighttracker.data.AirlineCatalog.resolveFromCallsign("JL1", null)?.nameEn
        )
        assertEquals(
            "GA",
            com.ren.worldflighttracker.data.AirlineCatalog.resolveFromCallsign("N172SP", null)?.code
        )

        val prevLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals("IBE", com.ren.worldflighttracker.data.AirlineCatalog.resolveFromCallsign("ibe123", null)?.code)
            assertEquals("Iberia One Two Three", AtcPhraseologyEngine.formatRadioCallsign("ibe123"))
        } finally {
            java.util.Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun localSdrAdsbClient_validatesSecurityParsesLegacyDump1090AndPrioritizesLocalTelemetry() {
        // 1) Security & scheme checks matching res/xml/network_security_config.xml
        assertTrue(com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("http://raspberrypi.local:8080/data/aircraft.json"))
        assertTrue(com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("http://piaware.lan:8080/aircraft.json"))
        assertTrue(com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("http://localhost:8080/data/aircraft.json"))
        assertTrue(com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("https://pi.tailnet-1234.ts.net/data/aircraft.json"))
        assertEquals(false, com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("file:///etc/passwd"))
        assertEquals(false, com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("javascript:alert(1)"))
        assertEquals(false, com.ren.worldflighttracker.data.LocalSdrAdsbClient.isAllowedLocalSdrUrl("http://192.168.1.50:8080/data/aircraft.json"))
        assertTrue(com.ren.worldflighttracker.data.LocalSdrAdsbClient.usesBlockedCleartextNumericIp("http://192.168.1.50:8080/data/aircraft.json"))
        assertEquals(false, com.ren.worldflighttracker.data.LocalSdrAdsbClient.usesBlockedCleartextNumericIp("http://raspberrypi.local:8080/data/aircraft.json"))

        // 2) Legacy dump1090 ("altitude", "speed", "vert_rate", "seen") + modern readsb ("alt_baro", "gs", "seen_pos")
        val mockDump1090Payload = """
            {
              "now": 1798490000.0,
              "aircraft": [
                {
                  "hex": "86d12a",
                  "flight": "ANA852  ",
                  "lat": 35.5412,
                  "lon": 139.7824,
                  "altitude": 850,
                  "speed": 138.2,
                  "track": 337.0,
                  "vert_rate": -680,
                  "squawk": "2145",
                  "seen": 0.4
                }
              ]
            }
        """.trimIndent()
        val parsedLocal = com.ren.worldflighttracker.data.LocalSdrAdsbClient.fetchLocalAircraftStates(
            rawUrl = "http://raspberrypi.local:8080/data/aircraft.json",
            httpGetOverride = { _, _ -> mockDump1090Payload }
        )
        assertEquals(1, parsedLocal.size)
        val localAna = parsedLocal.single()
        assertEquals("86d12a", localAna.icao24)
        assertEquals("ANA852", localAna.callsign)
        assertEquals(850, localAna.altitudeFeet)
        assertEquals(138, localAna.groundSpeedKnots)
        assertEquals(-680, localAna.verticalRateFpm)

        // 3) Merging local antenna packet (even if Pi clock is 4s behind internet server) prioritizes local
        //    zero-latency position/altitude while preserving internet aircraftType / registration / owner!
        val internetAna = FlightState(
            icao24 = "86d12a",
            callsign = "ANA852",
            originCountry = "Japan",
            latitude = 35.5100,
            longitude = 139.8050,
            altitudeFeet = 1400,
            groundSpeedKnots = 150,
            headingDeg = 336f,
            verticalRateFpm = -700,
            onGround = false,
            registration = "JA814A",
            aircraftType = "B788",
            aircraftDescription = "BOEING 787-8",
            registeredOwner = "All Nippon Airways",
            positionTimestampSec = 1_798_490_004L
        )
        val merged = com.ren.worldflighttracker.data.FlightDataParser.mergeFlightLists(
            primaryGlobal = listOf(internetAna),
            enrichedRegional = parsedLocal,
            preferEnrichedPoseGraceSec = 15L
        ).single()
        assertEquals("Local direct antenna altitude must take priority", 850, merged.altitudeFeet)
        assertEquals(35.5412, merged.latitude, 1e-4)
        assertEquals("Internet registration must be preserved when local dump1090 omits it", "JA814A", merged.registration)
        assertEquals("B788", merged.aircraftType)
        assertEquals("All Nippon Airways", merged.registeredOwner)
    }
}
