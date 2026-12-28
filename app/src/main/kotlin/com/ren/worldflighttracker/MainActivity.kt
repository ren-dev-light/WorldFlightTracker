package com.ren.worldflighttracker

import android.app.assist.AssistContent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.net.toUri
import androidx.core.util.Consumer
import androidx.lifecycle.ViewModelProvider
import com.ren.worldflighttracker.audio.AndroidLocalSdrAudioPlayer
import com.ren.worldflighttracker.audio.AndroidVhfAtcAudioEngine
import com.ren.worldflighttracker.data.AndroidKeystoreAiSettingsStore
import com.ren.worldflighttracker.data.AndroidNetworkMonitor
import com.ren.worldflighttracker.data.LiveAdsbFlightRepository
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.FlightTrackerViewModel
import com.ren.worldflighttracker.ui.components.isAllowedLiveAtcHttpsUri
import com.ren.worldflighttracker.ui.theme.WorldFlightTrackerTheme
import com.ren.worldflighttracker.ui.tr

/**
 * Primary Android entry activity for **WorldFlightTracker**.
 *
 * Wires the singleton [LiveAdsbFlightRepository], [AndroidVhfAtcAudioEngine], [AndroidNetworkMonitor],
 * and [AndroidKeystoreAiSettingsStore] into [FlightTrackerViewModel], handles `?callsign=` deep links,
 * exposes system keyboard shortcut hints, and renders [WorldFlightTrackerApp].
 */
class MainActivity : ComponentActivity() {

    private lateinit var viewModel: FlightTrackerViewModel
    private var newIntentListener: Consumer<Intent>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        super.onCreate(savedInstanceState)

        val appCtx = applicationContext
        val factory = FlightTrackerViewModel.Factory.lazy(
            repository = LiveAdsbFlightRepository.getSharedInstance(appCtx),
            audioEngineProvider = { AndroidVhfAtcAudioEngine(appCtx) },
            networkMonitorProvider = { AndroidNetworkMonitor(appCtx) },
            aiSettingsStoreProvider = { AndroidKeystoreAiSettingsStore(appCtx) },
            localSdrPlayerProvider = { AndroidLocalSdrAudioPlayer() }
        )
        viewModel = ViewModelProvider(this, factory)[FlightTrackerViewModel::class.java]

        if (savedInstanceState == null) {
            viewModel.refreshFlights()
            handleIncomingIntent(intent)
        }
        viewModel.setAutoRefreshEnabled(true)

        val listener = Consumer<Intent> { incoming ->
            handleIncomingIntent(incoming)
        }
        newIntentListener = listener
        addOnNewIntentListener(listener)

        setContent {
            WorldFlightTrackerTheme {
                WorldFlightTrackerApp(viewModel = viewModel)
            }
        }
    }

    override fun onDestroy() {
        newIntentListener?.let { removeOnNewIntentListener(it) }
        newIntentListener = null
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val queryCallsign = intent.data?.getQueryParameter("callsign")
            if (!queryCallsign.isNullOrBlank()) {
                viewModel.updateSearchQuery(queryCallsign)
            }
        }
    }

    override fun onProvideKeyboardShortcuts(
        data: MutableList<KeyboardShortcutGroup>?,
        menu: Menu?,
        deviceId: Int
    ) {
        val lang = if (::viewModel.isInitialized) viewModel.uiState.value.uiLanguage else UiLanguage.JA
        val group = KeyboardShortcutGroup(
            tr(lang, "WorldFlightTracker レーダー操作", "WorldFlightTracker Radar Controls"),
            listOf(
                KeyboardShortcutInfo(tr(lang, "ショートカット一覧を表示", "Show keyboard shortcuts"), KeyEvent.KEYCODE_F1, 0),
                KeyboardShortcutInfo(tr(lang, "ライブフライトを再取得", "Refresh live flights"), KeyEvent.KEYCODE_F5, 0),
                KeyboardShortcutInfo(tr(lang, "便名検索にフォーカス", "Focus flight search"), KeyEvent.KEYCODE_F, KeyEvent.META_CTRL_ON),
                KeyboardShortcutInfo(tr(lang, "フルスクリーン切替", "Toggle fullscreen"), KeyEvent.KEYCODE_F11, 0)
            )
        )
        data?.add(group)
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    override fun onProvideAssistContent(outContent: AssistContent?) {
        super.onProvideAssistContent(outContent)
        if (!::viewModel.isInitialized) return
        val sel = viewModel.uiState.value.selectedFlight
        val fac = viewModel.uiState.value.facilityContext
        if (fac?.liveAtcUrl != null && isAllowedLiveAtcHttpsUri(fac.liveAtcUrl)) {
            outContent?.webUri = fac.liveAtcUrl.toUri()
        } else if (sel != null) {
            val escapedCallsign = sel.displayCallsign
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
            outContent?.structuredData = """{"@type":"Flight","flightNumber":"$escapedCallsign"}"""
        }
    }
}

/**
 * Secondary multi-window monitor activity launched side-by-side on Android Laptop or Foldable split-screen.
 */
class FlightMonitorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val initialIcao24 = intent?.getStringExtra(EXTRA_ICAO24).orEmpty()
        val initialCallsign = intent?.getStringExtra(EXTRA_CALLSIGN).orEmpty()
        val appCtx = applicationContext
        val factory = FlightTrackerViewModel.Factory.lazy(
            repository = LiveAdsbFlightRepository.getSharedInstance(appCtx),
            audioEngineProvider = { AndroidVhfAtcAudioEngine(appCtx) },
            networkMonitorProvider = { AndroidNetworkMonitor(appCtx) },
            aiSettingsStoreProvider = { AndroidKeystoreAiSettingsStore(appCtx) },
            localSdrPlayerProvider = { AndroidLocalSdrAudioPlayer() }
        )
        val vm = ViewModelProvider(this, factory)[FlightTrackerViewModel::class.java]
        if (savedInstanceState == null) {
            if (initialIcao24.isNotBlank()) {
                vm.selectFlight(initialIcao24)
            } else if (initialCallsign.isNotBlank()) {
                vm.updateSearchQuery(initialCallsign)
            }
            vm.refreshFlights()
        }
        vm.setAutoRefreshEnabled(true)

        setContent {
            WorldFlightTrackerTheme {
                WorldFlightTrackerApp(viewModel = vm)
            }
        }
    }

    companion object {
        const val EXTRA_CALLSIGN = "extra_callsign"
        const val EXTRA_ICAO24 = "extra_icao24"
    }
}
