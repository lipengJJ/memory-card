package com.example.memorycalendar

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VIEWER_MAX_SIDE = 2560

internal fun nextAlbumColumns(columns: Int, outward: Boolean): Int {
    val stops = listOf(2, 3, 5, 7)
    val index = stops.indexOf(columns).coerceAtLeast(0)
    return stops[(index + if (outward) -1 else 1).coerceIn(stops.indices)]
}

internal suspend fun PointerInputScope.detectGridPinch(onStep: (Boolean, Offset) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        var stepped = false
        var multi = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                multi = true
                zoom *= event.calculateZoom()
                if (!stepped && (zoom > 1.2f || zoom < .8f)) {
                    onStep(zoom > 1f, event.calculateCentroid())
                    stepped = true
                }
            }
            if (multi) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
internal fun PhotoViewer(
    photos: List<MemoryPhoto>, initial: MemoryPhoto, artwork: ArtworkLoader, original: Boolean,
    onOriginal: (Boolean) -> Unit, onClose: () -> Unit,
    onGenerate: ((MemoryPhoto) -> Unit)? = null,
) {
    val pager = rememberPagerState(initialPage = photos.indexOfFirst { it.source == initial.source }.coerceAtLeast(0)) {
        maxOf(1, photos.size)
    }
    var zoomed by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    LaunchedEffect(pager.currentPage, photos, original) {
        val current = pager.currentPage
        delay(250)
        listOf(photos.getOrNull(current + 1), photos.getOrNull(current - 1)).filterNotNull().forEach {
            artwork.prefetchViewer(it, original, VIEWER_MAX_SIDE)
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed,
                key = { photos.getOrNull(it)?.source ?: it }) { page ->
                val photo = photos.getOrNull(page)
                if (photo != null) {
                    var loaded by remember(photo.artworkKey, original) { mutableStateOf(false) }
                    val image by produceState<Bitmap?>(null, photo.artworkKey, artwork, original) {
                        loaded = false
                        val cached = artwork.cachedViewer(photo, original, VIEWER_MAX_SIDE)
                        if (cached != null) {
                            value = cached
                            loaded = true
                            return@produceState
                        }
                        val thumbnail = artwork.cachedThumbnail(photo, original)
                        if (thumbnail != null) value = thumbnail
                        val full = artwork.viewerImage(photo, original, VIEWER_MAX_SIDE)
                        if (full != null) value = full
                        else if (thumbnail == null) value = artwork.thumbnail(photo, original)
                        loaded = true
                    }
                    if (image != null) {
                        ZoomablePhoto(image!!, photo.displayTitle, active = pager.currentPage == page,
                            onZoomed = { if (pager.currentPage == page) zoomed = it },
                            onTap = { controls = !controls },
                            onLongPress = if (onGenerate == null) null else { { if (pager.currentPage == page) onGenerate(photo) } })
                    } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (loaded) Text("照片暂时无法显示", color = Color.White)
                        else CircularProgressIndicator()
                    }
                }
            }
            if (controls) {
                Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .65f))
                    .windowInsetsPadding(WindowInsets.safeDrawing)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClose) { Text("返回", color = Color.White) }
                        Spacer(Modifier.weight(1f))
                        Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White)
                        val current = photos.getOrNull(pager.currentPage)
                        if (current?.artworkPath?.isNotBlank() == true) {
                            TextButton({ onOriginal(!original) }) { Text(if (original) "查看 Q 图" else "查看原图", color = Color.White) }
                        } else Spacer(Modifier.width(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhoto(image: Bitmap, title: String, active: Boolean, onZoomed: (Boolean) -> Unit,
                          onTap: () -> Unit, onLongPress: (() -> Unit)?) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(image) { mutableStateOf(PhotoZoom()) }
    val scope = rememberCoroutineScope()
    var animationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val animation = remember { androidx.compose.animation.core.Animatable(1f) }
    fun transform(factor: Float, focal: Offset, pan: Offset = Offset.Zero) {
        zoom = zoom.transform(factor, focal.x, focal.y, pan.x, pan.y,
            viewport.width.toFloat(), viewport.height.toFloat(), image.width.toFloat(), image.height.toFloat())
        onZoomed(zoom.scale > 1.01f)
    }
    LaunchedEffect(active, image, viewport) {
        zoom = PhotoZoom()
        onZoomed(false)
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }
        .semantics { stateDescription = "照片缩放 ${"%.1f".format(java.util.Locale.US, zoom.scale)} 倍" }
        .pointerInput(image, viewport) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var transformed = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val multi = event.changes.count { it.pressed } >= 2
                    val pan = event.calculatePan()
                    if (multi || zoom.scale > 1.01f && pan.getDistance() > 0f) {
                        if (!transformed) { animationJob?.cancel(); transformed = true }
                        val focal = event.calculateCentroid(useCurrent = false)
                        if (focal != Offset.Unspecified) transform(event.calculateZoom(), focal, pan)
                    }
                    if (transformed) event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
        .pointerInput(image, viewport) {
            detectTapGestures(onTap = { onTap() }, onLongPress = { onLongPress?.invoke() }, onDoubleTap = { point ->
                animationJob?.cancel()
                animationJob = scope.launch {
                    animation.stop()
                    animation.snapTo(zoom.scale)
                    val target = if (zoom.scale > 1.01f) 1f else 2.5f
                    animation.animateTo(target, androidx.compose.animation.core.tween(220)) {
                        transform(value / zoom.scale, point)
                    }
                }
            })
        }, contentAlignment = Alignment.Center) {
        Crossfade(targetState = image, animationSpec = tween(180), label = "viewer image") { bitmap ->
            Image(bitmap.asImageBitmap(), title,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.x
                    translationY = zoom.y
                }, contentScale = ContentScale.Fit)
        }
    }
}
