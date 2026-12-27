package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.AtomicFile
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun enqueueBatch(context: Context, id: String) {
    val work = OneTimeWorkRequestBuilder<BatchWorker>()
        .setInputData(workDataOf("batchId" to id))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.LINEAR, 45, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork("generation-$id", ExistingWorkPolicy.KEEP, work)
}

class BatchWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = MemoryStore(applicationContext)
        val id = inputData.getString("batchId") ?: return@withContext Result.failure()
        val plan = store.currentBatch() ?: return@withContext Result.success()
        if (plan.id != id || plan.phase in setOf(BatchPhase.READY, BatchPhase.FAILED)) {
            return@withContext Result.success()
        }
        val key = try {
            store.geminiKey()
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
        if (key.isNullOrBlank()) {
            store.updateBatch(id) { it.copy(message = "无法读取 API 密钥，请重新保存密钥再查询。") }
            return@withContext Result.success()
        }
        val api = GeminiBatchClient(key)
        try {
            when (plan.phase) {
                BatchPhase.PREPARING -> {
                    if (plan.cards.size !in 1..Q_BATCH_LIMIT) {
                        store.updateBatch(id) { it.copy(phase = BatchPhase.FAILED, message = "一次最多生成 $Q_BATCH_LIMIT 张，请重新选择。") }
                        return@withContext Result.success()
                    }
                    val input = plan.inputFile.ifBlank {
                        val requests = createRequestFile(plan)
                        try {
                            api.upload(requests, plan.label).also { file ->
                                store.updateBatch(id) { it.copy(inputFile = file) }
                            }
                        } finally {
                            requests.delete()
                        }
                    }
                    if (!store.reserveSubmission(id)) {
                        runCatching { api.removeFile(input) }
                        return@withContext Result.success()
                    }
                    val remote = api.submit(input, plan.label)
                    store.updateBatch(id) { it.copy(phase = BatchPhase.WAITING, remoteJob = remote, message = "") }
                    Result.retry()
                }
                BatchPhase.SUBMITTING -> {
                    // A previous process may have sent the request before losing its response.
                    val remote = api.findJob(plan.label)
                    if (remote != null) {
                        store.updateBatch(id) { it.copy(phase = BatchPhase.WAITING, remoteJob = remote, message = "") }
                        Result.retry()
                    } else {
                        store.updateBatch(id) { it.copy(message = "等待确认 Google 是否收到任务，系统不会重复提交。") }
                        if (runAttemptCount < 6) Result.retry() else Result.success()
                    }
                }
                BatchPhase.WAITING -> {
                    when (pollWaitingBatch(applicationContext, store, id)) {
                        BatchPollResult.TERMINAL -> Result.success()
                        BatchPollResult.PENDING -> Result.retry()
                    }
                }
                else -> Result.success()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: GoogleBatchHttpError) {
            val current = store.currentBatch() ?: return@withContext Result.success()
            when {
                error.status == 429 && current.phase == BatchPhase.SUBMITTING && plan.phase == BatchPhase.PREPARING -> {
                    store.updateBatch(id) { it.copy(phase = BatchPhase.PREPARING,
                        message = "Google 暂时限流，稍后重试。") }
                    if (runAttemptCount < 8) Result.retry() else Result.success()
                }
                error.status == 401 || error.status == 403 -> {
                    store.updateBatch(id) {
                        val phase = if (it.phase == BatchPhase.SUBMITTING && plan.phase == BatchPhase.PREPARING)
                            BatchPhase.PREPARING else it.phase
                        it.copy(phase = phase, message = "Google 拒绝访问，请检查 API 密钥和结算权限（${error.status}）。")
                    }
                    Result.success()
                }
                !error.retryable && current.phase != BatchPhase.WAITING &&
                    (current.phase != BatchPhase.SUBMITTING || plan.phase == BatchPhase.PREPARING) -> {
                    store.updateBatch(id) { it.copy(phase = BatchPhase.FAILED,
                        message = "Google 拒绝了批量请求（${error.status}）。") }
                    if (current.inputFile.isNotBlank()) runCatching { api.removeFile(current.inputFile) }
                    Result.success()
                }
                else -> {
                    store.updateBatch(id) { it.copy(message = "暂时无法读取 Google 批量状态（${error.status}）。") }
                    if (error.retryable && runAttemptCount < 8) Result.retry() else Result.success()
                }
            }
        } catch (error: IOException) {
            store.updateBatch(id) { it.copy(message = if (it.phase == BatchPhase.SUBMITTING)
                "提交结果待确认，系统会查询已有任务，避免重复扣费。"
            else "网络或文件读取暂时失败，将继续尝试。") }
            if (runAttemptCount < 8) Result.retry() else Result.success()
        } catch (_: SecurityException) {
            store.updateBatch(id) { it.copy(phase = BatchPhase.FAILED, message = "照片授权已失效，请重新授权相册。") }
            Result.success()
        }
    }

    private suspend fun createRequestFile(plan: BatchPlan): File {
        val file = File(applicationContext.cacheDir, "${plan.label}.jsonl")
        try {
            file.bufferedWriter().use { writer ->
                for ((key, card) in plan.cards.keyedCards()) {
                    currentCoroutineContext().ensureActive()
                    val bitmap = decodePhoto(applicationContext, Uri.parse(card.source), 1536)
                    try {
                        val jpg = ByteArrayOutputStream()
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, jpg)) throw IOException("照片压缩失败")
                        writer.appendLine(batchRequestLine(key,
                            Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP)))
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

}

internal enum class BatchPollResult { PENDING, TERMINAL }

private val batchPollLock = Mutex()

/** 查询一次 WAITING 批次的进度并落盘；成功或失败时下载/标记结果。 */
internal suspend fun pollWaitingBatch(context: Context, store: MemoryStore, id: String): BatchPollResult =
    batchPollLock.withLock {
        val plan = store.currentBatch() ?: return@withLock BatchPollResult.TERMINAL
        if (plan.id != id || plan.phase != BatchPhase.WAITING || plan.remoteJob.isBlank()) {
            return@withLock BatchPollResult.TERMINAL
        }
        val key = runCatching { store.geminiKey() }.getOrNull()
        if (key.isNullOrBlank()) {
            store.updateBatch(id) { it.copy(message = "无法读取 API 密钥，请重新保存密钥再查询。") }
            return@withLock BatchPollResult.TERMINAL
        }
        pollWaitingBatchLocked(context, store, GeminiBatchClient(key), plan)
    }

/** 前台查看进度时调用，静默处理网络错误；返回是否已到终态。 */
internal suspend fun refreshWaitingBatch(context: Context, store: MemoryStore, id: String): Boolean =
    batchPollLock.withLock {
        val plan = store.currentBatch() ?: return@withLock true
        if (plan.id != id || plan.phase != BatchPhase.WAITING || plan.remoteJob.isBlank()) return@withLock true
        val key = runCatching { store.geminiKey() }.getOrNull() ?: return@withLock false
        runCatching {
            withContext(Dispatchers.IO) {
                pollWaitingBatchLocked(context, store, GeminiBatchClient(key), plan) == BatchPollResult.TERMINAL
            }
        }.getOrDefault(false)
    }

private suspend fun pollWaitingBatchLocked(
    context: Context,
    store: MemoryStore,
    api: GeminiBatchClient,
    plan: BatchPlan,
): BatchPollResult {
    val id = plan.id
    val result = api.status(plan.remoteJob)
    store.updateBatch(id) { current ->
        if (current.phase != BatchPhase.WAITING) current
        else current.copy(
            total = result.total.takeIf { it > 0 } ?: current.total,
            succeeded = result.succeeded,
            failed = result.failed,
            remoteState = result.state,
            createdAtMillis = result.createdAtMillis ?: current.createdAtMillis,
        )
    }
    return when {
        isBatchSuccess(result.state) -> {
            val file = result.resultFile ?: throw IOException("Google 暂未提供批量结果文件")
            val cards = collectCards(context, api, plan, file, store)
            store.updateBatch(id) { current ->
                if (current.phase == BatchPhase.WAITING) current.copy(phase = BatchPhase.READY, cards = cards, message = "")
                else current
            }
            runCatching { api.removeFile(file) }
            if (plan.inputFile.isNotBlank()) runCatching { api.removeFile(plan.inputFile) }
            BatchPollResult.TERMINAL
        }
        isBatchFailure(result.state) -> {
            val reason = when {
                result.state.endsWith("EXPIRED") -> "已过期"
                result.state.endsWith("CANCELLED") -> "已取消"
                else -> "失败"
            }
            store.updateBatch(id) { current ->
                if (current.phase == BatchPhase.WAITING) current.copy(
                    phase = BatchPhase.FAILED,
                    message = "Google 批量任务未完成（$reason）。可以重新选图提交。",
                ) else current
            }
            if (plan.inputFile.isNotBlank()) runCatching { api.removeFile(plan.inputFile) }
            BatchPollResult.TERMINAL
        }
        else -> {
            if (plan.message.isNotEmpty()) store.updateBatch(id) { it.copy(message = "") }
            BatchPollResult.PENDING
        }
    }
}

private suspend fun collectCards(context: Context, api: GeminiBatchClient, plan: BatchPlan, file: String,
                                 store: MemoryStore): List<BatchCard> {
    val counter = BatchTokenCounter()
    val cards = plan.cards.keyedCards().toMutableMap()
    val directory = File(context.filesDir, "batch-art/${plan.id}")
    if (!directory.mkdirs() && !directory.isDirectory) throw IOException("无法保存插画")
    api.download(file) { reader ->
        reader.buffered().useLines { lines ->
            lines.filter(String::isNotBlank).forEach { line ->
                val output = runCatching { decodeBatchImage(line, counter) }.getOrNull() ?: return@forEach
                val card = cards[output.key] ?: return@forEach
                if (card.art.isNotBlank()) return@forEach
                val bytes = try { Base64.decode(output.imageData, Base64.DEFAULT) }
                    catch (_: IllegalArgumentException) { return@forEach }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@forEach
                val image = File(directory, "${output.key}.img")
                val atomic = AtomicFile(image)
                val stream = atomic.startWrite()
                try {
                    stream.write(bytes)
                    atomic.finishWrite(stream)
                } catch (error: IOException) {
                    atomic.failWrite(stream)
                    throw error
                }
                cards[output.key] = card.copy(art = image.absolutePath, story = output.story)
            }
        }
    }
    store.recordUsage(plan.remoteJob, counter)
    return cards.values.toList()
}
