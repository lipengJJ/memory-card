package com.example.memorycalendar

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

internal const val STORY_POSTER_CONCURRENCY = 10
private const val STORY_POSTER_WORK = "story-poster-batch"

internal enum class StoryPosterPhase { QUEUED, PREPARING, SUBMITTING, WAITING, READY, FAILED }

internal val StoryPosterPhase.inFlight: Boolean
    get() = this == StoryPosterPhase.PREPARING || this == StoryPosterPhase.SUBMITTING ||
        this == StoryPosterPhase.WAITING

internal val StoryPosterPhase.pending: Boolean
    get() = inFlight || this == StoryPosterPhase.QUEUED

internal data class StoryPosterJob(
    val id: String,
    val storyId: String,
    val title: String,
    val phase: StoryPosterPhase,
    val inputFile: String = "",
    val remoteJob: String = "",
    val message: String = "",
    val reserved: Boolean = false,
    val remoteState: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val label get() = "memory-story-poster-$id"
    val inFlight get() = phase.inFlight
    val pending get() = phase.pending
}

internal fun storyPosterJobsToPromote(
    jobs: List<StoryPosterJob>,
    limit: Int = STORY_POSTER_CONCURRENCY,
): List<StoryPosterJob> {
    val active = jobs.count { it.inFlight }
    if (active >= limit) return emptyList()
    return jobs.filter { it.phase == StoryPosterPhase.QUEUED }
        .sortedBy { it.createdAt }
        .take(limit - active)
}

internal class StoryPosterStore(context: Context) : SQLiteOpenHelper(context, "story-poster.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) = create(db)
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = create(db)

    private fun create(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS jobs(" +
            "id TEXT PRIMARY KEY, story_id TEXT NOT NULL, title TEXT NOT NULL, phase TEXT NOT NULL, " +
            "input_file TEXT NOT NULL DEFAULT '', remote_job TEXT NOT NULL DEFAULT '', " +
            "message TEXT NOT NULL DEFAULT '', reserved INTEGER NOT NULL DEFAULT 0, " +
            "remote_state TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
    }

    fun jobs(): List<StoryPosterJob> = queryJobs(readableDatabase, null, null)

    fun enqueue(story: MemoryStory): StoryPosterJob {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val active = queryJobs(db, "story_id=? AND phase IN ('QUEUED','PREPARING','SUBMITTING','WAITING')",
                arrayOf(story.id)).firstOrNull()
            if (active != null) {
                db.setTransactionSuccessful()
                return active
            }
            db.execSQL("DELETE FROM jobs WHERE story_id=? AND phase IN ('READY','FAILED')", arrayOf(story.id))
            val now = System.currentTimeMillis()
            val job = StoryPosterJob(UUID.randomUUID().toString(), story.id, story.title,
                StoryPosterPhase.QUEUED, createdAt = now, updatedAt = now)
            db.execSQL("INSERT INTO jobs VALUES(?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(
                job.id, job.storyId, job.title, job.phase.name, job.inputFile, job.remoteJob,
                job.message, 0, job.remoteState, job.createdAt, job.updatedAt,
            ))
            db.setTransactionSuccessful()
            return job
        } finally {
            db.endTransaction()
        }
    }

    fun update(id: String, change: (StoryPosterJob) -> StoryPosterJob): StoryPosterJob? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = queryJobs(db, "id=?", arrayOf(id)).firstOrNull() ?: return null
            val updated = change(current).copy(updatedAt = System.currentTimeMillis())
            db.execSQL("UPDATE jobs SET phase=?, input_file=?, remote_job=?, message=?, reserved=?, remote_state=?, updated_at=? WHERE id=?",
                arrayOf<Any?>(
                    updated.phase.name, updated.inputFile, updated.remoteJob, updated.message,
                    if (updated.reserved) 1 else 0, updated.remoteState, updated.updatedAt, id,
                ))
            db.setTransactionSuccessful()
            return updated
        } finally {
            db.endTransaction()
        }
    }

    fun remove(id: String) {
        writableDatabase.delete("jobs", "id=?", arrayOf(id))
    }

    private fun queryJobs(db: SQLiteDatabase, selection: String?, args: Array<String>?): List<StoryPosterJob> =
        buildList {
            val where = if (selection.isNullOrBlank()) "" else " WHERE $selection"
            db.rawQuery("SELECT id,story_id,title,phase,input_file,remote_job,message,reserved,remote_state,created_at,updated_at FROM jobs$where ORDER BY created_at ASC", args)
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        add(StoryPosterJob(
                            id = cursor.getString(0),
                            storyId = cursor.getString(1),
                            title = cursor.getString(2),
                            phase = runCatching { StoryPosterPhase.valueOf(cursor.getString(3)) }
                                .getOrDefault(StoryPosterPhase.FAILED),
                            inputFile = cursor.getString(4),
                            remoteJob = cursor.getString(5),
                            message = cursor.getString(6),
                            reserved = cursor.getInt(7) != 0,
                            remoteState = cursor.getString(8),
                            createdAt = cursor.getLong(9),
                            updatedAt = cursor.getLong(10),
                        ))
                    }
                }
        }
}

