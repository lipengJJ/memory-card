package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.json.JSONObject

internal data class MobileClipFeature(
    val embedding: FloatArray,
    val aesthetic: Double,
)

/**
 * MobileCLIP2-S0 image encoder (ONNX) + the small linear aesthetic head trained
 * in tools/selection_lab/head.py. The model is loaded once per scan and reused
 * for every photo. All processing stays on the device.
 */
internal class MobileClipAnalyzer(private val context: Context) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val weights: FloatArray
    private val bias: Double

    init {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        try {
            session = environment.createSession(modelFile().absolutePath, options)
        } finally {
            options.close()
        }
        val head = JSONObject(
            context.assets.open("models/aesthetic_head.json").bufferedReader().use { it.readText() },
        )
        val array = head.getJSONArray("weights")
        weights = FloatArray(array.length()) { array.getDouble(it).toFloat() }
        bias = head.getDouble("bias")
    }

    fun analyze(bitmap: Bitmap): MobileClipFeature? {
        val embedding = embed(bitmap) ?: return null
        var score = bias
        for (index in embedding.indices) score += embedding[index] * weights[index]
        return MobileClipFeature(embedding, score)
    }

    fun embed(bitmap: Bitmap): FloatArray? {
        val input = preprocess(bitmap) ?: return null
        return try {
            OnnxTensor.createTensor(
                environment, FloatBuffer.wrap(input), longArrayOf(1, 3, 256, 256),
            ).use { tensor ->
                session.run(mapOf("pixel_values" to tensor)).use { result ->
                    val output = result[0] as OnnxTensor
                    val embedding = FloatArray(512)
                    output.floatBuffer.get(embedding)
                    var norm = 0f
                    for (value in embedding) norm += value * value
                    norm = sqrt(norm).coerceAtLeast(1e-12f)
                    for (index in embedding.indices) embedding[index] /= norm
                    embedding.takeIf(PhotoTopicClassifier::validEmbedding)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Supplement the trained center crop with a full-frame view, never replace it. */
    fun embedFull(bitmap: Bitmap): FloatArray? {
        val square = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(square)
            canvas.drawColor(Color.rgb(127, 127, 127))
            val scale = 256f / maxOf(bitmap.width, bitmap.height)
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            val left = (256f - width) / 2
            val top = (256f - height) / 2
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + width, top + height), Paint(Paint.FILTER_BITMAP_FLAG))
            return embed(square)
        } finally { square.recycle() }
    }

    override fun close() {
        session.close()
    }

    private fun modelFile(): File {
        val directory = File(context.filesDir, "models").apply { mkdirs() }
        val target = File(directory, "mobileclip2_s0_visual_v1.onnx")
        synchronized(modelLock) {
            if (target.isFile && target.length() > 1_000_000) return target
            val temporary = File(directory, target.name + ".tmp")
            context.assets.open("models/mobileclip2_s0_visual.onnx").use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        }
        return target
    }

    private fun preprocess(bitmap: Bitmap): FloatArray? {
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        val scale = 256f / minOf(bitmap.width, bitmap.height)
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val left = ((width - 256) / 2).coerceAtLeast(0)
        val top = ((height - 256) / 2).coerceAtLeast(0)
        val cropped = if (width == 256 && height == 256) scaled
        else Bitmap.createBitmap(scaled, left, top, 256, 256)
        try {
            val pixels = IntArray(256 * 256)
            cropped.getPixels(pixels, 0, 256, 0, 0, 256, 256)
            val input = FloatArray(3 * 256 * 256)
            for (index in pixels.indices) {
                val pixel = pixels[index]
                input[index] = (pixel shr 16 and 255) / 255f
                input[256 * 256 + index] = (pixel shr 8 and 255) / 255f
                input[2 * 256 * 256 + index] = (pixel and 255) / 255f
            }
            return input
        } finally {
            if (cropped !== scaled) cropped.recycle()
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private companion object {
        val modelLock = Any()
    }
}
