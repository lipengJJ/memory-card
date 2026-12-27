package com.example.memorycalendar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.PowerManager
import android.provider.MediaStore
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TopicScanStatus(
    val running: Boolean = false, val completed: Int = 0, val total: Int = 0,
    val failed: Int = 0, val message: String = "",
)
internal data class TopicResultUpdate(val source: String, val imageVersion: String, val result: PhotoTopics)
private const val RESUME_WORK = "photo-classification-resume"
private const val PERIODIC_WORK = "photo-classification-maintenance"
private const val PAUSE_SCAN = "com.example.memorycalendar.PAUSE_CLASSIFICATION"

internal object TopicScanSession {
    @Volatile var foregroundRequested = false
    val status = MutableStateFlow(TopicScanStatus())
    val updates = topicResultEvents<TopicResultUpdate>()
    private fun prefs(context: Context) = context.getSharedPreferences("photo-classification", 0)
    fun paused(context: Context) = prefs(context).getBoolean("paused", false)

    fun watchLibrary(context: Context, append: Boolean = false) {
        if (!context.canReadPhotos()) return
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(3, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(30, TimeUnit.SECONDS).build()
        val request = OneTimeWorkRequestBuilder<PhotoLibraryChangeWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork("photo-library-changes",
            if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    suspend fun ensure(context: Context, images: List<LibraryImage>) {
        if (!context.canReadPhotos()) return
        watchLibrary(context)
        val work = PeriodicWorkRequestBuilder<PhotoClassificationWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, work)
        if (paused(context) || foregroundRequested) return
        val pending = withContext(Dispatchers.IO) {
            val version = topicPipelineVersion(PhotoClassificationEngine.classifier(context))
            PhotoTopicStore(context).use { it.pending(images, version).isNotEmpty() }
        }
        if (pending && !paused(context)) start(context)
    }

    fun start(context: Context) {
        if (!context.canReadPhotos()) return
        prefs(context).edit().putBoolean("paused", false).apply()
        if (foregroundRequested) return
        // The classification pass has its own models; suspend legacy selection until it finishes.
        context.stopService(Intent(context, AlbumScanService::class.java))
        status.value = status.value.copy(running = true, message = "正在准备后台识别")
        foregroundRequested = true
        try { context.startForegroundService(Intent(context, PhotoClassificationService::class.java)) }
        catch (_: RuntimeException) {
            foregroundRequested = false
            status.value = status.value.copy(running = PhotoClassificationEngine.running, message = "已安排后台识别")
            enqueueResume(context)
        }
    }

    fun pause(context: Context) {
        prefs(context).edit().putBoolean("paused", true).apply()
        context.stopService(Intent(context, PhotoClassificationService::class.java))
        WorkManager.getInstance(context).cancelUniqueWork(RESUME_WORK)
        status.value = status.value.copy(message = "已暂停，已完成的结果已保存")
    }

    fun enqueueResume(context: Context) {
        if (paused(context)) return
        val request = OneTimeWorkRequestBuilder<PhotoClassificationWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(RESUME_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

internal class PhotoClassificationService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE_SCAN) {
            TopicScanSession.pause(applicationContext)
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("photo-classification", "照片分类", NotificationManager.IMPORTANCE_LOW))
        fun notification(state: TopicScanStatus): Notification {
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val pause = PendingIntent.getService(this, 1, Intent(this, PhotoClassificationService::class.java).setAction(PAUSE_SCAN), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(this, "photo-classification").setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle("正在本机整理照片")
                .setContentText(if (state.total > 0) "已识别 ${state.completed} / ${state.total} 张，可切换应用" else "正在读取照片与已有结果")
                .setProgress(state.total, state.completed, state.total == 0)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "暂停", pause).build())
                .build()
        }
        startForeground(102, notification(TopicScanSession.status.value), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        TopicScanSession.foregroundRequested = true
        if (TopicScanSession.paused(this) || !canReadPhotos()) {
            TopicScanSession.status.value = TopicScanSession.status.value.copy(running = false)
            TopicScanSession.foregroundRequested = false
            stopSelf(); return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_STICKY
        job = scope.launch {
            // Foreground priority alone does not keep the CPU awake after the screen turns off.
            val cpu = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "MemoryCalendar:PhotoClassification",
            ).apply { setReferenceCounted(false) }
            wakeLock = cpu
            val renewal = launch {
                while (true) {
                    cpu.acquire(10 * 60 * 1000L)
                    delay(5 * 60 * 1000L)
                }
            }
            try {
                var lastNotification = 0L
                var lastDiagnostic = 0L
                PhotoClassificationEngine.run(applicationContext, Int.MAX_VALUE) { state ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastDiagnostic > 15_000 || !state.running) {
                        android.util.Log.i("PhotoClassification", "Progress ${state.completed}/${state.total}, running=${state.running}, failed=${state.failed}")
                        lastDiagnostic = now
                    }
                    if (now - lastNotification > 1500 || !state.running) {
                        if (android.os.Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                            runCatching { manager.notify(102, notification(state)) }
                        lastNotification = now
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                TopicScanSession.status.value = TopicScanSession.status.value.copy(running = false, message = "识别暂时中断，将在后台重试")
                TopicScanSession.enqueueResume(applicationContext)
            } finally {
                renewal.cancel()
                if (cpu.isHeld) cpu.release()
                wakeLock = null
                TopicScanSession.foregroundRequested = false
                TopicScanSession.status.value = TopicScanSession.status.value.copy(running = false)
                stopSelf()
            }
        }
        return START_STICKY
    }

    // Android 15 limits dataSync runtime. Stop promptly and preserve checkpointed work.
    override fun onTimeout(startId: Int, fgsType: Int) {
        TopicScanSession.status.value = TopicScanSession.status.value.copy(message = "本次后台整理时间已用完，剩余照片稍后继续")
        TopicScanSession.enqueueResume(applicationContext)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }
}

internal class PhotoClassificationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        TopicScanSession.watchLibrary(applicationContext)
        if (!applicationContext.canReadPhotos() || TopicScanSession.paused(applicationContext)) return Result.success()
        if (TopicScanSession.foregroundRequested || TopicScanSession.status.value.running || AlbumSession.current?.running == true) return Result.retry()
        return try {
            val remaining = PhotoClassificationEngine.run(applicationContext, 24)
            if (remaining) TopicScanSession.enqueueResume(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { Result.retry() }
    }
}

/** System content triggers survive process death; periodic classification is the recovery path. */
internal class PhotoLibraryChangeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!applicationContext.canReadPhotos()) return Result.success()
        TopicScanSession.enqueueResume(applicationContext)
        StorySession.enqueue(applicationContext)
        // Append the next content-triggered request without cancelling this running worker.
        TopicScanSession.watchLibrary(applicationContext, append = true)
        return Result.success()
    }
}

internal class PhotoClassificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            TopicScanSession.enqueueResume(context.applicationContext)
            TopicScanSession.watchLibrary(context.applicationContext)
            StorySession.enqueue(context.applicationContext)
        }
    }
}
