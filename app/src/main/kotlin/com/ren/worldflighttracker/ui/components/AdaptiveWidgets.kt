package com.ren.worldflighttracker.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarTooltipIconButton(
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    @Suppress("DEPRECATION")
    val posProvider = TooltipDefaults.rememberPlainTooltipPositionProvider()
    TooltipBox(
        positionProvider = posProvider,
        tooltip = { PlainTooltip { Text(tooltip) } },
        state = rememberTooltipState()
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .hoverable(interactionSource)
                .pointerHoverIcon(PointerIcon.Hand)
        ) {
            icon()
        }
    }
}

@Composable
fun VerticalPaneSplitDivider(
    onDragDeltaPx: (Float) -> Unit,
    contentDesc: String,
    modifier: Modifier = Modifier
) {
    val latestCallback by rememberUpdatedState(onDragDeltaPx)
    val hairlineColor = MaterialTheme.colorScheme.outlineVariant
    val gripColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(18.dp)
            .fillMaxHeight()
            .defaultMinSize(minWidth = 18.dp, minHeight = 48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { contentDescription = contentDesc }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestCallback(dragAmount.x)
                }
            }
    ) {
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(hairlineColor)
        )
        Box(
            modifier = Modifier
                .width(5.dp)
                .height(52.dp)
                .clip(CircleShape)
                .background(gripColor)
        )
    }
}

@Composable
fun VerticalLazyListScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    var trackHeightPx by remember { mutableIntStateOf(1) }

    val scrollMetrics by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleCount = layoutInfo.visibleItemsInfo.size
            Triple(totalItems, visibleCount, listState.firstVisibleItemIndex)
        }
    }
    val (totalItems, visibleCount, firstVisibleIdx) = scrollMetrics
    if (totalItems <= 0 || visibleCount >= totalItems) return

    val thumbFraction = (visibleCount.toFloat() / totalItems.toFloat()).coerceIn(0.12f, 0.85f)
    val startFraction = (firstVisibleIdx.toFloat() / totalItems.toFloat())
        .coerceIn(0f, 1f - thumbFraction)

    Canvas(
        modifier = modifier
            .width(10.dp)
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(totalItems) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val approximateTotalPx = trackHeightPx / thumbFraction
                    val scrollPx = (dragAmount.y / trackHeightPx.toFloat()) * approximateTotalPx
                    scope.launch { listState.scrollBy(scrollPx) }
                }
            }
    ) {
        if (size.minDimension <= 0f || size.height < 8f) return@Canvas
        drawRoundRect(
            color = trackColor,
            cornerRadius = CornerRadius(size.width / 2f, size.width / 2f)
        )
        val thumbH = (size.height * thumbFraction).coerceAtLeast(minOf(28.dp.toPx(), size.height))
        val thumbY = (size.height - thumbH) * (startFraction / (1f - thumbFraction).coerceAtLeast(0.01f))
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(0f, thumbY.coerceIn(0f, (size.height - thumbH).coerceAtLeast(0f))),
            size = Size(size.width, thumbH),
            cornerRadius = CornerRadius(size.width / 2f, size.width / 2f)
        )
    }
}

@Composable
fun VerticalLazyGridScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    var trackHeightPx by remember { mutableIntStateOf(1) }

    val gridMetrics by remember(gridState) {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleCount = layoutInfo.visibleItemsInfo.size
            Triple(totalItems, visibleCount, gridState.firstVisibleItemIndex)
        }
    }
    val (totalItems, visibleCount, firstVisibleIdx) = gridMetrics
    if (totalItems <= 0 || visibleCount >= totalItems) return

    val thumbFraction = (visibleCount.toFloat() / totalItems.toFloat()).coerceIn(0.12f, 0.85f)
    val startFraction = (firstVisibleIdx.toFloat() / totalItems.toFloat())
        .coerceIn(0f, 1f - thumbFraction)

    Canvas(
        modifier = modifier
            .width(10.dp)
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(totalItems) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val approximateTotalPx = trackHeightPx / thumbFraction
                    val scrollPx = (dragAmount.y / trackHeightPx.toFloat()) * approximateTotalPx
                    scope.launch { gridState.scrollBy(scrollPx) }
                }
            }
    ) {
        if (size.minDimension <= 0f || size.height < 8f) return@Canvas
        drawRoundRect(trackColor, cornerRadius = CornerRadius(size.width / 2f, size.width / 2f))
        val thumbH = (size.height * thumbFraction).coerceAtLeast(minOf(28.dp.toPx(), size.height))
        val thumbY = (size.height - thumbH) * (startFraction / (1f - thumbFraction).coerceAtLeast(0.01f))
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(0f, thumbY.coerceIn(0f, (size.height - thumbH).coerceAtLeast(0f))),
            size = Size(size.width, thumbH),
            cornerRadius = CornerRadius(size.width / 2f, size.width / 2f)
        )
    }
}

