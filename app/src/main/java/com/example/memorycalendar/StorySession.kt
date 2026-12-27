package com.example.memorycalendar

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class StoryCatalogState(val stories: List<MemoryStory> = emptyList(), val loaded: Boolean = false,
    val running: Boolean = false, val message: String = "")

internal object StorySession {
    private val lock = Mutex()
    val state = MutableStateFlow(StoryCatalogState())
    private val loadLock = Mutex()
    private val refreshQueue = StoryRefreshQueue()
    private var retiredOldQueue = false
    suspend fun load(context: Context) {
        if (state.value.loaded) return
        loadLock.withLock {
            if (state.value.loaded) return@withLock
            withContext(Dispatchers.IO) {
                val stories = StoryStore(context).use { it.active() }
                // A worker may have published newer stories while this disk read was in flight.
                if (!state.value.loaded) state.value = state.value.copy(stories = stories, loaded = true)
            }
        }
    }

    /** One-time rebuild after adding the AI-generation filter to story selection. */
    fun migrateAiFilter(context: Context) {
        val prefs = context.getSharedPreferences("story", 0)
        if (prefs.getBoolean("ai_filter_v1", false)) return
        prefs.edit().putBoolean("ai_filter_v1", true).apply()
        if (state.value.stories.isNotEmpty()) enqueue(context)
    }

    @Synchronized fun enqueue(context: Context) {
        val manager = WorkManager.getInstance(context)
        if (!retiredOldQueue) {
            manager.cancelUniqueWork("story-memory-refresh")
            retiredOldQueue = true
        }
        if (!refreshQueue.request()) return
        try {
            val request = OneTimeWorkRequestBuilder<StoryWorker>().setInitialDelay(2, TimeUnit.SECONDS).build()
            manager.enqueueUniqueWork("story-memory-refresh-v2", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        } catch (failure: RuntimeException) { refreshQueue.started(); throw failure }
    }
    fun workerStarted() { refreshQueue.started() }
    suspend fun rebuild(context: Context) = lock.withLock {
        withContext(Dispatchers.IO) {
            load(context)
            state.value = state.value.copy(running = true, message = "正在按日期整理故事")
            try {
                val stories = StoryRepository(context) { partial ->
                    state.value = state.value.copy(stories = mergeStoryCatalog(state.value.stories, listOf(partial)), loaded = true)
                }.rebuild()
                state.value = StoryCatalogState(stories, true, false,
                    if (stories.isEmpty()) "等待更多已识别的照片形成故事" else "已整理 ${stories.size} 个故事")
                refreshWidget(context)
            } finally { state.value = state.value.copy(running = false) }
        }
    }
    suspend fun hide(context: Context, ids: Set<String>) = lock.withLock {
        withContext(Dispatchers.IO) {
            StoryStore(context).use { db -> db.hide(ids); state.value = state.value.copy(stories = db.active(), loaded = true) }
            refreshWidget(context)
        }
    }
    suspend fun edit(context: Context, id: String, title: String, summary: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            StoryStore(context).use { db -> db.edit(id, title, summary); state.value = state.value.copy(stories = db.active(), loaded = true) }
            refreshWidget(context)
        }
    }
    suspend fun excludePhotos(context: Context, sources: Set<String>, permanentlyExclude: Boolean) = lock.withLock {
        withContext(Dispatchers.IO) {
            if (permanentlyExclude) DiscoveryStore(context).use { it.hideSelected(sources) }
            StoryStore(context).use { db -> db.removePhotoReferences(sources); state.value = state.value.copy(stories = db.active(), loaded = true) }
            refreshWidget(context)
        }
    }

    fun posterGenerated(context: Context, story: MemoryStory) {
        if (state.value.loaded) {
            state.value = state.value.copy(stories = state.value.stories.map {
                if (it.id == story.id) story else it
            })
        }
        refreshWidget(context)
    }
}

internal class StoryWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        StorySession.workerStarted()
        StorySession.rebuild(applicationContext)
        Result.success()
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) {
        android.util.Log.w("StoryMemory", "Story refresh failed", error)
        StorySession.state.value = StorySession.state.value.copy(message = "故事整理暂时中断，稍后自动重试")
        Result.retry()
    }
}
