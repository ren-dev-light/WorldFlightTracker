package com.ren.worldflighttracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.OutcomeReceiver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.ren.worldflighttracker.audio.LiveAtcAudioCaptureService
import com.ren.worldflighttracker.audio.LiveAtcCaptureBus
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.FormFactorPosture
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus
import com.ren.worldflighttracker.domain.model.NavTab
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.ui.FlightTrackerViewModel
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.components.AiTranscriptionSettingsDialog
import com.ren.worldflighttracker.ui.components.AtcRadioConsolePane
import com.ren.worldflighttracker.ui.components.FlightCollectionPane
import com.ren.worldflighttracker.ui.components.KeyboardShortcutsDialog
import com.ren.worldflighttracker.ui.components.LiveAtcRootKeepAliveAndHiddenPanePill
import com.ren.worldflighttracker.ui.components.LocalSdrHiddenPanePill
import com.ren.worldflighttracker.ui.components.TopAdaptiveHeaderBar
import com.ren.worldflighttracker.ui.components.WorldRadarCanvas
import com.ren.worldflighttracker.ui.components.launchSplitLiveAtcCustomTab
import com.ren.worldflighttracker.ui.components.launchSplitScheduleCustomTab
import com.ren.worldflighttracker.ui.components.rememberLiveAtcWebController
import com.ren.worldflighttracker.ui.tr
import com.ren.worldflighttracker.util.FlightBriefingPrinter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root Compose application shell for **WorldFlightTracker**.
 *
 * Coordinates:
 * - AndroidX `WindowInfoTracker` posture & foldable hinge detection ([detectFormFactorPosture])
 * - App-internal `AudioPlaybackCapture` consent (`MediaProjection`, zero physical microphone capture)
 * - SAF JSON snapshot export/import & Android `PrintManager` briefing output
 * - Hardware keyboard shortcuts (`F1`, `F5`, `F11`, `Esc`, `Ctrl+R`, `Ctrl+F`)
 * - Reactive bilingual (`JA ⇄ EN`) `LocalUiLanguage` composition tree
 */
