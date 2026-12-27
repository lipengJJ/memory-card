package com.example.memorycalendar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val settingsBackground = Color(0xFF1D1F2B)
private val settingsSurface = Color(0xFF0D1019)
private val settingsForeground = Color(0xFFE4E3EC)
private val settingsSecondary = Color(0xFFB9BAC9)
private val settingsAccent = Color(0xFFC7C8F6)

@Composable
internal fun MemorySettingsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = settingsAccent, onPrimary = settingsSurface,
        background = settingsBackground, onBackground = settingsForeground, surface = settingsSurface,
        onSurface = settingsForeground, onSurfaceVariant = settingsSecondary,
        surfaceVariant = Color(0xFF282B38), outline = Color(0xFF646776)), content = content)
}

@Composable
private fun SettingsPage(title: String, onClose: () -> Unit, back: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MemorySettingsTheme {
            CompositionLocalProvider(LocalContentColor provides settingsForeground) {
                Column(Modifier.fillMaxSize().background(settingsBackground).windowInsetsPadding(WindowInsets.safeDrawing)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (back) TextButton(onClose) { Text("返回设置") }
                        Text(title, Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        if (!back) TextButton(onClose, Modifier.semantics { contentDescription = "关闭设置" }) {
                            Text("×", color = settingsSecondary, fontSize = 32.sp)
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(settingsSurface), content = content)
}

@Composable
private fun SettingsDivider(start: Dp = 64.dp) =
    HorizontalDivider(Modifier.padding(start = start), color = settingsBackground, thickness = 1.dp)

private enum class SettingsSymbol { PHOTO, GENERATE, CLASSIFY, SELECT, DISPLAY, ACCESS, REFRESH }

@Composable
private fun SettingsGlyph(symbol: SettingsSymbol, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val w = size.width
        val c = settingsSecondary
        val stroke = Stroke(width = w * .075f)
        when (symbol) {
            SettingsSymbol.CLASSIFY -> for (y in 0..1) for (x in 0..1) {
                drawRoundRect(c, Offset(w * (.07f + x * .5f), w * (.07f + y * .5f)),
                    Size(w * .35f, w * .35f), CornerRadius(w * .07f), style = stroke)
            }
            SettingsSymbol.GENERATE -> {
                val p = Path().apply {
                    moveTo(w * .5f, 0f); lineTo(w * .65f, w * .35f); lineTo(w, w * .5f)
                    lineTo(w * .65f, w * .65f); lineTo(w * .5f, w)
                    lineTo(w * .35f, w * .65f); lineTo(0f, w * .5f); lineTo(w * .35f, w * .35f); close()
                }
                drawPath(p, c)
            }
            SettingsSymbol.DISPLAY -> {
                drawCircle(c, w * .22f, style = stroke)
                for (i in 0..7) {
                    val a = i * Math.PI / 4
                    drawLine(c, Offset(w * .5f + cos(a).toFloat() * w * .36f, w * .5f + sin(a).toFloat() * w * .36f),
                        Offset(w * .5f + cos(a).toFloat() * w * .49f, w * .5f + sin(a).toFloat() * w * .49f), stroke.width)
                }
            }
            SettingsSymbol.SELECT -> {
                drawCircle(c, w * .43f, style = stroke)
                drawLine(c, Offset(w * .25f, w * .5f), Offset(w * .43f, w * .67f), stroke.width)
                drawLine(c, Offset(w * .43f, w * .67f), Offset(w * .76f, w * .33f), stroke.width)
            }
            SettingsSymbol.ACCESS -> {
                val p = Path().apply {
                    moveTo(w * .5f, w * .03f); lineTo(w * .89f, w * .2f); lineTo(w * .82f, w * .64f)
                    quadraticTo(w * .7f, w * .87f, w * .5f, w * .97f)
                    quadraticTo(w * .3f, w * .87f, w * .18f, w * .64f); lineTo(w * .11f, w * .2f); close()
                }
                drawPath(p, c, style = stroke); drawCircle(c, w * .1f)
            }
            SettingsSymbol.REFRESH -> {
                drawArc(c, 35f, 290f, false, Offset(w * .1f, w * .1f), Size(w * .8f, w * .8f), style = stroke)
                drawLine(c, Offset(w * .91f, w * .18f), Offset(w * .91f, w * .48f), stroke.width)
                drawLine(c, Offset(w * .91f, w * .48f), Offset(w * .62f, w * .43f), stroke.width)
            }
            SettingsSymbol.PHOTO -> {
                drawRoundRect(c, Offset(w * .05f, w * .1f), Size(w * .9f, w * .8f), CornerRadius(w * .1f), style = stroke)
                drawCircle(c, w * .09f, Offset(w * .3f, w * .35f))
                val p = Path().apply { moveTo(w * .12f, w * .8f); lineTo(w * .45f, w * .48f); lineTo(w * .65f, w * .67f); lineTo(w * .82f, w * .5f) }
                drawPath(p, c, style = stroke)
            }
        }
    }
}

@Composable
private fun SettingsRow(title: String, subtitle: String, symbol: SettingsSymbol, onClick: (() -> Unit)? = null) {
    val action = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 86.dp).padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        SettingsGlyph(symbol)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 12.sp, color = settingsSecondary)
        }
        if (onClick != null) Text("›", color = settingsSecondary, fontSize = 28.sp)
    }
}