internal object StoryPosterQueue {
    val jobs = MutableStateFlow<List<StoryPosterJob>>(emptyList())

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        jobs.value = StoryPosterStore(context.applicationContext).use { it.jobs() }
    }

    suspend fun enqueue(context: Context, storyId: String): StoryPosterJob = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val story = StoryStore(app).use { db ->
            db.records().firstOrNull { it.story.id == storyId && !it.hidden }?.story
        } ?: throw IllegalStateException("故事不存在或已被移除")
        if (story.photos.isEmpty()) throw IllegalStateException("这个故事的精选照片为空")
        val job = StoryPosterStore(app).use { store ->
            val created = store.enqueue(story)
            jobs.value = store.jobs()
            created
        }
        enqueueStoryPosterWorker(app)
        job
    }

    fun status(job: StoryPosterJob, all: List<StoryPosterJob>): String {
        if (job.message.isNotBlank()) return job.message
        return when (job.phase) {
            StoryPosterPhase.QUEUED -> "排队中，当前 ${all.count { it.inFlight }} 个任务进行中（最多 $STORY_POSTER_CONCURRENCY 个并发）"
            StoryPosterPhase.PREPARING -> "正在准备 5 张照片并上传…"
            StoryPosterPhase.SUBMITTING -> "正在提交 Google Batch 任务…"
            StoryPosterPhase.WAITING -> if (job.remoteState.endsWith("PENDING")) "Google Batch 正在排队"
                else "Google Batch 正在生成…"
            StoryPosterPhase.READY -> "Q 版组合壁纸已生成"
            StoryPosterPhase.FAILED -> "壁纸生成失败，可以重试"
        }
    }
}

private fun enqueueStoryPosterWorker(context: Context) {
    val work = OneTimeWorkRequestBuilder<StoryPosterBatchWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(STORY_POSTER_WORK, ExistingWorkPolicy.KEEP, work)
}

class StoryPosterBatchWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext
        val store = StoryPosterStore(app)
        val memory = MemoryStore(app)
        val key = runCatching { memory.geminiKey() }.getOrNull()
        if (key.isNullOrBlank()) {
            failPending(store, "无法读取 API 密钥，请重新保存密钥再试。")
            StoryPosterQueue.refresh(app)
            return@withContext Result.success()
        }
        val api = GeminiBatchClient(key)
        try {
            promote(store)
            for (job in store.jobs().filter { it.inFlight }) {
                currentCoroutineContext().ensureActive()
                try {
                    when (job.phase) {
                        StoryPosterPhase.PREPARING -> prepare(job, api, store, memory, app)
                        StoryPosterPhase.SUBMITTING -> recover(job, api, store)
                        StoryPosterPhase.WAITING -> poll(job, api, store, app, memory)
                        else -> Unit
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: GoogleBatchHttpError) {
                    handleHttp(job, error, store, api)
                } catch (error: IOException) {
                    store.update(job.id) { it.copy(message = "网络或文件暂时失败，稍后重试。") }
                } catch (error: SecurityException) {
                    fail(store, job, "照片授权已失效，请重新授权相册。")
                } catch (error: IllegalStateException) {
                    fail(store, job, error.message ?: "故事照片或数据无法使用。")
                } catch (error: IllegalArgumentException) {
                    fail(store, job, error.message ?: "故事照片或数据无法使用。")
                }
                StoryPosterQueue.refresh(app)
            }
            promote(store)
            val remaining = store.jobs().any { it.pending }
            StoryPosterQueue.refresh(app)
            if (remaining) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failPending(store, "批量壁纸任务暂时中断，稍后自动重试。")
            StoryPosterQueue.refresh(app)
            Result.retry()
        }
    }

    private fun promote(store: StoryPosterStore) {
        val jobs = store.jobs()
        for (job in storyPosterJobsToPromote(jobs)) {
            store.update(job.id) { it.copy(phase = StoryPosterPhase.PREPARING, message = "正在准备 5 张照片并上传…") }
        }
    }

    private suspend fun prepare(job: StoryPosterJob, api: GeminiBatchClient, store: StoryPosterStore,
                                memory: MemoryStore, context: Context) {
        var current = job
        if (current.inputFile.isBlank()) {
            val story = StoryStore(context).use { db ->
                db.records().firstOrNull { it.story.id == current.storyId && !it.hidden }?.story
            } ?: throw IllegalStateException("故事不存在或已被移除")
            if (story.photos.isEmpty()) throw IllegalStateException("这个故事的精选照片为空")
            val jpegs = encodeStoryPosterPhotos(context, story)
            val local = File(context.cacheDir, "story-poster-${current.id}.jsonl")
            try {
                local.writeText(storyPosterBatchRequestLine(current.id, jpegs) + "\n")
                val remote = api.upload(local, current.label)
                current = store.update(current.id) { it.copy(inputFile = remote, message = "照片已上传，准备提交…") }
                    ?: return
            } finally {
                local.delete()
            }
        }
        if (!current.reserved) {
            if (!memory.reserveStoryPosterBudget()) {
                runCatching { api.removeFile(current.inputFile) }
                store.update(current.id) {
                    it.copy(phase = StoryPosterPhase.FAILED, inputFile = "", reserved = false,
                        message = "本月生图预算已满，未提交给 Google。")
                }
                return
            }
            current = store.update(current.id) { it.copy(reserved = true, phase = StoryPosterPhase.SUBMITTING,
                message = "正在提交 Google Batch 任务…") } ?: return
        }
        if (current.phase == StoryPosterPhase.SUBMITTING) {
            val remote = api.submit(current.inputFile, current.label)
            store.update(current.id) { it.copy(phase = StoryPosterPhase.WAITING, remoteJob = remote,
                message = "Google Batch 已接收，等待生成…") }
        }
    }

    private fun recover(job: StoryPosterJob, api: GeminiBatchClient, store: StoryPosterStore) {
        if (job.remoteJob.isNotBlank()) {
            store.update(job.id) { it.copy(phase = StoryPosterPhase.WAITING, message = "Google Batch 已接收，等待生成…") }
            return
        }
        val remote = api.findJob(job.label)
        if (remote != null) {
            store.update(job.id) { it.copy(phase = StoryPosterPhase.WAITING, remoteJob = remote,
                message = "Google Batch 已接收，等待生成…") }
        } else {
            store.update(job.id) { it.copy(message = "等待确认 Google 是否收到任务…") }
        }
    }

    private suspend fun poll(job: StoryPosterJob, api: GeminiBatchClient, store: StoryPosterStore, context: Context, memory: MemoryStore) {
        val status = api.status(job.remoteJob)
        store.update(job.id) {
            it.copy(remoteState = status.state, message = when {
                isBatchSuccess(status.state) -> "Google Batch 已完成，正在保存壁纸…"
                isBatchFailure(status.state) -> "Google Batch 任务未完成。"
                status.state.endsWith("PENDING") -> "Google Batch 正在排队…"
                else -> "Google Batch 正在生成…"
            })
        }
        if (isBatchSuccess(status.state)) {
            val file = status.resultFile ?: throw IOException("Google 暂未提供批量结果文件")
            val counter = BatchTokenCounter()
            val result = downloadStoryPoster(api, file, job.id, counter)
            memory.recordUsage(job.remoteJob, counter)
            val bytes = result
                ?: throw IOException("Google Batch 没有返回 Q 版壁纸")
            val updated = saveStoryPosterBytes(context, job.storyId, bytes)
            runCatching { api.removeFile(file) }
            if (job.inputFile.isNotBlank()) runCatching { api.removeFile(job.inputFile) }
            store.remove(job.id)
            StorySession.posterGenerated(context, updated)
        } else if (isBatchFailure(status.state)) {
            if (job.inputFile.isNotBlank()) runCatching { api.removeFile(job.inputFile) }
            store.update(job.id) { it.copy(phase = StoryPosterPhase.FAILED,
                message = "Google Batch 任务未完成（${status.state}）。可以重试。") }
        }
    }

    private fun downloadStoryPoster(api: GeminiBatchClient, file: String, key: String, counter: BatchTokenCounter): ByteArray? {
        var bytes: ByteArray? = null
        api.download(file) { reader ->
            reader.buffered().forEachLine { line ->
                if (bytes != null) return@forEachLine
                val output = runCatching { decodeBatchImage(line, counter) }.getOrNull() ?: return@forEachLine
                if (output.key == key) {
                    bytes = runCatching { Base64.getDecoder().decode(output.imageData) }.getOrNull()
                }
            }
        }
        return bytes
    }

    private fun handleHttp(job: StoryPosterJob, error: GoogleBatchHttpError, store: StoryPosterStore,
                           api: GeminiBatchClient) {
        if (error.retryable) {
            store.update(job.id) { it.copy(message = "Google 暂时不可用（${error.status}），稍后重试。") }
            return
        }
        if (job.inputFile.isNotBlank()) runCatching { api.removeFile(job.inputFile) }
        fail(store, job, "Google 拒绝了批量壁纸任务（${error.status}）。")
    }

    private fun fail(store: StoryPosterStore, job: StoryPosterJob, message: String) {
        store.update(job.id) { it.copy(phase = StoryPosterPhase.FAILED, message = message) }
    }

    private fun failPending(store: StoryPosterStore, message: String) {
        store.jobs().filter { it.pending }.forEach { job ->
            store.update(job.id) { it.copy(phase = StoryPosterPhase.FAILED, message = message) }
        }
    }
}
