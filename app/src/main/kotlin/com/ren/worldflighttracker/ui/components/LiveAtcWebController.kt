package com.ren.worldflighttracker.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.ren.worldflighttracker.domain.model.LiveAtcChannelOption
import com.ren.worldflighttracker.domain.model.LiveAtcMiniSession
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus
import java.util.Locale

/**
 * Persistent WebView controller for embedded `LiveATC.net` radio reception:
 * 1. Loads an airport's official `LiveATC.net` feed directory, extracts all active ATC channels
 *    (`Tower`, `Ground`, `Approach`, `Center`), and automatically selects + plays the channel
 *    communicating with the selected aircraft.
 * 2. Exposes direct native Play / Stop (`about:blank` guaranteed socket teardown on pause) and
 *    1-tap Channel Switch methods.
 * 3. Passively respects any human-verification screen without attempting to solve or bypass it,
 *    surfacing the inline WebView frame inside the right-pane card when user interaction is needed.
 */
class LiveAtcWebController(
    context: Context,
    private val onChannelsExtracted: (String, List<LiveAtcChannelOption>) -> LiveAtcChannelOption?,
    private val onVerificationRequired: () -> Unit,
    private val onPlaybackStatusChanged: (LiveAtcPlaybackStatus) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    var loadProgress by mutableIntStateOf(100)
        private set
    var currentLoadedUrl by mutableStateOf("about:blank")
        private set
    private var activeAirportIcao: String = ""
    private var shouldAutoPlayOnPlayerLoad: Boolean = true
    private var isUserPaused: Boolean = false
    private var navigationEpoch: Int = 0
    private var directoryExtractedForEpoch: Int = -1
    private var lastDirectoryUrl: String? = null
    private var lastTunedPlayerUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView? = runCatching {
        WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                userAgentString = userAgentString.replace("; wv", "")
            }
            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            }
            addJavascriptInterface(JsBridge(), "WftLiveAtcBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString() ?: return true
                    return if (isAllowedLiveAtcHttpsUri(target)) {
                        if (request.isForMainFrame) {
                            currentLoadedUrl = target
                        }
                        false
                    } else {
                        true
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val loaded = url.orEmpty()
                    if (loaded.isNotBlank()) {
                        currentLoadedUrl = loaded
                    }
                    if (view == null || loaded.isBlank() || loaded == "about:blank" || isUserPaused) return

                    val lower = loaded.lowercase(Locale.ROOT)
                    when {
                        lower.contains("/hlisten.php") || lower.contains("/flisten.php") -> {
                            injectHtml5PlayerHooks(view, autoPlay = shouldAutoPlayOnPlayerLoad && !isUserPaused)
                        }
                        lower.contains("liveatc.net") && directoryExtractedForEpoch != navigationEpoch -> {
                            extractAirportFeedsFromPage(view, activeAirportIcao, epochAtStart = navigationEpoch)
                        }
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadProgress = newProgress
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val parentWebView = view ?: return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val tempPopupView = WebView(parentWebView.context)
                    var destroyed = false
                    fun safeDestroyPopup() {
                        if (!destroyed) {
                            destroyed = true
                            mainHandler.post { runCatching { tempPopupView.destroy() } }
                        }
                    }
                    tempPopupView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                            val popupUrl = req?.url?.toString()
                            if (isAllowedLiveAtcHttpsUri(popupUrl) && popupUrl != null) {
                                currentLoadedUrl = popupUrl
                                parentWebView.loadUrl(popupUrl)
                            }
                            safeDestroyPopup()
                            return true
                        }
                    }
                    mainHandler.postDelayed({ safeDestroyPopup() }, 6_000L)
                    transport.webView = tempPopupView
                    resultMsg.sendToTarget()
                    return true
                }
            }
        }
    }.getOrNull()

    private inner class JsBridge {
        @JavascriptInterface
        fun onVerificationGate() {
            mainHandler.post {
                if (isUserPaused) return@post
                onVerificationRequired()
            }
        }

        @JavascriptInterface
        fun onFeedsJson(icao: String, epoch: Int, jsonStr: String) {
            mainHandler.post {
                if (epoch != navigationEpoch || !icao.equals(activeAirportIcao, ignoreCase = true)) {
                    return@post
                }
                directoryExtractedForEpoch = navigationEpoch
                val parsed = LiveAtcJsScripts.parseExtractedFeedsJson(icao, jsonStr)
                val chosen = onChannelsExtracted(icao, parsed)
                if (!isUserPaused && chosen != null) {
                    tuneToChannel(chosen, autoPlay = true)
                }
            }
        }

        @JavascriptInterface
        fun onFeedsJson(icao: String, jsonStr: String) {
            onFeedsJson(icao, navigationEpoch, jsonStr)
        }

        @JavascriptInterface
        fun onAudioState(state: String) {
            mainHandler.post {
                if (isUserPaused && !state.equals("PAUSED", ignoreCase = true)) return@post
                val mapped = when (state.uppercase(Locale.ROOT)) {
                    "PLAYING" -> LiveAtcPlaybackStatus.PLAYING
                    "BUFFERING" -> LiveAtcPlaybackStatus.BUFFERING
                    "PAUSED" -> LiveAtcPlaybackStatus.PAUSED
                    else -> LiveAtcPlaybackStatus.ERROR
                }
                onPlaybackStatusChanged(mapped)
            }
        }

        @JavascriptInterface
        fun onAutoPlayBlocked() {
            mainHandler.post {
                if (isUserPaused) return@post
                onPlaybackStatusChanged(LiveAtcPlaybackStatus.ERROR)
            }
        }
    }

    fun loadAirportDirectory(airportIcao: String, directoryUrl: String) {
        if (!isAllowedLiveAtcHttpsUri(directoryUrl)) {
            onPlaybackStatusChanged(LiveAtcPlaybackStatus.ERROR)
            return
        }
        navigationEpoch++
        directoryExtractedForEpoch = -1
        lastDirectoryUrl = directoryUrl
        lastTunedPlayerUrl = null
        isUserPaused = false
        activeAirportIcao = airportIcao.uppercase(Locale.ROOT)
        shouldAutoPlayOnPlayerLoad = true
        currentLoadedUrl = directoryUrl
        runCatching { webView?.loadUrl(directoryUrl) }
    }

    fun tuneToChannel(channel: LiveAtcChannelOption, autoPlay: Boolean = true) {
        isUserPaused = !autoPlay
        shouldAutoPlayOnPlayerLoad = autoPlay
        val directUrl = channel.playerUrl
        if (!directUrl.isNullOrBlank() && isAllowedLiveAtcHttpsUri(directUrl)) {
            lastTunedPlayerUrl = directUrl
            currentLoadedUrl = directUrl
            runCatching { webView?.loadUrl(directUrl) }
        }
    }

    fun setPlaybackPaused(paused: Boolean) {
        isUserPaused = paused
        shouldAutoPlayOnPlayerLoad = !paused
        if (paused) {
            // LiveATC's hlisten.php often creates off-DOM `new Audio(...)` or auto-reconnecting jPlayer sockets.
            // Navigating to `about:blank` tears down all audio sockets immediately (guaranteed silence)
            // while keeping discovered channel chips saved in Compose state for 1-tap resume.
            currentLoadedUrl = "about:blank"
            runCatching {
                webView?.evaluateJavascript(
                    "window.__wftPaused=true;document.querySelectorAll('audio,video').forEach(function(m){m.pause();m.src='';});",
                    null
                )
                webView?.stopLoading()
                webView?.loadUrl("about:blank")
            }
        } else {
            val resumeUrl = lastTunedPlayerUrl
            val dirUrl = lastDirectoryUrl
            if (currentLoadedUrl == "about:blank" || currentLoadedUrl.isBlank()) {
                if (!resumeUrl.isNullOrBlank() && isAllowedLiveAtcHttpsUri(resumeUrl)) {
                    currentLoadedUrl = resumeUrl
                    runCatching { webView?.loadUrl(resumeUrl) }
                } else if (!dirUrl.isNullOrBlank() && isAllowedLiveAtcHttpsUri(dirUrl)) {
                    directoryExtractedForEpoch = -1
                    currentLoadedUrl = dirUrl
                    runCatching { webView?.loadUrl(dirUrl) }
                }
            } else {
                val playJs = "window.__wftPaused=false;if(window.wftPlayLiveAtc){window.wftPlayLiveAtc();}else{document.querySelectorAll('audio').forEach(function(a){a.muted=false;a.play();});}"
                runCatching { webView?.evaluateJavascript(playJs, null) }
            }
        }
    }

    fun ensurePlayingIfUnpaused() {
        if (!isUserPaused && shouldAutoPlayOnPlayerLoad &&
            (currentLoadedUrl.contains("hlisten.php") || currentLoadedUrl.contains("flisten.php"))
        ) {
            setPlaybackPaused(false)
        }
    }

    fun stopAndReset() {
        navigationEpoch++
        directoryExtractedForEpoch = -1
        lastDirectoryUrl = null
        lastTunedPlayerUrl = null
        isUserPaused = true
        shouldAutoPlayOnPlayerLoad = false
        activeAirportIcao = ""
        currentLoadedUrl = "about:blank"
        runCatching {
            webView?.evaluateJavascript("window.__wftPaused=true;document.querySelectorAll('audio').forEach(function(a){a.pause();});", null)
            webView?.stopLoading()
            webView?.loadUrl("about:blank")
        }
    }

    fun destroy() {
        stopAndReset()
        mainHandler.removeCallbacksAndMessages(null)
        runCatching {
            (webView?.parent as? ViewGroup)?.removeView(webView)
            webView?.destroy()
        }
    }

    private fun extractAirportFeedsFromPage(
        view: WebView,
        expectedIcao: String,
        attempt: Int = 0,
        epochAtStart: Int = navigationEpoch
    ) {
        val safeIcao = expectedIcao.filter { it.isLetterOrDigit() }.take(8)
        val js = LiveAtcJsScripts.buildFeedExtractionJs(safeIcao, epochAtStart)
        runCatching {
            view.evaluateJavascript(js) { rawResult ->
                val res = rawResult?.trim('"').orEmpty()
                if (res == "NOT_READY" && attempt < 5 && !isUserPaused &&
                    epochAtStart == navigationEpoch && activeAirportIcao.equals(expectedIcao, ignoreCase = true)
                ) {
                    mainHandler.postDelayed({
                        if (!isUserPaused && epochAtStart == navigationEpoch) {
                            extractAirportFeedsFromPage(view, expectedIcao, attempt + 1, epochAtStart)
                        }
                    }, 900L)
                }
            }
        }
    }

    private fun injectHtml5PlayerHooks(view: WebView, autoPlay: Boolean) {
        val autoPlayLiteral = if (autoPlay) "true" else "false"
        val js = LiveAtcJsScripts.buildHtml5PlayerHookJs(autoPlayLiteral)
        runCatching { view.evaluateJavascript(js, null) }
    }
}

