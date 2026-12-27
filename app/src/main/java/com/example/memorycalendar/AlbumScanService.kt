package com.example.memorycalendar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class AlbumTask(
    val images: List<LibraryImage>,
    decisions: Map<String, Decision>,
    removed: Set<String> = emptySet(),
) {
    val selected = mutableStateListOf<MemoryPhoto>()
    private val removedSources = java.util.Collections.synchronizedSet(removed.toMutableSet())
    private val fingerprints = mutableMapOf<LocalDate, MutableList<Pair<Long, Int>>>()
    private val embeddingFingerprints = mutableMapOf<LocalDate, MutableList<FloatArray>>()
    private val pending = mutableListOf<LibraryImage>()
    val progress = MutableStateFlow(0 to 0)
    var running by mutableStateOf(false)
    var complete by mutableStateOf(false)
    var error by mutableStateOf("")

    init {
        val sources = images.associateBy { it.photo.source }
        for ((uri, decision) in decisions) {
            if (uri in removedSources) continue
            val image = sources[uri] ?: continue
            if (decision.version != image.version || decision.hash == null) continue
            selected.add(image.photo)
            val day = requireNotNull(image.photo.date)
            fingerprints.getOrPut(day) { mutableListOf() }.add(decision.hash to decision.brightness)
            decision.embedding?.let {
                embeddingFingerprints.getOrPut(day) { mutableListOf() }.add(it)
            }
        }
        pending.addAll(images.filter {
            it.photo.source !in removedSources && decisions[it.photo.source]?.version != it.version
        })
        complete = pending.isEmpty()
    }

    fun removeMemories(sources: Set<String>) {
        removedSources.addAll(sources)
        selected.removeAll { it.source in sources }
        pending.removeAll { it.photo.source in sources }
    }

    suspend fun run(context: Context) {
        try {
            withContext(Dispatchers.IO) {
                DiscoveryStore(context).use { db ->
                    val lock = Mutex()
                    val remaining = pending.toList()
                    val checked = mutableSetOf<String>()
                    try {
                        analyseAlbum(context, remaining, { done, total -> progress.value = done to total }) { entry, candidate ->
                            lock.withLock {
                                val day = requireNotNull(entry.photo.date)
                                val seen = fingerprints.getOrPut(day) { mutableListOf() }
                                val seenEmbeddings = embeddingFingerprints.getOrPut(day) { mutableListOf() }
                                val pick = candidate?.takeIf {
                                    it.source !in removedSources && isHighlight(it, seen, seenEmbeddings)
                                }
                                db.record(entry, candidate, pick)
                                checked.add(entry.photo.source)
                                if (pick != null && entry.photo.source !in removedSources) {
                                    seen.add(pick.hash to pick.brightness)
                                    pick.embedding?.let { seenEmbeddings.add(it) }
                                    withContext(Dispatchers.Main) {
                                        selected.add(entry.photo)
                                        if (selected.size == 1) refreshWidget(context)
                                    }
                                }
                            }
                        }
                    } finally {
                        pending.removeAll { it.photo.source in checked }
                    }
                }
            }
            complete = true
            refreshWidget(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "分析已中断，点此继续"
        } finally {
            running = false
        }
    }
}

internal const val EMBEDDING_DUPLICATE_COSINE = 0.98f
internal const val AESTHETIC_SELECT_FLOOR = 4.8

internal fun isHighlight(
    photo: PhotoCandidate,
    seen: List<Pair<Long, Int>>,
    seenEmbeddings: List<FloatArray> = emptyList(),
): Boolean {
    if (!photo.favorite && photo.expression < .35 && photo.brightness !in 42..224) return false
    if (photo.aesthetic > 0.0 && photo.aesthetic < AESTHETIC_SELECT_FLOOR &&
        !photo.favorite && photo.expression < .5
    ) return false
    if (photo.embedding != null && seenEmbeddings.any {
            embeddingCosine(it, photo.embedding) >= EMBEDDING_DUPLICATE_COSINE
        }
    ) return false
    return seen.none { (hash, light) ->
        abs(light - photo.brightness) <= 20 && java.lang.Long.bitCount(hash xor photo.hash) <= 4
    }
}

internal object AlbumSession {
    var current by mutableStateOf<AlbumTask?>(null)
        private set

    suspend fun refresh(context: Context) {
        val images = if (context.canReadPhotos()) context.localImages() else emptyList()
        if (current?.images == images) return
        val task = withContext(Dispatchers.IO) {
            if (context.canReadPhotos()) {
                DiscoveryStore(context).use { db ->
                    AlbumTask(images, db.reconcile(images), db.removed())
                }
            } else AlbumTask(images, emptyMap())
        }
        val continuing = current?.running == true
        if (continuing && task.complete) context.stopService(Intent(context, AlbumScanService::class.java))
        current = task
        if (continuing && !task.complete) start(context, task)
        refreshWidget(context)
    }

    fun start(context: Context, task: AlbumTask) {
        if (task.running || task.complete || task !== current || TopicScanSession.status.value.running || TopicScanSession.foregroundRequested) return
        task.error = ""
        task.running = true
        try {
            context.startForegroundService(Intent(context, AlbumScanService::class.java))
        } catch (_: RuntimeException) {
            task.running = false
            task.error = "无法启动后台扫描，点此重试"
        }
    }
}

internal class AlbumScanService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var job: Job? = null
    private var active: AlbumTask? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val task = AlbumSession.current
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "local-photo-scan"
        manager.createNotificationChannel(NotificationChannel(channel, "照片扫描", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("正在本机挑选回忆")
            .setContentText("可切换应用，返回记忆日签查看进度")
            .setContentIntent(open).setOngoing(true).build()
        startForeground(101, notification)
        val previous = job
        active = task
        job = scope.launch {
            try {
                previous?.cancelAndJoin()
                if (task?.running == true) task.run(applicationContext)
            } finally {
                stopSelfResult(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        active?.error = "系统限制了后台扫描时长，请重新扫描。"
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        active?.takeIf { it.running }?.let { it.running = false; it.error = "扫描已中断，点此继续" }
        super.onDestroy()
    }
}