@Composable
fun WorldFlightTrackerApp(
    viewModel: FlightTrackerViewModel,
    injectedWindowLayoutInfo: WindowLayoutInfo? = null,
    enableRealtimeMotion: Boolean = true,
    onPrintBriefing: ((Context) -> Unit)? = null,
    onOpenLiveAtcUrl: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val uiState by viewModel.uiState.collectAsState()
    val (highlightedRwyAirportIcao, highlightedRwyIdents) = remember(
        uiState.liveAtcTranscripts,
        uiState.activeTranscriptFilter,
        uiState.liveAtcSession?.airportIcao,
        uiState.localSdrSession?.airportIcao,
        uiState.activeRadioMode,
        uiState.atcTransmissions,
        uiState.activeTransmissionId,
        uiState.facilityContext?.airport?.icao,
        uiState.destinationAirport?.icao
    ) {
        uiState.resolveHighlightedRunwayContext()
    }
    val snackbarHostState = remember { SnackbarHostState() }

    val observedLayoutInfo by remember(activity, injectedWindowLayoutInfo) {
        if (injectedWindowLayoutInfo != null || activity == null) {
            flowOf(injectedWindowLayoutInfo)
        } else {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
        }
    }.collectAsState(initial = injectedWindowLayoutInfo)

    val activeLayoutInfo = injectedWindowLayoutInfo ?: observedLayoutInfo

    val ioScope = rememberCoroutineScope()
    val focusedInputSources = remember { mutableStateMapOf<String, Boolean>() }
    val updateTextFocusSource: (String, Boolean) -> Unit = remember {
        { sourceKey, focused ->
            if (focused) {
                focusedInputSources[sourceKey] = true
            } else {
                focusedInputSources.remove(sourceKey)
            }
        }
    }
    val isTextInputFocused = focusedInputSources.isNotEmpty()
    var pendingSearchFocus by remember { mutableStateOf(false) }
    var isFullscreenRequested by rememberSaveable { mutableStateOf(false) }
    var latestWindowWidthDp by remember { mutableStateOf(360.dp) }
    val rootWorkspaceFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }

    // Persisted resizable pane ratios & toggleable pane visibility for Tablet/Foldable & Laptop Desktop
    var dualPanePrimaryFraction by rememberSaveable { mutableFloatStateOf(0.56f) }
    var laptopLeftPaneDpFloat by rememberSaveable { mutableFloatStateOf(320f) }
    var laptopRightPaneDpFloat by rememberSaveable { mutableFloatStateOf(416f) }
    // Default startup on Laptop/Desktop: 2 panes (Radar + Radio), with Left Flights pane folded until toggled
    var desktopShowLeftFlightsPane by rememberSaveable { mutableStateOf(false) }
    var desktopShowRightAtcPane by rememberSaveable { mutableStateOf(true) }
    var desktopRestoreLeftAfterMaximize by rememberSaveable { mutableStateOf(false) }
    var desktopRestoreRightAfterMaximize by rememberSaveable { mutableStateOf(true) }
    var mediumShowRightAtcPane by rememberSaveable { mutableStateOf(true) }

    val liveAtcWebController = rememberLiveAtcWebController(
        session = uiState.liveAtcSession,
        onChannelsExtracted = { icao, channels -> viewModel.onLiveAtcChannelsDiscovered(icao, channels) },
        onVerificationRequired = { viewModel.onLiveAtcVerificationRequired() },
        onPlaybackStatusChanged = { status -> viewModel.onLiveAtcPlaybackStatusChanged(status) }
    )

    // Guarantee WebView HTML5 audio immediately mutes/pauses whenever Local SDR or Simulated ATC takes over
    LaunchedEffect(uiState.activeRadioMode) {
        if (uiState.activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM ||
            uiState.activeRadioMode == ActiveRadioMode.SIMULATED_ATC
        ) {
            liveAtcWebController.setPlaybackPaused(true)
        }
    }

    LaunchedEffect(Unit) {
        runCatching { rootWorkspaceFocusRequester.requestFocus() }
    }

    LaunchedEffect(uiState.isAiSettingsDialogOpen) {
        if (!uiState.isAiSettingsDialogOpen) {
            focusedInputSources.remove("ai_dialog")
        }
    }

    LaunchedEffect(pendingSearchFocus, uiState.activeTab, desktopShowLeftFlightsPane) {
        if (pendingSearchFocus) {
            pendingSearchFocus = false
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(uiState.statusBannerMessage) {
        val msg = uiState.statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.setStatusBannerMessage(null)
        }
    }

    // App-Internal AudioPlaybackCapture Launchers (MediaProjection + 1-time RECORD_AUDIO check; zero microphone usage)
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val lang = viewModel.uiState.value.uiLanguage
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            LiveAtcAudioCaptureService.startCapture(context, res.resultCode, res.data!!)
            viewModel.setStatusBannerMessage(
                tr(
                    lang,
                    "アプリ内LiveATC音声のリアルタイムAI文字起こしを開始しました",
                    "Started real-time AI transcription of in-app LiveATC audio"
                )
            )
        } else {
            viewModel.setStatusBannerMessage(
                tr(lang, "音声キャプチャ許可がキャンセルされました", "Audio capture permission was cancelled")
            )
        }
    }

    val requestProjectionConsent: () -> Unit = {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr != null) {
            runCatching {
                mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
            }.onFailure { err ->
                viewModel.setStatusBannerMessage(
                    tr(
                        viewModel.uiState.value.uiLanguage,
                        "音声キャプチャ開始エラー: ${err.message}",
                        "Failed to start audio capture: ${err.message}"
                    )
                )
            }
        }
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            requestProjectionConsent()
        } else {
            viewModel.setStatusBannerMessage(
                tr(
                    viewModel.uiState.value.uiLanguage,
                    "Android仕様上、内部音声キャプチャには音声録音権限の許可が必要です（マイクは使用しません）",
                    "Android requires audio permission for internal app-playback capture (microphone is never used)"
                )
            )
        }
    }

    val triggerToggleAiTranscription: () -> Unit = {
        if (!uiState.aiConfig.hasApiKeyForSelectedProvider) {
            viewModel.setAiSettingsDialogOpen(true)
        } else if (LiveAtcCaptureBus.isCaptureRunning.value) {
            LiveAtcAudioCaptureService.stopCapture(context)
            viewModel.setStatusBannerMessage(
                tr(uiState.uiLanguage, "AI文字起こしを停止しました", "Stopped AI transcription")
            )
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                requestProjectionConsent()
            } else {
                recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // SAF JSON Export / Import Launchers
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            ioScope.launch {
                val payload = viewModel.exportSnapshotJson()
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                            true
                        } == true
                    }.getOrDefault(false)
                }
                val lang = viewModel.uiState.value.uiLanguage
                viewModel.setStatusBannerMessage(
                    if (ok) {
                        tr(lang, "フライト＆ATCログをJSONに保存しました", "Saved flight & ATC snapshot to JSON")
                    } else {
                        tr(lang, "JSONファイルの保存に失敗しました", "Failed to save JSON snapshot")
                    }
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ioScope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                    }.getOrNull()
                }
                val imported = !raw.isNullOrBlank() && viewModel.importSnapshotJson(raw)
                if (!imported) {
                    val lang = viewModel.uiState.value.uiLanguage
                    viewModel.setStatusBannerMessage(
                        tr(lang, "有効なフライトログJSONではありません", "Invalid or empty flight log JSON")
                    )
                }
            }
        }
    }

    val triggerPrint: () -> Unit = {
        if (onPrintBriefing != null) {
            onPrintBriefing(context)
        } else if (activity != null) {
            FlightBriefingPrinter.printFlightBriefing(activity, uiState)
        }
    }

    val triggerOpenLiveAtc: (String) -> Unit = { url ->
        viewModel.markLiveAtcExternalLaunched()
        if (onOpenLiveAtcUrl != null) {
            onOpenLiveAtcUrl(url)
        } else {
            val dm = context.resources.displayMetrics
            launchSplitLiveAtcCustomTab(
                context = context,
                url = url,
                windowWidthPx = dm.widthPixels,
                windowHeightPx = dm.heightPixels,
                isWideScreen = latestWindowWidthDp >= 600.dp
            )
        }
    }

    val triggerOpenScheduleSheet: (String) -> Unit = { url ->
        if (onOpenLiveAtcUrl != null) {
            onOpenLiveAtcUrl(url)
        } else {
            val dm = context.resources.displayMetrics
            launchSplitScheduleCustomTab(
                context = context,
                url = url,
                windowWidthPx = dm.widthPixels,
                windowHeightPx = dm.heightPixels,
                isWideScreen = latestWindowWidthDp >= 600.dp
            )
        }
    }

    val triggerToggleFullscreen: () -> Unit = {
        isFullscreenRequested = !isFullscreenRequested
        if (Build.VERSION.SDK_INT >= 35 && activity != null) {
            val req = if (isFullscreenRequested) {
                Activity.FULLSCREEN_MODE_REQUEST_ENTER
            } else {
                Activity.FULLSCREEN_MODE_REQUEST_EXIT
            }
            runCatching {
                activity.requestFullscreenMode(req, object : OutcomeReceiver<Void, Throwable> {
                    override fun onResult(result: Void?) {}
                    override fun onError(error: Throwable) {}
                })
            }
        }
    }

    val triggerLaunchAdjacentWindow: () -> Unit = {
        runCatching {
            val adjacentIntent = Intent(context, FlightMonitorActivity::class.java).apply {
                putExtra(FlightMonitorActivity.EXTRA_CALLSIGN, uiState.selectedFlight?.displayCallsign.orEmpty())
                putExtra(FlightMonitorActivity.EXTRA_ICAO24, uiState.selectedFlight?.icao24.orEmpty())
                addFlags(
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                )
            }
            context.startActivity(adjacentIntent)
        }
    }

    val quickSimPlayToggle: () -> Unit = {
        if (uiState.activeRadioMode == ActiveRadioMode.SIMULATED_ATC) {
            viewModel.stopSimulatedAtc()
        } else {
            viewModel.startSimulatedAtc()
        }
    }

    // Shared pane builders guaranteeing identical behavior across Phone, Foldable, Tablet, and Laptop postures
    val renderRadarCanvas: @Composable () -> Unit = {
        WorldRadarCanvas(
            flights = uiState.filteredFlights,
            kinematicAnchors = uiState.kinematicAnchors,
            selectedFlight = uiState.selectedFlight,
            spokenFlightHighlight = uiState.spokenFlightHighlight,
            isFollowingSelected = uiState.isFollowingSelectedFlight,
            earthMapStyle = uiState.earthMapStyle,
            traveledSegments = uiState.traveledSegments,
            priorTraveledSegments = uiState.priorTraveledSegments,
            flightStopovers = uiState.flightStopovers,
            showPriorFlightLegs = uiState.showPriorFlightLegs,
            plannedSegments = uiState.plannedSegments,
            originAirport = uiState.originAirport,
            destinationAirport = uiState.destinationAirport,
            landingWindDirDeg = uiState.currentMetar?.windDirDeg,
            highlightedRunwayAirportIcao = highlightedRwyAirportIcao,
            highlightedRunwayIdents = highlightedRwyIdents,
            viewport = uiState.viewport,
            showAllVectors = uiState.showAllFlightVectors,
            enableRealtimeMotion = enableRealtimeMotion,
            onSelectFlight = { viewModel.selectFlight(it) },
            onViewportChanged = { lat, lon, z, manual -> viewModel.panAndZoom(lat, lon, z, manual) },
            onFocusSelected = { viewModel.focusSelectedFlightOnMap() },
            onToggleFollowSelected = { viewModel.toggleFollowSelectedFlight() },
            onTogglePriorFlightLegs = { viewModel.toggleShowPriorFlightLegs() },
            onCycleEarthMapStyle = { viewModel.cycleEarthMapStyle() },
            onResetWorld = { viewModel.selectRegion(RegionFilter.WORLD) }
        )
    }

    val renderFlightsPane: @Composable (Boolean) -> Unit = { switchToRadarOnSelect ->
        FlightCollectionPane(
            flights = uiState.filteredFlights,
            selectedIcao24 = uiState.selectedFlight?.icao24,
            searchQuery = uiState.searchQuery,
            regionFilter = uiState.regionFilter,
            viewMode = uiState.collectionViewMode,
            searchFocusRequester = searchFocusRequester,
            practicalBriefing = uiState.practicalBriefing,
            onSearchQueryChanged = { viewModel.updateSearchQuery(it) },
            onSubmitPreFlightLookup = { viewModel.lookupPreFlightPlan(centerMapOnRoute = false) },
            onShowPreFlightRouteOnMap = { viewModel.focusPlannedRouteOnMap() },
            onOpenPreFlightDetailPane = {
                if (latestWindowWidthDp < 600.dp) {
                    viewModel.selectTab(NavTab.RADIO)
                } else if (latestWindowWidthDp < 1360.dp) {
                    mediumShowRightAtcPane = true
                    viewModel.selectTab(NavTab.RADAR)
                } else {
                    desktopShowRightAtcPane = true
                }
            },
            onOpenOfficialScheduleUrl = triggerOpenScheduleSheet,
            onRegionSelected = { viewModel.selectRegion(it) },
            onViewModeChanged = { viewModel.setCollectionViewMode(it) },
            onFlightSelected = { icao24 ->
                viewModel.selectFlight(icao24)
                if (switchToRadarOnSelect && icao24 != null) {
                    viewModel.selectTab(NavTab.RADAR)
                }
            },
            onTextFocusChanged = { updateTextFocusSource("flights_search", it) }
        )
    }

    val renderAtcConsole: @Composable (Boolean?, (() -> Unit)?, Boolean) -> Unit =
        { isWideExpanded, onToggleWide, switchToRadarOnGuideSelect ->
            AtcRadioConsolePane(
                selectedFlight = uiState.selectedFlight,
                allFlights = uiState.allFlights,
                liveAtcSession = uiState.liveAtcSession,
                localSdrSession = uiState.localSdrSession,
                liveAtcWebController = liveAtcWebController,
                selectedAirlineDisplay = uiState.selectedAirlineDisplay,
                selectedCallsignIata = uiState.selectedCallsignIata,
                practicalBriefing = uiState.practicalBriefing,
                isTerminalGuideExpanded = uiState.isTerminalGuideExpanded,
                onToggleTerminalGuide = { viewModel.toggleTerminalGuideExpanded() },
                onOpenOfficialScheduleUrl = triggerOpenScheduleSheet,
                onFocusPlannedRouteOnMap = { viewModel.focusPlannedRouteOnMap() },
                onClearPreFlightBriefing = { viewModel.clearPreFlightBriefing() },
                originAirport = uiState.originAirport,
                destinationAirport = uiState.destinationAirport,
                isRouteConfirmedSchedule = uiState.isRouteConfirmedSchedule,
                isRouteLookupInProgress = uiState.isRouteLookupInProgress,
                flightStopovers = uiState.flightStopovers,
                hasPriorFlightLegs = uiState.priorTraveledSegments.isNotEmpty(),
                showPriorFlightLegs = uiState.showPriorFlightLegs,
                onTogglePriorFlightLegs = { viewModel.toggleShowPriorFlightLegs() },
                facilityContext = uiState.facilityContext,
                metar = uiState.currentMetar,
                transmissions = uiState.atcTransmissions,
                activeTransmissionId = uiState.activeTransmissionId,
                activeRadioMode = uiState.activeRadioMode,
                loopSectorChatter = uiState.loopSectorChatter,
                audioRoutes = uiState.availableAudioRoutes,
                selectedAudioRouteId = uiState.selectedAudioRouteId,
                isWidePaneExpanded = isWideExpanded,
                onToggleWidePane = onToggleWide,
                onStartSimulatedAtc = { viewModel.startSimulatedAtc() },
                onStopSimulatedAtc = { viewModel.stopSimulatedAtc() },
                onToggleLoopChatter = { viewModel.toggleLoopSectorChatter(it) },
                onSelectAudioRoute = { viewModel.selectAudioOutputRoute(it) },
                onOpenLiveAtcMiniPlayer = { hub, url -> viewModel.openLiveAtcMiniPlayer(hub, url) },
                onSelectLiveAtcChannel = { viewModel.selectLiveAtcChannel(it) },
                onSetLiveAtcPaused = { viewModel.setLiveAtcPaused(it) },
                onToggleLiveAtcWebFrameDetails = { viewModel.toggleLiveAtcWebFrameDetails() },
                onCloseLiveAtcSession = { viewModel.closeLiveAtcMiniPlayer() },
                onLaunchLiveAtcExternal = triggerOpenLiveAtc,
                onStartLocalSdrStream = { hub -> viewModel.startLocalSdrStream(hub) },
                onStopLocalSdrStream = { close -> viewModel.stopLocalSdrStream(close) },
                aiConfig = uiState.aiConfig,
                aiTranscriberState = uiState.aiTranscriberState,
                aiCaptureAudioLevel = uiState.aiCaptureAudioLevel,
                aiRecordingElapsedSec = uiState.aiRecordingElapsedSec,
                aiInFlightCount = uiState.aiInFlightCount,
                aiTranscriberError = uiState.aiTranscriberError,
                aiLastActivityNote = uiState.aiLastActivityNote,
                liveAtcTranscripts = uiState.liveAtcTranscripts,
                activeTranscriptFilter = uiState.activeTranscriptFilter,
                onToggleTranscriptFilter = { viewModel.toggleTranscriptConversationFilter(it) },
                onClearTranscriptFilter = { viewModel.clearTranscriptConversationFilter() },
                onToggleAiTranscription = triggerToggleAiTranscription,
                onOpenAiSettings = { viewModel.setAiSettingsDialogOpen(true) },
                onClearLiveAtcTranscripts = { viewModel.clearLiveAtcTranscripts() },
                onSelectFlightFromGuide = { icao24 ->
                    viewModel.selectFlight(icao24)
                    if (switchToRadarOnGuideSelect) {
                        viewModel.selectTab(NavTab.RADAR)
                    }
                },
                highlightedRunwayAirportIcao = highlightedRwyAirportIcao,
                highlightedRunwayIdents = highlightedRwyIdents,
                onFocusAirportRunways = { viewModel.focusAirportRunwaysOnMap(it) },
                onFocusOnRadar = { viewModel.focusSelectedFlightOnMap() },
                onPrintBriefing = triggerPrint,
                onDeselectFlight = { viewModel.selectFlight(null) },
                onTextFocusChanged = { updateTextFocusSource("atc_console", it) }
            )
        }

    CompositionLocalProvider(LocalUiLanguage provides uiState.uiLanguage) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .focusRequester(rootWorkspaceFocusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when {
                        event.key == Key.F1 -> {
                            viewModel.setShortcutsDialogOpen(true)
                            true
                        }
                        event.key == Key.F5 -> {
                            viewModel.refreshFlights()
                            true
                        }
                        event.key == Key.F11 -> {
                            triggerToggleFullscreen()
                            true
                        }
                        !isTextInputFocused && !uiState.isShortcutsDialogOpen && event.key == Key.Escape &&
                            (uiState.selectedFlight != null || uiState.practicalBriefing != null) -> {
                            if (uiState.selectedFlight != null) {
                                viewModel.selectFlight(null)
                            } else {
                                viewModel.clearPreFlightBriefing()
                            }
                            true
                        }
                        !isTextInputFocused && (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.R -> {
                            viewModel.refreshFlights()
                            true
                        }
                        !isTextInputFocused && (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.F -> {
                            if (latestWindowWidthDp < 1360.dp) {
                                viewModel.selectTab(NavTab.FLIGHTS)
                            } else {
                                desktopShowLeftFlightsPane = true
                            }
                            pendingSearchFocus = true
                            runCatching { searchFocusRequester.requestFocus() }
                            true
                        }
                        else -> false
                    }
                }
        ) {
            val density = LocalDensity.current
            val widthDp = maxWidth
            val heightDp = maxHeight
            latestWindowWidthDp = widthDp

            val foldingFeature = remember(activeLayoutInfo) {
                activeLayoutInfo?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull()
            }

            val detectedPosture = remember(widthDp, foldingFeature) {
                detectFormFactorPosture(widthDp, foldingFeature)
            }

            Scaffold(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (detectedPosture == FormFactorPosture.PHONE_OR_FOLD_CLOSED) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.testTag("bottom_nav_bar")
                        ) {
                            NavTab.entries.forEach { tab ->
                                val tabLabel = tab.label(uiState.uiLanguage)
                                NavigationBarItem(
                                    selected = uiState.activeTab == tab,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = when (tab) {
                                                NavTab.RADAR -> Icons.Default.Public
                                                NavTab.FLIGHTS -> Icons.Default.Flight
                                                NavTab.RADIO -> Icons.Default.Radio
                                            },
                                            contentDescription = tabLabel
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tabLabel,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .testTag("nav_item_${tab.name}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    val desktopPaneCount = 1 +
                        (if (desktopShowLeftFlightsPane) 1 else 0) +
                        (if (desktopShowRightAtcPane) 1 else 0)
                    TopAdaptiveHeaderBar(
                        uiState = uiState,
                        detectedPosture = detectedPosture,
                        desktopOpenPaneCount = desktopPaneCount,
                        isCompactHeader = widthDp < 600.dp,
                        onToggleUiLanguage = { viewModel.toggleUiLanguage() },
                        onRefresh = { viewModel.refreshFlights() },
                        onToggleVectors = { viewModel.toggleShowAllFlightVectors() },
                        onOpenAiSettings = { viewModel.setAiSettingsDialogOpen(true) },
                        onOpenShortcuts = { viewModel.setShortcutsDialogOpen(true) },
                        onPrintBriefing = triggerPrint,
                        onExportJson = { exportLauncher.launch("flight_atc_snapshot.json") },
                        onImportJson = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        onOpenAdjacentWindow = triggerLaunchAdjacentWindow,
                        onToggleFullscreen = triggerToggleFullscreen
                    )

                    when (detectedPosture) {
                        FormFactorPosture.FOLDABLE_TABLETOP -> {
                            FoldableTabletopWorkspace(
                                heightDp = heightDp,
                                foldingFeature = foldingFeature,
                                density = density,
                                radarPaneContent = renderRadarCanvas,
                                atcConsoleContent = renderAtcConsole
                            )
                        }

                        FormFactorPosture.PHONE_OR_FOLD_CLOSED -> {
                            CompactPhoneWorkspace(
                                uiState = uiState,
                                onQuickSimPlayToggle = quickSimPlayToggle,
                                onSelectTab = { viewModel.selectTab(it) },
                                onDeselectFlight = { viewModel.selectFlight(null) },
                                radarPaneContent = renderRadarCanvas,
                                flightsPaneContent = renderFlightsPane,
                                atcConsoleContent = renderAtcConsole
                            )
                        }

                        FormFactorPosture.FOLDABLE_BOOK,
                        FormFactorPosture.FOLDABLE_OR_TABLET_DUAL -> {
                            DualPaneFoldableOrTabletWorkspace(
                                uiState = uiState,
                                detectedPosture = detectedPosture,
                                foldingFeature = foldingFeature,
                                mediumShowRightAtcPane = mediumShowRightAtcPane,
                                dualPanePrimaryFraction = dualPanePrimaryFraction,
                                onUpdateMediumShowRightAtcPane = { mediumShowRightAtcPane = it },
                                onUpdateDualPanePrimaryFraction = { dualPanePrimaryFraction = it },
                                onSelectTab = { viewModel.selectTab(it) },
                                onQuickSimPlayToggle = quickSimPlayToggle,
                                onDeselectFlight = { viewModel.selectFlight(null) },
                                radarPaneContent = renderRadarCanvas,
                                flightsPaneContent = renderFlightsPane,
                                atcConsoleContent = renderAtcConsole
                            )
                        }

                        FormFactorPosture.ANDROID_LAPTOP_DESKTOP -> {
                            val isRadarMaximized = !desktopShowLeftFlightsPane && !desktopShowRightAtcPane
                            DesktopThreePaneWorkspace(
                                uiState = uiState,
                                desktopShowLeftFlightsPane = desktopShowLeftFlightsPane,
                                desktopShowRightAtcPane = desktopShowRightAtcPane,
                                laptopLeftPaneDpFloat = laptopLeftPaneDpFloat,
                                laptopRightPaneDpFloat = laptopRightPaneDpFloat,
                                onToggleMaximizeRadar = {
                                    if (isRadarMaximized) {
                                        desktopShowLeftFlightsPane = desktopRestoreLeftAfterMaximize
                                        desktopShowRightAtcPane = desktopRestoreRightAfterMaximize
                                    } else {
                                        desktopRestoreLeftAfterMaximize = desktopShowLeftFlightsPane
                                        desktopRestoreRightAfterMaximize = desktopShowRightAtcPane
                                        desktopShowLeftFlightsPane = false
                                        desktopShowRightAtcPane = false
                                    }
                                },
                                onToggleLeftFlightsPane = { desktopShowLeftFlightsPane = !desktopShowLeftFlightsPane },
                                onToggleRightAtcPane = { desktopShowRightAtcPane = !desktopShowRightAtcPane },
                                onShowRightAtcPane = { desktopShowRightAtcPane = true },
                                onUpdateLeftPaneDp = { laptopLeftPaneDpFloat = it },
                                onUpdateRightPaneDp = { laptopRightPaneDpFloat = it },
                                onQuickSimPlayToggle = quickSimPlayToggle,
                                onDeselectFlight = { viewModel.selectFlight(null) },
                                radarPaneContent = renderRadarCanvas,
                                flightsPaneContent = renderFlightsPane,
                                atcConsoleContent = renderAtcConsole
                            )
                        }
                    }
                }
            }

            val isFlightsPaneMounted = when (detectedPosture) {
                FormFactorPosture.FOLDABLE_TABLETOP -> false
                FormFactorPosture.PHONE_OR_FOLD_CLOSED -> uiState.activeTab == NavTab.FLIGHTS
                FormFactorPosture.FOLDABLE_BOOK, FormFactorPosture.FOLDABLE_OR_TABLET_DUAL -> uiState.activeTab == NavTab.FLIGHTS
                FormFactorPosture.ANDROID_LAPTOP_DESKTOP -> desktopShowLeftFlightsPane
            }
            val isRightAtcPaneVisible = when (detectedPosture) {
                FormFactorPosture.FOLDABLE_TABLETOP -> true
                FormFactorPosture.PHONE_OR_FOLD_CLOSED -> uiState.activeTab == NavTab.RADIO
                FormFactorPosture.FOLDABLE_BOOK, FormFactorPosture.FOLDABLE_OR_TABLET_DUAL -> mediumShowRightAtcPane
                FormFactorPosture.ANDROID_LAPTOP_DESKTOP -> desktopShowRightAtcPane
            }
            LaunchedEffect(isFlightsPaneMounted) {
                if (!isFlightsPaneMounted) focusedInputSources.remove("flights_search")
            }
            LaunchedEffect(isRightAtcPaneVisible) {
                if (!isRightAtcPaneVisible) focusedInputSources.remove("atc_console")
            }
            val activeSession = uiState.liveAtcSession
            val rightPaneDisplayedIcao = if (uiState.selectedFlight != null) {
                uiState.facilityContext?.airport?.icao
            } else {
                activeSession?.airportIcao
            }
            val isInlineFrameMountedInRightPane = isRightAtcPaneVisible &&
                uiState.activeRadioMode != ActiveRadioMode.LOCAL_SDR_STREAM &&
                activeSession != null &&
                activeSession.airportIcao == rightPaneDisplayedIcao &&
                (activeSession.showWebFrameDetails ||
                    activeSession.playbackStatus == LiveAtcPlaybackStatus.VERIFICATION_REQUIRED ||
                    activeSession.playbackStatus == LiveAtcPlaybackStatus.ERROR)

            val hasRail = detectedPosture == FormFactorPosture.FOLDABLE_BOOK ||
                detectedPosture == FormFactorPosture.FOLDABLE_OR_TABLET_DUAL ||
                detectedPosture == FormFactorPosture.ANDROID_LAPTOP_DESKTOP
            val hasBottomNav = detectedPosture == FormFactorPosture.PHONE_OR_FOLD_CLOSED

            val preferLocalHiddenPill = uiState.localSdrSession != null &&
                (activeSession == null || uiState.activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM)

            LiveAtcRootKeepAliveAndHiddenPanePill(
                session = activeSession,
                controller = liveAtcWebController,
                isRightAtcPaneVisible = isRightAtcPaneVisible,
                isInlineWebFrameMountedInRightPane = isInlineFrameMountedInRightPane,
                onSetPaused = { viewModel.setLiveAtcPaused(it) },
                onDisconnect = { viewModel.closeLiveAtcMiniPlayer() },
                suppressHiddenPill = preferLocalHiddenPill,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        start = if (hasRail) 98.dp else 12.dp,
                        end = 16.dp,
                        bottom = if (hasBottomNav) 92.dp else 18.dp
                    )
            )

            if (preferLocalHiddenPill) {
                LocalSdrHiddenPanePill(
                    session = uiState.localSdrSession,
                    isRightAtcPaneVisible = isRightAtcPaneVisible,
                    onResume = { viewModel.startLocalSdrStream() },
                    onPause = { viewModel.stopLocalSdrStream(closeSession = false) },
                    onClose = { viewModel.stopLocalSdrStream(closeSession = true) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            start = if (hasRail) 98.dp else 12.dp,
                            end = 16.dp,
                            bottom = if (hasBottomNav) 92.dp else 18.dp
                        )
                )
            }

            if (uiState.isAiSettingsDialogOpen) {
                AiTranscriptionSettingsDialog(
                    currentConfig = uiState.aiConfig,
                    hasKeyForProvider = { viewModel.hasApiKeyForProvider(it) },
                    maskedKeyForProvider = { viewModel.maskedKeyForProvider(it) },
                    onSave = { prov, lang, newKey, newSchedKey, localSdrCfg ->
                        viewModel.saveAiTranscriptionSettings(prov, lang, newKey, newSchedKey, localSdrCfg)
                    },
                    onClearKey = { viewModel.clearAiApiKey(it) },
                    onClearScheduleKey = { viewModel.clearScheduleApiKey() },
                    onDismiss = { viewModel.setAiSettingsDialogOpen(false) },
                    onTextFocusChanged = { updateTextFocusSource("ai_dialog", it) }
                )
            }

            if (uiState.isShortcutsDialogOpen) {
                KeyboardShortcutsDialog(
                    onDismiss = { viewModel.setShortcutsDialogOpen(false) }
                )
            }
        }
    }
}
