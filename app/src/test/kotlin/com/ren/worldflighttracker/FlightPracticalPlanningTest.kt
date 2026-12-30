package com.ren.worldflighttracker

import com.ren.worldflighttracker.audio.NoOpAtcAudioEngine
import com.ren.worldflighttracker.data.AirLabsByokScheduleClient
import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirportTerminalTravelGuide
import com.ren.worldflighttracker.data.FakeAlwaysOnlineMonitor
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.data.FlightRepository
import com.ren.worldflighttracker.data.FlightScheduleProvider
import com.ren.worldflighttracker.data.InMemoryAiSettingsStore
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightEtaAndDelayAnalyzer
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTargetLanguage
import com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot
import com.ren.worldflighttracker.domain.model.ByokScheduleSource
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightScheduleHealthStatus
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TrackPoint
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.FlightTrackerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test suite verifying:
 * 1. Bidirectional IATA <-> ICAO flight number normalization (`"JL6"` <-> `"JAL6"` / `"JAL006"`).
 * 2. AirLabs v9 BYOK client (`/flight`, `/schedules`, and `/routes` 1-month-ahead fallback + 10-min cache).
 * 3. Airport Terminal, Security-to-Gate Walking Time, and Timezone Difference Guide.
 * 4. Grounded Live Today Mode (`🟢 順調` vs. `🟡 遅延注意` vs. `🔴 遅延` vs. `⚪ 気象未取得`)
 *    and Pre-Flight Planning Mode (`🔵 事前フライト計画`) status classification.
 */
class FlightPracticalPlanningTest {

    @Test
    fun callsignNormalizer_bridgesPassengerIataNumbersAndRadarIcaoCallsignsWhileRejectingNonFlights() {
        val jl6 = FlightCallsignNormalizer.parse("JL 006")
        assertNotNull(jl6)
        assertEquals("JAL6", jl6!!.canonicalIcaoCallsign)
        assertEquals("JAL006", jl6.paddedIcaoCallsign)
        assertEquals("JL6", jl6.canonicalIataFlight)
        assertEquals("JAL6 (JL6)", jl6.dualDisplayLabel)
        assertTrue(FlightCallsignNormalizer.matchesLiveCallsign("JAL006", jl6))
        assertTrue(FlightCallsignNormalizer.matchesLiveCallsign("JAL6", jl6))

        val nh110 = FlightCallsignNormalizer.parse("nh110")
        assertNotNull(nh110)
        assertEquals("ANA110", nh110!!.canonicalIcaoCallsign)
        assertEquals("NH110", nh110.canonicalIataFlight)

        val jeju = FlightCallsignNormalizer.parse("7C1102")
        assertNotNull(jeju)
        assertEquals("JJA1102", jeju!!.canonicalIcaoCallsign)
        assertEquals("7C1102", jeju.canonicalIataFlight)

        // Must reject queries containing '?', aircraft equipment types, and private registration tails
        assertNull(FlightCallsignNormalizer.parse("DAL?"))
        assertNull(FlightCallsignNormalizer.parse("B788"))
        assertNull(FlightCallsignNormalizer.parse("A350"))
        assertNull(FlightCallsignNormalizer.parse("N172SP"))
        assertNull(FlightCallsignNormalizer.parse("JA841J"))
    }

    @Test
    fun airLabsByokClient_fallsBackFromTodaySchedulesToOneMonthAheadRecurringRoutesAndCachesQuota() = runTest {
        var callCount = 0
        val requestedUrls = mutableListOf<String>()
        var clockMs = 10_000L

        val client = AirLabsByokScheduleClient(
            monoClockMs = { clockMs },
            httpsFetcher = { url ->
                callCount++
                requestedUrls += url
                when {
                    // Simulate 1-month-ahead flight JL6: NOT in today's 10h /schedules window -> empty array
                    url.contains("/schedules?") -> """{"request":{},"response":[]}"""
                    // Fallback /routes returns regular recurring timetable for JL6!
                    url.contains("/routes?") && url.contains("flight_iata=JL6") -> """
                        {
                          "request": {},
                          "response": [
                            {
                              "airline_iata": "JL",
                              "airline_icao": "JAL",
                              "flight_number": "6",
                              "flight_iata": "JL6",
                              "flight_icao": "JAL6",
                              "dep_iata": "HND",
                              "dep_icao": "RJTT",
                              "dep_terminals": ["3"],
                              "dep_time": "11:05",
                              "arr_iata": "JFK",
                              "arr_icao": "KJFK",
                              "arr_terminals": ["8"],
                              "arr_time": "10:00",
                              "duration": 775,
                              "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"]
                            }
                          ]
                        }
                    """.trimIndent()
                    else -> null
                }
            }
        )

        val snap = client.fetchScheduleOrTimetable(
            callsignOrFlightNumber = "JL6",
            apiKey = "test_airlabs_free_key",
            isCurrentlyAirborne = false
        )
        assertNotNull("1-month-ahead unflown flight must resolve via /routes fallback", snap)
        assertEquals(ByokScheduleSource.RECURRING_TIMETABLE, snap!!.source)
        assertEquals("RJTT", snap.depIcao)
        assertEquals("KJFK", snap.arrIcao)
        assertEquals("3", snap.depTerminal)
        assertEquals("8", snap.arrTerminal)
        assertEquals("11:05", snap.scheduledDepLocal)
        assertEquals("10:00", snap.scheduledArrLocal)
        assertEquals(775, snap.durationMinutes)
        assertEquals(7, snap.operatingDays.size)
        val callsAfterFirst = callCount

        // Second lookup 5 seconds later (e.g. during radar refresh) MUST hit 10-minute cache (0 extra API calls!)
        clockMs += 5_000L
        val cachedSnap = client.fetchScheduleOrTimetable("JAL6", "test_airlabs_free_key", isCurrentlyAirborne = false)
        assertEquals(snap, cachedSnap)
        assertEquals("Quota-safe cache must prevent duplicate AirLabs requests within 10 min", callsAfterFirst, callCount)
    }

