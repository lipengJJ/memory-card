package com.example.memorycalendar

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/** Short-lived scrolling leases; closing a screen can never leave background work blocked. */
internal class GalleryWorkBudget {
    private val active = MutableStateFlow(0)
    private val guard = Any()
    fun session() = Session()
    suspend fun awaitIdle() { active.first { it == 0 } }
    inner class Session {
        private var scrolling = false
        private var closed = false
        fun setScrolling(value: Boolean) = synchronized(guard) {
            if (closed || value == scrolling) return@synchronized
            scrolling = value
            active.value += if (value) 1 else -1
        }
        fun close() = synchronized(guard) {
            if (!closed) {
                if (scrolling) active.value--
                scrolling = false
                closed = true
            }
        }
    }
}
internal object GalleryInteraction { val budget = GalleryWorkBudget() }

@Composable
internal fun rememberGridPreviewQuality(grid: LazyGridState): State<Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(true, grid, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val lease = GalleryInteraction.budget.session()
            try {
                snapshotFlow { grid.isScrollInProgress }.collectLatest { scrolling ->
                    if (scrolling) {
                        lease.setScrolling(true)
                        value = false
                    } else {
                        delay(150)
                        lease.setScrolling(false)
                        value = true
                    }
                }
            } finally { lease.close(); value = true }
        }
    }
}

@Composable
internal fun rememberPagerPreviewQuality(pager: PagerState): State<Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(true, pager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val lease = GalleryInteraction.budget.session()
            try {
                snapshotFlow { pager.isScrollInProgress }.collectLatest { scrolling ->
                    if (scrolling) {
                        lease.setScrolling(true)
                        value = false
                    } else {
                        delay(150)
                        lease.setScrolling(false)
                        value = true
                    }
                }
            } finally { lease.close(); value = true }
        }
    }
}

internal fun needsSharperPreview(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Boolean =
    width < targetWidth || height < targetHeight