@Composable
private fun classificationCount(images: List<LibraryImage>, status: TopicScanStatus): Int? {
    val context = LocalContext.current.applicationContext
    val cached by produceState<Int?>(null, images, status.total) {
        if (status.total == images.size && status.total > 0) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val version = topicPipelineVersion(PhotoClassificationEngine.classifier(context))
                PhotoTopicStore(context).use { images.size - it.pending(images, version, Long.MAX_VALUE).size }
            }.getOrNull()
        }
    }
    return if (status.total > 0 && (status.running || status.total == images.size)) status.completed.coerceIn(0, images.size) else cached
}

private fun classificationSubtitle(completed: Int?, total: Int, paused: Boolean): String {
    if (completed == null) return "正在读取识别进度…"
    val percent = if (total == 0) 0 else completed * 100 / total
    return "已识别 $completed / $total 张 · $percent%" + if (paused) " · 已暂停" else ""
}

@Composable
private fun GenerationUsageGroup() {
    val context = LocalContext.current.applicationContext
    val usage by remember(context) { MemoryStore(context).generationUsage }.collectAsState(initial = null)
    fun dollars(mills: Int) = String.format(java.util.Locale.US, "US\$%.3f", mills / 1000.0)
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("本月生图用量", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            val data = usage
            if (data == null) {
                Text("正在读取用量…", color = settingsSecondary, fontSize = 13.sp)
                return@Column
            }
            val count = data.tokens?.let { String.format(java.util.Locale.US, "%,d", it) }
            Text(if (count == null) "Token 用量暂无记录" else "已用 $count tokens",
                color = settingsAccent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("已预占 ${dollars(data.reserved)} / ${dollars(MONTHLY_IMAGE_BUDGET)}",
                color = settingsSecondary, fontSize = 13.sp)
            LinearProgressIndicator(progress = { data.reserved.toFloat() / MONTHLY_IMAGE_BUDGET },
                modifier = Modifier.fillMaxWidth(), color = settingsAccent, trackColor = settingsBackground)
            Text("剩余 ${dollars(data.remaining)} · 按每张 ${dollars(STORY_POSTER_BUDGET_MILLS)} 估算",
                color = settingsSecondary, fontSize = 13.sp)
            Text("预计还可生成 ${data.posters} 张 $STORY_POSTER_SIZE 壁纸",
                color = settingsAccent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("Token 仅统计更新后本机收到的 Gemini 生图回执，实际费用以 Google 账单为准。",
                color = settingsSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
internal fun SettingsDialog(
    task: AlbumTask?, batch: BatchPlan?, fullAccess: Boolean, granted: Boolean,
    onRetry: () -> Unit, onBatch: () -> Unit, onClassification: () -> Unit, onRefresh: () -> Unit,
    tornPaper: Boolean, automatic: Boolean, transparency: Int, onPaper: (Boolean) -> Unit,
    onAutomatic: (Boolean) -> Unit, onManual: (Int) -> Unit, onManualFinished: () -> Unit,
    onConfigure: () -> Unit, onClose: () -> Unit,
    memoryAlbum: Boolean, showOriginal: Boolean, onMemoryAlbum: (Boolean) -> Unit, onShowOriginal: (Boolean) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val classification by TopicScanSession.status.collectAsState()
    val images = task?.images.orEmpty()
    val count = classificationCount(images, classification)
    var displayOpen by rememberSaveable { mutableStateOf(false) }
    var selectionOpen by rememberSaveable { mutableStateOf(false) }
    val stories by StorySession.state.collectAsState()
    val posterJobs by StoryPosterQueue.jobs.collectAsState()
    LaunchedEffect(Unit) { runCatching { StoryPosterQueue.refresh(context) } }
    SettingsPage("设置", onClose) {
        SettingsGroup {
            Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(56.dp).background(settingsAccent.copy(alpha = .14f), CircleShape), Alignment.Center) {
                    SettingsGlyph(SettingsSymbol.PHOTO, Modifier.size(30.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("我的记忆", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("${images.size} 张照片 · ${stories.stories.size} 个故事", color = settingsSecondary, fontSize = 13.sp)
                }
            }
        }
        GenerationUsageGroup()
        SettingsGroup {
            SettingsRow("分类识别", if (granted) classificationSubtitle(count, images.size, TopicScanSession.paused(context))
                else "允许访问照片后自动识别", SettingsSymbol.CLASSIFY, onClassification)
            SettingsDivider()
            SettingsRow("Q 图生成", when (batch?.phase) {
                null -> "暂无进行中的任务"
                BatchPhase.PREPARING -> "正在准备照片"
                BatchPhase.SUBMITTING -> "正在提交任务"
                BatchPhase.WAITING -> "已完成 ${batch.succeeded + batch.failed} / ${batch.cards.size} 张"
                BatchPhase.READY -> "已生成 ${batch.succeeded} 张，等待使用"
                BatchPhase.FAILED -> "本次生成未完成"
            }, SettingsSymbol.GENERATE, if (batch == null) null else onBatch)
            SettingsDivider()
            SettingsRow("故事 Q 版壁纸", when {
                posterJobs.any { it.phase == StoryPosterPhase.FAILED } &&
                    posterJobs.none { it.phase == StoryPosterPhase.QUEUED || it.inFlight } -> "有任务失败，可回到故事详情重试"
                posterJobs.isEmpty() -> "暂无任务"
                else -> "进行中 ${posterJobs.count { it.inFlight }} · 排队 ${posterJobs.count { it.phase == StoryPosterPhase.QUEUED }}（最多 $STORY_POSTER_CONCURRENCY 个并发）"
            }, SettingsSymbol.GENERATE)
            SettingsDivider()
            SettingsRow("故事整理", when {
                !granted -> "允许访问照片后自动整理"
                stories.running -> "正在按日期整理故事"
                stories.message.isNotBlank() -> stories.message
                stories.loaded -> "已整理 ${stories.stories.size} 个故事"
                else -> "等待照片识别后自动整理"
            }, SettingsSymbol.SELECT, { selectionOpen = true })
        }
        SettingsGroup {
            SettingsRow("照片访问", if (fullAccess) "已允许访问所有照片" else if (granted) "仅可访问选中的照片" else "尚未授权",
                SettingsSymbol.ACCESS, onConfigure)
            SettingsDivider()
            SettingsRow("显示设置", "${if (memoryAlbum) "相册" else "轮播"} · ${if (showOriginal) "原图" else "优先 Q 图"}",
                SettingsSymbol.DISPLAY, { displayOpen = true })
            SettingsDivider()
            SettingsRow("刷新相册", "同步新增或变化的照片", SettingsSymbol.REFRESH, onRefresh)
        }
    }
    if (displayOpen) SettingsPage("显示设置", { displayOpen = false }, back = true) {
        Text("回忆浏览方式", Modifier.padding(horizontal = 8.dp), color = settingsSecondary, fontSize = 13.sp)
        SettingsGroup {
            listOf(false to "轮播", true to "相册").forEachIndexed { index, (album, label) ->
                if (index > 0) SettingsDivider(start = 22.dp)
                Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onMemoryAlbum(album) }
                    .padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 16.sp)
                    RadioButton(selected = memoryAlbum == album, onClick = null)
                }
            }
        }
        Text("照片显示方式", Modifier.padding(horizontal = 8.dp), color = settingsSecondary, fontSize = 13.sp)
        SettingsGroup {
            listOf(false to "优先显示 Q 图", true to "始终显示原图").forEachIndexed { index, (original, label) ->
                if (index > 0) SettingsDivider(start = 22.dp)
                Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onShowOriginal(original) }
                    .padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 16.sp)
                    RadioButton(selected = showOriginal == original, onClick = null)
                }
            }
        }
        Text("未生成 Q 图的照片会显示原图。只要故事里有生成的 Q 版本（单张 Q 图或组合壁纸），故事封面固定使用 Q 图；这里主要影响照片网格和大图。",
            Modifier.padding(horizontal = 8.dp), color = settingsSecondary, fontSize = 12.sp)
        Text("相纸样式", Modifier.padding(horizontal = 8.dp), color = settingsSecondary, fontSize = 13.sp)
        SettingsGroup {
            listOf(false to "拍立得", true to "不规则边").forEachIndexed { index, (torn, label) ->
                if (index > 0) SettingsDivider(start = 22.dp)
                Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onPaper(torn) }
                    .padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 16.sp)
                    RadioButton(selected = tornPaper == torn, onClick = null)
                }
            }
        }
        Text("回忆背景", Modifier.padding(horizontal = 8.dp), color = settingsSecondary, fontSize = 13.sp)
        SettingsGroup {
            Row(Modifier.fillMaxWidth().toggleable(automatic, role = Role.Switch, onValueChange = onAutomatic)
                .padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("自动调整背景", fontSize = 16.sp)
                    Text("根据照片亮度调整", fontSize = 12.sp, color = settingsSecondary)
                }
                Switch(automatic, onCheckedChange = null)
            }
            SettingsDivider(start = 22.dp)
            Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("遮罩透明度", fontSize = 16.sp); Text("$transparency%", color = settingsSecondary, fontSize = 14.sp)
                }
                Slider(transparency.toFloat(), { onManual(it.roundToInt()) }, valueRange = 0f..100f,
                    onValueChangeFinished = onManualFinished, enabled = !automatic,
                    modifier = Modifier.semantics { contentDescription = "遮罩透明度" })
            }
        }
    }
    if (selectionOpen) SettingsPage("故事整理", { selectionOpen = false }, back = true) {
        SettingsGroup {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("已整理 ${stories.stories.size} 个故事", fontSize = 20.sp)
                if (stories.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stories.message.ifBlank { "按完整拍摄日期归组，每天一个故事，结合分类、相似度和画质精选照片。" },
                    color = settingsSecondary, fontSize = 13.sp)
                Text("故事按日期倒序排列，总数不限。同一天至少 5 张合格照片才创建故事，最多精选 5 张；整理出一个就显示一个，其余后台继续。", color = settingsSecondary, fontSize = 13.sp)
                TextButton(onRetry, enabled = !stories.running) { Text("重新整理故事") }
                TextButton(onRefresh) { Text("刷新相册") }
            }
        }
    }
}

