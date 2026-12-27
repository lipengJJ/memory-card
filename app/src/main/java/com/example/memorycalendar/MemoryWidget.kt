package com.example.memorycalendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

private val widgetBackground = Color(0xFF242620)
private val widgetPaper = Color(0xFFFFF5E2)
private val widgetInk = Color(0xFF554B39)
private val widgetCopy = Color(0xFFFFF7E7)

// A running Glance session can recompose without calling provideGlance again.
private val widgetDay = MutableStateFlow(LocalDate.now())
private val libraryRevision = MutableStateFlow(0L)

private data class WidgetFrame(val photo: MemoryPhoto?, val bitmap: Bitmap?)

internal class MemoryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        widgetDay.value = LocalDate.now()
        val cards = combine(MemoryStore(context).settings, widgetDay, libraryRevision) { settings, today, _ ->
            val legacy = settings.photos.filterNot { it.source.startsWith("content://media/") }
            val picks = if (context.canReadPhotos()) {
                withContext(Dispatchers.IO) { DiscoveryStore(context).use { it.selected() } }
            } else emptyList()
            val saved = settings.photos.associateBy { it.source }
            val photos = picks.map { saved[it.source] ?: it } + legacy
            cardForDay(photos, today)
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
        suspend fun frame(photo: MemoryPhoto?) = withContext(Dispatchers.IO) {
            WidgetFrame(photo, photo?.let { decodeWidgetBitmap(context, it) })
        }
        // Publish the image and its caption together, including on cold start.
        val initial = frame(cards.first())
        val launch = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        provideContent {
            val current by produceState(initial) {
                cards.collect { photo ->
                    if (photo != value.photo) value = frame(photo)
                }
            }
            WidgetContent(current.photo, current.bitmap, launch)
        }
    }
}

private const val ROTATE = "com.example.memorycalendar.ROTATE_WIDGET"

internal class MemoryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MemoryWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        scheduleWidgetRotation(context)
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(rotationIntent(context))
        super.onDisabled(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ROTATE, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    // Retire the periodic worker from version 0.8.
                    WorkManager.getInstance(context).cancelUniqueWork("memory-widget-rotate")
                }
                scheduleWidgetRotation(context)
                refreshWidget(context)
            }
            else -> super.onReceive(context, intent)
        }
    }
}

@Composable
private fun WidgetContent(photo: MemoryPhoto?, bitmap: Bitmap?, launch: Intent) {
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(widgetBackground)
            .cornerRadius(18.dp)
            .clickable(actionStartActivity(launch)),
    ) {
        if (photo == null) {
            Column(
                modifier = GlanceModifier.fillMaxSize().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "相框还空着",
                    style = TextStyle(color = ColorProvider(widgetCopy), fontSize = 17.sp, fontWeight = FontWeight.Bold),
                )
                Text(
                    "点这里配置我的回忆",
                    style = TextStyle(color = ColorProvider(widgetCopy), fontSize = 12.sp),
                    modifier = GlanceModifier.padding(top = 5.dp),
                )
            }
        } else {
            Column(modifier = GlanceModifier.fillMaxSize().padding(7.dp)) {
                Box(
                    modifier = GlanceModifier.defaultWeight().fillMaxWidth()
                        .background(widgetPaper)
                        .cornerRadius(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            provider = ImageProvider(bitmap),
                            contentDescription = photo.displayTitle,
                            modifier = GlanceModifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Text("照片无法读取", style = TextStyle(color = ColorProvider(widgetInk), fontSize = 11.sp))
                    }
                }
                val date = photo.calendarDate ?: photo.date
                Text(
                    text = date?.let { "%02d.%02d %d".format(it.monthValue, it.dayOfMonth, it.year) } ?: "记忆日签",
                    style = TextStyle(color = ColorProvider(widgetCopy), fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.padding(top = 5.dp),
                )
                if (photo.title.isNotBlank()) {
                    Text(
                        text = photo.title,
                        style = TextStyle(color = ColorProvider(widgetCopy), fontSize = 12.sp),
                        maxLines = 2,
                        modifier = GlanceModifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

private fun decodeWidgetBitmap(context: Context, photo: MemoryPhoto): Bitmap? = try {
    val source = photo.artworkPath.takeIf(String::isNotBlank)
        ?.let { java.io.File(it) }?.takeIf(java.io.File::isFile)?.let(ImageDecoder::createSource)
        ?: ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
    val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1f, 512f / maxOf(info.size.width, info.size.height))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(
            (info.size.width * scale).toInt().coerceAtLeast(1),
            (info.size.height * scale).toInt().coerceAtLeast(1),
        )
    }
    if (decoded.config == Bitmap.Config.RGB_565) decoded
    else decoded.copy(Bitmap.Config.RGB_565, false).also { if (it !== decoded) decoded.recycle() }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun hasWidgets(context: Context) = AppWidgetManager.getInstance(context)
    .getAppWidgetIds(ComponentName(context, MemoryWidgetReceiver::class.java)).isNotEmpty()

internal fun refreshWidget(context: Context) {
    if (!hasWidgets(context)) return
    libraryRevision.value = System.nanoTime()
    val request = OneTimeWorkRequestBuilder<WidgetUpdateWorker>().build()
    WorkManager.getInstance(context).enqueueUniqueWork("memory-widget-refresh", ExistingWorkPolicy.REPLACE, request)
}

private fun rotationIntent(context: Context) = PendingIntent.getBroadcast(
    context, 0, Intent(context, MemoryWidgetReceiver::class.java).setAction(ROTATE),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

internal fun nextWidgetMidnight(now: ZonedDateTime): Long =
    now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()

/** 每次按本地日历重新计算，避免按 24 小时累加产生漂移。系统省电时允许延迟。 */
internal fun scheduleWidgetRotation(context: Context) {
    if (!hasWidgets(context)) return
    widgetDay.value = LocalDate.now()
    context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
        AlarmManager.RTC_WAKEUP, nextWidgetMidnight(ZonedDateTime.now()), rotationIntent(context),
    )
}

internal class WidgetUpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        widgetDay.value = LocalDate.now()
        MemoryWidget().updateAll(applicationContext)
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        android.util.Log.w("MemoryWidget", "Widget update failed", error)
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }
}