@Composable
fun rememberLiveAtcWebController(
    session: LiveAtcMiniSession?,
    onChannelsExtracted: (String, List<LiveAtcChannelOption>) -> LiveAtcChannelOption?,
    onVerificationRequired: () -> Unit,
    onPlaybackStatusChanged: (LiveAtcPlaybackStatus) -> Unit
): LiveAtcWebController {
    val context = LocalContext.current
    val latestOnChannels by rememberUpdatedState(onChannelsExtracted)
    val latestOnVerify by rememberUpdatedState(onVerificationRequired)
    val latestOnStatus by rememberUpdatedState(onPlaybackStatusChanged)

    val controller = remember(context) {
        LiveAtcWebController(
            context = context,
            onChannelsExtracted = { ic, chs -> latestOnChannels(ic, chs) },
            onVerificationRequired = { latestOnVerify() },
            onPlaybackStatusChanged = { st -> latestOnStatus(st) }
        )
    }

    LaunchedEffect(session?.airportIcao, session?.url, session?.reloadNonce) {
        if (session == null) {
            controller.stopAndReset()
        } else {
            controller.loadAirportDirectory(session.airportIcao, session.url)
            if (session.isPausedByUser) {
                controller.setPlaybackPaused(true)
            }
        }
    }

    LaunchedEffect(session?.isPausedByUser) {
        if (session != null && session.isPausedByUser) {
            controller.setPlaybackPaused(true)
        }
    }

    DisposableEffect(controller) {
        onDispose {
            controller.destroy()
        }
    }

    return controller
}

/**
 * Reparentable `FrameLayout` wrapper allowing a single [LiveAtcWebController.webView] instance
 * to move seamlessly between the 1dp root keep-alive host and the visible inline player box
 * without interrupting audio streaming.
 */
@Composable
internal fun ReparentableLiveAtcWebViewBox(
    controller: LiveAtcWebController,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            FrameLayout(ctx).apply {
                val wv = controller.webView
                if (wv != null) {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    addView(
                        wv,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    controller.ensurePlayingIfUnpaused()
                }
            }
        },
        update = { container ->
            val wv = controller.webView
            if (wv != null && wv.parent !== container) {
                (wv.parent as? ViewGroup)?.removeView(wv)
                container.addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                controller.ensurePlayingIfUnpaused()
            }
        },
        modifier = modifier
    )
}
