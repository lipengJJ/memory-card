package com.example.memorycalendar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val storyInk = Color(0xFFFFF5E2)
private val storyCanvas = Color(0xFF242620)

@Composable
private fun StoryPhotoModeButton(featured: Boolean, count: Int, active: Boolean, onClick: () -> Unit) {
    val ink = if (active) Color(0xFF252720) else storyInk.copy(alpha = .75f)
    Row(Modifier.clip(RoundedCornerShape(20.dp))
        .background(if (active) storyInk else Color(0xFF34372F))
        .clickable(role = Role.Tab, onClick = onClick)
        .semantics { contentDescription = "${if (featured) "精选照片" else "关联照片"}，$count 张"; selected = active }
        .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(18.dp)) {
            if (featured) {
                val star = Path()
                for (point in 0 until 10) {
                    val angle = point * Math.PI / 5 - Math.PI / 2
                    val radius = if (point % 2 == 0) size.width * .46f else size.width * .2f
                    val x = center.x + (kotlin.math.cos(angle) * radius).toFloat()
                    val y = center.y + (kotlin.math.sin(angle) * radius).toFloat()
                    if (point == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                drawPath(star, ink)
            } else {
                drawRoundRect(ink, Offset(size.width * .05f, size.height * .04f),
                    Size(size.width * .69f, size.height * .72f), CornerRadius(size.width * .09f), style = Stroke(size.width * .09f))
                drawRoundRect(ink, Offset(size.width * .24f, size.height * .23f),
                    Size(size.width * .69f, size.height * .72f), CornerRadius(size.width * .09f), style = Stroke(size.width * .09f))
            }
        }
        Text("$count", color = ink, fontSize = 12.sp)
    }
}

@Composable
internal fun StoryMemoryContent(
    settings: MemorySettings, artwork: ArtworkLoader, album: List<MemoryPhoto>,
    onOpenPhoto: (List<MemoryPhoto>, MemoryPhoto) -> Unit,
    onGenerate: (MemoryPhoto) -> Unit,
    onCover: (MemoryPhoto?) -> Unit,
    onPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val catalog by StorySession.state.collectAsState()
    val stories = remember(catalog.stories) { catalog.stories.sortedByDescending { it.day } }
    val saved = remember(settings.photos) { settings.photos.associateBy { it.source } }
    val originals = remember(album) { album.mapTo(hashSetOf()) { it.source } }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = PhotoSourceSetSaver) { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var openedSnapshot by remember { mutableStateOf<MemoryStory?>(null) }
    var error by remember { mutableStateOf("") }
    val pager = rememberPagerState { maxOf(1, stories.size) }
    var openingPageSet by remember { mutableStateOf(false) }
    var listOpen by rememberSaveable { mutableStateOf(false) }
    val current = stories.getOrNull(pager.settledPage.coerceIn(0, maxOf(0, stories.lastIndex)))
    LaunchedEffect(stories.map { it.id }) {
        if (!openingPageSet && stories.isNotEmpty()) {
            val days = stories.map { runCatching { LocalDate.parse(it.day) }.getOrNull() }
            pager.scrollToPage(openingStoryIndex(days, LocalDate.now()))
            openingPageSet = true
        }
    }
    LaunchedEffect(Unit) {
        try { StorySession.load(context) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "读取故事失败，请稍后重试" }
        runCatching { StoryPosterQueue.refresh(context) }
    }
    LaunchedEffect(current, settings.photos, originals) { onCover(current?.coverMemory(saved, originals)) }
    LaunchedEffect(stories.map { it.id }) { selected = selected.intersect(stories.map { it.id }.toSet()) }
    BackHandler(enabled = selecting || listOpen) {
        if (selecting) { selecting = false; selected = emptySet() }
        else listOpen = false
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (stories.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when {
                        error.isNotBlank() -> error
                        !catalog.loaded -> "正在读取故事…"
                        !context.canReadPhotos() -> "允许读取照片后，自动整理值得回顾的故事"
                        catalog.running -> "正在根据已识别的照片整理故事"
                        else -> "同一天至少有 5 张合格照片时，会自动生成故事"
                    }, color = storyInk)
                    if (!context.canReadPhotos()) TextButton(onPermission) { Text("允许访问照片") }
                    else TextButton({ StorySession.enqueue(context) }) { Text("重新整理") }
                }
            }
        } else if (settings.memoryAlbum || selecting || listOpen) {
            val grid = rememberLazyGridState()
            val highQuality by rememberGridPreviewQuality(grid)
            val drag = Modifier.photoDragSelection(grid, stories.map { it.id }, selected) { selecting = true; selected = it }
            LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f).fillMaxWidth().then(drag), state = grid,
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(stories, key = { it.id }) { story ->
                    val cover = story.coverMemory(saved, originals)
                    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF30342B))
                        .border(if (story.id in selected) 2.dp else 0.dp, storyInk, RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button) {
                            if (selecting) selected = if (story.id in selected) selected - story.id else selected + story.id
                            else { opened = story.id; openedSnapshot = story }
                        }.semantics { contentDescription = "${story.title}，${story.photos.size} 张精选照片" }) {
                        StoryThumbnail(cover, artwork, false,
                            Modifier.fillMaxWidth().aspectRatio(1f), highQuality)
                        Text((if (selecting) if (story.id in selected) "✓ " else "○ " else "") + story.title,
                            Modifier.padding(horizontal = 12.dp, vertical = 12.dp), color = storyInk, fontSize = 15.sp, maxLines = 2)
                    }
                }
            }
        } else {
            val carouselHighQuality by rememberPagerPreviewQuality(pager)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val availableWidth = maxWidth
                val frame = minOf(availableWidth * .82f, maxHeight * .58f, 360.dp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalPager(pager, Modifier.fillMaxWidth(), pageSize = PageSize.Fixed(frame),
                        contentPadding = PaddingValues(horizontal = (availableWidth - frame) / 2), beyondViewportPageCount = 1,
                        key = { stories.getOrNull(it)?.id ?: "empty" }) { page ->
                        val story = stories.getOrNull(page) ?: return@HorizontalPager
                        story.coverMemory(saved, originals)?.let { photo ->
                            Print(photo, artwork, settings.tornPaper, frame,
                                (settings.showOriginal && !photo.generatedCover) || photo.artworkPath.isBlank(),
                                Modifier.graphicsLayer {
                                    val offset = (page - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                                    translationX = -offset * frame.toPx() * .11f
                                    scaleX = 1f - abs(offset) * .27f; scaleY = scaleX; rotationZ = offset * 4f
                                }.combinedClickable(onLongClick = { selected = setOf(story.id); selecting = true }, onClick = {
                                    if (page != pager.settledPage) scope.launch { pager.animateScrollToPage(page) }
                                    else { opened = story.id; openedSnapshot = story }
                                }).semantics { contentDescription = "打开故事：${story.title}" },
                                highQuality = carouselHighQuality)
                        }
                    }
                    current?.let { story ->
                        Text(story.title, Modifier.padding(top = 16.dp, start = 20.dp, end = 20.dp), color = storyInk, fontSize = 22.sp)
                        Text("${story.photos.size} 张精选", Modifier.padding(top = 8.dp), color = storyInk.copy(alpha = .7f), fontSize = 13.sp)
                    }
                }
            }
        }
        if (error.isNotBlank() && stories.isNotEmpty()) Text(error, color = storyInk, fontSize = 12.sp)
        if (stories.isNotEmpty()) {
            if (!settings.memoryAlbum && !selecting && !listOpen) {
                Text("${pager.settledPage + 1} / ${stories.size}",
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "查看故事列表") { listOpen = true }
                        .padding(vertical = 16.dp),
                    color = storyInk, fontSize = 14.sp, textAlign = TextAlign.Center)
            } else if (selecting || settings.memoryAlbum) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selecting) "已选 ${selected.size} 个故事" else "${stories.size} 个故事",
                        Modifier.weight(1f), color = storyInk, fontSize = 13.sp)
                    if (selecting) {
                        TextButton({ selecting = false; selected = emptySet() }) { Text("取消") }
                        TextButton({ confirm = true }, enabled = selected.isNotEmpty()) { Text("移出回忆") }
                    } else TextButton({ selecting = true }) { Text("选择") }
                }
            }
        }
    }
    val detail = stories.firstOrNull { it.id == opened } ?: openedSnapshot?.takeIf { it.id == opened }
    if (opened != null && detail != null) StoryDetail(detail, settings, artwork, album, saved, originals,
        onOpenPhoto, onGenerate, onClose = { opened = null; openedSnapshot = null })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("移出故事") },
        text = { Text("从回忆中移出 ${selected.size} 个故事？系统相册中的原图会保留。") },
        confirmButton = { TextButton({
            val ids = selected.toSet(); confirm = false
            scope.launch {
                try { StorySession.hide(context, ids); selecting = false; selected = emptySet() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "故事移出失败，请重试" }
            }
        }) { Text("移出") } }, dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
}

