package com.example.memorycalendar

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

private val topicBackground = Color(0xFF242620)
private val topicForeground = Color(0xFFFFF5E2)

/** Read-only collection browsing; task progress and controls live in settings. */
@Composable
internal fun PhotoCollections(
    images: List<LibraryImage>,
    artwork: ArtworkLoader,
    onOpenPhoto: (List<MemoryPhoto>, MemoryPhoto) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val results = remember(images) { mutableStateMapOf<String, PhotoTopics>() }
    val sourceImages = remember(images) { images.associateBy { it.photo.source } }
    val versions = remember(images) { images.associate { it.photo.source to it.version } }
    val groups = remember(images) { PhotoCategory.entries.associate { it.id to mutableStateListOf<LibraryImage>() } }
    fun acceptResult(source: String, result: PhotoTopics) {
        val image = sourceImages[source] ?: return
        val oldCategory = results[source]?.categoryPreview()?.first?.id
        val newCategory = result.categoryPreview().first.id
        results[source] = result
        if (oldCategory != newCategory) {
            groups[oldCategory]?.removeAll { it.photo.source == source }
            groups[newCategory]?.add(image)
        }
    }
    var loading by remember { mutableStateOf(true) }
    var loadMessage by remember { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val photoGrid = rememberLazyGridState()
    val highQuality by rememberGridPreviewQuality(photoGrid)
    LaunchedEffect(filter) { photoGrid.scrollToItem(0) }

    suspend fun reloadResults() {
        loading = true
        try {
            loadMessage = ""
            val (version, stored) = withContext(Dispatchers.IO) {
                topicPipelineVersion(PhotoClassificationEngine.classifier(context)) to PhotoTopicStore(context).use { it.results() }
            }
            val prepared = withContext(Dispatchers.Default) {
                images.mapNotNull { image -> stored[image.photo.source]?.takeIf {
                    it.imageVersion == image.version && it.classifierVersion == version
                }?.let { Triple(image, it.result, it.result.categoryPreview().first.id) } }.groupBy { it.third }
            }
            Snapshot.withMutableSnapshot {
                for ((category, entries) in prepared) {
                    val fresh = entries.filter { it.first.photo.source !in results }
                    results.putAll(fresh.associate { it.first.photo.source to it.second })
                    groups[category]?.addAll(fresh.map { it.first })
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { loadMessage = "读取合集暂时失败，请稍后重新打开" }
        finally { loading = false }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(images, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Subscribe before reading SQLite; results committed during the read are not lost.
            val pending = linkedMapOf<String, PhotoTopics>()
            launch(start = CoroutineStart.UNDISPATCHED) {
                TopicScanSession.updates.collect { update ->
                    if (versions[update.source] == update.imageVersion) pending[update.source] = update.result
                }
            }
            launch {
                while (true) {
                    delay(150)
                    if (pending.isNotEmpty()) {
                        val batch = pending.toMap(); pending.clear()
                        Snapshot.withMutableSnapshot { batch.forEach { (source, result) -> acceptResult(source, result) } }
                    }
                }
            }
            launch {
                TopicScanSession.status.map { it.running }.distinctUntilChanged().drop(1)
                    .filter { !it }.collect { reloadResults() }
            }
            // Returning from another app reloads events missed while this screen was stopped.
            reloadResults()
        }
    }

    val visible by remember(filter, groups) { derivedStateOf {
        groups[filter]?.toList().orEmpty().sortedByDescending { it.photo.addedAt }
    } }
    val selectedTitle = PhotoCategory.entries.firstOrNull { it.id == filter }?.label ?: "合集"
    BackHandler(enabled = filter != null) { filter = null }
    CompositionLocalProvider(LocalContentColor provides topicForeground) {
        Column(Modifier.fillMaxSize().background(topicBackground)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (filter != null) TextButton({ filter = null }) { Text("返回合集") }
                Text(selectedTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (filter != null) Text("${visible.size} 张照片", fontSize = 13.sp, color = topicForeground.copy(alpha = .7f))
            }
            if (loadMessage.isNotBlank()) Text(loadMessage, Modifier.padding(horizontal = 16.dp), fontSize = 12.sp)
            if (filter == null) {
                LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(PhotoCategory.entries, key = { it.id }) { category ->
                        val photos = groups.getValue(category.id)
                        TopicCategoryCard(category, photos.size, photos.firstOrNull()?.photo, artwork) { filter = category.id }
                    }
                }
            } else if (visible.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) {
                    Text(if (loading) "正在读取照片…" else "这个分类暂时没有照片")
                }
            } else LazyVerticalGrid(columns = GridCells.Fixed(3), state = photoGrid, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.photo.source }) { entry ->
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF171A15)).clickable {
                        onOpenPhoto(visible.map { it.photo }, entry.photo)
                    }) {
                        TopicPhoto(entry.photo, artwork, Modifier.fillMaxWidth().aspectRatio(1f), highQuality = highQuality)
                        Text(entry.photo.date?.toString() ?: "日期未知", Modifier.padding(start = 6.dp, top = 5.dp), fontSize = 12.sp)

                    }
                }
            }
        }
    }
}

@Composable
private fun TopicCategoryCard(category: PhotoCategory, count: Int, cover: MemoryPhoto?, artwork: ArtworkLoader, onClick: () -> Unit) {
    val tint = when (category) {
        PhotoCategory.PEOPLE -> Color(0xFF685653)
        PhotoCategory.ANIMAL -> Color(0xFF5B6651)
        PhotoCategory.SCENERY -> Color(0xFF455E60)
        PhotoCategory.FOOD -> Color(0xFF80634A)
        PhotoCategory.LIFE -> Color(0xFF655E75)
        PhotoCategory.DOCUMENT -> Color(0xFF5A646D)
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1.12f).clip(RoundedCornerShape(20.dp))
        .background(tint).border(1.dp, topicForeground.copy(alpha = .12f), RoundedCornerShape(20.dp))
        .clickable(role = Role.Button, onClickLabel = "查看${category.label}照片", onClick = onClick)
        .semantics { contentDescription = "${category.label}，$count 张照片" }) {
        if (cover != null) TopicPhoto(cover, artwork, Modifier.fillMaxSize())
        else Text(category.label.take(1), Modifier.align(Alignment.Center), color = topicForeground.copy(alpha = .22f),
            fontSize = 54.sp, fontWeight = FontWeight.Light)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(category.label, color = topicForeground, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text("$count 张照片", color = topicForeground.copy(alpha = .8f), fontSize = 12.sp)
        }
    }
}

@Composable
private fun TopicPhoto(photo: MemoryPhoto, artwork: ArtworkLoader, modifier: Modifier, scale: ContentScale = ContentScale.Crop, highQuality: Boolean = true) {
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    val bitmap by photoPreviewBitmap(photo, artwork, true, pixels, highQuality)
    Box(modifier.onSizeChanged { pixels = it }.background(Color(0xFF151712)), Alignment.Center) {
        if (bitmap != null) Image(requireNotNull(bitmap).asImageBitmap(), "照片原图", Modifier.fillMaxSize(), contentScale = scale,
            filterQuality = FilterQuality.Low)
        else Text("载入中", fontSize = 12.sp, color = topicForeground)
    }
}
