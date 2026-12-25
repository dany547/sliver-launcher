package app.sliver.launcher.ui.drawer

import android.os.Build
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sliver.core.config.LauncherConfig
import app.sliver.launcher.R
import app.sliver.launcher.ui.theme.textStyle
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private class RailMetrics {
    var subset: List<Int> = emptyList()
    var labelHeight: Float = 0f
}

/**
 * Thin alphabetical rail at the end side of the drawer. [letters] comes from
 * [app.sliver.core.apps.letterIndex], so each second is the item position to jump to.
 */
@Composable
fun LetterRail(
    letters: List<Pair<String, Int>>,
    config: LauncherConfig,
    modifier: Modifier = Modifier,
    onTouch: () -> Unit,
    onJump: (Int) -> Unit,
) {
    if (letters.size <= 1) return
    var activeIndex by remember(letters) { mutableIntStateOf(0) }
    var touching by remember { mutableStateOf(false) }
    var touchY by remember { mutableFloatStateOf(0f) }
    val safeIndex = activeIndex.coerceIn(0, letters.size - 1)
    val currentLetter = letters[safeIndex].first
    val onTouchNow by rememberUpdatedState(onTouch)
    val onJumpNow by rememberUpdatedState(onJump)
    val lettersNow by rememberUpdatedState(letters)
    val haptic = LocalHapticFeedback.current
    val metrics = remember { RailMetrics() }
    val labelStyle = config.style.label.textStyle(MaterialTheme.colorScheme.onSurfaceVariant)
    val bubbleStyle = MaterialTheme.typography.displayMedium.copy(
        fontWeight = FontWeight.Thin,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val indexLabel = stringResource(R.string.letter_index, currentLetter)
    val density = LocalDensity.current
    val exclusion = if (Build.VERSION.SDK_INT >= 29) Modifier.systemGestureExclusion() else Modifier

    BoxWithConstraints(
        modifier
            .then(exclusion)
            .testTag("letterRail")
            .semantics(mergeDescendants = true) {
                contentDescription = indexLabel
                stateDescription = currentLetter
                progressBarRangeInfo = ProgressBarRangeInfo(
                    safeIndex.toFloat(), 0f..(letters.size - 1).toFloat(), steps = (letters.size - 2).coerceAtLeast(0),
                )
                setProgress { value ->
                    val index = value.roundToInt().coerceIn(0, letters.size - 1)
                    if (index != activeIndex) {
                        activeIndex = index
                        lettersNow.getOrNull(index)?.let { onJumpNow(it.second) }
                    }
                    true
                }
            }
            .pointerInput(letters) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    onTouchNow()
                    touching = true
                    try {
                        val heightPx = size.height.toFloat().coerceAtLeast(1f)
                        val n = lettersNow.size
                        var last = -1
                        fun indexAt(y: Float): Int {
                            val ys = y.coerceIn(0f, heightPx)
                            val subset = metrics.subset
                            val m = subset.size
                            val full = if (m <= 1 || n <= 1) {
                                ((ys / heightPx) * (n - 1)).roundToInt()
                            } else {
                                val h = metrics.labelHeight.coerceAtLeast(1f)
                                val c0 = (h / 2f).coerceAtMost(heightPx / 2f)
                                val cLast = (heightPx - h / 2f).coerceAtLeast(heightPx / 2f)
                                when {
                                    ys <= c0 -> subset.first()
                                    ys >= cLast -> subset.last()
                                    else -> {
                                        val t = ((ys - c0) / (cLast - c0)) * (m - 1)
                                        val j = floor(t).toInt().coerceIn(0, m - 2)
                                        val frac = t - j
                                        (subset[j] + frac * (subset[j + 1] - subset[j])).roundToInt()
                                    }
                                }
                            }
                            return full.coerceIn(0, n - 1)
                        }
                        fun update(y: Float) {
                            touchY = y.coerceIn(0f, heightPx)
                            val index = indexAt(y)
                            if (n > 0 && index != last) {
                                last = index
                                activeIndex = index
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                lettersNow.getOrNull(index)?.let { onJumpNow(it.second) }
                            }
                        }
                        if (n > 0) update(down.position.y)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            update(change.position.y)
                        }
                    } finally {
                        touching = false
                    }
                }
            },
    ) {
        val heightPx = constraints.maxHeight
        val n = letters.size
        val minSpacing = with(density) { max(14.sp.toPx(), 16.dp.toPx()) }
        val maxVisible = if (heightPx <= 0) n else (heightPx / minSpacing).toInt() + 1
        val count = maxVisible.coerceIn(2, n).coerceAtMost(n)
        val subset = remember(n, count) {
            if (count >= n) {
                List(n) { it }
            } else {
                List(count) { j -> ((j.toDouble() * (n - 1)) / (count - 1)).roundToInt() }
            }
        }
        metrics.subset = subset
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                subset.forEach { index ->
                    Text(
                        letters[index].first,
                        Modifier.clearAndSetSemantics {},
                        style = labelStyle,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            },
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(Constraints()) }
            val height = constraints.maxHeight
            val width = constraints.maxWidth
            val h = placeables.maxOfOrNull { it.height }?.toFloat() ?: 0f
            metrics.labelHeight = h
            layout(width, height) {
                val m = placeables.size
                placeables.forEachIndexed { j, placeable ->
                    val centerY = if (m <= 1) {
                        height / 2f
                    } else {
                        h / 2f + j * ((height - h).coerceAtLeast(0f) / (m - 1))
                    }
                    val x = ((width - placeable.width) / 2f).roundToInt()
                    val y = (centerY - placeable.height / 2f).roundToInt()
                        .coerceIn(0, (height - placeable.height).coerceAtLeast(0))
                    placeable.place(x, y)
                }
            }
        }
        if (touching) {
            val railWidthPx = with(density) { 32.dp.toPx() }
            val gapPx = with(density) { 12.dp.toPx() }
            val halfPx = with(density) { 30.dp.toPx() }
            Text(
                currentLetter,
                Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        val y = (touchY - halfPx).roundToInt()
                            .coerceIn(0, (constraints.maxHeight - (halfPx * 2).toInt()).coerceAtLeast(0))
                        IntOffset(-(railWidthPx + gapPx).roundToInt(), y)
                    }
                    .wrapContentWidth(Alignment.End, unbounded = true)
                    .testTag("letterBubble")
                    .clearAndSetSemantics {},
                style = bubbleStyle,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
