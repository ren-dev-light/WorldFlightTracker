package com.ren.worldflighttracker

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import com.ren.worldflighttracker.audio.NoOpAtcAudioEngine
import com.ren.worldflighttracker.data.FakeAlwaysOnlineMonitor
import com.ren.worldflighttracker.data.FlightRepository
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.model.FlightCollectionViewMode
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.TrackPoint
import com.ren.worldflighttracker.ui.FlightTrackerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AdaptiveFlightTrackerUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivityForTest>()

    private class SeededTestRepository : FlightRepository {
        val flights = listOf(
            FlightState(
                icao24 = "851936",
                callsign = "JAL495",
                originCountry = "Japan",
                latitude = 35.48,
                longitude = 139.82,
                altitudeFeet = 14000,
                groundSpeedKnots = 305,
                headingDeg = 250f,
                verticalRateFpm = -1000,
                onGround = false,
                aircraftType = "B788",
                registration = "JA841J",
                originAirportIcao = "RJTT",
                destinationAirportIcao = "RJFF"
            ),
            FlightState(
                icao24 = "a12345",
                callsign = "DAL402",
                originCountry = "United States",
                latitude = 40.64,
                longitude = -73.78,
                altitudeFeet = 3800,
                groundSpeedKnots = 185,
                headingDeg = 42f,
                verticalRateFpm = -800,
                onGround = false,
                aircraftType = "A321",
                registration = "N301DN",
                originAirportIcao = "KATL",
                destinationAirportIcao = "KJFK"
            ),
            FlightState(
                icao24 = "4b1804",
                callsign = "SWR160",
                originCountry = "Switzerland",
                latitude = 47.46,
                longitude = 8.55,
                altitudeFeet = 35000,
                groundSpeedKnots = 475,
                headingDeg = 88f,
                verticalRateFpm = 0,
                onGround = false,
                aircraftType = "B77W",
                registration = "HB-JNA",
                originAirportIcao = "LSZH",
                destinationAirportIcao = "RJAA"
            ),
            FlightState(
                icao24 = "ab4910",
                callsign = "N826PD",
                originCountry = "United States",
                latitude = 33.84,
                longitude = -117.91,
                altitudeFeet = 1075,
                groundSpeedKnots = 58,
                headingDeg = 28f,
                verticalRateFpm = 150,
                onGround = false,
                aircraftType = "AS50",
                registration = "N826PD"
            )
        )

        override suspend fun fetchWorldFlights(
            focusLat: Double,
            focusLon: Double,
            zoom: Float,
            selectedIcao24: String?
        ): Result<List<FlightState>> = Result.success(flights)

        override suspend fun fetchFlightTrack(flight: FlightState): List<TrackPoint> =
            if (flight.icao24 == "ab4910") {
                listOf(
                    TrackPoint(1_798_452_000L, 33.8000, -117.9800, 950, 90f),
                    TrackPoint(1_798_453_200L, 33.8350, -117.9150, 320, 180f),
                    // 38-minute helipad shift break / refueling stop (2,280s)
                    TrackPoint(1_798_455_480L, 33.8350, -117.9150, 360, 28f),
                    TrackPoint(1_798_456_200L, 33.8410, -117.9120, 1020, 28f)
                )
            } else {
                listOf(
                    TrackPoint(1000L, flight.latitude - 0.2, flight.longitude - 0.2, 4000),
                    TrackPoint(1060L, flight.latitude - 0.1, flight.longitude - 0.1, 8000)
                )
            }

        override suspend fun fetchAirportMetar(icao: String): MetarWeather =
            MetarWeather(icao, 320, 12, 10, 1013, "METAR $icao 32012KT Q1013")

        override suspend fun fetchAircraftRegistryProfile(
            flight: FlightState
        ): com.ren.worldflighttracker.domain.model.AircraftRegistryProfile? =
            if (flight.icao24 == "ab4910") {
                com.ren.worldflighttracker.domain.model.AircraftRegistryProfile(
                    icao24 = "ab4910",
                    registration = "N826PD",
                    icaoType = "AS50",
                    manufacturer = "Airbus Helicopters",
                    modelName = "AS350 B3 Ecureuil",
                    registeredOwner = "Anaheim Police Department",
                    isOwnerRedactedPrivate = false,
                    countryNameEn = "United States"
                )
            } else {
                null
            }

        override suspend fun fetchFlightRoute(callsign: String): com.ren.worldflighttracker.domain.model.FlightRouteInfo? {
            if (callsign == "JAL6") {
                return com.ren.worldflighttracker.domain.model.FlightRouteInfo(
                    callsign = "JAL6",
                    callsignIata = "JL6",
                    airlineNameEn = "Japan Airlines",
                    airlineIcao = "JAL",
                    airlineIata = "JL",
                    origin = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("RJTT"),
                    destination = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KJFK"),
                    isConfirmedSchedule = true
                )
            }
            return null
        }
    }

    private class FakeFoldingFeature(
        override val bounds: Rect,
        override val orientation: FoldingFeature.Orientation,
        override val state: FoldingFeature.State = FoldingFeature.State.HALF_OPENED,
        override val isSeparating: Boolean = true,
        override val occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.NONE
    ) : FoldingFeature

    private fun buildSeededViewModel(): FlightTrackerViewModel {
        val vm = FlightTrackerViewModel(
            repository = SeededTestRepository(),
            audioEngine = NoOpAtcAudioEngine(),
            networkMonitor = FakeAlwaysOnlineMonitor()
        )
        vm.refreshFlights()
        vm.refreshFlights()
        return vm
    }

    private fun assertAllInteractiveTargetsAtLeast48Dp() {
        val density = composeRule.activity.resources.displayMetrics.density
        val minPx = (48f * density) - 1.5f
        val clickableNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        ).fetchSemanticsNodes()

        assertTrue("Expected interactive controls on screen", clickableNodes.isNotEmpty())
        for (node in clickableNodes) {
            if (node.config.contains(SemanticsProperties.LinkTestMarker)) continue
            val bounds = node.boundsInWindow
            if (bounds.width <= 4f || bounds.height <= 4f) continue
            val unclippedSize = node.size
            assertTrue(
                "Clickable node tag=${node.config.getOrElseNullable(SemanticsProperties.TestTag) { "untagged" }} " +
                    "size=${unclippedSize.width}x${unclippedSize.height}px < ${minPx}px (48dp)",
                unclippedSize.width >= minPx && unclippedSize.height >= minPx
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhoneOrFoldClosed_showsBottomBarPrimaryViewportAnd48DpTargets() {
        val vm = buildSeededViewModel()
        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("nav_rail").fetchSemanticsNodes().size)

        val radarBounds = composeRule.onNodeWithTag("world_radar_canvas").fetchSemanticsNode().boundsInRoot
        val screenHeightPx = composeRule.activity.resources.displayMetrics.heightPixels
        assertTrue(
            "Radar viewport must occupy >= 50% height on compact phone (${radarBounds.height} / $screenHeightPx)",
            radarBounds.height >= screenHeightPx * 0.50f
        )

        assertAllInteractiveTargetsAtLeast48Dp()

        vm.selectFlight("a12345")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_item_RADIO").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("simulated_atc_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("live_atc_external_card").performScrollTo().assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()
    }

    @Test
    @Config(qualifiers = "w860dp-h800dp")
    fun mediumFoldOpenedOrTablet_usesNavRailTwoPanesAndPrimaryAtLeast420Dp() {
        val vm = buildSeededViewModel()
        vm.selectFlight("851936")
        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_rail").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("bottom_nav_bar").fetchSemanticsNodes().size)

        val density = composeRule.activity.resources.displayMetrics.density
        val primaryPaneWidthDp =
            composeRule.onNodeWithTag("primary_radar_pane").fetchSemanticsNode().size.width / density
        assertTrue("Primary radar pane must be >= 420dp at w860dp, got $primaryPaneWidthDp", primaryPaneWidthDp >= 420f)
        assertEquals(
            "w860dp must show <= 2 content panes (no 3rd desktop pane)",
            0,
            composeRule.onAllNodesWithTag("desktop_flights_left_pane").fetchSemanticsNodes().size
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun laptopDesktop_showsThreePanesGridColumnsDividerResizeTextYieldShortcutsAndPrint() {
        val vm = buildSeededViewModel()
        vm.selectFlight("a12345")
        vm.setCollectionViewMode(FlightCollectionViewMode.GRID)
        var capturedPrintContext: Context? = null

        composeRule.setContent {
            WorldFlightTrackerApp(
                viewModel = vm,
                enableRealtimeMotion = false,
                onPrintBriefing = { ctx -> capturedPrintContext = ctx }
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_rail").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("bottom_nav_bar").fetchSemanticsNodes().size)
        // Startup default on Laptop/Desktop: 2 panes (Radar + Radio), with Left Flights pane folded!
        assertEquals(0, composeRule.onAllNodesWithTag("desktop_flights_left_pane").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("primary_radar_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("atc_detail_right_pane").assertIsDisplayed()

        // Toggle '便一覧' on rail to open the 3rd pane (Left Flights directory)
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_flights_left_pane").assertIsDisplayed()

        assertAllInteractiveTargetsAtLeast48Dp()

        // Verify Grid has >= 2 columns
        val card0 = composeRule.onNodeWithTag("flight_item_851936").fetchSemanticsNode().boundsInRoot
        val card1 = composeRule.onNodeWithTag("flight_item_a12345").fetchSemanticsNode().boundsInRoot
        assertTrue("Grid cards should arrange in >= 2 columns (${card0.left} vs ${card1.left})", card1.left > card0.left)

        // Verify dragging split divider resizes left pane
        val beforeWidth = composeRule.onNodeWithTag("desktop_flights_left_pane").fetchSemanticsNode().size.width
        composeRule.onNodeWithTag("desktop_left_divider").performTouchInput {
            down(center)
            moveBy(Offset(60f, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterWidth = composeRule.onNodeWithTag("desktop_flights_left_pane").fetchSemanticsNode().size.width
        assertNotEquals("Dragging split divider must resize pane", beforeWidth, afterWidth)

        // Verify search TextField yields printable keys & '?' without opening dialogs
        val searchNode = composeRule.onNode(hasTestTag("flight_search_input") and hasSetTextAction())
        searchNode.performClick()
        searchNode.performTextInput("DAL?")
        composeRule.waitForIdle()
        assertEquals("DAL?", vm.uiState.value.searchQuery)
        assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)

        // Clear search, open shortcuts dialog, and dismiss immediately with Escape (0 Tabs)
        vm.updateSearchQuery("")
        vm.setShortcutsDialogOpen(true)
        composeRule.waitForIdle()
        composeRule.onNode(isDialog()).assertIsDisplayed()
        composeRule.onNode(isDialog()).performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)

        // Trigger Print Briefing and verify Activity Context is passed
        composeRule.onNodeWithTag("print_briefing_button").performClick()
        composeRule.waitForIdle()
        assertNotNull(capturedPrintContext)
        assertTrue("Print must receive an Activity Context", capturedPrintContext is Activity)

        // Verify Realtime Day/Night + NOAA Night map is the default startup map style and cycles cleanly
        composeRule.onNodeWithTag("map_style_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("follow_selected_chip").assertIsDisplayed()
        val initialStyle = vm.uiState.value.earthMapStyle
        assertEquals(com.ren.worldflighttracker.ui.map.EarthMapStyle.REALTIME_DAY_NIGHT, initialStyle)
        composeRule.onNodeWithTag("map_style_chip").performClick()
        composeRule.waitForIdle()
        assertNotEquals(initialStyle, vm.uiState.value.earthMapStyle)

        // Verify right pane 1-click Wide Expand toggle widens right ATC pane cleanly (> 500dp)
        val rightBeforePx = composeRule.onNodeWithTag("atc_detail_right_pane").fetchSemanticsNode().size.width
        composeRule.onNodeWithTag("toggle_right_pane_width_button").performClick()
        composeRule.waitForIdle()
        val rightAfterPx = composeRule.onNodeWithTag("atc_detail_right_pane").fetchSemanticsNode().size.width
        assertTrue("One-click wide toggle must expand right pane ($rightBeforePx -> $rightAfterPx)", rightAfterPx > rightBeforePx)

        // Verify aircraft deselection via map chip and console button
        composeRule.onNodeWithTag("deselect_flight_map_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("deselect_flight_console_button").performClick()
        composeRule.waitForIdle()
        assertEquals(null, vm.uiState.value.selectedFlight)

        // Re-select from grid card, then click same card again to toggle selection off!
        composeRule.onNodeWithTag("flight_item_851936").performClick()
        composeRule.waitForIdle()
        assertEquals("851936", vm.uiState.value.selectedFlight?.icao24)
        composeRule.onNodeWithTag("flight_item_851936").performClick()
        composeRule.waitForIdle()
        assertEquals(null, vm.uiState.value.selectedFlight)

        // Verify Option A NavigationRail switches on Desktop:
        // 1) Clicking '便一覧' folds left flights pane, expanding map; clicking again restores it
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("desktop_flights_left_pane").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_flights_left_pane").assertIsDisplayed()

        // 2) Clicking '無線' folds right ATC pane; clicking again restores it
        composeRule.onNodeWithTag("nav_item_RADIO").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("atc_detail_right_pane").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("nav_item_RADIO").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("atc_detail_right_pane").assertIsDisplayed()

        // 3) Clicking 'レーダー' maximizes the radar map (hiding both side panes); clicking again restores 3-pane overview!
        val radarWidth3Pane = composeRule.onNodeWithTag("primary_radar_pane").fetchSemanticsNode().size.width
        composeRule.onNodeWithTag("nav_item_RADAR").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("desktop_flights_left_pane").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("atc_detail_right_pane").fetchSemanticsNodes().size)
        val radarWidthMaximized = composeRule.onNodeWithTag("primary_radar_pane").fetchSemanticsNode().size.width
        assertTrue("Maximized radar map must be wider than 3-pane radar ($radarWidthMaximized > $radarWidth3Pane)", radarWidthMaximized > radarWidth3Pane)

        composeRule.onNodeWithTag("nav_item_RADAR").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_flights_left_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("atc_detail_right_pane").assertIsDisplayed()

        // 4) Verify In-Pane Right-Column LiveATC Auto-Selector & Play/Stop Controls (no bottom-left popup blocking radar!)
        vm.selectFlight("a12345") // DAL402 descending at 4,200 ft near KJFK -> APPROACH sector!
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nearby_callsign_guide_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("live_atc_in_pane_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("launch_live_atc_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNotNull(vm.uiState.value.liveAtcSession)
        composeRule.onNodeWithTag("primary_radar_pane").assertIsDisplayed()
        assertEquals(
            "Hidden-pane pill must NOT clutter screen while right ATC pane is visible",
            0,
            composeRule.onAllNodesWithTag("live_atc_hidden_pane_pill").fetchSemanticsNodes().size
        )

        // Simulate feed discovery on KJFK and verify 1-tap channel chips render right inside the right pane!
        val chosen = vm.onLiveAtcChannelsDiscovered(
            airportIcao = "KJFK",
            rawChannels = listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("kjfk_gnd", "KJFK Ground", "kjfk_gnd", "https://www.liveatc.net/hlisten.php?mount=kjfk_gnd&icao=kjfk", 0, true, 5, "121.900"),
                com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("kjfk_twr", "KJFK Tower", "kjfk_twr", "https://www.liveatc.net/hlisten.php?mount=kjfk_twr&icao=kjfk", 1, true, 14, "119.100"),
                com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("kjfk_app", "NY Approach (CAMRN/ROBER)", "kjfk_app", "https://www.liveatc.net/hlisten.php?mount=kjfk_app&icao=kjfk", 2, true, 19, "125.700")
            )
        )
        composeRule.waitForIdle()
        assertEquals("kjfk_twr", chosen?.id)
        composeRule.onNodeWithTag("live_atc_channel_chips_row").performScrollTo().assertIsDisplayed()

        // Tap NY Approach chip directly in the right pane without scrolling any webpage!
        composeRule.onNodeWithTag("live_atc_chip_kjfk_app").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("kjfk_app", vm.uiState.value.liveAtcSession?.activeChannelId)

        // Pause playback directly via the right-pane primary Play/Stop button, then resume!
        composeRule.onNodeWithTag("launch_live_atc_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(true, vm.uiState.value.liveAtcSession?.isPausedByUser)
        composeRule.onNodeWithTag("launch_live_atc_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(false, vm.uiState.value.liveAtcSession?.isPausedByUser)

        // Fold right pane via '無線' rail toggle -> 1-line pill appears so user can still stop audio; unfold -> pill disappears!
        composeRule.onNodeWithTag("nav_item_RADIO").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_atc_hidden_pane_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_RADIO").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("live_atc_hidden_pane_pill").fetchSemanticsNodes().size)

        // Switch to another aircraft (SWR160) and verify active KJFK radio session stays alive!
        vm.selectFlight("4b1804")
        composeRule.waitForIdle()
        assertEquals("KJFK", vm.uiState.value.liveAtcSession?.airportIcao)

        // Return to KJFK aircraft and disconnect cleanly
        vm.selectFlight("a12345")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_atc_mini_close_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(null, vm.uiState.value.liveAtcSession)

        // 5) Verify Multi-Provider BYOK AI Transcription Settings (Gemini / OpenAI / Groq + Multilingual) & Speaking Aircraft Radar Glow!
        composeRule.onNodeWithTag("open_ai_settings_toolbar_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_settings_dialog").assertIsDisplayed()

        // Switch provider & language and save a test BYOK key locally
        composeRule.onNodeWithTag("ai_provider_OPENAI").performClick()
        composeRule.onNodeWithTag("ai_provider_GEMINI").performClick()
        composeRule.onNodeWithTag("ai_lang_EN_PLAIN").performScrollTo().performClick()
        composeRule.onNodeWithTag("ai_lang_JA").performScrollTo().performClick()
        val keyField = composeRule.onNode(hasTestTag("ai_api_key_input") and hasSetTextAction())
        keyField.performClick()
        keyField.performTextInput("AIzaSyTestLocalByokKey12345")
        composeRule.onNodeWithTag("save_ai_settings_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(vm.uiState.value.aiConfig.hasApiKeyForSelectedProvider)
        composeRule.onNodeWithTag("toggle_ai_transcription_button").performScrollTo().assertIsDisplayed()

        // Record a live transcribed ATC transmission for DAL402 ("a12345") and verify radar glow highlight triggers!
        vm.recordLiveAtcTranscriptEntries(
            listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "tx_live_1",
                    timestampLabel = "00:22:10",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                    matchedCallsign = "DAL402",
                    matchedIcao24 = "a12345",
                    englishText = "Cleared to land Runway 04 Right, Delta Four Zero Two.",
                    translatedText = "滑走路04R 着陸支障なし、了解。[DAL402]",
                    targetLanguageCode = "JA",
                    channelTitle = "KJFK Tower"
                )
            )
        )
        composeRule.waitForIdle()
        assertEquals("a12345", vm.uiState.value.spokenFlightHighlight?.icao24)
        assertEquals("DAL402", vm.uiState.value.spokenFlightHighlight?.callsign)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun foldableHalfOpenedTabletopAndBook_detectHingesAndAdaptCleanly() {
        val vm = buildSeededViewModel()
        vm.selectFlight("4b1804")
        val tabletopFeature = FakeFoldingFeature(
            bounds = Rect(0, 440, 840, 460),
            orientation = FoldingFeature.Orientation.HORIZONTAL,
            state = FoldingFeature.State.HALF_OPENED
        )
        val bookFeature = FakeFoldingFeature(
            bounds = Rect(520, 0, 536, 900),
            orientation = FoldingFeature.Orientation.VERTICAL,
            state = FoldingFeature.State.HALF_OPENED
        )

        var activeInfo = WindowLayoutInfo(listOf(tabletopFeature))
        val infoState = androidx.compose.runtime.mutableStateOf(activeInfo)

        composeRule.setContent {
            WorldFlightTrackerApp(
                viewModel = vm,
                injectedWindowLayoutInfo = infoState.value,
                enableRealtimeMotion = false
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("foldable_tabletop_layout").assertIsDisplayed()
        composeRule.onNodeWithText("Foldable テーブルトップ (半開・横ヒンジ)", substring = true).assertIsDisplayed()

        // Transition live to Book posture without losing selected flight SWR160
        infoState.value = WindowLayoutInfo(listOf(bookFeature))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Foldable ブック (半開・縦ヒンジ)", substring = true).assertIsDisplayed()
        assertEquals("SWR160", vm.uiState.value.selectedFlight?.displayCallsign)
    }

    @Test
    @Config(qualifiers = "w420dp-h900dp")
    fun liveAtcAiTranscriptionSection_locksStatusHeaderHeightWithZeroTranscriptVerticalJitter() {
        val stateHolder = androidx.compose.runtime.mutableStateOf(
            com.ren.worldflighttracker.domain.model.AiTranscriberState.LISTENING_SQUELCH
        )
        val inFlightHolder = androidx.compose.runtime.mutableIntStateOf(0)
        val noteHolder = androidx.compose.runtime.mutableStateOf<String?>(null)
        val errorHolder = androidx.compose.runtime.mutableStateOf<String?>(null)
        val elapsedHolder = androidx.compose.runtime.mutableFloatStateOf(0f)
        val filterHolder = androidx.compose.runtime.mutableStateOf<com.ren.worldflighttracker.domain.model.TranscriptThreadFilter?>(null)

        val sampleTranscripts = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "t1",
                timestampLabel = "10:28:47",
                speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                matchedCallsign = "VOZ834",
                matchedIcao24 = "7c6b12",
                englishText = "Melbourne Tower, Virgin 834 ready Runway 16.",
                translatedText = "メルボルンタワー、ヴァージン834便、滑走路16離陸準備完了。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "t2",
                timestampLabel = "10:28:20",
                speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                matchedCallsign = "JST564",
                matchedIcao24 = "7c2f01",
                englishText = "Jetstar 564 holding short Runway 16.",
                translatedText = "ジェットスター564便、滑走路16手前で待機。"
            )
        )

        composeRule.setContent {
            com.ren.worldflighttracker.ui.theme.WorldFlightTrackerTheme {
                com.ren.worldflighttracker.ui.components.LiveAtcAiTranscriptionSection(
                    aiConfig = com.ren.worldflighttracker.data.AiTranscriptionConfig(
                        hasApiKeyForSelectedProvider = true
                    ),
                    transcriberState = stateHolder.value,
                    audioLevel = 0.45f,
                    recordingElapsedSec = elapsedHolder.floatValue,
                    inFlightAiCount = inFlightHolder.intValue,
                    errorMessage = errorHolder.value,
                    lastActivityNote = noteHolder.value,
                    transcripts = sampleTranscripts,
                    activeThreadFilter = filterHolder.value,
                    onToggleTranscriptThread = { clicked ->
                        filterHolder.value = if (
                            com.ren.worldflighttracker.data.LiveAtcConversationThreader.isSameThread(filterHolder.value, clicked)
                        ) {
                            null
                        } else {
                            com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(
                                clicked,
                                sampleTranscripts
                            )
                        }
                    },
                    onClearTranscriptThread = { filterHolder.value = null },
                    onToggleTranscription = {},
                    onOpenAiSettings = {},
                    onClearTranscripts = {},
                    onSelectFlightOnRadar = {}
                )
            }
        }
        composeRule.waitForIdle()

        val baselineTopPx = composeRule.onNodeWithTag("ai_transcript_list_container")
            .fetchSemanticsNode().boundsInRoot.top

        // 1) Squelch opens -> Recording voice (1.3s)
        stateHolder.value = com.ren.worldflighttracker.domain.model.AiTranscriberState.CAPTURING_VOICE
        elapsedHolder.floatValue = 1.3f
        composeRule.waitForIdle()
        assertEquals(
            "Transcript list top Y must not shift when entering CAPTURING_VOICE",
            baselineTopPx,
            composeRule.onNodeWithTag("ai_transcript_list_container").fetchSemanticsNode().boundsInRoot.top,
            0.5f
        )

        // 2) Parallel AI translation starts (2 clips queued) + long multi-clause activity note while recording continues
        inFlightHolder.intValue = 2
        noteHolder.value = "交信音声 (2交信結合・4.5秒) を GEMINI (gemini-2.5-flash-lite) で高速変換中..."
        composeRule.waitForIdle()
        assertEquals(
            "Transcript list top Y must not shift when AI parallel badge and long activity note appear",
            baselineTopPx,
            composeRule.onNodeWithTag("ai_transcript_list_container").fetchSemanticsNode().boundsInRoot.top,
            0.5f
        )

        // 3) Recording ends while AI is still translating
        stateHolder.value = com.ren.worldflighttracker.domain.model.AiTranscriberState.TRANSCRIBING_AI
        elapsedHolder.floatValue = 0f
        composeRule.waitForIdle()
        assertEquals(
            "Transcript list top Y must not shift in TRANSCRIBING_AI",
            baselineTopPx,
            composeRule.onNodeWithTag("ai_transcript_list_container").fetchSemanticsNode().boundsInRoot.top,
            0.5f
        )

        // 4) AI finishes with transient error message displayed
        stateHolder.value = com.ren.worldflighttracker.domain.model.AiTranscriberState.LISTENING_SQUELCH
        inFlightHolder.intValue = 0
        errorHolder.value = "[gemini-2.5-flash-lite] AI応答がタイムアウトしました（次の交信で自動再試行します）"
        composeRule.waitForIdle()
        assertEquals(
            "Transcript list top Y must not shift when error message replaces activity note",
            baselineTopPx,
            composeRule.onNodeWithTag("ai_transcript_list_container").fetchSemanticsNode().boundsInRoot.top,
            0.5f
        )

        // 5) Clicking VOZ834 card ("t1") filters transcript list to VOZ834's conversation without shifting top Y,
        //    and clicking "全件表示" restores all mixed aircraft transcripts!
        composeRule.onNodeWithTag("ai_transcript_card_t1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_active_thread_header_label").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("ai_transcript_card_t2").fetchSemanticsNodes().size
        )
        assertEquals(
            "Filtering to a single aircraft thread must keep transcript list top Y completely stable",
            baselineTopPx,
            composeRule.onNodeWithTag("ai_transcript_list_container").fetchSemanticsNode().boundsInRoot.top,
            0.5f
        )

        composeRule.onNodeWithTag("clear_transcript_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_transcript_card_t2").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun topBarLanguageToggleButton_switchesEntireUiBetweenJapaneseAndEnglishAndPersistsSelection() {
        val settingsStore = com.ren.worldflighttracker.data.InMemoryAiSettingsStore()
        val vm = FlightTrackerViewModel(
            repository = SeededTestRepository(),
            audioEngine = NoOpAtcAudioEngine(),
            networkMonitor = FakeAlwaysOnlineMonitor(),
            aiSettingsStore = settingsStore
        )
        vm.refreshFlights()
        vm.selectFlight("851936") // JAL495 near RJTT (Tokyo Haneda)

        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        // 1) Initial state is Japanese UI with "English" switch button in top bar
        assertEquals(com.ren.worldflighttracker.domain.model.UiLanguage.JA, vm.uiState.value.uiLanguage)
        composeRule.onNodeWithTag("toggle_ui_language_button").assertIsDisplayed()
        composeRule.onNodeWithText("現在の無線ソース").assertIsDisplayed()
        composeRule.onNodeWithText("リアルタイム昼夜＋最新夜景").assertIsDisplayed()
        composeRule.onNodeWithText("電波法第59条", substring = true).performScrollTo().assertIsDisplayed()

        // 2) Tap top-bar language toggle button -> switches live to English UI & persists UiLanguage.EN
        composeRule.onNodeWithTag("toggle_ui_language_button").performClick()
        composeRule.waitForIdle()

        assertEquals(com.ren.worldflighttracker.domain.model.UiLanguage.EN, vm.uiState.value.uiLanguage)
        assertEquals(com.ren.worldflighttracker.domain.model.UiLanguage.EN, settingsStore.loadUiLanguage())
        composeRule.onNodeWithText("Active Radio Source").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Real-Time Day/Night + Night Lights").assertIsDisplayed()
        composeRule.onNodeWithText("Solid: Traveled", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Nearest ATC Airport: Tokyo Haneda International Airport (HND / RJTT)", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Radio Act Article 59", substring = true).performScrollTo().assertIsDisplayed()

        // Open Left Flights pane in English mode and verify every interactive target satisfies >= 48dp
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("North America").assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()

        // 3) Tap top-bar language toggle button ("日本語") again -> restores Japanese UI cleanly
        composeRule.onNodeWithTag("toggle_ui_language_button").performClick()
        composeRule.waitForIdle()

        assertEquals(com.ren.worldflighttracker.domain.model.UiLanguage.JA, vm.uiState.value.uiLanguage)
        assertEquals(com.ren.worldflighttracker.domain.model.UiLanguage.JA, settingsStore.loadUiLanguage())
        composeRule.onNodeWithText("現在の無線ソース").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("北米").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360Dp_selectedFlightRadarChipsHiddenLiveAtcLongTitlePillAndZeroPinchRemainSafeAnd48Dp() {
        val vm = buildSeededViewModel()
        vm.selectFlight("a12345") // DAL402 selected on RADAR tab -> shows all 3 top chips + CompactSelectedFlightBar!
        val kjfk = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KJFK")!!
        vm.openLiveAtcMiniPlayer(kjfk, kjfk.liveAtcUrl!!)
        vm.onLiveAtcChannelsDiscovered(
            airportIcao = "KJFK",
            rawChannels = listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcChannelOption(
                    id = "kjfk_long_app",
                    title = "New York Approach / Departure (CAMRN / ROBER / Kennedy Final #2)",
                    mount = "kjfk_app",
                    playerUrl = "https://www.liveatc.net/hlisten.php?mount=kjfk_app&icao=kjfk",
                    domListenIndex = 0,
                    isUp = true,
                    listeners = 42,
                    frequenciesSummary = "125.700"
                )
            )
        )

        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        // All 3 top HUD chips + hidden-pane LiveATC pill with very long channel title + CompactSelectedFlightBar must fit >= 48dp!
        composeRule.onNodeWithTag("map_style_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("follow_selected_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("deselect_flight_map_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("live_atc_hidden_pane_pill").assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()

        // Simulate 2-finger pinch collapsing to the exact same pixel (0 px distance -> raw calculateZoom() = 0/NaN)
        composeRule.onNodeWithTag("world_radar_canvas").performTouchInput {
            val c = center
            down(pointerId = 0, position = c + Offset(-40f, -40f))
            down(pointerId = 1, position = c + Offset(40f, 40f))
            moveTo(pointerId = 0, position = c)
            moveTo(pointerId = 1, position = c)
            up(pointerId = 0)
            up(pointerId = 1)
        }
        composeRule.waitForIdle()

        val vp = vm.uiState.value.viewport
        assertTrue("Viewport after 0-px pinch collapse must stay finite", vp.centerLat.isFinite() && vp.centerLon.isFinite() && vp.zoom.isFinite())
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun restrictedAirspaceSwitchAndTranscriptCallsignPill_keepsBackgroundLiveAtcStopAccessibleAndIsolatesNestedClicks() {
        val settingsStore = com.ren.worldflighttracker.data.InMemoryAiSettingsStore()
        settingsStore.saveSettings(
            com.ren.worldflighttracker.domain.model.AiProvider.GEMINI,
            com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            "AIzaSyTestLocalKey99999"
        )
        val vm = FlightTrackerViewModel(
            repository = SeededTestRepository(),
            audioEngine = NoOpAtcAudioEngine(),
            networkMonitor = FakeAlwaysOnlineMonitor(),
            aiSettingsStore = settingsStore
        )
        vm.refreshFlights()
        vm.selectFlight("a12345") // DAL402 at KJFK (LiveATC available)
        val kjfk = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KJFK")!!
        vm.openLiveAtcMiniPlayer(kjfk, kjfk.liveAtcUrl!!)
        vm.onLiveAtcChannelsDiscovered(
            airportIcao = "KJFK",
            rawChannels = listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcChannelOption(
                    "kjfk_twr", "KJFK Tower", "kjfk_twr",
                    "https://www.liveatc.net/hlisten.php?mount=kjfk_twr&icao=kjfk", 0, true, 18, "119.100"
                )
            )
        )
        vm.recordLiveAtcTranscriptEntries(
            listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "tx_dal",
                    timestampLabel = "10:15:00",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                    matchedCallsign = "DAL402",
                    matchedIcao24 = "a12345",
                    englishText = "Kennedy Tower, Delta 402 established.",
                    translatedText = "ケネディ・タワー、デルタ402便、進入確立。",
                    airportIcao = "KJFK"
                ),
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "tx_swr",
                    timestampLabel = "10:15:12",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                    matchedCallsign = "SWR160",
                    matchedIcao24 = "4b1804",
                    englishText = "Swiss 160 heavy, checking in.",
                    translatedText = "スイス160便ヘビー、チェックイン。",
                    airportIcao = "KJFK"
                )
            )
        )

        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        // Switch to JAL495 ("851936") in Tokyo Haneda RJTT restricted airspace while KJFK LiveATC is still streaming!
        vm.selectFlight("851936")
        composeRule.waitForIdle()

        // Background KJFK LiveATC Stop/Pause banner + AI Transcription logs MUST remain accessible (>= 48dp)!
        composeRule.onNodeWithTag("background_live_atc_active_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("background_live_atc_pause_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithTag("background_live_atc_close_button").assertIsDisplayed()
        composeRule.onNodeWithTag("live_atc_ai_transcription_section").performScrollTo().assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()

        // Tap inner radar-focus callsign pill on SWR160 card ("tx_swr"): must select SWR160 ("4b1804") WITHOUT filtering the thread!
        composeRule.onNodeWithTag("ai_transcript_focus_flight_tx_swr").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("4b1804", vm.uiState.value.selectedFlight?.icao24)
        assertEquals(
            "Clicking inner callsign focus pill must NOT toggle outer card conversation thread filter",
            null,
            vm.uiState.value.activeTranscriptFilter
        )

        // Tap outer transcript card ("ai_transcript_card_tx_swr"): must toggle conversation thread filter ON!
        composeRule.onNodeWithTag("ai_transcript_card_tx_swr").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("SWR160", vm.uiState.value.activeTranscriptFilter?.targetCallsign)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun multiTextFieldFocusTracking_preservesEscapeGuardWithMountedSiblingsAndReleasesOnPaneFold() {
        val vm = buildSeededViewModel()
        vm.selectFlight("a12345")

        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        // Open Left Flights pane while Right ATC pane (with callsign_guide_filter_input & copyable_atc_transcript) is also mounted
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()

        val searchNode = composeRule.onNode(hasTestTag("flight_search_input") and hasSetTextAction())
        searchNode.performClick()
        composeRule.waitForIdle()

        // Pressing Escape while typing in flight_search_input MUST NOT deselect DAL402 (even with unfocused sibling TextFields mounted!)
        searchNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("a12345", vm.uiState.value.selectedFlight?.icao24)

        // Fold Left Flights pane while search input had focus -> focus source is cleaned up so root Escape deselects DAL402!
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("desktop_flights_left_pane").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("primary_radar_pane").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("Unmounting focused search pane must release focus lock so Escape deselects aircraft", null, vm.uiState.value.selectedFlight)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun practicalBriefingAndPreFlightSearch_rendersSmoothBadgeTerminalGuideScheduleByokAndOneMonthPlanWith48DpTargets() {
        val settingsStore = com.ren.worldflighttracker.data.InMemoryAiSettingsStore()
        val fastFakeScheduleProvider = object : com.ren.worldflighttracker.data.FlightScheduleProvider {
            override suspend fun fetchScheduleOrTimetable(
                callsignOrFlightNumber: String,
                apiKey: String,
                isCurrentlyAirborne: Boolean
            ): com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot? {
                if (apiKey.isBlank()) return null
                return when {
                    isCurrentlyAirborne && callsignOrFlightNumber.contains("495") ->
                        com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot(
                            source = com.ren.worldflighttracker.domain.model.ByokScheduleSource.LIVE_TODAY_SCHEDULE,
                            flightIata = "JL495",
                            flightIcao = "JAL495",
                            depIcao = "RJFF",
                            arrIcao = "RJTT",
                            depTerminal = "D",
                            arrTerminal = "1",
                            arrGate = "14",
                            scheduledDepLocal = "12:00",
                            scheduledArrLocal = "13:45",
                            delayMinutes = 0,
                            statusRaw = "en-route"
                        )
                    !isCurrentlyAirborne && callsignOrFlightNumber.contains("6") ->
                        com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot(
                            source = com.ren.worldflighttracker.domain.model.ByokScheduleSource.RECURRING_TIMETABLE,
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
                    else -> null
                }
            }
        }
        val vm = FlightTrackerViewModel(
            repository = SeededTestRepository(),
            audioEngine = NoOpAtcAudioEngine(),
            networkMonitor = FakeAlwaysOnlineMonitor(),
            aiSettingsStore = settingsStore,
            scheduleProvider = fastFakeScheduleProvider
        )
        vm.refreshFlights()
        vm.selectFlight("851936") // JAL495 (RJTT -> RJFF) with clean METAR -> "飛行順調（気象良好・混雑なし）"

        var openedScheduleUrl: String? = null
        composeRule.setContent {
            WorldFlightTrackerApp(
                viewModel = vm,
                enableRealtimeMotion = false,
                onOpenLiveAtcUrl = { url -> openedScheduleUrl = url }
            )
        }
        composeRule.waitForIdle()

        // 1) Live Today Mode card displays smooth flight badge and expands Terminal & Walking Guide (>= 48dp)
        composeRule.onNodeWithTag("flight_practical_briefing_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("飛行順調（気象良好・混雑なし）").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_terminal_mobility_guide_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("terminal_mobility_guide_content").performScrollTo().assertIsDisplayed()
        assertEquals(
            "Both Origin and Destination airport walking guides must render",
            2,
            composeRule.onAllNodesWithText("保安検査〜端ゲート最大徒歩", substring = true).fetchSemanticsNodes().size
        )
        assertAllInteractiveTargetsAtLeast48Dp()

        // 2) Switch UI language to English and verify bilingual practical briefing labels
        composeRule.onNodeWithTag("toggle_ui_language_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Smooth Flight Pace · Clear Weather").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Terminal, Gate Walk & Transfer Guide").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_ui_language_button").performClick()
        composeRule.waitForIdle()

        // 3) Save optional Free BYOK Schedule API key in Settings Dialog Section 4
        composeRule.onNodeWithTag("open_ai_settings_toolbar_button").performClick()
        composeRule.waitForIdle()
        val schedKeyInput = composeRule.onNode(hasTestTag("schedule_api_key_input") and hasSetTextAction())
        schedKeyInput.performScrollTo().performClick()
        schedKeyInput.performTextInput("airlabs_free_byok_12345")
        composeRule.onNodeWithTag("save_ai_settings_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(vm.uiState.value.aiConfig.hasScheduleApiKey)

        // 4) Deselect live flight, open Flights pane, and search unflown / 1-month-ahead flight "JL6" (HND -> JFK)
        vm.selectFlight(null)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_item_FLIGHTS").performClick()
        composeRule.waitForIdle()

        val searchInput = composeRule.onNode(hasTestTag("flight_search_input") and hasSetTextAction())
        searchInput.performClick()
        searchInput.performTextInput("JL6")
        vm.lookupPreFlightPlan("JL6", centerMapOnRoute = false)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("compact_preflight_collection_card").assertIsDisplayed()
        assertTrue(
            "Both Flights pane and Right Console must display Pre-Flight Plan badge",
            composeRule.onAllNodesWithText("事前フライト計画（未離陸・未来便ガイド）", substring = true).fetchSemanticsNodes().size >= 2
        )
        assertTrue("Pre-flight plannedSegments must populate on radar map", vm.uiState.value.plannedSegments.isNotEmpty())
        assertAllInteractiveTargetsAtLeast48Dp()

        // 5) Tap Official Schedule Side-Sheet button inside right console card and verify safe HTTPS FlightAware URL launches
        composeRule.onNodeWithTag("open_official_schedule_sheet_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("https://www.flightaware.com/live/flight/JAL6", openedScheduleUrl)

        // 6) Search "ヘリ" -> renders N826PD helicopter card with rotorcraft glyph & local patrol telemetry (>= 48dp)
        vm.updateSearchQuery("ヘリ")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("flight_item_ab4910").assertIsDisplayed()
        composeRule.onNodeWithTag("flight_item_ab4910").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("機体区分: 警察・防災パトロールヘリ (回転翼機)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("selected_flight_owner_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("登録所有者・運航機関: Anaheim Police Department").assertIsDisplayed()
        composeRule.onNodeWithText("Airbus Helicopters AS350 B3 Ecureuil [AS50]", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("ヘリ局地飛行（周辺気象良好）").performScrollTo().assertIsDisplayed()
        assertEquals(
            "Passenger terminal walking guide must be hidden when a helicopter is selected",
            0,
            composeRule.onAllNodesWithTag("toggle_terminal_mobility_guide_button").fetchSemanticsNodes().size
        )
        assertEquals(
            "Airline schedule side-sheet button must be hidden when a helicopter is selected",
            0,
            composeRule.onAllNodesWithTag("open_official_schedule_sheet_button").fetchSemanticsNodes().size
        )

        // 7) Verify color-coded prior shift track, 38-min helipad stopover summary, and ON/OFF toggle chips (>= 48dp)
        assertTrue("Prior shift leg segments must be populated", vm.uiState.value.priorTraveledSegments.isNotEmpty())
        assertEquals(38, vm.uiState.value.flightStopovers.single().durationMinutes)
        composeRule.onNodeWithTag("prior_leg_stopover_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("直前の着陸・シフト待機: 約38分間", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("radar_prior_legs_chip").assertIsDisplayed()
        composeRule.onNodeWithText("青線: 今回  紫線: 休憩前", substring = true).assertIsDisplayed()

        // Toggle OFF from right console chip -> radar legend & chip reflect OFF
        composeRule.onNodeWithTag("toggle_prior_legs_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(false, vm.uiState.value.showPriorFlightLegs)
        composeRule.onNodeWithText("前の航跡を表示 (OFF)").assertIsDisplayed()
        composeRule.onNodeWithText("休憩前の航跡 OFF").assertIsDisplayed()

        // Toggle back ON directly from radar HUD chip
        composeRule.onNodeWithTag("radar_prior_legs_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(true, vm.uiState.value.showPriorFlightLegs)
        composeRule.onNodeWithText("休憩前の航跡 ON").assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun localSdrExperimentalUi_rendersSettingsRestrictedHanedaPlayAndDualSourceSwitcherCleanly() {
        val vm = buildSeededViewModel()
        composeRule.setContent {
            WorldFlightTrackerApp(
                viewModel = vm,
                enableRealtimeMotion = false
            )
        }
        composeRule.waitForIdle()

        // 1) Open Settings dialog -> expand Experimental Local SDR section -> verify numeric IP hint & save .local URLs
        composeRule.onNodeWithTag("open_ai_settings_toolbar_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_sdr_expand_header").performScrollTo().performClick()
        composeRule.waitForIdle()

        val adsbInput = composeRule.onNode(hasTestTag("local_sdr_adsb_url_input") and hasSetTextAction())
        adsbInput.performScrollTo().performTextInput("http://192.168.1.50:8080/data/aircraft.json")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_sdr_numeric_ip_warning").performScrollTo().assertIsDisplayed()

        adsbInput.performTextReplacement("http://raspberrypi.local:8080/data/aircraft.json")
        val airbandInput = composeRule.onNode(hasTestTag("local_sdr_airband_url_input") and hasSetTextAction())
        airbandInput.performScrollTo().performTextInput("http://raspberrypi.local:8000/rjtt_twr.mp3")
        composeRule.onNodeWithTag("local_sdr_enable_switch").performScrollTo().performClick()
        val keyField = composeRule.onNode(hasTestTag("ai_api_key_input") and hasSetTextAction())
        keyField.performScrollTo().performTextInput("AIzaSyTestLocalSdrKey12345")
        composeRule.onNodeWithTag("save_ai_settings_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(vm.uiState.value.aiConfig.localSdr.hasActiveAirbandStream)

        // 2) Select Haneda (RJTT, LiveATC restricted) flight JAL495 ("851936") -> Local SDR play button + single AI Transcription box appear!
        vm.selectFlight("851936")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_sdr_in_pane_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_ai_transcription_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("local_sdr_play_stop_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            com.ren.worldflighttracker.domain.model.ActiveRadioMode.LOCAL_SDR_STREAM,
            vm.uiState.value.activeRadioMode
        )

        // 3) Select JFK (KJFK, LiveATC available) flight DAL402 ("a12345") -> Dual source switcher chips appear inside the single REAL LIVE ATC card!
        vm.selectFlight("a12345")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("real_atc_source_switcher").performScrollTo().assertIsDisplayed()
        assertEquals(
            "Only 1 AI transcription section must ever exist in the right pane",
            1,
            composeRule.onAllNodesWithTag("toggle_ai_transcription_button").fetchSemanticsNodes().size
        )

        // Switch source chip to LiveATC.net feed inside the same card
        composeRule.onNodeWithTag("real_atc_source_chip_liveatc").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_atc_in_pane_section").performScrollTo().assertIsDisplayed()
        assertAllInteractiveTargetsAtLeast48Dp()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp")
    fun activeRadioAirportAlignment_anchorsRunwayZoomTranscriptAirportLabelsAndHelicopterPilotBadgesToStreamingAirport() {
        val klgb = WorldAirportCatalog.findByIcao("KLGB")!!
        val vm = FlightTrackerViewModel(
            repository = SeededTestRepository(),
            audioEngine = NoOpAtcAudioEngine(),
            networkMonitor = FakeAlwaysOnlineMonitor()
        )
        vm.refreshFlights()

        composeRule.setContent {
            WorldFlightTrackerApp(viewModel = vm, enableRealtimeMotion = false)
        }
        composeRule.waitForIdle()

        // Start listening to Long Beach (KLGB) LiveATC and record KLGB transcripts,
        // then select helicopter N826PD ("ab4910", AS50 near KSNA, different from KLGB)!
        vm.openLiveAtcMiniPlayer(klgb, klgb.liveAtcUrl!!)
        vm.recordLiveAtcTranscriptEntries(
            listOf(
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "klgb_ctrl_heli",
                    timestampLabel = "15:05:47",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.CONTROLLER,
                    matchedCallsign = "N826PD",
                    matchedIcao24 = "ab4910",
                    englishText = "N826PD Long Beach Tower, departure from the ramp will be at your own risk, runway 30 approved.",
                    translatedText = "N826PD、ロングビーチタワー、滑走路30を許可します。",
                    channelTitle = "KLGB Tower #1",
                    airportIcao = "KLGB",
                    isHelicopterPilot = true
                ),
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "klgb_pilot_heli_reply",
                    timestampLabel = "15:05:49",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                    matchedCallsign = null,
                    matchedIcao24 = null,
                    englishText = "Wilco, departing ramp runway 30.",
                    translatedText = "了解、ランプから離陸します。",
                    channelTitle = "KLGB Tower #1",
                    airportIcao = "KLGB"
                ),
                com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                    id = "klgb_pilot_unknown_hail",
                    timestampLabel = "15:05:50",
                    speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.PILOT,
                    matchedCallsign = null,
                    matchedIcao24 = null,
                    englishText = "Tower, shift 21.",
                    translatedText = "タワー、シフト21です。",
                    channelTitle = "KLGB Tower #1",
                    airportIcao = "KLGB"
                )
            )
        )
        vm.selectFlight("ab4910")
        composeRule.waitForIdle()

        // 1) Primary REAL LIVE ATC header & Runway Zoom button MUST anchor to active radio KLGB (Long Beach), NOT KSNA!
        composeRule.onNodeWithTag("live_atc_primary_airport_header")
            .performScrollTo()
            .assertTextContains("KLGB", substring = true)
        composeRule.onNodeWithTag("zoom_airport_runways_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(klgb.latitude, vm.uiState.value.viewport.centerLat, 0.02)
        assertEquals(klgb.longitude, vm.uiState.value.viewport.centerLon, 0.02)

        // 2) AI Transcription header & cards show KLGB airport name, and distinguish パイロット (ヘリコプター) vs パイロット (航空機)!
        composeRule.onNodeWithTag("ai_transcription_target_airport_label")
            .performScrollTo()
            .assertTextContains("KLGB", substring = true)
        composeRule.onNodeWithText("15:05:49 · パイロット (ヘリコプター)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("15:05:50 · パイロット (航空機)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(
            "Each transcript card should display the radio airport location label",
            composeRule.onAllNodesWithText("📍", substring = true).fetchSemanticsNodes().isNotEmpty()
        )

        // 3) Even on an unlisted small airfield without runway threshold entries (e.g. Cable Airport KCCB),
        //    the '空港を地図で表示' (Show Airport) map-focus button MUST still appear (>= 48dp) and pan to KCCB!
        val kccbUnlisted = com.ren.worldflighttracker.domain.model.AirportHub(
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
        assertTrue(WorldAirportCatalog.runwaysForAirport("KCCB").isEmpty())
        vm.openLiveAtcMiniPlayer(kccbUnlisted, kccbUnlisted.liveAtcUrl!!)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("空港を地図で表示", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_airport_runways_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(34.1116, vm.uiState.value.viewport.centerLat, 0.02)
        assertEquals(-117.6880, vm.uiState.value.viewport.centerLon, 0.02)
        assertAllInteractiveTargetsAtLeast48Dp()
    }
}
