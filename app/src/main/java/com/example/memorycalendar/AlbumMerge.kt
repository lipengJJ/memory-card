package com.example.memorycalendar

/** 增量导入：保留已有回忆，只把本次新出现的照片加入；新照片按操作时间取最新值。 */
internal fun mergeImportedPhotos(
    existing: List<MemoryPhoto>,
    imported: List<MemoryPhoto>,
    now: Long = System.currentTimeMillis(),
): List<MemoryPhoto> {
    val freshBySource = imported.associateBy { it.source }
    val result = existing.map { old ->
        val fresh = freshBySource[old.source]
        if (fresh == null) old else old.copy(date = old.date ?: fresh.date)
    }.toMutableList()
    val sources = existing.mapTo(mutableSetOf()) { it.source }
    for (photo in imported) {
        if (!sources.add(photo.source)) continue
        result += photo.copy(addedAt = now)
    }
    return result.sortedByDescending { it.addedAt }
}

/** 生图确认：把结果合并进相册，已有照片不丢失；生成过的卡片排到最前。 */
internal fun mergeBatchPhotos(
    existing: List<MemoryPhoto>,
    cards: List<BatchCard>,
    now: Long = System.currentTimeMillis(),
): List<MemoryPhoto> {
    val cardsBySource = cards.associateBy { it.source }
    val result = existing.map { old ->
        val card = cardsBySource[old.source]
        if (card == null) old else old.copy(
            date = old.date ?: card.captured,
            story = old.story.ifBlank { card.story },
            calendarDate = card.day,
            artworkPath = card.art.ifBlank { old.artworkPath },
            addedAt = now,
        )
    }.toMutableList()
    val sources = existing.mapTo(mutableSetOf()) { it.source }
    for (card in cards) {
        if (!sources.add(card.source)) continue
        result += MemoryPhoto(
            source = card.source,
            date = card.captured,
            story = card.story,
            calendarDate = card.day,
            artworkPath = card.art,
            addedAt = now,
        )
    }
    return result.sortedByDescending { it.addedAt }
}

/**
 * 照片的 source 可能是目录树下的 document URI，而持久授权是目录树 URI；
 * 单独选择的文件则直接以 source 作为授权 URI。把 source 还原成需要保留的授权。
 */
internal fun persistedGrantForSource(source: String): String {
    val document = source.indexOf("/document/")
    val tree = source.indexOf("/tree/")
    return if (tree in 0 until document) source.substring(0, document) else source
}