@Composable
private fun StoryThumbnail(photo: MemoryPhoto?, artwork: ArtworkLoader, original: Boolean, modifier: Modifier, highQuality: Boolean = true) {
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { pixels = it }.background(Color(0xFF1D1E1A)), Alignment.Center) {
        if (photo != null) {
            val bitmap by photoPreviewBitmap(photo, artwork, original || photo.artworkPath.isBlank(), pixels, highQuality)
            bitmap?.let { Image(it.asImageBitmap(), "故事封面", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}

@Composable
private fun StoryPosterSection(
    story: MemoryStory,
    artwork: ArtworkLoader,
    busy: Boolean,
    message: String,
    enabled: Boolean,
    failed: Boolean = false,
    onView: () -> Unit,
    onGenerate: () -> Unit,
) {
    if (story.posterPath.isNotBlank()) {
        val photo = remember(story.posterPath) { MemoryPhoto(source = story.posterPath, artworkPath = story.posterPath) }
        val bitmap by produceState<android.graphics.Bitmap?>(null, photo.artworkKey, busy) {
            value = artwork.load(photo, original = false, maxSide = 1600)?.image
        }
        Box(Modifier.fillMaxWidth().fillMaxHeight(.45f)
            .clickable(role = Role.Button, onClickLabel = "全屏查看壁纸", onClick = onView),
            contentAlignment = Alignment.Center) {
            val image = bitmap
            if (image == null) CircularProgressIndicator()
            else Image(image.asImageBitmap(), "Q 版组合壁纸", Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(0f, .65f))
            if (message.isNotBlank()) Text(message, Modifier.align(Alignment.BottomStart)
                .background(Color.Black.copy(alpha = .65f)).padding(10.dp), color = Color.White, fontSize = 12.sp)
        }
        return
    }
    val count = minOf(story.photos.size, STORY_POSTER_MAX_IMAGES)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
        .clip(RoundedCornerShape(16.dp)).background(Color(0xFF30342B)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Q 版组合壁纸", color = storyInk, fontSize = 15.sp)
                Text("把 $count 张精选照片合成一张壁纸",
                    color = storyInk.copy(alpha = .65f), fontSize = 12.sp)
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = storyInk)
                        Text(message.ifBlank { "正在生成…" }, color = storyInk.copy(alpha = .8f), fontSize = 12.sp)
                    }
                } else if (message.isNotBlank()) {
                    Text(message, color = storyInk.copy(alpha = .75f), fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onGenerate, enabled = enabled && !busy) {
                Text(if (busy) "生成中…" else if (failed) "重试" else "生成壁纸")
            }
        }
    }
}

