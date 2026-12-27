package com.example.memorycalendar

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.collectAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.io.IOException
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val canvasColor = Color(0xFF242620)
private val cream = Color(0xFFFFF5E2)
private val ink = Color(0xFF554B39)
private val copy = Color(0xFFFFF8E9)
private val onPhoto = TextStyle(shadow = Shadow(Color(0xDA191812), Offset(0f, 2f), 8f))

@Composable
internal fun ErrorScreen(message: String) {
    Box(Modifier.fillMaxSize().background(canvasColor).padding(24.dp), Alignment.Center) {
        Text(message, color = copy, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun MemoryHome(settings: MemorySettings, revision: Int, store: MemoryStore, artwork: ArtworkLoader) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(GalleryTab.Photos) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var batchOpen by rememberSaveable { mutableStateOf(false) }
    var classificationOpen by rememberSaveable { mutableStateOf(false) }
    var generation by remember { mutableStateOf<MemoryPhoto?>(null) }
    var preview by remember { mutableStateOf<MemoryPhoto?>(null) }
    var previewCollection by remember { mutableStateOf<List<MemoryPhoto>?>(null) }
    var previewFromStory by remember { mutableStateOf(false) }
    var albumColumns by rememberSaveable { mutableIntStateOf(5) }
    val albumGrid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var albumSelecting by rememberSaveable { mutableStateOf(false) }
    var albumSelected by rememberSaveable(stateSaver = PhotoSourceSetSaver) { mutableStateOf(emptySet<String>()) }
    var trashRequest by rememberSaveable(stateSaver = PhotoSourceSetSaver) { mutableStateOf(emptySet<String>()) }
    var reload by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf(false) }
    var storyCover by remember { mutableStateOf<MemoryPhoto?>(null) }
    val storyStateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val prefs = remember { context.getSharedPreferences("library", 0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload++ }
    val granted = context.canReadPhotos()
    val fullAccess = context.checkSelfPermission(photoPermissions.first()) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun permissions() {
        if (!fullAccess && (android.os.Build.VERSION.SDK_INT >= 34 && granted ||
                photoPermissions.any { (context as? android.app.Activity)?.shouldShowRequestPermissionRationale(it) == true })) launcher.launch(photoPermissions)
        else context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:${context.packageName}")))
    }
    LaunchedEffect(revision, reload) {
        if (!granted && !prefs.getBoolean("requested", false)) {
            prefs.edit().putBoolean("requested", true).apply(); launcher.launch(photoPermissions)
        }
        loadError = false
        try {
            val previousImages = AlbumSession.current?.images
            val hadStoryCache = StorySession.state.value.loaded
            AlbumSession.refresh(context.applicationContext)
            try {
                StorySession.load(context.applicationContext)
                StorySession.migrateAiFilter(context.applicationContext)
                if (!hadStoryCache || previousImages !== AlbumSession.current?.images) StorySession.enqueue(context.applicationContext)
            }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { StorySession.state.value = StorySession.state.value.copy(message = "故事读取失败，请稍后重试") }
            if (granted) {
                try { TopicScanSession.ensure(context.applicationContext, AlbumSession.current?.images.orEmpty()) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { TopicScanSession.status.value = TopicScanSession.status.value.copy(message = "照片分类稍后重试") }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { loadError = true }
    }
    val task = AlbumSession.current.takeIf { granted && !loadError }
    val batch = settings.batch
    LaunchedEffect(batch?.id) {
        if (batch != null && batch.phase !in setOf(BatchPhase.READY, BatchPhase.FAILED)) {
            enqueueBatch(context, batch.id)
            if (batch.phase == BatchPhase.WAITING) runCatching { refreshWaitingBatch(context, store, batch.id) }
        }
    }
    LaunchedEffect(settings.photos) { refreshWidget(context); StorySession.enqueue(context) }
    fun persist(write: suspend () -> Unit) {
        scope.launch { try { write() } catch (_: IOException) { snackbar.showSnackbar("保存失败，请重试。") } }
    }
    val saved = remember(settings.photos) { settings.photos.associateBy { it.source } }
    val album = remember(task, saved) { task?.images.orEmpty().map { image ->
        val raw = image.photo
        saved[raw.source]?.copy(date = raw.date, addedAt = raw.addedAt) ?: raw
    } }
    val memories = tab == GalleryTab.Memories
    val showOriginal = settings.showOriginal
    val preference = settings.background
    var manual by remember(preference.manual) { mutableIntStateOf(preference.manual) }
    val art by produceState<Artwork?>(null, storyCover?.artworkKey, memories, showOriginal, storyCover?.generatedCover) {
        val photo = storyCover
        value = if (memories && photo != null) artwork.load(photo, original = showOriginal && !photo.generatedCover, maxSide = 512) else null
    }
    val transparency = if (preference.automatic) automaticTransparency(art?.brightness ?: .57) else manual
    BackHandler(enabled = preview != null || memories || tab == GalleryTab.Collections || albumSelecting) {
        when {
            preview != null -> { preview = null; previewCollection = null; previewFromStory = false }
            tab == GalleryTab.Photos && albumSelecting -> { albumSelecting = false; albumSelected = emptySet() }
            else -> tab = GalleryTab.Photos
        }
    }
    Box(Modifier.fillMaxSize().background(canvasColor)) {
        if (memories && storyCover != null) Backdrop(art, transparency, preference.automatic)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Header { TaskProfileAvatar(batch != null) { settingsOpen = true } }
            if (memories) {
                storyStateHolder.SaveableStateProvider("story-memories") {
                    StoryMemoryContent(settings, artwork, album,
                        onOpenPhoto = { photos, photo -> previewCollection = photos; preview = photo; previewFromStory = true },
                        onGenerate = { generation = it }, onCover = { storyCover = it },
                        onPermission = ::permissions, modifier = Modifier.weight(1f).fillMaxWidth())
                }
            } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    tab == GalleryTab.Collections && granted && !loadError -> PhotoCollections(task?.images.orEmpty(), artwork) { group, photo ->
                        previewCollection = group; preview = photo; previewFromStory = false
                    }
                    album.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(when {
                            loadError -> "无法读取系统相册"
                            !granted -> "允许访问照片后，就能在这里浏览和整理故事"
                            task == null -> "正在读取系统相册…"
                            else -> "相册里还没有照片"
                        }, Modifier.padding(24.dp), color = copy, textAlign = TextAlign.Center)
                        if (!granted) Button(::permissions) { Text("允许访问照片") }
                        else TextButton({ reload++ }) { Text("刷新相册") }
                    }
                    else -> PhotoAlbumGrid(album, artwork, showOriginal, { preview = album[it]; previewFromStory = false }, albumColumns,
                        { albumColumns = it }, albumGrid, selectionMode = albumSelecting, selectedSources = albumSelected,
                        onToggleSelection = { i -> album.getOrNull(i)?.source?.let { source -> albumSelected = if (source in albumSelected) albumSelected - source else albumSelected + source } },
                        onSelectionChange = { albumSelecting = true; albumSelected = it }, modifier = Modifier.fillMaxSize())
                }
            }
            if (tab == GalleryTab.Photos && album.isNotEmpty()) PhotoSelectionBar(album.size, albumSelecting, albumSelected.size,
                onStart = { albumSelecting = true; albumSelected = emptySet() },
                onCancel = { albumSelecting = false; albumSelected = emptySet() }, onDelete = { trashRequest = albumSelected.toSet() })
            BottomTabs(tab) { preview = null; previewCollection = null; previewFromStory = false; albumSelecting = false; albumSelected = emptySet(); tab = it }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
    if (settingsOpen) SettingsDialog(task, batch, fullAccess, granted,
        onRetry = { StorySession.enqueue(context) }, onBatch = { batchOpen = true }, onClassification = { classificationOpen = true }, onRefresh = { StorySession.enqueue(context); reload++ },
        tornPaper = settings.tornPaper, automatic = preference.automatic, transparency = transparency,
        memoryAlbum = settings.memoryAlbum, showOriginal = showOriginal,
        onMemoryAlbum = { value -> persist { store.setMemoryAlbum(value) } }, onShowOriginal = { value -> persist { store.setShowOriginal(value) } },
        onPaper = { persist { store.setPaper(it) } }, onAutomatic = { persist { store.setBackground(BackgroundPreference(it, manual)) } },
        onManual = { manual = it }, onManualFinished = { persist { store.setBackground(BackgroundPreference(false, manual)) } },
        onConfigure = ::permissions, onClose = { settingsOpen = false })
    preview?.let { photo -> PhotoViewer((previewCollection ?: album).map { saved[it.source] ?: it }, photo, artwork, showOriginal,
        onOriginal = { value -> persist { store.setShowOriginal(value) } },
        onClose = { preview = null; previewCollection = null; previewFromStory = false },
        onGenerate = if (previewFromStory) { selected ->
            preview = null; previewCollection = null; previewFromStory = false; generation = selected
        } else null) }
    generation?.let { first -> GenerateDialog(listOf(first), first, store, artwork, { generation = null }) {
        generation = null; settingsOpen = true
    } }
    if (trashRequest.isNotEmpty()) AlbumTrashRequest(trashRequest) { result ->
        trashRequest = emptySet(); albumSelected = albumSelected - result.trashed
        if (result.complete) albumSelecting = false
        if (result.trashed.isNotEmpty()) task?.removeMemories(result.trashed)
        scope.launch {
            try {
                if (result.trashed.isNotEmpty()) {
                    StorySession.excludePhotos(context, result.trashed, permanentlyExclude = false)
                    store.removeMemories(result.trashed); refreshWidget(context)
                }
            } catch (_: IOException) { snackbar.showSnackbar("照片已移到回收站，故事信息稍后刷新") }
            finally { if (result.trashed.isNotEmpty()) reload++ }
            snackbar.showSnackbar(result.error ?: when {
                result.complete -> "已将 ${result.trashed.size} 张照片移到系统回收站"
                result.trashed.isNotEmpty() -> "已移入 ${result.trashed.size} 张，其余照片的选择已保留"
                else -> "已取消删除，选择已保留"
            })
        }
    }
    if (batchOpen && batch != null) MemorySettingsTheme { BatchStatusDialog(batch, store, artwork) { batchOpen = false } }
    if (classificationOpen) ClassificationStatusDialog(task?.images.orEmpty()) { classificationOpen = false }
}

@Composable
private fun TaskProfileAvatar(hasBatch: Boolean, onOpen: () -> Unit) {
    val classifying by remember { TopicScanSession.status.map { it.running }.distinctUntilChanged() }.collectAsState(false)
    val organizing by remember { StorySession.state.map { it.running }.distinctUntilChanged() }.collectAsState(false)
    ProfileAvatar(active = classifying || organizing || hasBatch, onClick = onOpen)
}

private enum class GalleryTab { Photos, Collections, Memories }

@Composable
private fun PhotoSelectionBar(total: Int, selecting: Boolean, selected: Int, onStart: () -> Unit,
    onCancel: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        if (selecting) Text("长按后滑动连续选择，滑至边缘自动滚动", color = copy.copy(alpha = .7f), fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selecting) "已选 $selected 张" else "$total 张照片", color = copy, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            if (selecting) {
                TextButton(onCancel) { Text("取消", color = cream) }
                Button(onDelete, enabled = selected > 0) { Text("删除") }
            } else TextButton(onStart) { Text("选择", color = cream) }
        }
    }
}

@Composable
internal fun PhotoAlbumGrid(
    photos: List<MemoryPhoto>,
    artwork: ArtworkLoader,
    showOriginal: Boolean,
    onSelect: (Int) -> Unit,
    columns: Int,
    onColumns: (Int) -> Unit,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    selectionMode: Boolean = false,
    selectedSources: Set<String> = emptySet(),
    onToggleSelection: (Int) -> Unit = {},
    onSelectionChange: (Set<String>) -> Unit = {},
    modifier: Modifier = Modifier,
    showDayHeadings: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val currentColumns by androidx.compose.runtime.rememberUpdatedState(columns)
    val highQuality by rememberGridPreviewQuality(grid)
    val groups = remember(photos) { groupPhotosForAlbum(photos) }
    val orderedSources = remember(groups) { groups.flatMap { it.photos }.map { it.source } }
    val dragSelection = Modifier.photoDragSelection(grid, orderedSources, selectedSources, onSelectionChange)
    val indexBySource = remember(photos) { photos.withIndex().associate { it.value.source to it.index } }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = grid,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
        modifier = modifier.then(dragSelection).semantics { stateDescription = "每行 $columns 张照片" }.pointerInput(Unit) {
            detectGridPinch { outward, centroid ->
                val anchor = grid.layoutInfo.visibleItemsInfo.minByOrNull { item ->
                    val dx = item.offset.x + item.size.width / 2f - centroid.x
                    val dy = item.offset.y + item.size.height / 2f - centroid.y
                    dx * dx + dy * dy
                }
                val next = nextAlbumColumns(currentColumns, outward)
                if (next != currentColumns) {
                    onColumns(next)
                    if (anchor != null) scope.launch {
                        // Item indices stay stable across column changes, including day headings.
                        grid.scrollToItem(anchor.index, -centroid.y.toInt().coerceAtLeast(0))
                    }
                }
            }
        },
    ) {
        groups.forEach { group ->
            if (showDayHeadings) item(key = "group-${group.date ?: "unknown"}", contentType = "day-heading", span = { GridItemSpan(maxLineSpan) }) {
                PhotoGroupHeader(group)
            }
            itemsIndexed(group.photos, key = { _, photo -> photo.source }, contentType = { _, _ -> "photo" }) { _, photo ->
                val original = showOriginal || photo.artworkPath.isBlank()
                PhotoGridTile(photo, artwork, original,
                    selected = if (selectionMode) photo.source in selectedSources else null, highQuality = highQuality,
                ) {
                    indexBySource[photo.source]?.let {
                        if (selectionMode) onToggleSelection(it) else onSelect(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoGroupHeader(group: PhotoGroup) {
    val label = photoGroupLabel(group.date, LocalDate.now())
    val text = if (group.place.isNullOrBlank()) label else "$label · ${group.place}"
    Text(
        text = text,
        color = copy,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun PhotoGridTile(
    photo: MemoryPhoto,
    artwork: ArtworkLoader,
    original: Boolean,
    selected: Boolean? = null,
    highQuality: Boolean = true,
    onClick: () -> Unit,
) {
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    val bitmap by photoPreviewBitmap(photo, artwork, original, pixels, highQuality)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .onSizeChanged { pixels = it }
            .background(Color(0xFF1D1E1A))
            .semantics { if (selected != null) stateDescription = if (selected) "已选中" else "未选中" }
            .clickable(role = Role.Button, onClickLabel = if (selected == null) "查看${photo.displayTitle}" else "切换选择") { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                photo.displayTitle,
                Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
            )
        }
        if (selected != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
                    .background(if (selected) cream else Color(0x88000000), CircleShape)
                    .border(1.dp, cream, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Text("✓", color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BottomTabs(tab: GalleryTab, onTab: (GalleryTab) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = copy.copy(alpha = .19f))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomTab("相册", tab == GalleryTab.Photos, Modifier.weight(1f)) { onTab(GalleryTab.Photos) }
            BottomTab("合集", tab == GalleryTab.Collections, Modifier.weight(1f)) { onTab(GalleryTab.Collections) }
            BottomTab("回忆", tab == GalleryTab.Memories, Modifier.weight(1f)) { onTab(GalleryTab.Memories) }
        }
    }
}

@Composable
private fun BottomTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 46.dp).clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.background(if (selected) cream else Color.Transparent, RoundedCornerShape(22.dp))
                .padding(horizontal = 22.dp, vertical = 9.dp),
        ) {
            Text(
                label,
                color = if (selected) ink else cream,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun ProfileAvatar(active: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClickLabel = "个人设置", onClick = onClick)
        .semantics { contentDescription = "个人头像与设置" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFE5D2A8))) {
            drawCircle(Color(0xFF5B614E), radius = size.width * .16f,
                center = Offset(size.width * .5f, size.height * .36f))
            drawOval(Color(0xFF5B614E), topLeft = Offset(size.width * .18f, size.height * .58f),
                size = androidx.compose.ui.geometry.Size(size.width * .64f, size.height * .54f))
        }
        if (active) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(7.dp)
            .background(cream, CircleShape))
    }
}

@Composable
private fun Header(options: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("记忆日签", color = copy, fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp, letterSpacing = 1.sp, maxLines = 1, style = onPhoto)
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                options()
            }
        }
        HorizontalDivider(color = copy.copy(alpha = .19f))
    }
}

@Composable
private fun Backdrop(artwork: Artwork?, transparency: Int, automatic: Boolean) {
    val opacity = (100 - transparency) / 100f
    Crossfade(artwork, animationSpec = tween(550), label = "回忆背景", modifier = Modifier.fillMaxSize()) { art ->
        if (art != null) {
            Image(art.backdrop.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.fillMaxSize().background(canvasColor))
        }
    }
    if (automatic) {
        val brush = Brush.verticalGradient(
            0f to Color(0xFF171C17).copy(alpha = maxOf(.62f, opacity)),
            .34f to Color(0xFF1C211A).copy(alpha = opacity),
            .65f to Color(0xFF171A15).copy(alpha = maxOf(.54f, opacity)),
            1f to Color(0xFF171913).copy(alpha = maxOf(.94f, opacity)),
        )
        Box(Modifier.fillMaxSize().background(brush))
    } else {
        Box(Modifier.fillMaxSize().background(Color(0xFF171913).copy(alpha = opacity)))
    }
}

private val tornEdge = GenericShape { size, _ ->
    val points = listOf(
        .02f to .035f, .13f to .018f, .23f to .03f, .35f to .013f, .45f to .025f,
        .57f to .011f, .67f to .028f, .78f to .014f, .88f to .024f, .98f to .019f,
        .991f to .14f, .978f to .27f, .994f to .4f, .98f to .53f, .997f to .67f,
        .978f to .81f, .991f to .96f, .89f to .984f, .78f to .975f, .67f to .995f,
        .56f to .975f, .45f to .99f, .34f to .975f, .24f to .99f, .13f to .975f,
        .022f to .985f, .013f to .89f, .023f to .78f, .009f to .67f, .023f to .56f,
        .008f to .44f, .023f to .33f, .011f to .22f,
    )
    moveTo(points.first().first * size.width, points.first().second * size.height)
    points.drop(1).forEach { (x, y) -> lineTo(x * size.width, y * size.height) }
    close()
}

@Composable
internal fun Print(
    photo: MemoryPhoto,
    artwork: ArtworkLoader,
    torn: Boolean,
    size: Dp,
    original: Boolean = false,
    modifier: Modifier,
    highQuality: Boolean = true,
) {
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    var loaded by remember(photo.artworkKey, original) { mutableStateOf(false) }
    val image by produceState<Bitmap?>(null, photo.artworkKey, artwork, original, pixels, highQuality) {
        if (pixels.width <= 0 || pixels.height <= 0) return@produceState
        loaded = false
        val cached = artwork.cachedPreview(photo, original, pixels.width, pixels.height)
        if (cached != null) {
            value = cached
            loaded = true
            return@produceState
        }
        val thumbnail = artwork.thumbnail(photo, original)
        value = thumbnail
        if (highQuality && (thumbnail == null ||
                needsSharperPreview(thumbnail.width, thumbnail.height, pixels.width, pixels.height))
        ) {
            artwork.preview(photo, original, pixels.width, pixels.height)?.let { value = it }
        }
        loaded = true
    }
    val shape = if (torn) tornEdge else RoundedCornerShape(2.dp)
    val date = photo.date
    val dateLabel = date?.let { "%02d.%02d".format(it.monthValue, it.dayOfMonth) }
    Column(
        modifier.width(size).aspectRatio(.8f).clip(shape).background(if (torn) Color(0xFFF2E3CB) else cream)
            .padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val imageModifier = Modifier.weight(1f).fillMaxWidth().clip(shape).onSizeChanged { pixels = it }
        if (image != null) {
            Image(requireNotNull(image).asImageBitmap(), photo.displayTitle, imageModifier,
                contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
        } else {
            Box(imageModifier.background(Color(0xFFE9DDC7)), Alignment.Center) {
                if (loaded) Text("照片无法读取", color = ink, fontSize = 12.sp)
            }
        }
        Row(Modifier.heightIn(min = 34.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (date != null) {
                Text(dateLabel.orEmpty(), color = ink, fontSize = 22.sp, fontFamily = FontFamily.Serif)
                Text(date.year.toString(), color = ink, fontSize = 11.sp)
            } else {
                Text("拍摄日期未知", color = ink, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun Details(photo: MemoryPhoto, edit: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (photo.place.isNotBlank()) {
            Box(Modifier.size(34.dp).background(cream, CircleShape), Alignment.Center) {
                Text(photo.sticker.ifBlank { placeSticker(photo.place) }, fontSize = 18.sp)
            }
            Text(photo.place, style = onPhoto, color = cream, fontSize = 11.sp,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, bottom = 7.dp))
        }
        if (photo.title.isNotBlank()) {
            Text(photo.title, style = onPhoto, fontFamily = FontFamily.Serif, color = copy,
                fontSize = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        if (photo.story.isNotBlank()) {
            Text(photo.story, style = onPhoto, color = copy, fontSize = 13.sp, lineHeight = 20.sp,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
        if (edit != null) {
            TextButton(edit, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                Text("编辑回忆", style = onPhoto, color = cream, fontSize = 12.sp)
            }
        }
    }
}

private fun placeSticker(place: String) = when {
    listOf("海", "岛", "沙滩").any { it in place } -> "🏝️"
    listOf("园", "森林", "山").any { it in place } -> "🌿"
    listOf("家", "住处").any { it in place } -> "🏡"
    listOf("咖啡", "餐厅", "茶").any { it in place } -> "☕"
    else -> "📍"
}

@Composable
private fun PagingDots(count: Int, index: Int, select: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val dotCount = minOf(7, count)
        val firstDot = (index - dotCount / 2).coerceIn(0, count - dotCount)
        repeat(dotCount) { position ->
            val item = firstDot + position
            val current = item == index
            Box(
                Modifier.size(width = 19.dp, height = 44.dp)
                    .semantics { contentDescription = "第 ${item + 1} 张" }
                    .clickable(role = Role.Button) { select(item) },
                Alignment.Center,
            ) {
                Box(Modifier.size(width = if (current) 15.dp else 5.dp, height = 5.dp)
                    .background(Color(0xAA242018), CircleShape)
                    .border(1.dp, Color(0x80242018), CircleShape)
                    .padding(1.dp)
                    .fillMaxSize()
                    .background(cream.copy(alpha = if (current) 1f else .70f), CircleShape))
            }
        }
    }
}
