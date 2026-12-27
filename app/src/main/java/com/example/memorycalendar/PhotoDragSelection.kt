package com.example.memorycalendar

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.photoDragSelection(
    grid: LazyGridState, sources: List<String>, selected: Set<String>, onSelection: (Set<String>) -> Unit,
): Modifier {
    val currentSelected by rememberUpdatedState(selected)
    val onChange by rememberUpdatedState(onSelection)
    val sourceSet = remember(sources) { sources.toHashSet() }
    var point by remember { mutableStateOf<Offset?>(null) }
    var range by remember { mutableStateOf<PhotoDragRange?>(null) }
    var lastSource by remember { mutableStateOf<String?>(null) }
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val maxStep = with(LocalDensity.current) { 18.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    fun hit(position: Offset): String? = grid.layoutInfo.visibleItemsInfo.firstOrNull {
        position.x >= it.offset.x && position.x < it.offset.x + it.size.width &&
            position.y >= it.offset.y && position.y < it.offset.y + it.size.height
    }?.key?.let { it as? String }?.takeIf { it in sourceSet }
    fun update(position: Offset) {
        val source = hit(position) ?: if (position.y < 0 || position.y >= grid.layoutInfo.viewportEndOffset) {
            // The pointer can move into the toolbar while the grid shrinks on entering selection.
            grid.layoutInfo.visibleItemsInfo.filter { it.key in sourceSet }.minByOrNull {
                kotlin.math.abs(it.offset.y + it.size.height / 2f - position.y) * 10_000f +
                    kotlin.math.abs(it.offset.x + it.size.width / 2f - position.x)
            }?.key as? String
        } else null
        if (source == null) return
        if (source == lastSource) return
        lastSource = source
        range?.let { onChange(it.at(source)) }
    }
    fun finish() { point = null; range = null; lastSource = null }

    LaunchedEffect(range) {
        if (range == null) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val position = point ?: break
            val bottom = grid.layoutInfo.viewportEndOffset
            val delta = when {
                position.y < edge -> -maxStep * ((edge - position.y) / edge).coerceIn(0f, 1f)
                position.y > bottom - edge -> maxStep * ((position.y - bottom + edge) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (delta != 0f) {
                grid.scrollBy(delta)
                update(position)
            }
        }
    }
    return this.pointerInput(sources) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (hit(down.position) == null) return@awaitEachGesture
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                val source = hit(held.position) ?: return@awaitEachGesture
                range = PhotoDragRange(sources, source, currentSelected.toSet())
                point = held.position
                lastSource = null
                update(held.position)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    while (true) {
                        // Consume before LazyGrid's vertical scroll detector sees the move.
                        // Prior to the long press, normal scrolling and pinching remain untouched.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) break
                        val change = event.changes.firstOrNull { it.id == held.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        point = change.position
                        update(change.position)
                    }
                } finally { finish() }
            }
        } finally { finish() }
    }
}