@Composable
fun VerticalColumnScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    val colMetrics by remember(scrollState) {
        derivedStateOf { scrollState.value to scrollState.maxValue }
    }
    val (currVal, maxVal) = colMetrics
    if (maxVal <= 0) return
    val scope = rememberCoroutineScope()
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    var trackHeightPx by remember { mutableIntStateOf(1) }

    val viewportPx = trackHeightPx.toFloat()
    val totalPx = viewportPx + maxVal.toFloat()
    val thumbFraction = (viewportPx / totalPx).coerceIn(0.14f, 0.88f)
    val progress = (currVal.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .width(10.dp)
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(scrollState.maxValue) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val deltaScroll = (dragAmount.y / trackHeightPx.toFloat()) * totalPx
                    scope.launch { scrollState.scrollBy(deltaScroll) }
                }
            }
    ) {
        if (size.minDimension <= 0f || size.height < 8f) return@Canvas
        drawRoundRect(trackColor, cornerRadius = CornerRadius(size.width / 2f, size.width / 2f))
        val thumbH = (size.height * thumbFraction).coerceAtLeast(minOf(28.dp.toPx(), size.height))
        val thumbY = (size.height - thumbH) * progress
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(0f, thumbY.coerceIn(0f, (size.height - thumbH).coerceAtLeast(0f))),
            size = Size(size.width, thumbH),
            cornerRadius = CornerRadius(size.width / 2f, size.width / 2f)
        )
    }
}

/**
 * Selectable read-only multi-line ATC transcript viewer supporting triple-click paragraph selection
 * and Ctrl/Meta+C clipboard copy for Android Laptop desktop parity.
 */
@Composable
fun CopyableAtcTranscriptBox(
    text: String,
    textStyle: TextStyle,
    onTextFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    testTagName: String = "copyable_atc_transcript"
) {
    val context = LocalContext.current
    var tfv by remember(text) { mutableStateOf(TextFieldValue(text = text, selection = TextRange.Zero)) }
    var clickCount by remember { mutableIntStateOf(0) }
    var lastClickTimeMs by remember { mutableLongStateOf(0L) }
    var lastClickOffset by remember { mutableStateOf(Offset.Zero) }
    var consumeThirdUp by remember { mutableStateOf(false) }

    BasicTextField(
        value = tfv,
        onValueChange = { next ->
            // Read-only text content, preserve user selection changes
            tfv = next.copy(text = text)
        },
        readOnly = true,
        textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .pointerHoverIcon(PointerIcon.Text)
            .onFocusChanged { onTextFocusChanged(it.isFocused) }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.isCtrlPressed || event.isMetaPressed) &&
                    event.key == Key.C
                ) {
                    val sel = tfv.selection
                    val selectedStr = if (!sel.collapsed) {
                        tfv.text.substring(sel.min.coerceAtLeast(0), sel.max.coerceAtMost(tfv.text.length))
                    } else {
                        tfv.text
                    }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("ATC Transcript", selectedStr))
                    true
                } else {
                    false
                }
            }
            .pointerInput(text) {
                val timeout = ViewConfiguration.getDoubleTapTimeout().toLong()
                val maxTapDriftPx = viewConfiguration.touchSlop * 2.0f
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.changedToDown()) {
                            val now = System.currentTimeMillis()
                            val withinTime = now - lastClickTimeMs <= timeout
                            val withinSlop = (change.position - lastClickOffset).getDistance() <= maxTapDriftPx
                            if (withinTime && withinSlop) {
                                clickCount++
                            } else {
                                clickCount = 1
                            }
                            lastClickTimeMs = now
                            lastClickOffset = change.position
                            if (clickCount >= 3) {
                                change.consume()
                                consumeThirdUp = true
                                clickCount = 0
                                val anchorIdx = tfv.selection.start.coerceIn(0, text.length)
                                val lineStart = text.lastIndexOf('\n', startIndex = (anchorIdx - 1).coerceAtLeast(0))
                                    .let { if (it < 0 || anchorIdx == 0) 0 else it + 1 }
                                val lineEnd = text.indexOf('\n', startIndex = anchorIdx)
                                    .let { if (it < 0) text.length else it }
                                tfv = tfv.copy(selection = TextRange(lineStart, lineEnd))
                            }
                        } else if (change.changedToUp() && consumeThirdUp) {
                            change.consume()
                            consumeThirdUp = false
                        }
                    }
                }
            }
            .testTag(testTagName)
    )
}
