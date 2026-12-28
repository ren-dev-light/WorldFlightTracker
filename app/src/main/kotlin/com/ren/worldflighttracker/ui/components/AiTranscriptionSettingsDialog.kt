package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ren.worldflighttracker.data.AiTranscriptionConfig
import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTargetLanguage
import com.ren.worldflighttracker.domain.model.LocalSdrConfig
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * GitHub-safe BYOK (Bring Your Own Key) AI Settings Dialog:
 * - Supports multiple AI providers (`Google Gemini` default, `OpenAI`, `Groq`) so open-source users
 *   can bring whichever API key they prefer.
 * - Supports 8 translation languages (`日本語` default, `English`, `한국어`, `繁體/简体中文`, `Español`, `Français`, `Deutsch`).
 * - Stores API keys strictly locally on the user's device encrypted with Android Keystore AES-256-GCM.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiTranscriptionSettingsDialog(
    currentConfig: AiTranscriptionConfig,
    hasKeyForProvider: (AiProvider) -> Boolean,
    maskedKeyForProvider: (AiProvider) -> String,
    onSave: (AiProvider, AiTargetLanguage, String?, String?, LocalSdrConfig) -> Unit,
    onClearKey: (AiProvider) -> Unit,
    onClearScheduleKey: () -> Unit = {},
    onDismiss: () -> Unit,
    onTextFocusChanged: (Boolean) -> Unit
) {
    val uiLang = LocalUiLanguage.current
    var selectedProvider by rememberSaveable(currentConfig.provider) { mutableStateOf(currentConfig.provider) }
    var selectedLanguage by rememberSaveable(currentConfig.targetLanguage) { mutableStateOf(currentConfig.targetLanguage) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showKeyPlain by remember { mutableStateOf(false) }
    var scheduleKeyInput by remember { mutableStateOf("") }
    var showScheduleKeyPlain by remember { mutableStateOf(false) }
    var localSdrEnabled by rememberSaveable(currentConfig.localSdr.enabled) {
        mutableStateOf(currentConfig.localSdr.enabled)
    }
    var localAdsbJsonUrl by rememberSaveable(currentConfig.localSdr.adsbJsonUrl) {
        mutableStateOf(currentConfig.localSdr.adsbJsonUrl)
    }
    var localAirbandUrl by rememberSaveable(currentConfig.localSdr.airbandStreamUrl) {
        mutableStateOf(currentConfig.localSdr.airbandStreamUrl)
    }
    var localAirbandIcao by rememberSaveable(currentConfig.localSdr.airbandAirportIcao) {
        mutableStateOf(currentConfig.localSdr.airbandAirportIcao)
    }

    val existingSavedForSelected = hasKeyForProvider(selectedProvider)
    val maskedPreview = maskedKeyForProvider(selectedProvider)

    Dialog(
        onDismissRequest = {
            onTextFocusChanged(false)
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .testTag("ai_settings_dialog")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr("AI リアルタイム文字起こし・翻訳設定", "AI Real-Time Transcription & Translation"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = tr(
                        "アプリ内で再生中の LiveATC 無線音声を自動で切り出し、周辺85NMのレーダー便名リストと照合しながら文字起こし・多言語翻訳・発話機体の発光表示を行います（マイクは使用せずアプリ内音声のみ取得）。",
                        "Automatically segments in-app LiveATC radio playback, cross-checks nearby 85 NM radar callsigns, transcribes & translates live transmissions, and highlights speaking aircraft on the map (captures app playback only; microphone is never used)."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 1. AI Provider Selection
                Text(
                    text = tr("1. AI プロバイダを選択", "1. Select AI Provider"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiProvider.entries.forEach { prov ->
                        val isSelected = selectedProvider == prov
                        Surface(
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedProvider = prov
                                        apiKeyInput = ""
                                    }
                                )
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("ai_provider_${prov.name}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prov.label(uiLang),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = prov.keyHelp(uiLang),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. API Key Input (BYOK)
                Text(
                    text = tr("2. API キー (${selectedProvider.name})", "2. API Key (${selectedProvider.name})"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (existingSavedForSelected && apiKeyInput.isBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tr(
                                    "端末内に暗号化保存済み ($maskedPreview)",
                                    "Encrypted & saved on device ($maskedPreview)"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onClearKey(selectedProvider) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("clear_ai_key_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = tr("保存済みAPIキーを削除", "Delete saved API key"),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            if (existingSavedForSelected) {
                                tr(
                                    "変更する場合のみ新しいキーを入力 (${selectedProvider.keyPlaceholder})",
                                    "Enter a new key only to replace (${selectedProvider.keyPlaceholder})"
                                )
                            } else {
                                tr(
                                    "APIキーを貼り付け (${selectedProvider.keyPlaceholder})",
                                    "Paste your API key (${selectedProvider.keyPlaceholder})"
                                )
                            }
                        )
                    },
                    visualTransformation = if (showKeyPlain) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showKeyPlain = !showKeyPlain },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(
                                imageVector = if (showKeyPlain) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showKeyPlain) {
                                    tr("キーを隠す", "Hide key")
                                } else {
                                    tr("キーを表示", "Show key")
                                }
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onTextFocusChanged(it.isFocused) }
                        .testTag("ai_api_key_input")
                )

                Text(
                    text = tr(
                        "※入力したAPIキーは Android Keystore (AES-256-GCM) で暗号化され、この端末内にのみ保存されます。GitHub公開時やJSONエクスポート時にキーが含まれることはありません。",
                        "Your API key is encrypted locally via Android Keystore (AES-256-GCM) and never leaves your device except to your chosen AI provider. It is never included in source code or JSON exports."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 3. Target Translation Language
                Text(
                    text = tr("3. 翻訳・解説の表示言語", "3. Translation / Explanation Language"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AiTargetLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = selectedLanguage == lang,
                            onClick = { selectedLanguage = lang },
                            label = {
                                Text(
                                    text = lang.displayLabel,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("ai_lang_${lang.name}")
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // 4. Optional Free-Tier BYOK Flight Timetable & Gate API Key (AirLabs v9)
                Text(
                    text = tr(
                        "4. 時刻表・搭乗ゲート・定期便 API キー (無料BYOK · AirLabs — 任意)",
                        "4. Optional Flight Schedule & Gate API Key (Free BYOK · AirLabs)"
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = tr(
                        "未設定でも予定ルート・実測到着予想・気象遅延診断・空港徒歩ガイドはすべて無料で動作します。AirLabs (airlabs.co · 月1,000回まで無料) のキーを設定すると、定刻判定（順調／遅延分数）・ターミナル＆ゲート番号・折り返し機材追跡・1ヶ月先の定期ダイヤ表示が有効になります。",
                        "Optional: Route previews, live ETA, METAR weather diagnostics, and terminal walking guides work free without any key. Adding a free AirLabs key (airlabs.co · 1,000 req/month free) enables exact On-Time/Delay minutes, gate numbers, turnaround tail tracking, and 1-month-ahead recurring timetables."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (currentConfig.hasScheduleApiKey && scheduleKeyInput.isBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tr(
                                    "時刻表APIキー暗号化保存済み (${currentConfig.maskedScheduleKeyPreview})",
                                    "Schedule API key saved (${currentConfig.maskedScheduleKeyPreview})"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onClearScheduleKey,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("clear_schedule_key_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = tr("時刻表APIキーを削除", "Delete schedule API key"),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = scheduleKeyInput,
                    onValueChange = { scheduleKeyInput = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            if (currentConfig.hasScheduleApiKey) {
                                tr("変更する場合のみ新しい AirLabs API キーを入力", "Enter a new AirLabs API key only to replace")
                            } else {
                                tr("AirLabs 無料 API キーを貼り付け (任意)", "Paste free AirLabs API key (optional)")
                            }
                        )
                    },
                    visualTransformation = if (showScheduleKeyPlain) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showScheduleKeyPlain = !showScheduleKeyPlain },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(
                                imageVector = if (showScheduleKeyPlain) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showScheduleKeyPlain) {
                                    tr("キーを隠す", "Hide key")
                                } else {
                                    tr("キーを表示", "Show key")
                                }
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onTextFocusChanged(it.isFocused) }
                        .testTag("schedule_api_key_input")
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // 5. Experimental Local SDR Receiver Integration (Raspberry Pi / PC over Wi-Fi/LAN)
                LocalSdrExperimentalSettingsSection(
                    enabled = localSdrEnabled,
                    adsbJsonUrl = localAdsbJsonUrl,
                    airbandStreamUrl = localAirbandUrl,
                    airbandAirportIcao = localAirbandIcao,
                    onEnabledChanged = { localSdrEnabled = it },
                    onAdsbJsonUrlChanged = { localAdsbJsonUrl = it },
                    onAirbandStreamUrlChanged = { localAirbandUrl = it },
                    onAirbandAirportIcaoChanged = { localAirbandIcao = it },
                    onTextFocusChanged = onTextFocusChanged
                )

                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = {
                            onTextFocusChanged(false)
                            onDismiss()
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text(tr("キャンセル", "Cancel"))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onTextFocusChanged(false)
                            onSave(
                                selectedProvider,
                                selectedLanguage,
                                apiKeyInput.takeIf { it.isNotBlank() },
                                scheduleKeyInput.takeIf { it.isNotBlank() },
                                LocalSdrConfig(
                                    enabled = localSdrEnabled,
                                    adsbJsonUrl = localAdsbJsonUrl.trim(),
                                    airbandStreamUrl = localAirbandUrl.trim(),
                                    airbandAirportIcao = localAirbandIcao.trim()
                                )
                            )
                            onDismiss()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("save_ai_settings_button")
                    ) {
                        Text(tr("保存する", "Save"))
                    }
                }
            }
        }
    }
}
