package com.ren.worldflighttracker

import com.ren.worldflighttracker.audio.AtcAudioEngine
import com.ren.worldflighttracker.audio.AudioRouteOption
import com.ren.worldflighttracker.data.FakeAlwaysOnlineMonitor
import com.ren.worldflighttracker.data.FlightRepository
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AtcTransmission
import com.ren.worldflighttracker.domain.model.FlightRouteInfo
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.domain.model.TrackPoint
import com.ren.worldflighttracker.ui.FlightTrackerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FlightTrackerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeFlightRepository : FlightRepository {
        var activeFlights = listOf(
            FlightState(
                icao24 = "851936",
                callsign = "JAL495",
                originCountry = "Japan",
                latitude = 35.48,
                longitude = 139.82,
                altitudeFeet = 12000,
                groundSpeedKnots = 290,
                headingDeg = 245f,
                verticalRateFpm = -900,
                onGround = false,
                destinationAirportIcao = "RJFF"
            ),
            FlightState(
                icao24 = "a12345",
                callsign = "DAL402",
                originCountry = "United States",
                latitude = 40.64,
                longitude = -73.78,
                altitudeFeet = 4200,
                groundSpeedKnots = 195,
                headingDeg = 44f,
                verticalRateFpm = -750,
                onGround = false,
                destinationAirportIcao = "KJFK"
            )
        )

        override suspend fun fetchWorldFlights(
            focusLat: Double,
            focusLon: Double,
            zoom: Float,
            selectedIcao24: String?
        ): Result<List<FlightState>> {
            return Result.success(activeFlights)
        }

        var simulatedTrackDelayMs: Long = 0L

        override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> {
            if (simulatedTrackDelayMs > 0L) {
                delay(simulatedTrackDelayMs)
            }
            return listOf(
                TrackPoint(1000L, flight.latitude - 0.15, flight.longitude - 0.15, 2000),
                TrackPoint(1100L, flight.latitude - 0.08, flight.longitude - 0.08, 6500)
            )
        }

        override suspend fun fetchAirportMetar(icao: String): MetarWeather {
            return MetarWeather(icao, 310, 14, 8, 1011, "METAR $icao 31014KT Q1011")
        }

        var simulatedRouteDelayMs: Long = 0L
        var simulatedRouteResponse: FlightRouteInfo? = null
        var routeResponsesByCallsign: Map<String, Pair<Long, FlightRouteInfo?>> = emptyMap()
        var singleFlightLiveByIcao: Map<String, FlightState> = emptyMap()

        override suspend fun fetchSingleFlightLive(icao24: String): FlightState? =
            singleFlightLiveByIcao[icao24]

        override suspend fun fetchFlightRoute(callsign: String): FlightRouteInfo? {
            routeResponsesByCallsign[callsign]?.let { (delayMs, info) ->
                if (delayMs > 0L) delay(delayMs)
                return info
            }
            if (simulatedRouteDelayMs > 0L) {
                delay(simulatedRouteDelayMs)
            }
            return simulatedRouteResponse
        }
    }

    private class RecordingAudioEngine : AtcAudioEngine {
        override val isSpeaking = MutableStateFlow(false)
        override val currentTransmissionId = MutableStateFlow<String?>(null)
        override val availableAudioRoutes = MutableStateFlow(listOf(AudioRouteOption(1, "Speaker")))
        override val selectedAudioRouteId = MutableStateFlow<Int?>(1)
        var playedDialogueCount = 0
        var stopCalls = 0

        override fun playSimulatedDialogue(transmissions: List<AtcTransmission>, loopSectorChatter: Boolean) {
            playedDialogueCount++
            isSpeaking.value = true
            currentTransmissionId.value = transmissions.firstOrNull()?.id
        }

        override fun stop() {
            stopCalls++
            isSpeaking.value = false
            currentTransmissionId.value = null
        }

        override fun selectAudioRoute(deviceId: Int?) {
            selectedAudioRouteId.value = deviceId
        }

        override fun release() {}
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectFlightAndSwitchRadioModes_keepsSimulatedAndLiveAtcDistinct() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        val audio = RecordingAudioEngine()
        val vm = FlightTrackerViewModel(repo, audio, FakeAlwaysOnlineMonitor())

        vm.refreshFlights()
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.allFlights.size)

        vm.selectFlight("a12345")
        advanceUntilIdle()

        val stateAfterSelect = vm.uiState.value
        assertEquals("DAL402", stateAfterSelect.selectedFlight?.displayCallsign)
        assertTrue("Solid traveled path must be populated", stateAfterSelect.traveledSegments.isNotEmpty())
        assertTrue("Dashed planned path must be populated", stateAfterSelect.plannedSegments.isNotEmpty())
        assertNotNull(stateAfterSelect.facilityContext)

        vm.startSimulatedAtc()
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.SIMULATED_ATC, vm.uiState.value.activeRadioMode)
        assertEquals(1, audio.playedDialogueCount)

        vm.markLiveAtcExternalLaunched()
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.LIVE_ATC_EXTERNAL, vm.uiState.value.activeRadioMode)

        vm.stopSimulatedAtc()
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.NONE, vm.uiState.value.activeRadioMode)
    }

    @Test
    fun searchAndRegionFilters_narrowVisibleFlightListCleanly() = runTest(testDispatcher) {
        val vm = FlightTrackerViewModel(
            FakeFlightRepository(),
            RecordingAudioEngine(),
            FakeAlwaysOnlineMonitor()
        )
        vm.refreshFlights()
        advanceUntilIdle()

        vm.updateSearchQuery("JAL")
        assertEquals(1, vm.uiState.value.filteredFlights.size)
        assertEquals("JAL495", vm.uiState.value.filteredFlights.first().displayCallsign)

        vm.updateSearchQuery("")
        vm.selectRegion(RegionFilter.NORTH_AMERICA)
        assertEquals(1, vm.uiState.value.filteredFlights.size)
        assertEquals("DAL402", vm.uiState.value.filteredFlights.first().displayCallsign)
    }

    @Test
    fun selectedAircraft_neverDisappearsOnPartialRefreshAndAutoFollows() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()

        vm.selectFlight("851936")
        advanceUntilIdle()
        assertTrue("Selecting an aircraft enables auto-follow lock", vm.uiState.value.isFollowingSelectedFlight)

        // Even if the next refresh omits 851936 from a partial regional feed, ViewModel retains the watched aircraft!
        repo.activeFlights = repo.activeFlights.filter { it.icao24 != "851936" }
        vm.refreshFlights()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.selectedFlight)
        assertTrue(
            "Watched aircraft must never vanish from filteredFlights after refresh",
            vm.uiState.value.filteredFlights.any { it.icao24 == "851936" }
        )

        // Verify deep runway zoom (> 4000x) and cycling through all 4 watermark-free Earth map modes
        vm.panAndZoom(35.5494, 139.7798, zoom = 4096f)
        assertEquals(4096f, vm.uiState.value.viewport.zoom, 0.1f)

        val seenStyles = mutableSetOf(vm.uiState.value.earthMapStyle)
        repeat(4) {
            vm.cycleEarthMapStyle()
            seenStyles.add(vm.uiState.value.earthMapStyle)
        }
        assertEquals(" Must cycle through all 4 space/night/satellite map modes".trim(), 4, seenStyles.size)
    }

    @Test
    fun routeLookup_survivesConcurrent5SecondRefreshAndResolvesAirlineAndConfirmedRoute() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        val eok385 = FlightState(
            icao24 = "71e385",
            callsign = "EOK385",
            originCountry = "South Korea",
            latitude = 35.85,
            longitude = 129.40,
            altitudeFeet = 24800,
            groundSpeedKnots = 291,
            headingDeg = 293f,
            verticalRateFpm = -960,
            onGround = false,
            aircraftType = "A320",
            registration = "HL8562"
        )
        repo.activeFlights = repo.activeFlights + eok385
        repo.simulatedRouteDelayMs = 1500L
        repo.simulatedRouteResponse = FlightRouteInfo(
            callsign = "EOK385",
            callsignIata = "RF385",
            airlineNameEn = "Aero K",
            airlineIcao = "EOK",
            airlineIata = "RF",
            origin = WorldAirportCatalog.findByIcao("RJOA"),
            destination = WorldAirportCatalog.findByIcao("RKTU"),
            isConfirmedSchedule = true
        )

        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()

        // Search by Japanese airline name ("エアロK") must match EOK385!
        vm.updateSearchQuery("エアロK")
        assertEquals(1, vm.uiState.value.filteredFlights.size)
        assertEquals("EOK385", vm.uiState.value.filteredFlights.first().displayCallsign)
        vm.updateSearchQuery("")

        // Select EOK385; 400ms later (while route DB fetch is still in flight!), trigger a 5s background refresh!
        vm.selectFlight("71e385")
        advanceTimeBy(400L)
        vm.refreshFlights(isManualTrigger = false)
        advanceUntilIdle()

        val finalState = vm.uiState.value
        assertTrue("Route lookup must NOT be cancelled by concurrent refresh", finalState.isRouteConfirmedSchedule)
        assertEquals("RJOA", finalState.originAirport?.icao)
        assertEquals("RKTU", finalState.destinationAirport?.icao)
        assertEquals("エアロK航空 (Aero K)", finalState.selectedAirlineDisplay)
        assertEquals("RF385", finalState.selectedCallsignIata)
    }

    @Test
    fun liveAtcStopAndChannelSwitch_neverAutoRestartsOrSnapsBackToChannel1() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()
        vm.selectFlight("a12345")
        advanceUntilIdle()

        val kjfk = WorldAirportCatalog.findByIcao("KJFK")!!
        vm.openLiveAtcMiniPlayer(kjfk, kjfk.liveAtcUrl!!)

        // 1) User presses Stop while still connecting/scanning -> delayed channel discovery MUST NOT restart playback!
        vm.setLiveAtcPaused(true)
        assertEquals(true, vm.uiState.value.liveAtcSession?.isPausedByUser)
        assertEquals(com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus.PAUSED, vm.uiState.value.liveAtcSession?.playbackStatus)

        val channels = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("kjfk_twr", "KJFK Tower", "kjfk_twr", "https://www.liveatc.net/hlisten.php?mount=kjfk_twr&icao=kjfk", 0, true, 14, "119.100"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("kjfk_app", "NY Approach", "kjfk_app", "https://www.liveatc.net/hlisten.php?mount=kjfk_app&icao=kjfk", 1, true, 19, "125.700")
        )
        val autoTuneWhilePaused = vm.onLiveAtcChannelsDiscovered("KJFK", channels)
        assertEquals("Must NOT auto-tune when user already pressed Stop!", null, autoTuneWhilePaused)
        assertEquals(true, vm.uiState.value.liveAtcSession?.isPausedByUser)
        assertEquals(com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus.PAUSED, vm.uiState.value.liveAtcSession?.playbackStatus)

        // Delayed BUFFERING/PLAYING callbacks arriving after Stop must also be ignored!
        vm.onLiveAtcPlaybackStatusChanged(com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus.BUFFERING)
        vm.onLiveAtcPlaybackStatusChanged(com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus.PLAYING)
        assertEquals(com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus.PAUSED, vm.uiState.value.liveAtcSession?.playbackStatus)

        // 2) User explicitly switches to Channel 2 (kjfk_app) -> subsequent feed callback MUST NOT snap back to Channel 1 (kjfk_twr)!
        vm.selectLiveAtcChannel("kjfk_app")
        assertEquals("kjfk_app", vm.uiState.value.liveAtcSession?.activeChannelId)
        assertEquals(false, vm.uiState.value.liveAtcSession?.isPausedByUser)

        val repeatedDiscovery = vm.onLiveAtcChannelsDiscovered("KJFK", channels)
        assertEquals("Must NOT re-tune back to Channel 1 once Channel 2 is selected!", null, repeatedDiscovery)
        assertEquals("kjfk_app", vm.uiState.value.liveAtcSession?.activeChannelId)
    }

    @Test
    fun pendingSelectionAndRapidSwitch_selectsAfterInitialLoadAndIsolatesStaleRouteResponses() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        repo.routeResponsesByCallsign = mapOf(
            "JAL495" to (2_000L to FlightRouteInfo(
                callsign = "JAL495",
                callsignIata = "JL495",
                airlineNameEn = "Japan Airlines",
                airlineIcao = "JAL",
                airlineIata = "JL",
                origin = WorldAirportCatalog.findByIcao("RJTT"),
                destination = WorldAirportCatalog.findByIcao("RJFF"),
                isConfirmedSchedule = true
            )),
            "DAL402" to (100L to FlightRouteInfo(
                callsign = "DAL402",
                callsignIata = "DL402",
                airlineNameEn = "Delta Air Lines",
                airlineIcao = "DAL",
                airlineIata = "DL",
                origin = WorldAirportCatalog.findByIcao("KATL"),
                destination = WorldAirportCatalog.findByIcao("KJFK"),
                isConfirmedSchedule = true
            ))
        )

        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())

        // 1) Calling selectFlight BEFORE initial refreshFlights completes (FlightMonitorActivity startup order)
        vm.selectFlight("A12345")
        vm.refreshFlights()
        advanceUntilIdle()
        assertEquals("Pending selection must auto-apply once initial flights load", "DAL402", vm.uiState.value.selectedFlight?.displayCallsign)
        assertEquals("DL402", vm.uiState.value.selectedCallsignIata)

        // 2) Rapidly switch JAL495 (2000ms slow lookup) -> 200ms later DAL402 (100ms fast lookup): stale JAL495 response must never clobber DAL402!
        vm.selectFlight("851936")
        advanceTimeBy(200L)
        vm.selectFlight("a12345")
        advanceUntilIdle()
        assertEquals("DAL402", vm.uiState.value.selectedFlight?.displayCallsign)
        assertEquals("KJFK", vm.uiState.value.destinationAirport?.icao)
        assertEquals("DL402", vm.uiState.value.selectedCallsignIata)

        // 3) Rapidly switch JAL495 -> immediately deselect (null) before lookup completes
        vm.selectFlight("851936")
        advanceTimeBy(150L)
        vm.selectFlight(null)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.selectedFlight)
        assertEquals(null, vm.uiState.value.destinationAirport)
    }

    @Test
    fun bulkRefreshAndPausedLiveAtc_preservesSingleFlightAvionicsAndPausedRadioModeAcrossDeselect() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        val enrichedDal = repo.activeFlights[1].copy(
            rollDeg = 23.5f,
            navTargetHeadingDeg = 135f,
            trueAirspeedKnots = 225,
            registration = "N301DN",
            aircraftType = "A321",
            positionTimestampSec = 5_000L,
            lastContactSec = 5_000L
        )
        repo.singleFlightLiveByIcao = mapOf("a12345" to enrichedDal)

        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()

        vm.selectFlight("a12345")
        advanceUntilIdle()
        assertEquals(23.5f, vm.uiState.value.selectedFlight?.rollDeg)
        assertEquals(135f, vm.uiState.value.selectedFlight?.navTargetHeadingDeg)

        // 5s bulk refresh arrives with older timestamp (4,995L) and null Mode-S EHS fields: enriched avionics MUST be preserved!
        repo.activeFlights = listOf(
            repo.activeFlights[0],
            repo.activeFlights[1].copy(rollDeg = null, navTargetHeadingDeg = null, positionTimestampSec = 4_995L)
        )
        vm.refreshFlights(isManualTrigger = false)
        advanceUntilIdle()
        assertEquals(23.5f, vm.uiState.value.selectedFlight?.rollDeg)
        assertEquals(135f, vm.uiState.value.selectedFlight?.navTargetHeadingDeg)
        assertEquals(5_000L, vm.uiState.value.selectedFlight?.positionTimestampSec)

        // Open LiveATC, pause it (activeRadioMode == NONE), switch aircraft, and deselect: activeRadioMode MUST stay NONE!
        val kjfk = WorldAirportCatalog.findByIcao("KJFK")!!
        vm.openLiveAtcMiniPlayer(kjfk, kjfk.liveAtcUrl!!)
        vm.setLiveAtcPaused(true)
        assertEquals(ActiveRadioMode.NONE, vm.uiState.value.activeRadioMode)

        vm.selectFlight("851936")
        assertEquals("Selecting another flight while LiveATC is paused must keep activeRadioMode=NONE", ActiveRadioMode.NONE, vm.uiState.value.activeRadioMode)
        vm.selectFlight(null)
        assertEquals("Deselecting while LiveATC is paused must keep activeRadioMode=NONE", ActiveRadioMode.NONE, vm.uiState.value.activeRadioMode)
    }

    @Test
    fun runwayHighlightPriorityAndSnapshotValidation_prioritizesSimAtcScopesLiveAtcAndRejectsNaNSnapshots() = runTest(testDispatcher) {
        val vm = FlightTrackerViewModel(FakeFlightRepository(), RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()

        // 1) Record a KJFK LiveATC transcript mentioning Runway 04R, then select Haneda flight JAL495 and start SIMULATED_ATC!
        vm.recordLiveAtcTranscriptEntries(
            listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "kjfk_1",
                    timestampLabel = "10:00:00",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.CONTROLLER,
                    matchedCallsign = "DAL402",
                    matchedIcao24 = "a12345",
                    englishText = "Delta 402, Runway 04R, cleared to land.",
                    translatedText = "デルタ402便、滑走路04R着陸支障なし。",
                    airportIcao = "KJFK"
                )
            )
        )
        vm.selectFlight("851936") // JAL495 near RJTT
        advanceUntilIdle()

        // Without an active KJFK LiveATC session, KJFK's Runway 04R must stay scoped to KJFK (never attributed to RJTT!)
        val (scopedAirport, scopedRwys) = vm.uiState.value.resolveHighlightedRunwayContext()
        assertEquals("KJFK", scopedAirport)
        assertTrue("04R" in scopedRwys)

        // 2) panAndZoom must reject NaN / Infinity / <= 0 zoom without corrupting viewport
        val beforeVp = vm.uiState.value.viewport
        vm.panAndZoom(Double.NaN, 139.0, 4.0f)
        vm.panAndZoom(35.0, Double.POSITIVE_INFINITY, 4.0f)
        vm.panAndZoom(35.0, 139.0, Float.NaN)
        vm.panAndZoom(35.0, 139.0, -2.0f)
        assertEquals(beforeVp, vm.uiState.value.viewport)

        // 3) Snapshot decoder must reject blank / empty "{}" / out-of-range JSON, and split antimeridian plannedWaypoints!
        assertEquals(false, vm.importSnapshotJson(""))
        assertEquals(false, vm.importSnapshotJson("{}"))
        assertEquals(
            false,
            vm.importSnapshotJson("""{"plannedWaypoints":[{"latitude":999.0,"longitude":0.0}]}""")
        )
        val pacificSnapshot = """
            {
              "exportedAtEpochSec": 1798400000,
              "selectedCallsign": "JAL002",
              "plannedWaypoints": [
                {"latitude": 35.5, "longitude": 177.5},
                {"latitude": 36.2, "longitude": -177.5}
              ]
            }
        """.trimIndent()
        assertTrue(vm.importSnapshotJson(pacificSnapshot))
        assertTrue(
            "Antimeridian imported plannedWaypoints must split across ±180°",
            vm.uiState.value.plannedSegments.size >= 2
        )
    }

    @Test
    fun localSdrStream_enforcesThreeWayRadioMutualExclusionPersistsAcrossSelectionAndScopesRunways() = runTest(testDispatcher) {
        val audio = RecordingAudioEngine()
        val sdrPlayer = com.ren.worldflighttracker.audio.NoOpLocalSdrAudioPlayer()
        val vm = FlightTrackerViewModel(
            repository = FakeFlightRepository(),
            audioEngine = audio,
            networkMonitor = FakeAlwaysOnlineMonitor(),
            localSdrPlayer = sdrPlayer
        )
        vm.refreshFlights()
        advanceUntilIdle()

        // Configure experimental Local SDR integration (adsb.json + RJTT airband stream)
        vm.saveAiTranscriptionSettings(
            provider = com.ren.worldflighttracker.domain.model.AiProvider.GEMINI,
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            newApiKeyIfEdited = "AIzaSyTestKey123456789",
            newLocalSdrConfig = com.ren.worldflighttracker.domain.model.LocalSdrConfig(
                enabled = true,
                adsbJsonUrl = "http://raspberrypi.local:8080/data/aircraft.json",
                airbandStreamUrl = "http://raspberrypi.local:8000/rjtt_twr.mp3",
                airbandAirportIcao = "RJTT"
            )
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.aiConfig.localSdr.hasActiveAdsbJson)
        assertTrue(vm.uiState.value.aiConfig.localSdr.hasActiveAirbandStream)

        // 1) Start Simulated ATC on JAL495, then start Local SDR -> Simulated ATC must immediately stop!
        vm.selectFlight("851936")
        advanceUntilIdle()
        vm.startSimulatedAtc()
        assertEquals(ActiveRadioMode.SIMULATED_ATC, vm.uiState.value.activeRadioMode)

        val stopsBeforeLocal = audio.stopCalls
        vm.startLocalSdrStream()
        advanceUntilIdle()
        assertTrue("Starting Local SDR must stop Simulated ATC", audio.stopCalls > stopsBeforeLocal)
        assertEquals(ActiveRadioMode.LOCAL_SDR_STREAM, vm.uiState.value.activeRadioMode)
        assertEquals("RJTT", vm.uiState.value.localSdrSession?.airportIcao)

        // 2) Switch to KJFK LiveATC -> Local SDR must immediately stop so 2 streams never overlap!
        val kjfk = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KJFK")!!
        vm.openLiveAtcMiniPlayer(kjfk, "https://www.liveatc.net/search/?icao=KJFK")
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.LIVE_ATC_EXTERNAL, vm.uiState.value.activeRadioMode)
        assertEquals(null, vm.uiState.value.localSdrSession)

        // 3) Switch back to Local SDR -> LiveATC session must automatically pause!
        vm.startLocalSdrStream()
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.LOCAL_SDR_STREAM, vm.uiState.value.activeRadioMode)
        assertEquals(true, vm.uiState.value.liveAtcSession?.isPausedByUser)

        // 4) Switching aircraft or deselecting must preserve active Local SDR radio playback
        vm.selectFlight("a12345")
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.LOCAL_SDR_STREAM, vm.uiState.value.activeRadioMode)
        vm.selectFlight(null)
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.LOCAL_SDR_STREAM, vm.uiState.value.activeRadioMode)

        // 5) Runway 34R mentioned on RJTT Local SDR stream lights up strictly on RJTT!
        vm.recordLiveAtcTranscriptEntries(
            listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "rjtt_sdr_1",
                    timestampLabel = "12:15:00",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.CONTROLLER,
                    matchedCallsign = "JAL495",
                    matchedIcao24 = "851936",
                    englishText = "Japan Air 495, Tokyo Tower, Runway 34R, cleared to land.",
                    translatedText = "日本航空495便、東京タワー、滑走路34R着陸支障なし。",
                    airportIcao = "RJTT"
                )
            )
        )
        val (rwyIcao, rwys) = vm.uiState.value.resolveHighlightedRunwayContext()
        assertEquals("RJTT", rwyIcao)
        assertEquals(setOf("34R"), rwys)

        // 6) Stopping Local SDR transitions cleanly back to NONE
        vm.stopLocalSdrStream(closeSession = true)
        advanceUntilIdle()
        assertEquals(ActiveRadioMode.NONE, vm.uiState.value.activeRadioMode)
        assertEquals(null, vm.uiState.value.localSdrSession)
    }

    @Test
    fun earlyRouteResolution_updatesDestinationAndFacilitySwitchImmediatelyBeforeSlowTrackFinishes() = runTest(testDispatcher) {
        val repo = FakeFlightRepository()
        // Aircraft circling at 2,800 ft 7 NM southeast of KHHR (heading 180° away from runways so initialDest is null)
        // whose schedule DB returns VHHH -> KLAX in 150 ms while OpenSky historical track takes 4,500 ms!
        val holdingArrival = FlightState(
            icao24 = "780c88",
            callsign = "CPA882",
            originCountry = "Hong Kong",
            latitude = 33.86,
            longitude = -118.28,
            altitudeFeet = 2800,
            groundSpeedKnots = 180,
            headingDeg = 180f,
            verticalRateFpm = 0,
            onGround = false
        )
        repo.activeFlights = repo.activeFlights + holdingArrival
        repo.simulatedRouteDelayMs = 150L
        repo.simulatedTrackDelayMs = 4_500L
        repo.simulatedRouteResponse = FlightRouteInfo(
            callsign = "CPA882",
            callsignIata = "CX882",
            airlineNameEn = "Cathay Pacific",
            airlineIcao = "CPA",
            airlineIata = "CX",
            origin = WorldAirportCatalog.findByIcao("VHHH"),
            destination = WorldAirportCatalog.findByIcao("KLAX"),
            isConfirmedSchedule = true
        )

        val vm = FlightTrackerViewModel(repo, RecordingAudioEngine(), FakeAlwaysOnlineMonitor())
        vm.refreshFlights()
        advanceUntilIdle()

        val khhr = WorldAirportCatalog.findByIcao("KHHR")!!
        vm.openLiveAtcMiniPlayer(khhr, khhr.liveAtcUrl!!)

        vm.selectFlight("780c88")
        // Advance only 250 ms (route DB finished at 150 ms; OpenSky track still has 4,250 ms left!)
        advanceTimeBy(250L)

        val earlyState = vm.uiState.value
        assertEquals("Destination KLAX must apply immediately without waiting 4.5s for track!", "KLAX", earlyState.destinationAirport?.icao)
        assertEquals("Facility context must switch immediately to KLAX so 'Switch to KLAX' button appears!", "KLAX", earlyState.facilityContext?.airport?.icao)
        assertEquals("KHHR background session remains active until user taps Switch", "KHHR", earlyState.liveAtcSession?.airportIcao)

        advanceUntilIdle()
        assertEquals("KLAX", vm.uiState.value.facilityContext?.airport?.icao)
        assertTrue(vm.uiState.value.traveledSegments.isNotEmpty())
    }
}
