package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.PowerManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// Overlap different stages across photos without filling the ML Kit queues.
private val decodeSlots = Semaphore(2)
private val clipSlot = Semaphore(1)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val textWorker = Dispatchers.IO.limitedParallelism(1)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val faceWorker = Dispatchers.IO.limitedParallelism(1)
private val visionCache = VisionCache(4096)

internal suspend fun analyseAlbum(
    context: Context,
    eligible: List<LibraryImage>,
    onProgress: (Int, Int) -> Unit,
    onChecked: suspend (LibraryImage, PhotoCandidate?) -> Unit,
) = withContext(Dispatchers.IO) {
    val timing = AnalysisTiming()
    val face = FaceDetection.getClient(
        FaceDetectorOptions.Builder().setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build(),
    )
    val ocr = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    val clip = runCatching { MobileClipAnalyzer(context) }.getOrNull()
    val runtime = Runtime.getRuntime()
    val baseWorkers = analysisWorkers(runtime.availableProcessors(), runtime.maxMemory() / (1024 * 1024))
    val thermal = runCatching {
        context.getSystemService(PowerManager::class.java)?.currentThermalStatus
    }.getOrNull() ?: PowerManager.THERMAL_STATUS_NONE
    val workers = when {
        thermal >= PowerManager.THERMAL_STATUS_SEVERE -> 1
        thermal >= PowerManager.THERMAL_STATUS_MODERATE -> minOf(2, baseWorkers)
        else -> baseWorkers
    }
    try {
        suspend fun evaluate(entry: LibraryImage): PhotoCandidate? {
            val photo = entry.photo
            val uri = Uri.parse(photo.source)
            if (timing.name.measure { excludedPath.containsMatchIn(entry.name) }) return null
            val bitmap = try {
                decodeSlots.withPermit { timing.decode.measure { decodePhoto(context, uri, 768) } }
            } catch (_: IOException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
            var recycle = true
            try {
                // ML Kit rejects very small inputs, including narrow panoramas after scaling.
                if (minOf(bitmap.width, bitmap.height) < 32) return null
                val profile = timing.quality.measure { profile(bitmap) }
                if (profile.brightness < 12 || (profile.brightness > 34 && profile.sharpness < 4.0)) {
                    return null
                }
                val key = timing.digest.measure { visionKey(bitmap) }
                val expression = visionCache.score(key) {
                    val image = InputImage.fromBitmap(bitmap, 0)
                    val sensitive = withContext(textWorker) {
                        timing.ocr.measure { isSensitiveText(awaitVision(ocr.process(image)).text) }
                    }
                    if (sensitive) return@score null
                    withContext(faceWorker) {
                        timing.face.measure { expressionScore(face, bitmap) }
                    }
                } ?: return null
                val feature = if (clip != null) {
                    clipSlot.withPermit { timing.clip.measure { clip.analyze(bitmap) } }
                } else null
                return PhotoCandidate(photo.source, requireNotNull(photo.date), entry.favorite, expression,
                    null, profile.hash, profile.brightness,
                    aesthetic = feature?.aesthetic ?: 0.0, embedding = feature?.embedding)
            } catch (failure: IOException) {
                // A timed-out ML Kit task can still hold the input bitmap.
                recycle = false
                throw failure
            } finally {
                if (recycle) bitmap.recycle()
            }
        }
        eligible.mapPhotos(workers, onProgress) { entry ->
            onChecked(entry, evaluate(entry))
        }
        Unit
    } finally {
        android.util.Log.i("MCAnalysis", "workers=$workers $timing")
        clip?.close()
        face.close()
        ocr.close()
    }
}

private fun expressionScore(detector: FaceDetector, bitmap: Bitmap): Double {
    // Keep the full 768px input for privacy screening. Only downsample for ranking.
    val scale = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height))
    if (minOf(bitmap.width, bitmap.height) * scale < 32) return 0.0
    val small = Bitmap.createScaledBitmap(
        bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1), true,
    )
    val faces = awaitVision(detector.process(InputImage.fromBitmap(small, 0)))
    if (small !== bitmap) small.recycle()
    return faces.map {
        val eyes = listOfNotNull(it.leftEyeOpenProbability, it.rightEyeOpenProbability)
        (it.smilingProbability ?: .5f) * .55 + (eyes.average().takeUnless(Double::isNaN) ?: .5) * .45
    }.average().takeUnless(Double::isNaN) ?: 0.0
}

private fun <T> awaitVision(task: com.google.android.gms.tasks.Task<T>): T = try {
    Tasks.await(task, 20, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: java.util.concurrent.ExecutionException) {
    throw IOException("设备上的照片识别暂时不可用，请重试。")
} catch (_: java.util.concurrent.TimeoutException) {
    throw IOException("设备上的照片识别超时，请重试。")
}

internal fun decodePhoto(context: Context, uri: Uri, maxSide: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(
            (info.size.width * scale).toInt().coerceAtLeast(1),
            (info.size.height * scale).toInt().coerceAtLeast(1),
        )
    }

private val excludedPath = Regex(
    "screenshot|screenrecord|截[屏图]|聊天截图|身份证|护照|passport|identity.?card|收据|发票|快递面单",
    RegexOption.IGNORE_CASE,
)
private val identityNumber = Regex("(?<![0-9])[1-9][0-9]{5}(?:19|20)[0-9]{2}[01][0-9][0-3][0-9][0-9]{3}[0-9Xx](?![0-9])")
private fun isSensitiveText(text: String): Boolean {
    val compact = text.replace(Regex("\\s+"), "")
    return identityNumber.containsMatchIn(compact) ||
        listOf("公民身份号码", "居民身份证", "中华人民共和国护照", "增值税发票", "银行交易流水", "支付成功").any(compact::contains) ||
        ("按住说话" in compact && listOf("微信", "视频通话", "语音通话", "撤回了一条消息").any(compact::contains))
}

private data class PhotoProfile(val brightness: Int, val sharpness: Double, val hash: Long)

private fun profile(bitmap: Bitmap): PhotoProfile {
    fun grey(pixel: Int) = (77 * (pixel shr 16 and 255) + 150 * (pixel shr 8 and 255) + 29 * (pixel and 255)) shr 8
    val normalized = Bitmap.createScaledBitmap(bitmap, 96, 96, true)
    val pixels = IntArray(96 * 96)
    normalized.getPixels(pixels, 0, 96, 0, 0, 96, 96)
    if (normalized !== bitmap) normalized.recycle()
    val luminance = IntArray(pixels.size) { grey(pixels[it]) }
    var edgeEnergy = 0.0
    for (y in 1 until 95) for (x in 1 until 95) {
        val i = y * 96 + x
        val change = 4 * luminance[i] - luminance[i - 1] - luminance[i + 1] - luminance[i - 96] - luminance[i + 96]
        edgeEnergy += change * change
    }

    val sample = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
    var hash = 0L
    for (y in 0 until 8) for (x in 0 until 8) {
        hash = (hash shl 1) or if (grey(sample.getPixel(x, y)) > grey(sample.getPixel(x + 1, y))) 1L else 0L
    }
    if (sample !== bitmap) sample.recycle()
    return PhotoProfile(luminance.average().toInt(), edgeEnergy / (94 * 94), hash)
}
