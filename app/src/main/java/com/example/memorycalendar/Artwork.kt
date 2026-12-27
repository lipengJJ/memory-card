package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Artwork(val image: Bitmap, val backdrop: Bitmap, val brightness: Double)

@androidx.compose.runtime.Stable
internal class ArtworkLoader(private val context: Context) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val thumbnailWorker = Dispatchers.IO.limitedParallelism(4)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val previewWorker = Dispatchers.IO.limitedParallelism(2)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val viewerWorker = Dispatchers.IO.limitedParallelism(2)
    private val viewerScope = CoroutineScope(SupervisorJob() + viewerWorker)
    private val viewerCache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val viewerInFlight = mutableMapOf<String, Deferred<Bitmap?>>()
    private val viewerLock = Any()
    private val cache = object : LruCache<String, Artwork>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Artwork): Int =
            value.image.allocationByteCount + value.backdrop.allocationByteCount
    }
    private val thumbnails = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val previews = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun cachedPreview(photo: MemoryPhoto, original: Boolean, width: Int, height: Int): Bitmap? =
        previews.get((if (original) "original:${photo.source}" else photo.artworkKey) + ":crop:$width:$height")

    fun cachedThumbnail(photo: MemoryPhoto, original: Boolean): Bitmap? =
        thumbnails.get(if (original) "original-thumb:${photo.source}" else "thumb:${photo.artworkKey}")

    fun cachedViewer(photo: MemoryPhoto, original: Boolean, maxSide: Int): Bitmap? =
        viewerCache.get(viewerKey(photo, original, maxSide))

    fun prefetchViewer(photo: MemoryPhoto, original: Boolean, maxSide: Int) {
        val key = viewerKey(photo, original, maxSide)
        if (viewerCache.get(key) != null) return
        viewerTask(key, photo, original, maxSide)
    }

    suspend fun viewerImage(photo: MemoryPhoto, original: Boolean, maxSide: Int): Bitmap? {
        val key = viewerKey(photo, original, maxSide)
        viewerCache.get(key)?.let { return it }
        return viewerTask(key, photo, original, maxSide).await()
    }

    private fun viewerKey(photo: MemoryPhoto, original: Boolean, maxSide: Int): String =
        (if (original) "original:${photo.source}" else photo.artworkKey) + ":viewer:$maxSide"

    private fun viewerTask(key: String, photo: MemoryPhoto, original: Boolean, maxSide: Int): Deferred<Bitmap?> {
        synchronized(viewerLock) {
            viewerInFlight[key]?.let { return it }
            val task = viewerScope.async {
                try {
                    viewerCache.get(key)?.let { return@async it }
                    decodeViewer(photo, original, maxSide)?.also { viewerCache.put(key, it) }
                } catch (_: Exception) {
                    null
                }
            }
            viewerInFlight[key] = task
            task.invokeOnCompletion {
                synchronized(viewerLock) {
                    if (viewerInFlight[key] === task) viewerInFlight.remove(key)
                }
            }
            return task
        }
    }

    private fun decodeViewer(photo: MemoryPhoto, original: Boolean, maxSide: Int): Bitmap? {
        val source = if (original) {
            ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
        } else {
            photo.illustration?.let { ImageDecoder.createSource(context.resources, it) }
                ?: photo.artworkPath.takeIf(String::isNotBlank)?.let { java.io.File(it) }
                    ?.takeIf(java.io.File::isFile)?.let(ImageDecoder::createSource)
                ?: ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
        }
        return try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = minOf(1f, maxSide.toFloat() / maxOf(info.size.width, info.size.height))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        } catch (_: java.io.IOException) { null }
        catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    suspend fun preview(photo: MemoryPhoto, original: Boolean, width: Int, height: Int): Bitmap? = withContext(previewWorker) {
        if (width <= 0 || height <= 0) return@withContext null
        val key = (if (original) "original:${photo.source}" else photo.artworkKey) + ":crop:$width:$height"
        previews.get(key)?.let { return@withContext it }
        GalleryInteraction.budget.awaitIdle()
        currentCoroutineContext().ensureActive()
        try {
            val source = if (original) {
                ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            } else {
                photo.illustration?.let { ImageDecoder.createSource(context.resources, it) }
                    ?: photo.artworkPath.takeIf(String::isNotBlank)?.let { java.io.File(it) }
                        ?.takeIf(java.io.File::isFile)?.let(ImageDecoder::createSource)
                    ?: ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            }
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val plan = photoPreviewDecodePlan(info.size.width, info.size.height, width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(plan.width, plan.height)
                decoder.crop = android.graphics.Rect(plan.left, plan.top, plan.left + plan.cropWidth, plan.top + plan.cropHeight)
            }
            previews.put(key, bitmap)
            if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                android.util.Log.d("PhotoPreview", "Requested ${width}x$height, decoded ${bitmap.width}x${bitmap.height}")
            bitmap
        } catch (_: java.io.IOException) { null }
        catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    suspend fun load(photo: MemoryPhoto, original: Boolean = false, maxSide: Int = 1100): Artwork? = withContext(Dispatchers.IO) {
        val cacheKey = (if (original) "original:${photo.source}" else photo.artworkKey) + ":$maxSide"
        cache.get(cacheKey)?.let { return@withContext it }
        val bitmap = try {
            val source = if (original) {
                ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            } else {
                photo.illustration?.let { ImageDecoder.createSource(context.resources, it) }
                    ?: photo.artworkPath.takeIf(String::isNotBlank)?.let { java.io.File(it) }
                        ?.takeIf(java.io.File::isFile)?.let(ImageDecoder::createSource)
                    ?: ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            }
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = minOf(1f, maxSide.toFloat() / maxOf(info.size.width, info.size.height))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        } catch (_: java.io.IOException) {
            return@withContext null
        } catch (_: SecurityException) {
            return@withContext null
        } catch (_: IllegalArgumentException) {
            return@withContext null
        }

        val ratio = 64f / maxOf(bitmap.width, bitmap.height)
        val width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        val brightness = pixels.sumOf { pixel ->
            .2126 * (pixel shr 16 and 255) + .7152 * (pixel shr 8 and 255) + .0722 * (pixel and 255)
        } / (255 * pixels.size)
        // Two small separable passes keep the blurred backdrop available on Android 11 as well.
        val horizontal = blur(pixels, width, height, true)
        val background = Bitmap.createBitmap(blur(horizontal, width, height, false), width, height, Bitmap.Config.ARGB_8888)
        Artwork(bitmap, background, brightness).also { cache.put(cacheKey, it) }
    }

    suspend fun thumbnail(photo: MemoryPhoto, original: Boolean = false): Bitmap? = withContext(thumbnailWorker) {
        currentCoroutineContext().ensureActive()
        val cacheKey = if (original) "original-thumb:${photo.source}" else "thumb:${photo.artworkKey}"
        thumbnails.get(cacheKey)?.let { return@withContext it }
        if ((original || photo.artworkPath.isBlank()) && photo.source.startsWith("content://media/")) {
            val preview = runCatching {
                context.contentResolver.loadThumbnail(Uri.parse(photo.source), android.util.Size(256, 256), null)
            }.getOrNull()
            if (preview != null) {
                thumbnails.put(cacheKey, preview)
                return@withContext preview
            }
        }
        val bitmap = try {
            val source = if (original) {
                ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            } else {
                photo.illustration?.let { ImageDecoder.createSource(context.resources, it) }
                    ?: photo.artworkPath.takeIf(String::isNotBlank)?.let { java.io.File(it) }
                        ?.takeIf(java.io.File::isFile)?.let(ImageDecoder::createSource)
                    ?: ImageDecoder.createSource(context.contentResolver, Uri.parse(photo.source))
            }
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = minOf(1f, 360f / maxOf(info.size.width, info.size.height))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        } catch (_: java.io.IOException) {
            return@withContext null
        } catch (_: SecurityException) {
            return@withContext null
        } catch (_: IllegalArgumentException) {
            return@withContext null
        }
        thumbnails.put(cacheKey, bitmap)
        bitmap
    }

    private fun blur(pixels: IntArray, width: Int, height: Int, horizontal: Boolean): IntArray {
        val radius = 3
        val count = radius * 2 + 1
        return IntArray(pixels.size) { index ->
            val x = index % width
            val y = index / width
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val sampleX = (x + if (horizontal) offset else 0).coerceIn(0, width - 1)
                val sampleY = (y + if (horizontal) 0 else offset).coerceIn(0, height - 1)
                val value = pixels[sampleY * width + sampleX]
                red += value shr 16 and 255
                green += value shr 8 and 255
                blue += value and 255
            }
            (255 shl 24) or ((red / count) shl 16) or ((green / count) shl 8) or (blue / count)
        }
    }
}

internal fun automaticTransparency(brightness: Double): Int =
    (82 - (brightness - .57) * 70).roundToInt().coerceIn(46, 90)
