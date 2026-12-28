package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ren.worldflighttracker.domain.model.FormFactorPosture
import com.ren.worldflighttracker.domain.model.NavTab
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.FlightTrackerUiState
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr
import java.util.Locale

/**
 * Top application toolbar (with 1-tap `JA ⇄ EN` language switcher and overflow actions),
 * adaptive side [NavigationRail], floating compact selected-flight bar, and keyboard
 * shortcuts modal guide.
 */
@Composable
fun RadarNavigationRail(
    isTabSelected: (NavTab) -> Boolean,
    onSelectTab: (NavTab) -> Unit
) {
    val lang = LocalUiLanguage.current
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .widthIn(min = 88.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("nav_rail")
    ) {
        Spacer(Modifier.height(8.dp))
        NavTab.entries.forEach { tab ->
            val tabLabel = tab.label(lang)
            NavigationRailItem(
                selected = isTabSelected(tab),
                onClick = { onSelectTab(tab) },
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

@Composable
fun TopAdaptiveHeaderBar(
    uiState: FlightTrackerUiState,
    detectedPosture: FormFactorPosture,
    desktopOpenPaneCount: Int = 2,
    isCompactHeader: Boolean = false,
    onToggleUiLanguage: () -> Unit,
    onRefresh: () -> Unit,
    onToggleVectors: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onPrintBriefing: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onOpenAdjacentWindow: () -> Unit,
    onToggleFullscreen: () -> Unit
) {
    val lang = uiState.uiLanguage
    var overflowExpanded by rememberSaveable { mutableStateOf(false) }
    val menuFocusRequester = remember { FocusRequester() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "WorldFlightTracker",
                    style = if (isCompactHeader) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.titleLarge
                    },
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = if (uiState.isOnline) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = CircleShape
                ) {
                    Text(
                        text = if (uiState.isOnline) {
                            tr(
                                lang,
                                "LIVE ${uiState.filteredFlights.size}機",
                                "LIVE ${String.format(Locale.US, "%,d", uiState.filteredFlights.size)}"
                            )
                        } else {
                            tr(lang, "オフライン", "OFFLINE")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (uiState.isOnline) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
            val postureLabel = if (detectedPosture == FormFactorPosture.ANDROID_LAPTOP_DESKTOP) {
                tr(
                    lang,
                    "Android Laptop / デスクトップ (${desktopOpenPaneCount}ペイン)",
                    "Android Laptop / Desktop ($desktopOpenPaneCount Panes)"
                )
            } else {
                detectedPosture.badgeLabel(lang)
            }
            Text(
                text = postureLabel +
                    (uiState.errorMessage?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("detected_posture_label")
            )
        }

        if (uiState.isLoading) {
            CircularProgressIndicator(
                strokeWidth = 2.5.dp,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .width(20.dp)
                    .height(20.dp)
            )
        }

        FilledTonalButton(
            onClick = onToggleUiLanguage,
            shape = CircleShape,
            contentPadding = PaddingValues(
                horizontal = if (isCompactHeader) 10.dp else 12.dp,
                vertical = 0.dp
            ),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag("toggle_ui_language_button")
        ) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = tr(lang, "Switch UI to English", "日本語表示に切替"),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(if (isCompactHeader) 4.dp else 6.dp))
            Text(
                text = if (lang == UiLanguage.JA) {
                    if (isCompactHeader) "EN" else "English"
                } else {
                    if (isCompactHeader) "JA" else "日本語"
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }

        RadarTooltipIconButton(
            tooltip = tr(
                lang,
                "AI文字起こし・APIキー設定 (Gemini / OpenAI / Groq)",
                "AI Transcription & API Key Settings (Gemini / OpenAI / Groq)"
            ),
            onClick = onOpenAiSettings,
            modifier = Modifier.testTag("open_ai_settings_toolbar_button")
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = tr(lang, "AI文字起こし設定", "AI Transcription Settings"),
                tint = if (uiState.aiConfig.hasApiKeyForSelectedProvider) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }

        if (!isCompactHeader) {
            RadarTooltipIconButton(
                tooltip = tr(lang, "全機体の進行方向ベクトル表示切替", "Toggle flight heading vectors"),
                onClick = onToggleVectors
            ) {
                Icon(
                    Icons.Default.Timeline,
                    contentDescription = tr(lang, "進行ベクトル表示", "Flight vectors")
                )
            }
        }

        RadarTooltipIconButton(
            tooltip = tr(lang, "ライブフライトを更新 (F5)", "Refresh live flights (F5)"),
            onClick = onRefresh,
            modifier = Modifier.testTag("refresh_flights_button")
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = tr(lang, "フライト更新", "Refresh flights")
            )
        }

        Box {
            RadarTooltipIconButton(
                tooltip = tr(lang, "その他のメニュー", "More options"),
                onClick = { overflowExpanded = true },
                modifier = Modifier.testTag("overflow_menu_button")
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = tr(lang, "メニュー", "Menu"))
            }

            DropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier
                    .focusRequester(menuFocusRequester)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                            overflowExpanded = false
                            true
                        } else {
                            false
                        }
                    }
            ) {
                LaunchedEffect(overflowExpanded) {
                    if (overflowExpanded) {
                        runCatching { menuFocusRequester.requestFocus() }
                    }
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            tr(
                                lang,
                                "表示言語を English に切替",
                                "Switch UI Language to 日本語"
                            )
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Language, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onToggleUiLanguage()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                if (isCompactHeader) {
                    DropdownMenuItem(
                        text = { Text(tr(lang, "全機体の進行方向ベクトル表示切替", "Toggle Flight Heading Vectors")) },
                        leadingIcon = { Icon(Icons.Default.Timeline, contentDescription = null) },
                        onClick = {
                            overflowExpanded = false
                            onToggleVectors()
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    )
                }
                DropdownMenuItem(
                    text = { Text(tr(lang, "別ウィンドウでモニターを開く", "Open Monitor in Adjacent Window")) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onOpenAdjacentWindow()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                DropdownMenuItem(
                    text = { Text(tr(lang, "フライト＆ATCブリーフィングを印刷", "Print Flight & ATC Briefing")) },
                    onClick = {
                        overflowExpanded = false
                        onPrintBriefing()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                DropdownMenuItem(
                    text = { Text(tr(lang, "フライトログをJSON保存", "Export Flight Log to JSON")) },
                    leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onExportJson()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                DropdownMenuItem(
                    text = { Text(tr(lang, "フライトログJSONを読込", "Import Flight Log from JSON")) },
                    leadingIcon = { Icon(Icons.Default.Upload, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onImportJson()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                DropdownMenuItem(
                    text = { Text(tr(lang, "フルスクリーン表示切替 (F11)", "Toggle Fullscreen (F11)")) },
                    leadingIcon = { Icon(Icons.Default.Fullscreen, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onToggleFullscreen()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
                DropdownMenuItem(
                    text = { Text(tr(lang, "キーボードショートカット一覧 (F1)", "Keyboard Shortcuts (F1)")) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null) },
                    onClick = {
                        overflowExpanded = false
                        onOpenShortcuts()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                )
            }
        }
    }
}

@Composable
fun CompactSelectedFlightBar(
    callsign: String,
    subtitle: String,
    isSimPlaying: Boolean,
    onQuickPlayToggle: () -> Unit,
    onOpenRadioConsole: () -> Unit,
    onDeselectFlight: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .hoverable(interaction)
                    .clickable(interactionSource = interaction, indication = null, onClick = onOpenRadioConsole)
                    .padding(vertical = 4.dp)
            ) {
                Text(
                    text = callsign,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            FilledTonalButton(
                onClick = onQuickPlayToggle,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Text(
                    text = if (isSimPlaying) tr("再現停止", "Stop Sim") else tr("再現ATC", "Sim ATC"),
                    maxLines = 1,
                    softWrap = false
                )
            }
            Spacer(Modifier.width(4.dp))
            Button(
                onClick = onOpenRadioConsole,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Text(
                    text = tr("無線詳細", "Radio"),
                    maxLines = 1,
                    softWrap = false
                )
            }
            RadarTooltipIconButton(
                tooltip = tr("選択を解除", "Deselect"),
                onClick = onDeselectFlight
            ) {
                Icon(Icons.Default.Close, contentDescription = tr("選択を解除", "Deselect"))
            }
        }
    }
}

@Composable
fun KeyboardShortcutsDialog(
    onDismiss: () -> Unit
) {
    val dialogFocus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LaunchedEffect(Unit) {
            runCatching { dialogFocus.requestFocus() }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .focusRequester(dialogFocus)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(20.dp)
            ) {
                Text(
                    text = tr("キーボード＆マウス操作ガイド", "Keyboard & Mouse Shortcuts"),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(tr("• F1 : この操作ガイドを表示", "• F1 : Show this shortcuts guide"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• F5 / Ctrl + R : 世界のライブADS-Bフライトを再取得", "• F5 / Ctrl + R : Refresh global live ADS-B flights"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• Ctrl + F : 便名・機材検索欄にフォーカス", "• Ctrl + F : Focus flight & aircraft search"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• F11 : フルスクリーン表示切替", "• F11 : Toggle fullscreen mode"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• マウスホイール / ピンチ : 世界地図のズームイン・アウト", "• Mouse Wheel / Pinch : Cursor-anchored map zoom in/out"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• Shift + ホイール : 地域フィルタチップの横スクロール", "• Shift + Wheel : Scroll region filter chips horizontally"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• トリプルクリック / Ctrl + C : ATC交信字幕の段落選択・コピー", "• Triple-Click / Ctrl + C : Select & copy ATC transcript"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("• Esc : ダイアログ・メニューを閉じる", "• Esc : Dismiss dialogs / deselect aircraft"), style = MaterialTheme.typography.bodyMedium)

                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Text(tr("閉じる", "Close"), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
