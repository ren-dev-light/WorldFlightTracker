package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.AiTranscriptionConfig
import com.ren.worldflighttracker.data.LiveAtcConversationThreader
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.model.AiTranscriberState
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.TranscriptThreadFilter
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr
import java.util.Locale

/**
 * In-pane LiveATC Real-Time AI Transcription & Translation Console Card:
 * - Sits directly inside the right-pane `REAL LIVE ATC` section.
 * - Uses a strictly fixed `68.dp` telemetry status box (`ai_fixed_status_telemetry_box`) and
 *   `48.dp` thread header row so squelch transitions and AI completions cause `0.0 px` vertical jitter.
 * - Supports 1-tap Option-A single-aircraft conversation thread filtering and 1-tap radar aircraft focus.
 */
@Composable
fun LiveAtcAiTranscriptionSection(
    aiConfig: AiTranscriptionConfig,
    transcriberState: AiTranscriberState,
    audioLevel: Float,
    recordingElapsedSec: Float = 0f,
    inFlightAiCount: Int = 0,
    errorMessage: String?,
    lastActivityNote: String? = null,
    transcripts: List<LiveAtcTranscriptEntry>,
    activeThreadFilter: TranscriptThreadFilter? = null,
    activeRadioAirport: AirportHub? = null,
    helicopterIcao24s: Set<String> = emptySet(),
    onToggleTranscriptThread: (LiveAtcTranscriptEntry) -> Unit = {},
    onClearTranscriptThread: () -> Unit = {},
    onToggleTranscription: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onClearTranscripts: () -> Unit,
    onSelectFlightOnRadar: (String) -> Unit
) {
    val uiLang = LocalUiLanguage.current
    val isRunning = transcriberState == AiTranscriberState.LISTENING_SQUELCH ||
        transcriberState == AiTranscriberState.CAPTURING_VOICE ||
        transcriberState == AiTranscriberState.TRANSCRIBING_AI

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isRunning) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_atc_ai_transcription_section")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("AI リアルタイム文字起こし＆翻訳", "AI Real-Time Transcription & Translation"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${aiConfig.provider.name} · ${aiConfig.targetLanguage.displayLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val headerAirport = activeRadioAirport
                        ?: transcripts.firstOrNull()?.airportIcao?.let { WorldAirportCatalog.findByIcao(it) }
                    if (headerAirport != null) {
                        Text(
                            text = tr(
                                "対象無線: ${headerAirport.displayNameWithCodes(uiLang)}",
                                "Radio Airport: ${headerAirport.displayNameWithCodes(uiLang)}"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("ai_transcription_target_airport_label")
                        )
                    }
                }
                IconButton(
                    onClick = onOpenAiSettings,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("open_ai_settings_inline_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = tr("AI APIキーと言語を設定", "Configure AI API key & language")
                    )
                }
            }

            if (!aiConfig.hasApiKeyForSelectedProvider) {
                OutlinedButton(
                    onClick = onOpenAiSettings,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("setup_ai_api_key_cta_button")
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("APIキーを設定して文字起こしを有効化", "Configure API Key to Enable Transcription"))
                }
            } else {
                if (isRunning) {
                    Button(
                        onClick = onToggleTranscription,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("toggle_ai_transcription_button")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("AI文字起こしを停止", "Stop AI Transcription"))
                    }
                } else {
                    FilledTonalButton(
                        onClick = onToggleTranscription,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("toggle_ai_transcription_button")
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("リアルタイムAI文字起こしを開始", "Start Live AI Transcription"))
                    }
                }
            }

            if (isRunning || inFlightAiCount > 0) {
                val isCapturingNow = transcriberState == AiTranscriberState.CAPTURING_VOICE
                val elapsedStr = String.format(Locale.US, "%.1f", recordingElapsedSec)
                val recorderStatusText = if (isCapturingNow) {
                    tr("🎙 録音中 (${elapsedStr}s / 4.5s)", "🎙 Capturing (${elapsedStr}s / 4.5s)")
                } else {
                    tr("📻 無線待機中 (自動録音)", "📻 Squelch Standby (Auto-Capture)")
                }
                val aiEngineBadgeText = if (inFlightAiCount > 0) {
                    tr("⚡ AI変換中 (${inFlightAiCount}件)", "⚡ AI Translating ($inFlightAiCount)")
                } else {
                    tr("✓ AI待機中", "✓ AI Ready")
                }
                val (bottomLineText, bottomLineColor) = when {
                    !errorMessage.isNullOrBlank() -> errorMessage to MaterialTheme.colorScheme.error
                    !lastActivityNote.isNullOrBlank() -> lastActivityNote to MaterialTheme.colorScheme.secondary
                    else -> tr(
                        "交信が入ると自動で文字起こし・翻訳を開始します",
                        "Automatically transcribes & translates incoming ATC transmissions"
                    ) to MaterialTheme.colorScheme.onSurfaceVariant
                }

                // Strictly fixed-height (68.dp) status telemetry box preventing vertical jitter
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .testTag("ai_fixed_status_telemetry_box")
                ) {
                    Column(
                        verticalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = recorderStatusText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCapturingNow) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = aiEngineBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (inFlightAiCount > 0) FontWeight.Bold else FontWeight.Medium,
                                color = if (inFlightAiCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("ai_parallel_translating_badge")
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        ) {
                            val safeAudioLevel = if (audioLevel.isFinite()) audioLevel.coerceIn(0.03f, 1f) else 0.03f
                            LinearProgressIndicator(
                                progress = { safeAudioLevel },
                                modifier = Modifier.weight(1f).height(4.dp)
                            )
                            if (inFlightAiCount > 0) {
                                LinearProgressIndicator(
                                    modifier = Modifier.weight(1f).height(4.dp)
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { 0f },
                                    modifier = Modifier.weight(1f).height(4.dp)
                                )
                            }
                        }

                        Text(
                            text = bottomLineText,
                            style = MaterialTheme.typography.labelSmall,
                            color = bottomLineColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_last_activity_note")
                        )
                    }
                }
            } else if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isRunning && transcripts.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_transcript_empty_preview_box")
                ) {
                    Text(
                        text = tr(
                            "ここに交信ごとの英語原文・翻訳・発話便名バッジが順に表示されます（話し終わってから約1.5〜3秒で表示 · 端末音量が小さくても自動増幅して認識します）。",
                            "Live English transcripts, translations, and matched callsign badges appear here (~1.5–3s after each transmission · auto-gain boosts quiet speaker volume)."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (transcripts.isNotEmpty()) {
                val threadView = remember(transcripts, activeThreadFilter) {
                    activeThreadFilter?.let { filter ->
                        LiveAtcConversationThreader.filterConversation(transcripts, filter)
                    }
                }
                val displayedTranscripts = if (threadView != null) {
                    threadView.entries.ifEmpty { listOf(activeThreadFilter!!.anchorSnapshot) }
                } else {
                    transcripts
                }

                // Fixed 48.dp header row so toggling conversation filter never shifts header layout height
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (threadView != null) {
                        Text(
                            text = tr(
                                "🎯 ${threadView.topicLabel} の関連会話 (${displayedTranscripts.size}/${transcripts.size}件)",
                                "🎯 ${threadView.topicLabel} Thread (${displayedTranscripts.size}/${transcripts.size})"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_active_thread_header_label")
                        )
                        FilledTonalButton(
                            onClick = onClearTranscriptThread,
                            shape = CircleShape,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("clear_transcript_filter_button")
                        ) {
                            Text(tr("全件表示", "Show All"), style = MaterialTheme.typography.labelSmall)
                        }
                    } else {
                        Text(
                            text = tr(
                                "ライブ文字起こし (${transcripts.size}件 · 枠タップで関連会話を抽出)",
                                "Live Transcripts (${transcripts.size} · Tap card to filter thread)"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onClearTranscripts,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(tr("クリア", "Clear"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                // Resolve rotorcraft pilot status across live ADS-B airframes and immediate <= 7s conversational readbacks
                val resolvedHeliEntryIds = remember(transcripts, helicopterIcao24s) {
                    val directHeliIds = HashSet<String>()
                    for (e in transcripts) {
                        if (e.isHelicopterPilot || (e.matchedIcao24 != null && e.matchedIcao24 in helicopterIcao24s)) {
                            directHeliIds.add(e.id)
                        }
                    }
                    val chronological = transcripts.asReversed()
                    val combinedHeliIds = HashSet<String>(directHeliIds)
                    for (idx in chronological.indices) {
                        val cur = chronological[idx]
                        if (cur.id in combinedHeliIds) continue
                        if (cur.speakerRole != AtcSpeakerRole.PILOT) continue
                        if (!cur.matchedCallsign.isNullOrBlank() || !cur.matchedIcao24.isNullOrBlank()) continue
                        if (LiveAtcConversationThreader.isPilotNewFacilityCallIn(cur.englishText)) continue

                        val pairedWithHeliController = listOfNotNull(
                            chronological.getOrNull(idx - 1),
                            chronological.getOrNull(idx + 1)
                        ).any { nb ->
                            nb.speakerRole == AtcSpeakerRole.CONTROLLER &&
                                nb.id in directHeliIds &&
                                (cur.airportIcao == null || nb.airportIcao == null || cur.airportIcao == nb.airportIcao) &&
                                LiveAtcConversationThreader.secondsBetweenTimestamps(cur.timestampLabel, nb.timestampLabel) <= 7
                        }
                        if (pairedWithHeliController) {
                            combinedHeliIds.add(cur.id)
                        }
                    }
                    combinedHeliIds
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_transcript_list_container")
                ) {
                    displayedTranscripts.forEach { entry ->
                        val isAnchor = activeThreadFilter?.anchorEntryId == entry.id
                        val isContextPaired = threadView?.contextPairedEntryIds?.contains(entry.id) == true
                        val isHeliSpeaker = entry.id in resolvedHeliEntryIds
                        val entryAirportLabel = remember(entry.airportIcao, entry.channelTitle, uiLang) {
                            val hub = entry.airportIcao?.let { WorldAirportCatalog.findByIcao(it) }
                            val airportPart = hub?.displayNameWithCodes(uiLang)
                                ?: entry.airportIcao?.takeIf { it.isNotBlank() }
                            val chPart = entry.channelTitle.takeIf { it.isNotBlank() }
                            when {
                                airportPart != null && chPart != null && !airportPart.contains(chPart) ->
                                    "📍 $airportPart · $chPart"
                                airportPart != null -> "📍 $airportPart"
                                chPart != null -> "📍 $chPart"
                                else -> null
                            }
                        }

                        Surface(
                            onClick = { onToggleTranscriptThread(entry) },
                            color = if (isAnchor) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            border = if (threadView != null) {
                                BorderStroke(
                                    width = if (isAnchor) 1.5.dp else 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(
                                        alpha = if (isAnchor) 0.85f else 0.35f
                                    )
                                )
                            } else {
                                null
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("ai_transcript_card_${entry.id}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val roleSuffix = if (isContextPaired) {
                                        tr(" · 前後の関連応答", " · Related Reply")
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "${entry.timestampLabel} · ${entry.speakerRole.badgeLabel(uiLang, isHelicopter = isHeliSpeaker)}$roleSuffix",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (entry.speakerRole == AtcSpeakerRole.PILOT) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (entry.matchedIcao24 != null && !entry.matchedCallsign.isNullOrBlank()) {
                                        Surface(
                                            onClick = { onSelectFlightOnRadar(entry.matchedIcao24) },
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            shape = CircleShape,
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .testTag("ai_transcript_focus_flight_${entry.id}")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.MyLocation,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(
                                                    text = entry.matchedCallsign,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    } else if (!entry.matchedCallsign.isNullOrBlank()) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = CircleShape
                                        ) {
                                            Text(
                                                text = entry.matchedCallsign,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                                if (entryAirportLabel != null) {
                                    Text(
                                        text = entryAirportLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "EN: ${entry.englishText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = entry.translatedText,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
