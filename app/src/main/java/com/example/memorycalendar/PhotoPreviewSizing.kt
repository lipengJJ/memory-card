package com.example.memorycalendar

import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class PhotoPreviewDecodePlan(
    val width: Int, val height: Int, val left: Int, val top: Int, val cropWidth: Int, val cropHeight: Int,
)

/** Cover the displayed crop at native pixels; bounding the source's long edge can blur its short edge. */
internal fun photoPreviewDecodePlan(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): PhotoPreviewDecodePlan {
    require(minOf(sourceWidth, sourceHeight, targetWidth, targetHeight) > 0)
    val budget = minOf(1.0, 1600.0 / maxOf(targetWidth, targetHeight))
    val wantedWidth = (targetWidth * budget).roundToInt().coerceAtLeast(1)
    val wantedHeight = (targetHeight * budget).roundToInt().coerceAtLeast(1)
    val scale = minOf(1.0, maxOf(wantedWidth.toDouble() / sourceWidth, wantedHeight.toDouble() / sourceHeight))
    val width = ceil(sourceWidth * scale).toInt().coerceAtLeast(1)
    val height = ceil(sourceHeight * scale).toInt().coerceAtLeast(1)
    val cropWidth = minOf(wantedWidth, width)
    val cropHeight = minOf(wantedHeight, height)
    return PhotoPreviewDecodePlan(width, height, (width - cropWidth) / 2, (height - cropHeight) / 2, cropWidth, cropHeight)
}
