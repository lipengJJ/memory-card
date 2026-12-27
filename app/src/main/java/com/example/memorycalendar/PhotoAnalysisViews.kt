package com.example.memorycalendar

internal data class PhotoRegion(val left: Int, val top: Int, val width: Int, val height: Int)

/** Additional views include the edges omitted by center cropping. */
internal fun photoDetailRegions(width: Int, height: Int): List<PhotoRegion> {
    require(width > 0 && height > 0)
    val side = minOf(width, height)
    return when {
        height > width -> listOf(PhotoRegion(0, 0, side, side), PhotoRegion(0, height - side, side, side))
        width > height -> listOf(PhotoRegion(0, 0, side, side), PhotoRegion(width - side, 0, side, side))
        else -> {
            val crop = (side * .7).toInt().coerceAtLeast(1)
            listOf(PhotoRegion(0, 0, crop, crop), PhotoRegion(width - crop, height - crop, crop, crop))
        }
    }.distinct()
}
