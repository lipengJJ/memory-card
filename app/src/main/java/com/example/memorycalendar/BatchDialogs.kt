package com.example.memorycalendar

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun GenerateDialog(
    photos: List<MemoryPhoto>,
    initial: MemoryPhoto,
    store: MemoryStore,
    artwork: ArtworkLoader,
    onClose: () -> Unit,
    onQueued: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val choices = remember { listOf(initial) + photos.filterNot { it.source == initial.source } }
    var selected by remember { mutableStateOf(listOf(initial)) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var editKey by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!sending) onClose() },
        title = { Text(if (choices.size == 1) "生成 2K Q 图" else "生成 2K Q 图  ${selected.size} / $Q_BATCH_LIMIT") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (choices.size > 1) Text("选择照片，每次最多 $Q_BATCH_LIMIT 张。")
                if (choices.size == 1) {
                    val bitmap by produceState<android.graphics.Bitmap?>(null, initial.source) {
                        value = artwork.thumbnail(initial, original = true)
                    }
                    Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                        bitmap?.let { Image(it.asImageBitmap(), "准备生成 Q 图的照片", Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit) }
                    }
                } else LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(230.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(choices, key = { it.source }) { photo ->
                        val index = selected.indexOf(photo)
                        val bitmap by produceState<android.graphics.Bitmap?>(null, photo.source) {
                            value = artwork.thumbnail(photo, original = true)
                        }
                        Box(Modifier.aspectRatio(1f).clickable(enabled = !sending) {
                            when {
                                index >= 0 -> selected = selected - photo
                                selected.size < Q_BATCH_LIMIT -> selected = selected + photo
                                else -> { error = "一次最多选 $Q_BATCH_LIMIT 张"; return@clickable }
                            }
                            error = ""
                        }) {
                            bitmap?.let { Image(it.asImageBitmap(), photo.date.toString(), Modifier.matchParentSize(),
                                contentScale = ContentScale.Crop) }
                            if (index >= 0) {
                                val color = MaterialTheme.colorScheme.primary
                                Box(Modifier.matchParentSize().border(3.dp, color))
                                Box(Modifier.align(Alignment.TopEnd).size(24.dp).background(color, CircleShape),
                                    contentAlignment = Alignment.Center) {
                                    Text((index + 1).toString(), color = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                    }
                }
                Text("确认后将照片发送给 Google。本机按每张 ${money(BATCH_BUDGET_PER_IMAGE)} 预留预算，实际费用以 Google 账单为准。",
                    style = MaterialTheme.typography.bodySmall)
                if (editKey) OutlinedTextField(key, { key = it.take(200) }, label = { Text("Google API 密钥") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !sending)
                else TextButton({ editKey = true }, enabled = !sending) { Text("更换 API 密钥") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !sending && selected.size in 1..Q_BATCH_LIMIT && (!editKey || key.trim().length >= 10),
                onClick = {
                    sending = true
                    scope.launch {
                        try {
                            if (editKey) store.saveGeminiKey(key)
                            store.startBatch(selected)
                            onQueued()
                        } catch (failure: IllegalStateException) {
                            error = failure.message ?: "暂时无法保存任务。"
                        } catch (_: IOException) {
                            error = "保存任务失败，请重试。"
                        } catch (_: java.security.GeneralSecurityException) {
                            error = "无法保存 API 密钥。"
                        } finally { sending = false }
                    }
                }) { Text(if (sending) "正在提交…" else "确认生成 ${selected.size} 张") }
        },
        dismissButton = { TextButton(onClose, enabled = !sending) { Text("取消") } },
    )
}

@Composable
internal fun BatchStatusDialog(
    plan: BatchPlan,
    store: MemoryStore,
    artwork: ArtworkLoader,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editKey by remember(plan.id) { mutableStateOf(false) }
    var key by remember(plan.id) { mutableStateOf("") }
    var error by remember(plan.id) { mutableStateOf("") }
    var saving by remember(plan.id) { mutableStateOf(false) }
    val complete = plan.phase == BatchPhase.READY
    val failed = plan.phase == BatchPhase.FAILED
    val generated = plan.cards.count { it.art.isNotBlank() }
    val total = plan.total.takeIf { it > 0 } ?: plan.cards.size
    val done = (plan.succeeded + plan.failed).coerceIn(0, total)
    val pending = (total - done).coerceAtLeast(0)
    val now by produceState(
        initialValue = System.currentTimeMillis(),
        key1 = plan.id,
        key2 = plan.phase,
    ) {
        while (plan.phase == BatchPhase.WAITING || plan.phase == BatchPhase.SUBMITTING) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val status = when (plan.phase) {
        BatchPhase.PREPARING -> "等待网络或正在准备上传…"
        BatchPhase.SUBMITTING -> "正在提交给 Google…"
        BatchPhase.WAITING -> if (plan.remoteState.endsWith("PENDING")) {
            "Google 正在排队，稍后开始生成。"
        } else {
            "Google 正在批量生成。完成后可在这里预览。"
        }
        BatchPhase.READY -> "已生成 $generated / ${plan.cards.size} 张插画。失败的照片保留原图。"
        BatchPhase.FAILED -> "本次未完成，原有相册仍可浏览。"
    }

    LaunchedEffect(plan.id, plan.phase) {
        if (plan.phase != BatchPhase.WAITING) return@LaunchedEffect
        while (true) {
            val current = store.currentBatch()
            if (current?.id != plan.id || current.phase != BatchPhase.WAITING) break
            runCatching { refreshWaitingBatch(context, store, plan.id) }
            val after = store.currentBatch()
            if (after?.id != plan.id || after.phase != BatchPhase.WAITING) break
            delay(20_000)
        }
    }

    fun finish(useAlbum: Boolean) {
        saving = true
        scope.launch {
            try {
                store.finishBatch(plan.id, useAlbum)
                onClose()
            } catch (_: IOException) {
                error = "无法保存相册，请重试。"
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text(if (complete) "确认回忆" else "批量生图") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(status)
                if (plan.phase == BatchPhase.WAITING) {
                    if (total > 0) {
                        Text(buildString {
                            append("已完成 $done / $total 张")
                            if (plan.failed > 0) append(" · 失败 ${plan.failed} 张")
                            if (pending > 0) append(" · 待处理 $pending 张")
                        })
                        LinearProgressIndicator(
                            progress = { done.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (plan.createdAtMillis > 0L) {
                        val seconds = ((now - plan.createdAtMillis) / 1000).coerceAtLeast(0)
                        Text("已等待 ${elapsedLabel(seconds)}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Batch 通常几分钟到几小时完成，最长约 24 小时。", style = MaterialTheme.typography.bodySmall)
                }
                if (plan.message.isNotBlank()) Text(plan.message, style = MaterialTheme.typography.bodySmall)
                if (complete) {
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(260.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(plan.cards, key = { it.source }) { card ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                val image by produceState<Artwork?>(null, card.art, card.source) {
                                    value = artwork.load(MemoryPhoto(card.source, card.captured, artworkPath = card.art))
                                }
                                Box(Modifier.fillMaxWidth().aspectRatio(.8f)
                                    .background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
                                    image?.let {
                                        Image(it.image.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                    }
                                }
                                Text("${card.day.monthValue} 月 ${card.day.dayOfMonth} 日" + if (card.art.isBlank()) " · 原图" else "",
                                    fontSize = 11.sp, modifier = Modifier.padding(2.dp))
                            }
                        }
                    }
                } else if (!failed) {
                    if (editKey) {
                        OutlinedTextField(key, { key = it.take(200) }, label = { Text("Google API 密钥") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                        TextButton(enabled = key.trim().length >= 10 && !saving, onClick = {
                            scope.launch {
                                saving = true
                                try {
                                    store.saveGeminiKey(key)
                                    editKey = false
                                    key = ""
                                    enqueueBatch(context, plan.id)
                                } catch (_: IOException) {
                                    error = "无法保存 API 密钥。"
                                } catch (_: java.security.GeneralSecurityException) {
                                    error = "无法加密存储 API 密钥。"
                                } finally {
                                    saving = false
                                }
                            }
                        }) { Text("保存密钥") }
                    } else if (plan.message.isNotBlank()) {
                        TextButton({ editKey = true }) { Text("更换 API 密钥") }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                when {
                    complete -> finish(true)
                    failed -> finish(false)
                    plan.phase == BatchPhase.WAITING -> scope.launch {
                        saving = true
                        try {
                            refreshWaitingBatch(context, store, plan.id)
                        } finally {
                            saving = false
                        }
                    }
                    else -> enqueueBatch(context, plan.id)
                }
            }) { Text(if (complete) "确认使用" else if (failed) "关闭任务" else "查询进度") }
        },
        dismissButton = {
            if (complete) {
                TextButton(enabled = !saving, onClick = { finish(false) }) { Text("不使用这批") }
            } else {
                TextButton(enabled = !saving, onClick = onClose) { Text("稍后查看") }
            }
        },
    )
}

private fun money(mills: Int): String = String.format(Locale.US, "US\$%.3f", mills / 1000.0)

private fun elapsedLabel(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val secs = seconds % 60
    return when {
        hours > 0 -> "${hours} 小时 ${minutes} 分"
        minutes > 0 -> "${minutes} 分 ${secs} 秒"
        else -> "${secs} 秒"
    }
}