    @Test
    fun etaAndDelayAnalyzer_distinguishesOnTimeSmoothZeroKeySmoothDelayedTurnaroundAndPreFlightModes() {
        val hnd = WorldAirportCatalog.findByIcao("RJTT")!!
        val jfk = WorldAirportCatalog.findByIcao("KJFK")!!
        val fuk = WorldAirportCatalog.findByIcao("RJFF")!!

        val liveJal = FlightState(
            icao24 = "851936",
            callsign = "JAL319",
            originCountry = "Japan",
            latitude = 34.40,
            longitude = 135.20,
            altitudeFeet = 34000,
            groundSpeedKnots = 430,
            headingDeg = 255f,
            verticalRateFpm = 0,
            onGround = false,
            registration = "JA05XJ",
            aircraftType = "A359",
            originAirportIcao = "RJTT",
            destinationAirportIcao = "RJFF"
        )
        val cleanHndMetar = MetarWeather("RJTT", 320, 10, 12, 1016, "METAR RJTT 280600Z 32010KT 9999 FEW030 12/02 Q1016")
        val cleanFukMetar = MetarWeather("RJFF", 340, 12, 14, 1015, "METAR RJFF 280600Z 34012KT 9999 FEW035 14/04 Q1015")

        // 1) Zero-Key Airborne + Clean METAR -> FLIGHT_PACE_SMOOTH ("飛行順調")
        val zeroKeySmooth = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = liveJal,
            queryCallsign = null,
            originAirport = hnd,
            destinationAirport = fuk,
            originMetar = cleanHndMetar,
            destinationMetar = cleanFukMetar,
            byokSchedule = null,
            allFlights = listOf(liveJal),
            nowEpochSec = 1_798_440_000L
        )
        assertNotNull(zeroKeySmooth)
        assertFalse(zeroKeySmooth!!.isPreFlightPlanningMode)
        assertEquals(FlightScheduleHealthStatus.FLIGHT_PACE_SMOOTH, zeroKeySmooth.healthStatus)
        assertTrue(zeroKeySmooth.badgeTextJa.contains("飛行順調"))
        assertNotNull(zeroKeySmooth.liveEtaDestLocalFormattedJa)