@Composable
internal fun ClassificationStatusDialog(images: List<LibraryImage>, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val status by TopicScanSession.status.collectAsState()
    val count = classificationCount(images, status)
    SettingsPage("分类识别", onClose, back = true) {
        SettingsGroup {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(classificationSubtitle(count, images.size, TopicScanSession.paused(context)), fontSize = 18.sp)
                if (count != null && images.isNotEmpty()) LinearProgressIndicator(
                    progress = { count.toFloat() / images.size }, modifier = Modifier.fillMaxWidth())
                Text(status.message.ifBlank { "自动整理为人物、动物、风景、食物、生活、截图/文档" }, color = settingsSecondary, fontSize = 13.sp)
                Text("仅在本机识别，关闭页面后继续处理。", color = settingsSecondary, fontSize = 13.sp)
                if (status.running) TextButton({ TopicScanSession.pause(context) }) { Text("暂停识别") }
                else TextButton({ TopicScanSession.start(context) }, enabled = images.isNotEmpty()) {
                    Text(if (TopicScanSession.paused(context)) "继续识别" else "检查新照片")
                }
            }
        }
        SettingsGroup {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("后台运行", fontSize = 18.sp)
                Text("若切换应用后进度停止，请在系统的应用耗电管理中允许后台活动。首次整理期间会持续使用电量，完成或暂停后停止。", color = settingsSecondary, fontSize = 13.sp)
                TextButton({
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:${context.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("打开系统应用设置") }
                Text("开启进度通知，让系统和你都能看到正在执行的分类任务。", color = settingsSecondary, fontSize = 13.sp)
                TextButton({
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("分类进度通知设置") }
            }
        }
    }
}
