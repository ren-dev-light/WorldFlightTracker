package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.LiveAtcMiniSession
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * Right-pane embedded `REAL LIVE ATC` console section and root WebView keep-alive pill.
 *
 * - Embeds native Play/Stop controls, 1-tap channel switch chips, nearest-major-hub fallback,
 *   and an expandable inline player frame directly inside the right ATC pane without obscuring
 *   the radar canvas.
 * - Keeps the underlying WebView alive across adaptive pane toggles and phone tab navigation via
 *   [LiveAtcRootKeepAliveAndHiddenPanePill].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveAtcInPaneConsoleSection(
    airport: AirportHub,
    liveAtcUrl: String,
    recommendedHintJa: String,
    session: LiveAtcMiniSession?,
    controller: LiveAtcWebController?,
    selectedAircraftSwitchHeader: String? = null,
    onStartForAirport: (AirportHub, String) -> Unit,
    onSelectChannel: (String) -> Unit,
    onSetPaused: (Boolean) -> Unit,
    onToggleWebFrameDetails: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenExternalBrowser: (String) -> Unit
) {
    val lang = LocalUiLanguage.current
    val isThisAirportActive = session?.airportIcao == airport.icao

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_atc_in_pane_section")
    ) {
        // When another airport's radio is actively open, show the active stream & its channels FIRST
        // right beneath the active airport header & runway bar so the active radio context stays unified.
        if (session != null && !isThisAirportActive) {
            val sessionHub = session.airportHub ?: WorldAirportCatalog.findByIcao(session.airportIcao)
            val sessionAirportLabel = sessionHub?.displayNameWithCodes(lang) ?: session.airportIcao
            val isOtherNoFeed = session.playbackStatus == LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT
            val otherBannerText = when (session.playbackStatus) {
                LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT ->
                    tr(
                        "$sessionAirportLabel には現在オンラインの LiveATC 公開局がありません",
                        "No active public LiveATC feed at $sessionAirportLabel"
                    )
                LiveAtcPlaybackStatus.SCANNING_CHANNELS ->
                    tr(
                        "$sessionAirportLabel の公開チャンネルを確認中...",
                        "Checking public feeds for $sessionAirportLabel..."
                    )
                LiveAtcPlaybackStatus.PAUSED ->
                    tr(
                        "$sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"} を一時停止中",
                        "Paused $sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"}"
                    )
                LiveAtcPlaybackStatus.VERIFICATION_REQUIRED ->
                    tr(
                        "$sessionAirportLabel の初回アクセス確認待ち",
                        "One-time access check required for $sessionAirportLabel"
                    )
                LiveAtcPlaybackStatus.BUFFERING ->
                    tr(
                        "$sessionAirportLabel · ${session.activeChannelTitle ?: "ストリーム"} に接続中...",
                        "Connecting to $sessionAirportLabel · ${session.activeChannelTitle ?: "Stream"}..."
                    )
                LiveAtcPlaybackStatus.PLAYING ->
                    tr(
                        "現在 $sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"} を受信中",
                        "Streaming $sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"}"
                    )
                LiveAtcPlaybackStatus.ERROR, LiveAtcPlaybackStatus.IDLE ->
                    tr(
                        "$sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"} 待機中",
                        "$sessionAirportLabel · ${session.activeChannelTitle ?: "LiveATC"} on standby"
                    )
            }
            Surface(
                color = if (isOtherNoFeed) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isOtherNoFeed) Icons.Default.Radio else Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (isOtherNoFeed) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = otherBannerText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isOtherNoFeed) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                            ,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                controller?.stopAndReset()
                                onDisconnect()
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(
                                imageVector = if (isOtherNoFeed) Icons.Default.Close else Icons.Default.Stop,
                                contentDescription = tr("閉じる", "Close"),
                                tint = if (isOtherNoFeed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    val otherUpChannels = session.channels.filter { it.isUp }.take(6)
                    if (otherUpChannels.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            otherUpChannels.forEach { ch ->
                                FilterChip(
                                    selected = ch.id == session.activeChannelId,
                                    onClick = {
                                        onSelectChannel(ch.id)
                                        controller?.tuneToChannel(ch, autoPlay = true)
                                    },
                                    label = {
                                        val prefix = if (ch.isRecommended) "★ " else ""
                                        Text(
                                            text = "$prefix${ch.title}",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Target sector recommendation (grouped cleanly with the selected aircraft's switch header when on another airport)
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
            shape = RoundedCornerShape(8.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                if (session != null && !isThisAirportActive && !selectedAircraftSwitchHeader.isNullOrBlank()) {
                    Text(
                        text = selectedAircraftSwitchHeader,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Text(
                    text = recommendedHintJa,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = tr(
                        "※航空無線は管制官とパイロットが同じ周波数で交互に話すため、担当管制を再生すると両方の声が聞こえます。",
                        "Controllers and pilots share the same VHF frequency, so tuning this sector lets you hear both sides of the conversation."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                )
            }
        }

        // Primary Play / Stop Control right inside the right pane
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val isPlayingOrConnecting = isThisAirportActive && !session.isPausedByUser &&
                session.playbackStatus != LiveAtcPlaybackStatus.PAUSED &&
                session.playbackStatus != LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT

            if (isPlayingOrConnecting) {
                Button(
                    onClick = {
                        controller?.setPlaybackPaused(true)
                        onSetPaused(true)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 460.dp)
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 50.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("launch_live_atc_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    val chLabel = session.activeChannelTitle ?: airport.icao
                    Text(
                        text = when (session.playbackStatus) {
                            LiveAtcPlaybackStatus.SCANNING_CHANNELS ->
                                tr("自動選局中... (押すと停止)", "Auto-tuning... (Tap to stop)")
                            LiveAtcPlaybackStatus.BUFFERING ->
                                tr("接続中: $chLabel (■ 停止)", "Connecting: $chLabel (■ Stop)")
                            else ->
                                tr("ライブ無線を停止 ($chLabel)", "Stop Live ATC ($chLabel)")
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Button(
                    onClick = {
                        val activeCh = if (isThisAirportActive) {
                            session.channels.firstOrNull { it.id == session.activeChannelId }
                                ?: session.channels.firstOrNull { it.isUp }
                        } else {
                            null
                        }
                        if (isThisAirportActive && activeCh != null) {
                            onSetPaused(false)
                            controller?.tuneToChannel(activeCh, autoPlay = true)
                        } else {
                            onStartForAirport(airport, liveAtcUrl)
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 460.dp)
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 50.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("launch_live_atc_button")
                ) {
                    Icon(
                        imageVector = if (isThisAirportActive) Icons.Default.PlayArrow else Icons.Default.Radio,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            isThisAirportActive && session.activeChannelTitle != null ->
                                tr(
                                    "ライブ無線を再生 (${session.activeChannelTitle})",
                                    "Play Live ATC (${session.activeChannelTitle})"
                                )
                            session != null && !isThisAirportActive ->
                                tr(
                                    "${airport.icao} の担当管制に切り替えて再生",
                                    "Switch & Play ${airport.icao} Live ATC"
                                )
                            else ->
                                tr(
                                    "担当管制のライブ無線を再生 (${airport.icao})",
                                    "Play Live ATC Stream (${airport.icao})"
                                )
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isThisAirportActive) {
                IconButton(
                    onClick = {
                        controller?.stopAndReset()
                        onDisconnect()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("live_atc_mini_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr("LiveATC接続を閉じる", "Close LiveATC session")
                    )
                }
            }
        }

        // Active session details: status bar, 1-tap channel chips, and optional inline WebView frame
        if (isThisAirportActive) {
            if (session.playbackStatus == LiveAtcPlaybackStatus.SCANNING_CHANNELS ||
                session.playbackStatus == LiveAtcPlaybackStatus.BUFFERING ||
                (controller != null && controller.loadProgress in 1..99)
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
            }

            Text(
                text = when (session.playbackStatus) {
                    LiveAtcPlaybackStatus.SCANNING_CHANNELS ->
                        tr(
                            "${airport.icao} の公開チャンネル一覧から、この航空機の担当周波数を自動選局しています...",
                            "Scanning ${airport.icao} public feeds to auto-select this aircraft's active sector..."
                        )
                    LiveAtcPlaybackStatus.BUFFERING ->
                        tr(
                            "選局完了: ${session.activeChannelTitle ?: airport.icao} の音声ストリームに接続中...",
                            "Tuned: Connecting to ${session.activeChannelTitle ?: airport.icao} audio stream..."
                        )
                    LiveAtcPlaybackStatus.PLAYING ->
                        tr(
                            "受信中: ${session.activeChannelTitle ?: airport.icao} (LiveATC.net 公式ストリーム)",
                            "Streaming: ${session.activeChannelTitle ?: airport.icao} (Official LiveATC.net feed)"
                        )
                    LiveAtcPlaybackStatus.PAUSED ->
                        tr(
                            "一時停止中: ${session.activeChannelTitle ?: airport.icao}",
                            "Paused: ${session.activeChannelTitle ?: airport.icao}"
                        )
                    LiveAtcPlaybackStatus.VERIFICATION_REQUIRED ->
                        tr(
                            "初回アクセス確認が表示されています。すぐ下の枠内でチェックを押すと自動で選局・再生されます。",
                            "One-time access check shown below. Complete it in the box below to auto-tune and play."
                        )
                    LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT ->
                        tr(
                            "この空港 (${airport.icao}) には現在オンラインの LiveATC 受信局がありません。",
                            "No online LiveATC receiver feeds are currently available at ${airport.icao}."
                        )
                    LiveAtcPlaybackStatus.ERROR, LiveAtcPlaybackStatus.IDLE ->
                        tr(
                            "待機中: チャンネルボタンを押すか「プレーヤー画面を表示」から直接再生できます。",
                            "Standby: Tap a channel chip below or open the official player frame."
                        )
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (session.playbackStatus == LiveAtcPlaybackStatus.PLAYING) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = if (session.playbackStatus == LiveAtcPlaybackStatus.PLAYING) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                }
            )

            // 1-tap fallback to nearest major LiveATC hub if this airport has 0 active feeds
            if (session.playbackStatus == LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT) {
                val fallbackHub = remember(airport.icao) {
                    WorldAirportCatalog.findNearestMajorLiveAtcHub(
                        lat = airport.latitude,
                        lon = airport.longitude,
                        excludeIcao = airport.icao
                    )
                }
                if (fallbackHub != null && fallbackHub.first.liveAtcUrl != null) {
                    OutlinedButton(
                        onClick = { onStartForAirport(fallbackHub.first, fallbackHub.first.liveAtcUrl!!) },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(Icons.Default.Radio, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = tr(
                                "最寄り広域拠点 ${fallbackHub.first.icao} (${"%.0f".format(fallbackHub.second)} NM) の無線を聴く",
                                "Listen to nearest major hub ${fallbackHub.first.icao} (${"%.0f".format(fallbackHub.second)} NM)"
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 1-tap ATC channel switch chips
            val upChannels = remember(session.channels) {
                session.channels.filter { it.isUp }.take(8)
            }
            if (upChannels.isNotEmpty()) {
                Text(
                    text = tr(
                        "管制チャンネル切替（タップで即選局）:",
                        "Switch ATC Channel (1-tap tune):"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_atc_channel_chips_row")
                ) {
                    upChannels.forEach { ch ->
                        val isSelected = ch.id == session.activeChannelId
                        val prefix = if (ch.isRecommended) "★ " else ""
                        val listenerSuffix = if (ch.listeners > 0) " (${ch.listeners})" else ""
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                onSelectChannel(ch.id)
                                controller?.tuneToChannel(ch, autoPlay = true)
                            },
                            label = {
                                Text(
                                    text = "$prefix${ch.title}$listenerSuffix",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("live_atc_chip_${ch.id}")
                        )
                    }
                }
            }

            val showInlineFrame = session.showWebFrameDetails ||
                session.playbackStatus == LiveAtcPlaybackStatus.VERIFICATION_REQUIRED ||
                session.playbackStatus == LiveAtcPlaybackStatus.ERROR

            if (showInlineFrame && controller != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (session.playbackStatus == LiveAtcPlaybackStatus.VERIFICATION_REQUIRED) 228.dp else 138.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("live_atc_inline_webview_frame")
                ) {
                    ReparentableLiveAtcWebViewBox(
                        controller = controller,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onToggleWebFrameDetails,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("live_atc_toggle_frame_button")
                ) {
                    Icon(
                        imageVector = if (session.showWebFrameDetails) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (session.showWebFrameDetails) {
                            tr("公式画面を畳む", "Hide Official Player")
                        } else {
                            tr("公式プレーヤー枠を表示", "Show Official Player")
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        val targetUrl = controller?.currentLoadedUrl?.takeIf { it != "about:blank" } ?: liveAtcUrl
                        onOpenExternalBrowser(targetUrl)
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("launch_live_atc_split_browser_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = tr("ブラウザで開く", "Open in Browser"),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

/**
 * Root keep-alive host for the LiveATC WebView:
 * - Keeps the Chromium WebView attached in a 1dp invisible anchor whenever the inline preview frame
 *   isn't expanded inside the right pane, guaranteeing uninterrupted live ATC audio across pane toggles,
 *   aircraft switches, and phone tab navigation.
 * - Shows a compact 1-line Play/Stop pill ONLY when the right ATC pane is hidden (`!isRightAtcPaneVisible`).
 */
@Composable
fun LiveAtcRootKeepAliveAndHiddenPanePill(
    session: LiveAtcMiniSession?,
    controller: LiveAtcWebController,
    isRightAtcPaneVisible: Boolean,
    isInlineWebFrameMountedInRightPane: Boolean,
    onSetPaused: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    suppressHiddenPill: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (session != null && !isInlineWebFrameMountedInRightPane) {
        Box(modifier = Modifier.size(1.dp).alpha(0.01f)) {
            ReparentableLiveAtcWebViewBox(
                controller = controller,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (!suppressHiddenPill &&
        session != null &&
        !isRightAtcPaneVisible &&
        session.playbackStatus != LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = CircleShape,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier = modifier.testTag("live_atc_hidden_pane_pill")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "LIVE ATC: ${session.activeChannelTitle ?: session.airportIcao}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        val nextPaused = !session.isPausedByUser
                        onSetPaused(nextPaused)
                        if (nextPaused) {
                            controller.setPlaybackPaused(true)
                        } else {
                            val activeCh = session.channels.firstOrNull { it.id == session.activeChannelId }
                                ?: session.channels.firstOrNull { it.isUp }
                            if (activeCh != null) {
                                controller.tuneToChannel(activeCh, autoPlay = true)
                            } else {
                                controller.setPlaybackPaused(false)
                            }
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = if (session.isPausedByUser) Icons.Default.PlayArrow else Icons.Default.Stop,
                        contentDescription = if (session.isPausedByUser) {
                            tr("再開", "Resume")
                        } else {
                            tr("一時停止", "Pause")
                        },
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                IconButton(
                    onClick = {
                        controller.stopAndReset()
                        onDisconnect()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr("LiveATCを閉じる", "Close LiveATC"),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}
