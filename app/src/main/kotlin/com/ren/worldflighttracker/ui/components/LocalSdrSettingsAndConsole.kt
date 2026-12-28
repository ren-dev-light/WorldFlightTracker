package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.LocalSdrAdsbClient
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.LocalSdrConfig
import com.ren.worldflighttracker.domain.model.LocalSdrPlaybackStatus
import com.ren.worldflighttracker.domain.model.LocalSdrRadioSession
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * Collapsible experimental settings section in [AiTranscriptionSettingsDialog] for linking a user's
 * home Wi-Fi / LAN Raspberry Pi or PC SDR receiver (`readsb` / `dump1090` ADS-B JSON and/or
 * `RTLSDR-Airband` Icecast audio stream).
 *
 * Kept collapsed by default when unconfigured so standard users experience zero visual clutter.
 */
@Composable
fun LocalSdrExperimentalSettingsSection(
    enabled: Boolean,
    adsbJsonUrl: String,
    airbandStreamUrl: String,
    airbandAirportIcao: String,
    onEnabledChanged: (Boolean) -> Unit,
    onAdsbJsonUrlChanged: (String) -> Unit,
    onAirbandStreamUrlChanged: (String) -> Unit,
    onAirbandAirportIcaoChanged: (String) -> Unit,
    onTextFocusChanged: (Boolean) -> Unit
) {
    var expanded by rememberSaveable {
        mutableStateOf(enabled || adsbJsonUrl.isNotBlank() || airbandStreamUrl.isNotBlank())
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local_sdr_settings_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { expanded = !expanded }
                    .defaultMinSize(minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("local_sdr_expand_header")
            ) {
                Icon(
                    imageVector = Icons.Default.Router,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr(
                            "5. ローカルSDR受信機連携 — Experimental",
                            "5. Local SDR Receiver — Experimental"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (enabled && (adsbJsonUrl.isNotBlank() || airbandStreamUrl.isNotBlank())) {
                            tr("有効 (Raspberry Pi / RTL-SDR LAN連携)", "Enabled (Raspberry Pi / RTL-SDR LAN)")
                        } else {
                            tr(
                                "Raspberry Pi / PC (dump1090・RTLSDR-Airband) の自前受信URL統合 (任意)",
                                "Optional Raspberry Pi / PC (dump1090 & RTLSDR-Airband) LAN URLs"
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) tr("折りたたむ", "Collapse") else tr("開く", "Expand")
                )
            }

            if (expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)
                ) {
                    Text(
                        text = tr(
                            "自宅Wi-Fi上の Raspberry Pi や PC で受信している ADS-B 機体データ (aircraft.json) と VHF 航空無線ストリーム (Icecast MP3/OGG等) を統合します。どちらか片方だけの入力でも動作します（実験的機能）。",
                            "Integrates ADS-B aircraft JSON (readsb / dump1090) and VHF airband audio streams (Icecast MP3/OGG) from a Raspberry Pi or PC on your home Wi-Fi/LAN. Either or both URLs may be set (Experimental)."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(
                                "ローカルSDR連携を有効にする",
                                "Enable Local SDR Integration"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = enabled,
                            onCheckedChange = onEnabledChanged,
                            modifier = Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("local_sdr_enable_switch")
                        )
                    }

                    OutlinedTextField(
                        value = adsbJsonUrl,
                        onValueChange = onAdsbJsonUrlChanged,
                        singleLine = true,
                        label = {
                            Text(
                                tr(
                                    "ローカル機体データ URL (aircraft.json · 任意)",
                                    "Local ADS-B JSON URL (aircraft.json · optional)"
                                )
                            )
                        },
                        placeholder = {
                            Text("http://raspberrypi.local:8080/data/aircraft.json")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { onTextFocusChanged(it.isFocused) }
                            .testTag("local_sdr_adsb_url_input")
                    )

                    OutlinedTextField(
                        value = airbandStreamUrl,
                        onValueChange = onAirbandStreamUrlChanged,
                        singleLine = true,
                        label = {
                            Text(
                                tr(
                                    "ローカル航空無線ストリーム URL (MP3/OGG · 任意)",
                                    "Local Airband Audio URL (MP3/OGG · optional)"
                                )
                            )
                        },
                        placeholder = {
                            Text("http://raspberrypi.local:8000/airband.mp3")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { onTextFocusChanged(it.isFocused) }
                            .testTag("local_sdr_airband_url_input")
                    )

                    OutlinedTextField(
                        value = airbandAirportIcao,
                        onValueChange = { raw ->
                            onAirbandAirportIcaoChanged(raw.filter { it.isLetterOrDigit() }.take(4))
                        },
                        singleLine = true,
                        label = {
                            Text(
                                tr(
                                    "無線対象空港の ICAO コード (例: RJTT · 空欄なら表示中の空港)",
                                    "Radio Airport ICAO (e.g. RJTT · blank uses viewed airport)"
                                )
                            )
                        },
                        placeholder = {
                            Text("RJTT")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { onTextFocusChanged(it.isFocused) }
                            .testTag("local_sdr_airport_icao_input")
                    )

                    val hasCleartextNumericIp = LocalSdrAdsbClient.usesBlockedCleartextNumericIp(adsbJsonUrl) ||
                        LocalSdrAdsbClient.usesBlockedCleartextNumericIp(airbandStreamUrl)
                    if (hasCleartextNumericIp) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("local_sdr_numeric_ip_warning")
                        ) {
                            Text(
                                text = tr(
                                    "注意: Androidのセキュリティ仕様により平文 http:// の数値IPはブロックされます。ラズパイ/PCの .local ホスト名 (例: http://raspberrypi.local:8080/...) または https:// (Tailscale等) を指定してください。",
                                    "Note: Android blocks cleartext http:// numeric IPs for security. Use your Pi/PC's .local hostname (e.g. http://raspberrypi.local:8080/...) or https:// (e.g. Tailscale)."
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Source selector chips rendered inside the `REAL LIVE ATC` card ONLY when an airport has both
 * public `LiveATC.net` feeds and a user-configured `Local SDR` airband stream, allowing 1-tap
 * switching without duplicating cards or overlapping audio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RealAtcSourceSwitcherChips(
    isLocalSdrSelected: Boolean,
    onSelectLiveAtcSource: () -> Unit,
    onSelectLocalSdrSource: () -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("real_atc_source_switcher")
    ) {
        FilterChip(
            selected = !isLocalSdrSelected,
            onClick = onSelectLiveAtcSource,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Public,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            label = {
                Text(
                    text = tr("LiveATC ネット配信", "LiveATC.net Feed"),
                    style = MaterialTheme.typography.labelMedium
                )
            },
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag("real_atc_source_chip_liveatc")
        )
        FilterChip(
            selected = isLocalSdrSelected,
            onClick = onSelectLocalSdrSource,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Router,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            label = {
                Text(
                    text = tr("ローカルSDR無線 (Experimental)", "Local SDR Radio (Experimental)"),
                    style = MaterialTheme.typography.labelMedium
                )
            },
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag("real_atc_source_chip_localsdr")
        )
    }
}

/**
 * In-pane playback controls for the user's configured local SDR VHF airband stream, mounted
 * inside the `REAL LIVE ATC` card directly above the shared [LiveAtcAiTranscriptionSection].
 */
@Composable
fun LocalSdrInPaneConsoleSection(
    localSdrConfig: LocalSdrConfig,
    session: LocalSdrRadioSession?,
    fallbackAirport: AirportHub?,
    onStartStream: (AirportHub?) -> Unit,
    onStopStream: (Boolean) -> Unit
) {
    val lang = LocalUiLanguage.current
    val status = session?.status ?: LocalSdrPlaybackStatus.IDLE
    val isActiveStreaming = status == LocalSdrPlaybackStatus.CONNECTING ||
        status == LocalSdrPlaybackStatus.PLAYING

    val targetLabel = session?.airportDisplayName?.takeIf { it.isNotBlank() }
        ?: localSdrConfig.normalizedAirportIcao.takeIf { it.isNotBlank() }
        ?: fallbackAirport?.displayNameWithCodes(lang)
        ?: "Local SDR"

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local_sdr_in_pane_section")
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
            shape = RoundedCornerShape(8.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text(
                    text = tr(
                        "ローカルSDR自前受信 (Experimental): $targetLabel",
                        "Local SDR Receiver (Experimental): $targetLabel"
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = localSdrConfig.airbandStreamUrl.trim(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (status == LocalSdrPlaybackStatus.CONNECTING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = {
                    if (isActiveStreaming) {
                        onStopStream(false)
                    } else {
                        onStartStream(fallbackAirport)
                    }
                },
                colors = if (isActiveStreaming) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                shape = CircleShape,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("local_sdr_play_stop_button")
            ) {
                Icon(
                    imageVector = if (isActiveStreaming) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = null
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isActiveStreaming) {
                        tr("■ ローカルSDR無線を停止", "■ Stop Local SDR Radio")
                    } else {
                        tr("▶ ローカルSDR無線を再生", "▶ Play Local SDR Radio")
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (session != null) {
                IconButton(
                    onClick = { onStopStream(true) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("local_sdr_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr("ローカルSDRセッションを閉じる", "Close Local SDR session")
                    )
                }
            }
        }

        if (session != null) {
            val statusColor = if (status == LocalSdrPlaybackStatus.ERROR) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val detailSuffix = session.errorDetail?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            Text(
                text = "${status.badgeLabel(lang)}$detailSuffix",
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                modifier = Modifier.testTag("local_sdr_status_label")
            )
        }
    }
}

/**
 * Compact floating control pill shown when the right ATC pane is hidden while a local SDR
 * airband stream session is active.
 */
@Composable
fun LocalSdrHiddenPanePill(
    session: LocalSdrRadioSession?,
    isRightAtcPaneVisible: Boolean,
    onResume: () -> Unit,
    onPause: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (session == null || isRightAtcPaneVisible) return
    val isPlaying = session.status == LocalSdrPlaybackStatus.CONNECTING ||
        session.status == LocalSdrPlaybackStatus.PLAYING

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = CircleShape,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = modifier.testTag("local_sdr_hidden_pane_pill")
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
                text = "LOCAL SDR: ${session.airportIcao.ifBlank { "VHF" }}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = { if (isPlaying) onPause() else onResume() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) tr("停止", "Stop") else tr("再開", "Resume"),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = tr("ローカルSDRを閉じる", "Close Local SDR"),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}
