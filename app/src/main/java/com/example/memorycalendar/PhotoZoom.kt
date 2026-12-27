package com.example.memorycalendar

import kotlin.math.max
import kotlin.math.min

/** Screen-space offsets, with scaling anchored at the user's fingers and bounded by the fitted image. */
internal data class PhotoZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun transform(factor: Float, focalX: Float, focalY: Float, panX: Float, panY: Float,
                  width: Float, height: Float, imageWidth: Float, imageHeight: Float): PhotoZoom {
        if (minOf(width, height, imageWidth, imageHeight) <= 0f) return PhotoZoom()
        val next = (scale * factor).coerceIn(1f, 5f)
        if (next == 1f) return PhotoZoom()
        val ratio = next / scale
        val fit = min(width / imageWidth, height / imageHeight)
        val maxX = max(0f, (imageWidth * fit * next - width) / 2f)
        val maxY = max(0f, (imageHeight * fit * next - height) / 2f)
        return PhotoZoom(next,
            (x * ratio + (focalX - width / 2f) * (1f - ratio) + panX).coerceIn(-maxX, maxX),
            (y * ratio + (focalY - height / 2f) * (1f - ratio) + panY).coerceIn(-maxY, maxY))
    }
}