@Composable
private fun StoryPosterDialog(story: MemoryStory, artwork: ArtworkLoader,
    busy: Boolean, enabled: Boolean, onRegenerate: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val photo = remember(story.posterPath) { MemoryPhoto(source = story.posterPath, artworkPath = story.posterPath) }
    val art by produceState<Artwork?>(null, photo.artworkKey) {
        value = artwork.load(photo, original = false, maxSide = 2200)
    }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            art?.let { Image(it.image.asImageBitmap(), "Q 版组合壁纸", Modifier.fillMaxSize().padding(top = 48.dp), contentScale = ContentScale.Fit) }
            if (art == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClose) { Text("关闭", color = Color.White) }
                TextButton(onRegenerate, enabled = enabled && !busy && !saving) {
                    Text(if (busy) "生成中…" else "重新生成", color = Color.White.copy(alpha = if (enabled && !busy && !saving) 1f else .5f))
                }
                TextButton(enabled = !saving, onClick = {
                    saving = true
                    message = ""
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                saveStoryPosterToGallery(context, story.posterPath, "memory-poster-${story.day.replace("-", "")}")
                            }
                            message = "已保存到相册 Pictures/记忆日签"
                        } catch (_: Exception) {
                            message = "保存失败，请重试"
                        } finally {
                            saving = false
                        }
                    }
                }) { Text(if (saving) "保存中…" else "保存到相册", color = Color.White) }
            }
            if (message.isNotBlank()) Text(message, Modifier.align(Alignment.BottomCenter).padding(24.dp), color = Color.White)
        }
    }
}