        // 2) Zero-Key Airborne + NO METAR -> Honest CHECKING_OR_LIMITED_DATA (never fakes "順調"!)
        val noWeatherBriefing = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = liveJal,
            queryCallsign = null,
            originAirport = hnd,
            destinationAirport = fuk,
            originMetar = null,
            destinationMetar = null,
            byokSchedule = null,
            allFlights = listOf(liveJal),
            nowEpochSec = 1_798_440_000L
        )
        assertEquals(FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA, noWeatherBriefing?.healthStatus)

        // 3) BYOK Today Schedule On Time (delayed = 0) + Clean METAR -> ON_TIME_SMOOTH ("順調（定刻通り）")
        val onTimeByok = ByokFlightScheduleSnapshot(
            source = ByokScheduleSource.LIVE_TODAY_SCHEDULE,
            flightIata = "JL319",
            flightIcao = "JAL319",
            depIcao = "RJTT",
            arrIcao = "RJFF",
            depTerminal = "1",
            depGate = "14",
            arrTerminal = "D",
            scheduledDepLocal = "2026-12-28 13:00",
            scheduledArrLocal = "2026-12-28 15:00",
            delayMinutes = 0,
            statusRaw = "en-route"
        )
        val byokSmooth = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = liveJal,
            queryCallsign = null,
            originAirport = hnd,
            destinationAirport = fuk,
            originMetar = cleanHndMetar,
            destinationMetar = cleanFukMetar,
            byokSchedule = onTimeByok,
            allFlights = listOf(liveJal),
            nowEpochSec = 1_798_440_000L
        )
        assertEquals(FlightScheduleHealthStatus.ON_TIME_SMOOTH, byokSmooth?.healthStatus)
        assertEquals("順調（定刻通り）", byokSmooth?.badgeTextJa)

        // 4) Severe Thunderstorm + 36kt Gusts at Destination + 11 Ground Queue Aircraft + Inbound Turnaround Aircraft -> DELAYED_OR_DISRUPTED
        val stormMetar = MetarWeather("RJFF", 210, 24, 15, 1002, "METAR RJFF 280630Z 21024G36KT 1500 +TSRA BKN012CB Q1002")
        val inboundPriorLeg = liveJal.copy(icao24 = "859999", callsign = "JAL312", registration = "JA09XJ")
        val queuedTaxis = (1..11).map { idx ->
            FlightState(
                icao24 = "8600%02d".format(idx),
                callsign = "ANA$idx",
                originCountry = "Japan",
                latitude = hnd.latitude + 0.005,
                longitude = hnd.longitude + 0.005,
                altitudeFeet = 0,
                groundSpeedKnots = 14,
                headingDeg = 160f,
                verticalRateFpm = 0,
                onGround = true
            )
        }
        val delayedPreDepByok = onTimeByok.copy(
            delayMinutes = 45,
            statusRaw = "scheduled",
            assignedAircraftReg = "JA09XJ"
        )
        val disrupted = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = null, // Pre-departure today!
            queryCallsign = "JL319",
            originAirport = hnd,
            destinationAirport = fuk,
            originMetar = cleanHndMetar,
            destinationMetar = stormMetar,
            byokSchedule = delayedPreDepByok,
            allFlights = listOf(inboundPriorLeg) + queuedTaxis,
            nowEpochSec = 1_798_440_000L
        )
        assertNotNull(disrupted)
        assertFalse("Pre-departure flight in today's schedule window must use Live Today Mode", disrupted!!.isPreFlightPlanningMode)
        assertEquals(FlightScheduleHealthStatus.DELAYED_OR_DISRUPTED, disrupted.healthStatus)
        assertEquals("約45分遅延", disrupted.badgeTextJa)
        assertEquals("JAL312", disrupted.inboundTurnaroundFlight?.displayCallsign)
        assertTrue("Must explain thunderstorm, queue congestion, and schedule delay", disrupted.diagnosticFactors.size >= 3)

        // 5) 1-Month-Ahead Unflown Flight Search (HND -> JFK) -> PRE_FLIGHT_PLANNING with Timezone Diff & Terminal Walking Guide!
        val oneMonthPlan = FlightEtaAndDelayAnalyzer.analyze(
            selectedFlight = null,
            queryCallsign = "JL6",
            originAirport = hnd,
            destinationAirport = jfk,
            originMetar = null,
            destinationMetar = null,
            byokSchedule = null,
            allFlights = emptyList(),
            nowEpochSec = 1_798_440_000L // Winter (Dec 28): JST UTC+9 vs EST UTC-5 = -14h
        )
        assertNotNull(oneMonthPlan)
        assertTrue(oneMonthPlan!!.isPreFlightPlanningMode)
        assertEquals(FlightScheduleHealthStatus.PRE_FLIGHT_PLANNING, oneMonthPlan.healthStatus)
        assertTrue("HND -> JFK distance should be ~5,870 NM, got ${oneMonthPlan.greatCircleTotalNm}", oneMonthPlan.greatCircleTotalNm in 5800..5950)
        assertTrue("Timezone diff must report -14h in winter: ${oneMonthPlan.timeDifferenceSummaryJa}", oneMonthPlan.timeDifferenceSummaryJa!!.contains("-14時間"))
        assertEquals(true, oneMonthPlan.originMobilityGuide?.isCuratedHubData)
        assertEquals(true, oneMonthPlan.destMobilityGuide?.isCuratedHubData)
        assertEquals("Asia/Tokyo", AirportTerminalTravelGuide.resolveZoneId(hnd).id)
        assertEquals("America/New_York", AirportTerminalTravelGuide.resolveZoneId(jfk).id)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun viewModelIntegration_matchesIataToLiveIcaoEnrichesOnTimeSmoothAndResolvesUnflownOneMonthPlan() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val hnd = WorldAirportCatalog.findByIcao("RJTT")!!
                val fuk = WorldAirportCatalog.findByIcao("RJFF")!!
                val jfk = WorldAirportCatalog.findByIcao("KJFK")!!

                val fakeRepo = object : FlightRepository {
                    override suspend fun fetchWorldFlights(
                        focusLat: Double,
                        focusLon: Double,
                        zoom: Float,
                        selectedIcao24: String?
                    ): Result<List<FlightState>> = Result.success(
                        listOf(
                            FlightState(
                                icao24 = "851936",
                                callsign = "JAL495",
                                originCountry = "Japan",
                                latitude = 34.8,
                                longitude = 136.5,
                                altitudeFeet = 34000,
                                groundSpeedKnots = 440,
                                headingDeg = 252f,
                                verticalRateFpm = 0,
                                onGround = false,
                                originAirportIcao = "RJTT",
                                destinationAirportIcao = "RJFF"
                            )
                        )
                    )

                    override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> = emptyList()

                    override suspend fun fetchAirportMetar(icao: String): MetarWeather =
                        MetarWeather(icao, 310, 11, 13, 1015, "METAR $icao 280600Z 31011KT 9999 FEW030 Q1015")

                    override suspend fun fetchFlightRoute(callsign: String): FlightRouteInfo? = when (callsign) {
                        "JAL495" -> FlightRouteInfo("JAL495", "JL495", "Japan Airlines", "JAL", "JL", hnd, fuk, true)
                        "JAL6" -> FlightRouteInfo("JAL6", "JL6", "Japan Airlines", "JAL", "JL", hnd, jfk, true)
                        else -> null
                    }
                }

                val fakeScheduleProvider = object : FlightScheduleProvider {
                    override suspend fun fetchScheduleOrTimetable(
                        callsignOrFlightNumber: String,
                        apiKey: String,
                        isCurrentlyAirborne: Boolean
                    ): ByokFlightScheduleSnapshot? = if (isCurrentlyAirborne) {
                        ByokFlightScheduleSnapshot(
                            source = ByokScheduleSource.LIVE_TODAY_SCHEDULE,
                            flightIata = "JL495",
                            flightIcao = "JAL495",
                            depIcao = "RJTT",
                            arrIcao = "RJFF",
                            depTerminal = "1",
                            depGate = "12",
                            arrTerminal = "D",
                            scheduledDepLocal = "2026-12-28 14:00",
                            scheduledArrLocal = "2026-12-28 16:00",
                            delayMinutes = 0,
                            statusRaw = "en-route"
                        )
                    } else {
                        ByokFlightScheduleSnapshot(
                            source = ByokScheduleSource.RECURRING_TIMETABLE,
                            flightIata = "JL6",
                            flightIcao = "JAL6",
                            depIcao = "RJTT",
                            arrIcao = "KJFK",
                            depTerminal = "3",
                            arrTerminal = "8",
                            scheduledDepLocal = "11:05",
                            scheduledArrLocal = "10:00",
                            operatingDays = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"),
                            durationMinutes = 775
                        )
                    }
                }

                val settingsStore = InMemoryAiSettingsStore()
                val vm = FlightTrackerViewModel(
                    repository = fakeRepo,
                    audioEngine = NoOpAtcAudioEngine(),
                    networkMonitor = FakeAlwaysOnlineMonitor(),
                    aiSettingsStore = settingsStore,
                    scheduleProvider = fakeScheduleProvider
                )
                vm.refreshFlights()
                advanceUntilIdle()

                // 1) Searching ticket IATA code "JL495" matches live radar "JAL495"!
                vm.updateSearchQuery("JL495")
                assertEquals(1, vm.uiState.value.filteredFlights.size)
                assertEquals("JAL495", vm.uiState.value.filteredFlights[0].displayCallsign)

                // 2) Selecting JAL495 in Zero-Key mode -> FLIGHT_PACE_SMOOTH ("飛行順調")
                vm.selectFlight("851936")
                advanceUntilIdle()
                assertEquals(FlightScheduleHealthStatus.FLIGHT_PACE_SMOOTH, vm.uiState.value.practicalBriefing?.healthStatus)

                // 3) Saving a free BYOK Schedule API key upgrades active briefing to ON_TIME_SMOOTH ("順調（定刻通り）")
                vm.saveAiTranscriptionSettings(
                    provider = AiProvider.GEMINI,
                    targetLanguage = AiTargetLanguage.JA,
                    newApiKeyIfEdited = null,
                    newScheduleApiKeyIfEdited = "airlabs_free_test_key"
                )
                advanceUntilIdle()
                assertTrue(vm.uiState.value.aiConfig.hasScheduleApiKey)
                assertEquals(FlightScheduleHealthStatus.ON_TIME_SMOOTH, vm.uiState.value.practicalBriefing?.healthStatus)
                assertEquals("12", vm.uiState.value.practicalBriefing?.byokSchedule?.depGate)

                // 4) Deselect live flight and search unflown 1-month-ahead flight "JL6" -> auto-populates Pre-Flight Plan & Pacific plannedSegments!
                vm.selectFlight(null)
                vm.updateSearchQuery("JL6")
                advanceTimeBy(450L)
                advanceUntilIdle()

                val plan = vm.uiState.value.practicalBriefing
                assertNotNull("Pre-flight briefing must populate for unflown JL6", plan)
                assertTrue(plan!!.isPreFlightPlanningMode)
                assertEquals(FlightScheduleHealthStatus.PRE_FLIGHT_PLANNING, plan.healthStatus)
                assertEquals("RJTT", vm.uiState.value.originAirport?.icao)
                assertEquals("KJFK", vm.uiState.value.destinationAirport?.icao)
                assertTrue("Great-circle plannedSegments must render on world map", vm.uiState.value.plannedSegments.isNotEmpty())
                assertEquals("11:05", plan.byokSchedule?.scheduledDepLocal)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aal1080OntarioFinalApproach_switchesFromPassedSanBernardinoToOntarioRunway26LAndEliminatesBackwardLoop() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                // Step 1: AAL1080 descending NE of San Bernardino (KSBD) on STAR from Chicago O'Hare (KORD); unlisted in route DB
                val aal1080NearKsbd = FlightState(
                    icao24 = "ac74f1",
                    callsign = "AAL1080",
                    originCountry = "United States",
                    latitude = 34.1700,
                    longitude = -117.1600,
                    altitudeFeet = 5400,
                    groundSpeedKnots = 215,
                    headingDeg = 222f,
                    verticalRateFpm = -1200,
                    onGround = false,
                    registration = "N902AN",
                    aircraftType = "B738"
                )
                // Step 2: Exact screenshot pose — passed KSBD, turned 270° W onto Ontario (KONT) RWY 26L final at 1,950 ft!
                val aal1080OnKontFinal = aal1080NearKsbd.copy(
                    latitude = 34.0550,
                    longitude = -117.4950,
                    altitudeFeet = 1950,
                    groundSpeedKnots = 157,
                    headingDeg = 270f,
                    verticalRateFpm = -1088
                )

                var currentLiveList = listOf(aal1080NearKsbd)
                val fakeRepo = object : FlightRepository {
                    override suspend fun fetchWorldFlights(
                        focusLat: Double,
                        focusLon: Double,
                        zoom: Float,
                        selectedIcao24: String?
                    ): Result<List<FlightState>> = Result.success(currentLiveList)

                    override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> = listOf(
                        // Departed Chicago O'Hare (KORD: 41.9786, -87.9048) -> descended through Cajon Pass near KSBD
                        TrackPoint(1_798_435_000L, 41.9786, -87.9048, 900, 265f),
                        TrackPoint(1_798_442_000L, 36.5000, -112.0000, 34000, 242f),
                        TrackPoint(1_798_449_000L, 34.2200, -117.1200, 6800, 222f)
                    )

                    override suspend fun fetchAirportMetar(icao: String): MetarWeather =
                        MetarWeather(icao, 260, 8, 14, 1019, "METAR $icao 280953Z 26008KT 10SM CLR 14/06 A3009")

                    override suspend fun fetchFlightRoute(callsign: String): FlightRouteInfo? = null // Unlisted in free DB!
                }

                val vm = FlightTrackerViewModel(
                    repository = fakeRepo,
                    audioEngine = NoOpAtcAudioEngine(),
                    networkMonitor = FakeAlwaysOnlineMonitor()
                )
                vm.refreshFlights()
                advanceUntilIdle()

                // Select AAL1080 while still NE of KSBD
                vm.selectFlight("ac74f1")
                advanceUntilIdle()
                assertEquals("KORD", vm.uiState.value.originAirport?.icao)

                // Now AAL1080 flies past KSBD and lines up on KONT RWY 26L final (exact user screenshot!)
                currentLiveList = listOf(aal1080OnKontFinal)
                vm.refreshFlights(isManualTrigger = false)
                advanceUntilIdle()

                val postFinalState = vm.uiState.value
                assertEquals(
                    "Destination MUST switch from passed KSBD to Ontario International Airport (KONT)!",
                    "KONT",
                    postFinalState.destinationAirport?.icao
                )
                assertEquals("Origin must remain Chicago O'Hare (KORD)", "KORD", postFinalState.originAirport?.icao)
                assertEquals(
                    "Live briefing METAR & terminal guide must also update to KONT",
                    "KONT",
                    postFinalState.practicalBriefing?.destinationMetar?.icao
                )
                assertEquals("KONT", postFinalState.practicalBriefing?.destMobilityGuide?.airportIcao)

                // Verify dashed planned line goes straight West (-117.495 -> -117.601), NEVER looping East toward KSBD (-117.237)!
                val allPlannedWaypoints = postFinalState.plannedSegments.flatten()
                assertTrue(allPlannedWaypoints.isNotEmpty())
                assertTrue(
                    "Planned route on KONT final must never loop backward East of aircraft (-117.49°W): $allPlannedWaypoints",
                    allPlannedWaypoints.all { it.longitude <= -117.490 }
                )

                // Also verify short-final runway override handles even a stale DB claiming KSBD
                val ksbd = WorldAirportCatalog.findByIcao("KSBD")!!
                val staleDbReconciled = WorldAirportCatalog.reconcileRouteWithTrack(
                    flight = aal1080OnKontFinal,
                    dbOrigin = WorldAirportCatalog.findByIcao("KORD"),
                    dbDestination = ksbd,
                    hasConfirmedDbSource = true,
                    recentTrack = listOf(
                        TrackPoint(1_798_435_000L, 41.9786, -87.9048, 900, 265f),
                        TrackPoint(1_798_450_000L, 34.0550, -117.4200, 2900, 270f)
                    )
                )
                assertEquals("Short-final runway lock on KONT 26L must override stale KSBD DB entry", "KONT", staleDbReconciled.destination?.icao)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun n826PdAnaheimPoliceHelicopter_classifiesAsRotorcraftAvoidsBogusCommercialAirportAndDrawsShortHeadingVector() {
        val n826Pd = FlightState(
            icao24 = "ab4910",
            callsign = "N826PD",
            originCountry = "United States",
            latitude = 33.8366,
            longitude = -117.9143,
            altitudeFeet = 1075,
            groundSpeedKnots = 58,
            headingDeg = 28f,
            verticalRateFpm = 192,
            onGround = false,
            registration = "N826PD",
            aircraftType = "AS50"
        )

        assertTrue(AircraftCategoryCatalog.isHelicopter(n826Pd))
        assertEquals(
            "警察・防災パトロールヘリ (回転翼機)",
            AircraftCategoryCatalog.resolveHelicopterRoleLabel(n826Pd, UiLanguage.JA)
        )
        assertEquals(
            "低空パトロール・旋回中",
            AircraftCategoryCatalog.resolveHelicopterActivityLabel(n826Pd, UiLanguage.JA)
        )
        assertNull(
            "Orbiting police helicopter 19 NM SW of KONT must NOT infer KONT as destination!",
            WorldAirportCatalog.inferDestinationAirport(n826Pd)
        )

        // Planned heading guide for 58 kt helicopter must stay short (<= 5 NM), never 35..130 NM!
        val heliSegments = FlightGeodesic.computePlannedRouteSegments(n826Pd, destination = null)
        val pts = heliSegments.flatten()
        assertTrue(pts.size >= 2)
        val guideLengthNm = FlightGeodesic.haversineNm(
            pts.first().latitude,
            pts.first().longitude,
            pts.last().latitude,
            pts.last().longitude
        )
        assertTrue("Helicopter heading guide at 58 kt must be ~2.9 NM (<= 6 NM), got $guideLengthNm", guideLengthNm in 1.4..6.0)

        // Verify ViewModel search by "ヘリ" matches N826PD and shows "ヘリ局地飛行（周辺気象良好）"
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val repo = object : FlightRepository {
                    override suspend fun fetchWorldFlights(
                        focusLat: Double,
                        focusLon: Double,
                        zoom: Float,
                        selectedIcao24: String?
                    ): Result<List<FlightState>> = Result.success(listOf(n826Pd))

                    override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> = emptyList()
                    override suspend fun fetchAirportMetar(icao: String): MetarWeather =
                        MetarWeather(icao, 340, 7, 15, 1019, "METAR $icao 281000Z 34007KT 10SM CLR Q1019")
                }
                val vm = FlightTrackerViewModel(repo, NoOpAtcAudioEngine(), FakeAlwaysOnlineMonitor())
                vm.refreshFlights()
                advanceUntilIdle()

                vm.updateSearchQuery("ヘリ")
                assertEquals(1, vm.uiState.value.filteredFlights.size)
                assertEquals("N826PD", vm.uiState.value.filteredFlights.first().displayCallsign)

                vm.selectFlight("ab4910")
                advanceUntilIdle()
                assertNull(vm.uiState.value.destinationAirport)
                assertNull("City helipad liftoff 9+ NM from airport must NOT falsely claim airport origin", vm.uiState.value.originAirport)
                assertEquals("ヘリ局地飛行（周辺気象良好）", vm.uiState.value.practicalBriefing?.badgeTextJa)
                assertNull("Passenger terminal walking guide must be omitted for helicopters", vm.uiState.value.practicalBriefing?.originMobilityGuide)
                assertNull(vm.uiState.value.practicalBriefing?.destMobilityGuide)
                assertFalse(
                    "Commercial airline schedule/gate buttons must be hidden for helicopters",
                    vm.uiState.value.practicalBriefing?.showCommercialScheduleControls ?: true
                )
            }
        } finally {
            Dispatchers.resetMain()
        }

        // Verify multi-shift helicopter track slices away an earlier patrol before a 45-min helipad shutdown
        // and preserves exact measured GPS points without Hermite curve expansion
        val n223La = n826Pd.copy(
            icao24 = "a1eb12",
            callsign = "N223LA",
            registration = "N223LA",
            latitude = 34.0450,
            longitude = -118.2500,
            altitudeFeet = 1825,
            groundSpeedKnots = 108,
            positionTimestampSec = 1_798_460_600L
        )
        val rawTwoShiftTrack = listOf(
            // Earlier shift 50 minutes ago near Santa Monica -> landed at LAPD Hooper Heliport (34.0558, -118.2371, 450 ft)
            TrackPoint(1_798_455_000L, 34.0150, -118.4900, 900, 90f),
            TrackPoint(1_798_456_000L, 34.0558, -118.2371, 420, 180f),
            // 45-minute helipad shutdown (>= 1,500s below 1,800 ft) -> new liftoff from Hooper Heliport!
            TrackPoint(1_798_458_800L, 34.0558, -118.2371, 480, 45f),
            TrackPoint(1_798_459_600L, 34.1300, -118.1400, 1600, 220f)
        )
        val partitioned = FlightGeodesic.partitionTraveledTrackLegs(rawTwoShiftTrack, n223La)
        val activeLeg = partitioned.activeLegPoints
        assertEquals(
            "Old patrol shift before 45-min helipad shutdown must be sliced out, leaving 3 measured points",
            3,
            activeLeg.size
        )
        assertEquals(34.0558, activeLeg.first().latitude, 0.0001)
        assertEquals("Prior completed patrol shift must be preserved for purple rendering", 1, partitioned.priorLegTracks.size)
        assertEquals(2, partitioned.priorLegTracks.first().size)
        assertEquals("Helipad shift break stopover must be detected", 1, partitioned.stopoverBreaks.size)
        val helipadBreak = partitioned.stopoverBreaks.first()
        assertEquals(47, helipadBreak.durationMinutes)
        assertEquals("⏸ 47分待機", helipadBreak.radarBadgeLabel(com.ren.worldflighttracker.domain.model.UiLanguage.JA))
        assertEquals("⏸ 47m stop", helipadBreak.radarBadgeLabel(com.ren.worldflighttracker.domain.model.UiLanguage.EN))
        assertNotNull(helipadBreak.formatLocalTimeWindow(java.time.ZoneId.of("America/Los_Angeles")))

        // Also verify transponder-ON hospital rooftop turnaround (airborne -> 18 min at 120 ft -> airborne) splits cleanly
        val medevacTurnaroundTrack = listOf(
            TrackPoint(1_798_450_000L, 34.0800, -118.3200, 1400, 90f),
            TrackPoint(1_798_450_600L, 34.0630, -118.2060, 120, 110f),
            TrackPoint(1_798_451_680L, 34.0630, -118.2060, 120, 270f),
            TrackPoint(1_798_452_100L, 34.0900, -118.2400, 1250, 310f)
        )
        val medevacPart = FlightGeodesic.partitionTraveledTrackLegs(
            medevacTurnaroundTrack,
            n223La.copy(latitude = 34.1100, longitude = -118.2600, altitudeFeet = 1500, positionTimestampSec = 1_798_452_400L)
        )
        assertEquals(1, medevacPart.priorLegTracks.size)
        assertEquals(1, medevacPart.stopoverBreaks.size)
        assertEquals(18, medevacPart.stopoverBreaks.first().durationMinutes)

        // And verify high-altitude (36,000 ft) 4-hour oceanic ADS-B gap is NEVER falsely split into a stopover
        val oceanicTrack = listOf(
            TrackPoint(1_798_400_000L, -3.76, -38.50, 1800, 38f),
            TrackPoint(1_798_403_600L, 5.00, -32.00, 36000, 36f),
            TrackPoint(1_798_418_000L, 32.00, -14.00, 37000, 32f)
        )
        val oceanicPart = FlightGeodesic.partitionTraveledTrackLegs(
            oceanicTrack,
            n223La.copy(latitude = 41.20, longitude = -2.50, altitudeFeet = 37000, positionTimestampSec = 1_798_424_000L)
        )
        assertTrue("High-altitude transoceanic gaps must never be split as ground stopovers", oceanicPart.priorLegTracks.isEmpty())
        assertTrue(oceanicPart.stopoverBreaks.isEmpty())

        val exactGeo = FlightGeodesic.densifyMeasuredTrackWithHermiteCurves(activeLeg, isHelicopter = true)
        assertEquals("Helicopter track must preserve exact 1:1 measured GPS points without Hermite expansion", 3, exactGeo.size)

        // Reconciler must NOT misattribute Downtown LA Hooper Heliport (9.8 NM from Hawthorne KHHR) to KHHR!
        val recN223La = WorldAirportCatalog.reconcileRouteWithTrack(
            flight = n223La,
            dbOrigin = null,
            dbDestination = null,
            hasConfirmedDbSource = false,
            recentTrack = activeLeg
        )
        assertNull("Hooper Heliport liftoff (~9.8 NM from KHHR) must NOT claim KHHR as originAirport", recN223La.origin)
        assertNull(recN223La.destination)
    }

    @Test
    fun aircraftRegistryAndCountryEnrichment_resolvesBelgiumOoStzGuardsStaleReusedTypeAndClassifiesOwners() {
        val ja = com.ren.worldflighttracker.domain.model.UiLanguage.JA
        val en = com.ren.worldflighttracker.domain.model.UiLanguage.EN

        // 1) Live adsb.fi JSON for Belgium helicopter OOSTZ (OO-STZ, 44ce9a, AS50, desc, dbFlags)
        val liveOoStzJson = """
            {
              "ac": [
                {
                  "hex": "44ce9a",
                  "flight": "OOSTZ   ",
                  "r": "OO-STZ",
                  "t": "AS50",
                  "desc": "AEROSPATIALE AS-350 Ecureuil",
                  "alt_baro": 1925,
                  "gs": 99.4,
                  "track": 215.0,
                  "baro_rate": 0,
                  "lat": 50.7719,
                  "lon": 5.0737,
                  "seen_pos": 0.2
                }
              ],
              "now": 1798461812000
            }
        """.trimIndent()
        val parsedOoStz = com.ren.worldflighttracker.data.FlightDataParser.parseAdsbLolStates(liveOoStzJson).single()
        assertEquals("OO- prefix and 44ce9a Mode-S hex must resolve to Belgium", "Belgium", parsedOoStz.originCountry)
        assertEquals("AEROSPATIALE AS-350 Ecureuil", parsedOoStz.aircraftDescription)
        assertEquals(
            "Aerospatiale AS-350 Ecureuil",
            com.ren.worldflighttracker.data.AircraftCategoryCatalog.formatCleanModelDescription(
                parsedOoStz.aircraftType,
                parsedOoStz.aircraftDescription
            )
        )

        // 2) Stale ADSBdb registration reuse guard: ADSBdb still lists an old fixed-wing SLG2 (Sonaca S201) for OO-STZ,
        // while live transponder is AS50 rotorcraft -> reducer must keep AS50 & Ecureuil while applying Private owner status!
        val staleAdsbDbOoStz = com.ren.worldflighttracker.data.FlightDataParser.parseAdsbDbAircraftJson(
            """
            {"response":{"aircraft":{
              "type":"S201","icao_type":"SLG2","manufacturer":"Sonaca Aircraft",
              "mode_s":"44CE9A","registration":"OO-STZ",
              "registered_owner_country_name":"Belgium","registered_owner":"Private"
            }}}
            """.trimIndent(),
            fallbackIcao24 = "44ce9a"
        )!!
        val initialState = com.ren.worldflighttracker.ui.FlightSelectionAndRefreshReducer.applyInitialFlightSelection(
            prev = com.ren.worldflighttracker.ui.FlightTrackerUiState(allFlights = listOf(parsedOoStz)),
            flight = parsedOoStz,
            nowSelectMono = 1_000L
        )
        val reconciledOoStzState = com.ren.worldflighttracker.ui.FlightSelectionAndRefreshReducer.applyRemoteFlightDetails(
            prev = initialState,
            targetIcao24 = "44ce9a",
            liveSingleFlight = null,
            rawRoute = null,
            trackPoints = emptyList(),
            metar = null,
            nowDetailMono = 1_500L,
            registryProfile = staleAdsbDbOoStz
        )
        val enrichedOoStz = reconciledOoStzState.selectedFlight!!
        assertEquals("Live rotorcraft type AS50 must NEVER be clobbered by stale fixed-wing SLG2", "AS50", enrichedOoStz.aircraftType)
        assertEquals("Aerospatiale AS-350 Ecureuil", enrichedOoStz.aircraftDescription)
        assertEquals("民間登録ヘリ（所有者非公開）", com.ren.worldflighttracker.data.AircraftCategoryCatalog.resolveHelicopterRoleLabel(enrichedOoStz, ja))
        assertEquals("民間登録機（規定により所有者名非公開）", com.ren.worldflighttracker.data.AircraftCategoryCatalog.formatRegisteredOwnerDisplay(enrichedOoStz, ja))

        // 3) Verified LAPD Police, French Corporate (F-HMKG Sportinvest), German ADAC Medevac (CHX29), and Military dbFlags=1
        val lapdProfile = com.ren.worldflighttracker.data.FlightDataParser.parseAdsbDbAircraftJson(
            """
            {"response":{"aircraft":{
              "type":"Squirrel AS.350 B3","icao_type":"AS50","manufacturer":"Airbus Helicopters",
              "mode_s":"A1ED21","registration":"N223LA",
              "registered_owner_country_name":"United States","registered_owner":"LAPD Air Support Division"
            }}}
            """.trimIndent(),
            fallbackIcao24 = "a1ed21"
        )!!
        assertEquals("LAPD Air Support Division", lapdProfile.registeredOwner)
        assertFalse(lapdProfile.isOwnerRedactedPrivate)

        val fhMkg = parsedOoStz.copy(
            icao24 = "39b146",
            callsign = "FHMKG",
            originCountry = com.ren.worldflighttracker.data.FlightDataParser.inferCountryFromRegistrationOrHex("F-HMKG", "39b146"),
            registration = "F-HMKG",
            aircraftType = "R44",
            aircraftDescription = "Robinson R44 II",
            registeredOwner = "Sportinvest"
        )
        assertEquals("France", fhMkg.originCountry)
        assertEquals("民間・法人運航ヘリ (回転翼機)", com.ren.worldflighttracker.data.AircraftCategoryCatalog.resolveHelicopterRoleLabel(fhMkg, ja))
        assertEquals("Sportinvest", com.ren.worldflighttracker.data.AircraftCategoryCatalog.formatRegisteredOwnerDisplay(fhMkg, en))

        val adacMedevac = parsedOoStz.copy(
            icao24 = "3dd123",
            callsign = "CHX29",
            registration = "D-HXAD",
            aircraftType = "EC35",
            registeredOwner = "ADAC Luftrettung"
        )
        assertEquals("ドクターヘリ・救難ヘリ (回転翼機)", com.ren.worldflighttracker.data.AircraftCategoryCatalog.resolveHelicopterRoleLabel(adacMedevac, ja))

        val milBlackHawkJson = """
            {"ac":[{"hex":"ae1234","flight":"ARMY12","t":"H60","desc":"SIKORSKY UH-60 Black Hawk","dbFlags":1,"alt_baro":1200,"gs":125,"track":90,"lat":38.87,"lon":-77.05}],"now":1798461812000}
        """.trimIndent()
        val milHeli = com.ren.worldflighttracker.data.FlightDataParser.parseAdsbLolStates(milBlackHawkJson).single()
        assertTrue(milHeli.isMilitaryOrGovFlag)
        assertEquals("軍用・官公庁ヘリ (回転翼機)", com.ren.worldflighttracker.data.AircraftCategoryCatalog.resolveHelicopterRoleLabel(milHeli, ja))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun policeHelicopterPd50_ignoresCrowdsourcedPorterAirlinesRouteCollisionEvenWhenTypeArrivesViaRegistry() {
        val kccb = com.ren.worldflighttracker.domain.model.AirportHub(
            icao = "KCCB",
            iata = "CCB",
            nameEn = "Cable Airport (Upland)",
            nameJa = "Cable Airport (Upland)",
            countryCode = "US",
            latitude = 34.1116,
            longitude = -117.6880,
            towerFreqMhz = "123.000",
            approachFreqMhz = "119.100",
            centerName = "SoCal Approach",
            centerFreqMhz = "127.000",
            liveAtcFeedId = "kccb",
            tier = 1
        )
        val kwhp = com.ren.worldflighttracker.domain.model.AirportHub(
            icao = "KWHP",
            iata = "WHP",
            nameEn = "Whiteman Airport (Los Angeles)",
            nameJa = "Whiteman Airport (Los Angeles)",
            countryCode = "US",
            latitude = 34.2593,
            longitude = -118.4130,
            towerFreqMhz = "125.150",
            approachFreqMhz = "124.600",
            centerName = "SoCal Approach",
            centerFreqMhz = "127.000",
            liveAtcFeedId = "kwhp",
            tier = 1
        )

        // PD50 (N50NT AS50 police patrol helicopter orbiting Azusa at 1,375 ft / 82 kt),
        // initially arriving without aircraftType (OpenSky packet) before registry reveals AS50!
        val pd50InitialUntyped = FlightState(
            icao24 = "a63b10",
            callsign = "PD50",
            originCountry = "United States",
            latitude = 34.1320,
            longitude = -117.9080,
            altitudeFeet = 1375,
            groundSpeedKnots = 82,
            headingDeg = 216f,
            verticalRateFpm = 0,
            onGround = false,
            registration = "N50NT",
            aircraftType = null
        )

        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                var routeCallsForKnownHeli = 0
                val repo = object : FlightRepository {
                    var currentFlights = listOf(pd50InitialUntyped)
                    override suspend fun fetchWorldFlights(
                        focusLat: Double,
                        focusLon: Double,
                        zoom: Float,
                        selectedIcao24: String?
                    ): Result<List<FlightState>> = Result.success(currentFlights)

                    override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> = emptyList()

                    override suspend fun fetchAirportMetar(icao: String): MetarWeather =
                        MetarWeather(icao, 260, 8, 18, 1016, "METAR $icao 300600Z 26008KT 10SM CLR Q1016")

                    override suspend fun fetchFlightRoute(callsign: String): com.ren.worldflighttracker.domain.model.FlightRouteInfo? {
                        routeCallsForKnownHeli++
                        // Simulate real ADSBdb IATA "PD" = Porter Airlines collision on police helicopter "PD50"!
                        return com.ren.worldflighttracker.domain.model.FlightRouteInfo(
                            callsign = "POE50",
                            callsignIata = "PD50",
                            airlineNameEn = "Porter Airlines",
                            airlineIcao = "POE",
                            airlineIata = "PD",
                            origin = kccb,
                            destination = kwhp,
                            isConfirmedSchedule = true
                        )
                    }

                    override suspend fun fetchAircraftRegistryProfile(
                        flight: FlightState
                    ): com.ren.worldflighttracker.domain.model.AircraftRegistryProfile =
                        com.ren.worldflighttracker.domain.model.AircraftRegistryProfile(
                            icao24 = "a63b10",
                            registration = "N50NT",
                            icaoType = "AS50",
                            manufacturer = "Aerospatiale",
                            modelName = "AS-350 Ecureuil",
                            registeredOwner = "City of Pasadena / FAST Police",
                            countryNameEn = "United States"
                        )
                }

                val vm = FlightTrackerViewModel(repo, NoOpAtcAudioEngine(), FakeAlwaysOnlineMonitor())
                vm.refreshFlights()
                advanceUntilIdle()

                // 1) Even when aircraftType starts null and arrives via registry after ADSBdb returned Porter Airlines,
                //    applyRemoteFlightDetails MUST discard the bogus commercial route, destination, and Porter airline label!
                vm.selectFlight("a63b10")
                advanceUntilIdle()

                val afterRegistry = vm.uiState.value
                assertEquals("AS50", afterRegistry.selectedFlight?.aircraftType)
                assertNull("Helicopter PD50 must NEVER keep bogus airline destination!", afterRegistry.destinationAirport)
                assertFalse("Helicopter PD50 must NEVER be marked as a confirmed airline schedule!", afterRegistry.isRouteConfirmedSchedule)
                assertEquals("ヘリ局地飛行（周辺気象良好）", afterRegistry.practicalBriefing?.badgeTextJa)
                assertTrue(
                    "Facility context must prefer a major tier>=3 LiveATC hub (e.g. KONT) rather than KCCB",
                    (afterRegistry.facilityContext?.airport?.tier ?: 0) >= 3
                )

                // 2) When aircraftType="AS50" is already present on radar, fetchFlightRoute must not even be called!
                vm.selectFlight(null)
                repo.currentFlights = listOf(pd50InitialUntyped.copy(aircraftType = "AS50"))
                vm.refreshFlights()
                advanceUntilIdle()
                val beforeKnownSelect = routeCallsForKnownHeli
                vm.selectFlight("a63b10")
                advanceUntilIdle()
                assertEquals("Known AS50 helicopter must skip airline route DB HTTP lookup entirely", beforeKnownSelect, routeCallsForKnownHeli)
                assertNull(vm.uiState.value.destinationAirport)
                assertEquals("ヘリ局地飛行（周辺気象良好）", vm.uiState.value.practicalBriefing?.badgeTextJa)

                // 3) Subsequent 5-second automatic radar refreshes MUST retain local facility METAR
                //    ("ヘリ局地飛行（周辺気象良好）"), NEVER dropping to "気象情報なし"!
                vm.refreshFlights(isManualTrigger = false)
                advanceUntilIdle()
                vm.refreshFlights(isManualTrigger = false)
                advanceUntilIdle()
                assertEquals(
                    "5-second periodic radar refreshes must preserve local facility METAR for helicopters!",
                    "ヘリ局地飛行（周辺気象良好）",
                    vm.uiState.value.practicalBriefing?.badgeTextJa
                )
                assertTrue(
                    vm.uiState.value.practicalBriefing?.diagnosticFactors.orEmpty().any { it.titleJa.contains("周辺空域") }
                )
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
