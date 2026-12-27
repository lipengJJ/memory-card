package com.example.memorycalendar

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import kotlinx.coroutines.CompletableDeferred

internal fun analysisWorkers(cores: Int, heapMb: Long): Int =
    minOf((cores / 2).coerceIn(1, 4), if (heapMb < 256) 2 else 4)

/** Coalesce identical inputs even when several workers arrive together. Never cache failures. */
internal class VisionCache(private val capacity: Int) {
    private val entries = LinkedHashMap<String, CompletableDeferred<Double?>>(16, .75f, true)

    suspend fun score(key: String, recognise: suspend () -> Double?): Double? {
        val pending = CompletableDeferred<Double?>()
        val existing = synchronized(entries) {
            entries[key] ?: run {
                entries[key] = pending
                if (entries.size > capacity) entries.remove(entries.keys.first())
                null
            }
        }
        if (existing != null) return existing.await()
        try {
            val score = recognise()
            pending.complete(score)
            return score
        } catch (failure: Throwable) {
            synchronized(entries) { entries.remove(key, pending) }
            pending.completeExceptionally(failure)
            throw failure
        }
    }
}

private val buffers = ArrayBlockingQueue<ByteBuffer>(4)

// Privacy filtering must never reuse an answer based on a perceptual hash or file name.
internal fun visionKey(bitmap: Bitmap): String {
    val buffer = buffers.poll()?.takeIf { it.capacity() >= bitmap.byteCount }
        ?: ByteBuffer.allocate(bitmap.byteCount)
    try {
        bitmap.copyPixelsToBuffer(buffer)
        buffer.flip()
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(buffer)
        val hash = Base64.getEncoder().encodeToString(digest.digest())
        return "${bitmap.width}x${bitmap.height}:${bitmap.rowBytes}:${bitmap.config}:$hash"
    } finally {
        buffer.array().fill(0)
        buffer.clear()
        buffers.offer(buffer)
    }
}