@Composable
private fun RelatedPolaroidReel(
    photos: List<MemoryPhoto>, story: MemoryStory, artwork: ArtworkLoader,
    title: String, featuredCount: Int, relatedCount: Int, showRelated: Boolean,
    onFeatured: () -> Unit, onRelated: () -> Unit,
    onGenerate: (MemoryPhoto) -> Unit, onOpen: (MemoryPhoto) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState()
    LaunchedEffect(story.id, title) { state.scrollToItem(0) }
    val active by remember(state, photos) {
        derivedStateOf {
            val layout = state.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - center) }
                ?.index?.coerceIn(0, photos.lastIndex) ?: 0
        }
    }
    Column(modifier.background(Color(0xFF292B25))) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val cardWidth = minOf(maxWidth * .61f, 250.dp)
            val cardHeight = minOf(maxHeight - 8.dp, cardWidth * 1.17f)
            LazyRow(state = state, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                flingBehavior = rememberSnapFlingBehavior(lazyListState = state, snapPosition = SnapPosition.Center)) {
                itemsIndexed(photos, key = { _, photo -> photo.source }) { index, photo ->
                    Column(Modifier.width(cardWidth).height(cardHeight)
                        .graphicsLayer {
                            val focused = index == active
                            scaleX = if (focused) 1f else .88f
                            scaleY = scaleX
                            rotationZ = if (focused) 0f else if (index % 2 == 0) -5f else 5f
                            alpha = if (focused) 1f else .72f
                        }
                        .background(Color(0xFFF2EEE3))
                        .border(1.dp, Color(0xFFFFF9EA))
                        .combinedClickable(role = Role.Button,
                            onClick = { onOpen(photo) },
                            onLongClick = { onGenerate(photo) })
                        .semantics { contentDescription = "查看$title ${index + 1} / ${photos.size}" }
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 8.dp)) {
                        StoryThumbnail(photo, artwork, true, Modifier.fillMaxWidth().weight(1f))
                        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${index + 1}", color = Color(0xFF575348), fontSize = 12.sp)
                            Text(story.day, color = Color(0xFF858073), fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (relatedCount > featuredCount) StoryPhotoModeButton(true, featuredCount, !showRelated, onFeatured)
            }
            Text("${(active + 1).toString().padStart(2, '0')} / ${photos.size.toString().padStart(2, '0')}",
                Modifier.padding(horizontal = 8.dp), color = Color(0xFFECD2A0), fontSize = 13.sp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (relatedCount > featuredCount) StoryPhotoModeButton(false, relatedCount, showRelated, onRelated)
            }
        }
    }
}

