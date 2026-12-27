package com.example.memorycalendar

/** Range follows display order, never grid indices (which also contain date headings). */
internal class PhotoDragRange(sources: List<String>, anchor: String, private val before: Set<String>) {
    private val order = sources.toList()
    private val indices = order.withIndex().associate { it.value to it.index }
    private val start = requireNotNull(indices[anchor])
    private val selecting = anchor !in before

    fun at(source: String): Set<String> {
        val end = indices[source] ?: return before
        val range = order.subList(minOf(start, end), maxOf(start, end) + 1).toSet()
        return if (selecting) before + range else before - range
    }
}
