package com.example.memorycalendar

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.Closeable

/** Models are bundled and reused for the batch. OCR transcripts never leave this object. */
internal class PhotoContentAnalyzer : Closeable {
    private val ocr = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val face = FaceDetection.getClient(FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setMinFaceSize(.04f).build())
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(.3f).build())

    @Synchronized fun analyze(bitmap: Bitmap): ContentEvidence {
        val text = recognize(bitmap)
        val smallFace = resize(bitmap, 640)
        val facePixels = smallFace.width.toDouble() * smallFace.height
        val faces = try { Tasks.await(face.process(InputImage.fromBitmap(smallFace, 0))) }
            finally { if (smallFace !== bitmap) smallFace.recycle() }
        val areas = faces.map {
            (it.boundingBox.width().toDouble() * it.boundingBox.height() /
                facePixels).coerceIn(0.0, 1.0)
        }
        val smallLabel = resize(bitmap, 768)
        val labels = try { Tasks.await(labeler.process(InputImage.fromBitmap(smallLabel, 0)))
            .map { ContentLabel(it.text, it.confidence) } }
            finally { if (smallLabel !== bitmap) smallLabel.recycle() }
        return ContentEvidence(text, faces.size, areas.maxOrNull() ?: 0.0, areas.sum().coerceAtMost(1.0), labels,
            bitmap.height.toDouble() / bitmap.width)
    }

    @Synchronized fun recognize(bitmap: Bitmap): OcrEvidence {
        // Await completion before recycling any inputs, including when the coroutine was cancelled.
        val result = Tasks.await(ocr.process(InputImage.fromBitmap(bitmap, 0)))
        return summarizeOcr(result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            OcrLine(line.text, box.left.toFloat() / bitmap.width, box.top.toFloat() / bitmap.height,
                box.right.toFloat() / bitmap.width, box.bottom.toFloat() / bitmap.height)
        })
    }

    private fun resize(bitmap: Bitmap, maxSide: Int): Bitmap {
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        if (scale == 1f) return bitmap
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1), true)
    }

    override fun close() { ocr.close(); face.close(); labeler.close() }
}