@Composable
private fun StoryDetail(story: MemoryStory, settings: MemorySettings, artwork: ArtworkLoader,
    album: List<MemoryPhoto>, saved: Map<String, MemoryPhoto>, originals: Set<String>,
    onOpenPhoto: (List<MemoryPhoto>, MemoryPhoto) -> Unit, onGenerate: (MemoryPhoto) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val selectedPhotos = remember(story, saved, originals) { story.photos.associate { it.source to it.memory(saved, originals) } }
    val relatedPhotos by produceState(selectedPhotos, story.related, album, saved, selectedPhotos) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val needed = story.related.toHashSet()
            val available = album.asSequence().filter { it.source in needed }.associate { raw ->
                raw.source to (saved[raw.source]?.copy(date = raw.date, addedAt = raw.addedAt) ?: raw)
            }
            story.related.mapNotNull { source -> (available[source] ?: selectedPhotos[source])?.let { source to it } }.toMap()
        }
    }
    var all by rememberSaveable(story.id) { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var posterConfirm by remember { mutableStateOf(false) }
    var showPoster by remember { mutableStateOf(false) }
    val posterJobs by StoryPosterQueue.jobs.collectAsState()
    val posterJob = posterJobs.filter { it.storyId == story.id }.maxByOrNull { it.createdAt }
    val posterBusy = posterJob?.phase?.pending == true
    val posterMessage = posterJob?.let { StoryPosterQueue.status(it, posterJobs) }.orEmpty()
    val posterFailed = posterJob?.phase == StoryPosterPhase.FAILED
    val hasRelated = relatedPhotos.size > selectedPhotos.size
    val showReel = all && hasRelated
    val map = if (showReel) relatedPhotos else selectedPhotos
    val photos = map.values.sortedBy { it.addedAt }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(storyCanvas).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val date = Instant.ofEpochMilli(story.startedAt).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日"))
            Text(date, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                color = storyInk, fontSize = 19.sp)
            StoryPosterSection(story, artwork, posterBusy, posterMessage, settings.batch == null,
                failed = posterFailed, onView = { showPoster = true }, onGenerate = { posterConfirm = true })
            Box(Modifier.fillMaxWidth().height(23.dp).background(storyCanvas), contentAlignment = Alignment.Center) {
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = storyInk.copy(alpha = .18f), thickness = 1.dp)
                Box(Modifier.size(6.dp).graphicsLayer { rotationZ = 45f }.background(Color(0xFFECD2A0)))
            }
            if (error.isNotBlank()) Text(error, Modifier.padding(horizontal = 18.dp), color = storyInk, fontSize = 12.sp)
            key(showReel) {
                RelatedPolaroidReel(photos, story, artwork, if (showReel) "关联照片" else "精选照片",
                    selectedPhotos.size, relatedPhotos.size, showReel,
                    onFeatured = { all = false }, onRelated = { all = true },
                    onGenerate = { photo ->
                        if (settings.batch == null && !posterBusy) onGenerate(photo)
                        else error = "当前有生成任务，请完成后再试"
                    },
                    onOpen = { photo -> onOpenPhoto(photos, photo) }, modifier = Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    if (showPoster) StoryPosterDialog(story, artwork, posterBusy, settings.batch == null,
        onRegenerate = { posterConfirm = true }, onClose = { showPoster = false })
    if (posterConfirm) AlertDialog(onDismissRequest = { posterConfirm = false }, title = { Text("生成 Q 版组合壁纸") },
        text = { Text("将把本故事的 ${story.photos.size} 张精选照片（最多 $STORY_POSTER_MAX_IMAGES 张）加入 Google Batch 任务，生成一张 9:16 的 2K Q 版壁纸。Batch 约五折，通常需要几分钟；最多同时处理 $STORY_POSTER_CONCURRENCY 个故事，超出会排队。单张预算约 US$0.035；故事文案和关联照片不会发送。") },
        confirmButton = { TextButton({
            posterConfirm = false
            showPoster = false
            error = ""
            scope.launch {
                try { StoryPosterQueue.enqueue(context, story.id) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "壁纸任务提交失败，请重试" }
            }
        }) { Text("确认生成") } },
        dismissButton = { TextButton({ posterConfirm = false }) { Text("取消") } })
}
