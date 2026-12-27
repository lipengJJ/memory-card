package com.example.memorycalendar

import java.time.LocalDate

/** 按拍摄日倒序，同一天内用相册查询返回的时间排序。 */
internal data class PhotoGroup(
    val date: LocalDate?,
    val photos: List<MemoryPhoto>,
    val latestAddedAt: Long,
    val place: String?,
)

internal fun groupPhotosForAlbum(photos: List<MemoryPhoto>): List<PhotoGroup> =
    photos.groupBy { it.date }
        .map { (date, items) ->
            PhotoGroup(
                date = date,
                photos = items.sortedByDescending { it.addedAt },
                latestAddedAt = items.maxOf { it.addedAt },
                place = items.firstOrNull { it.place.isNotBlank() }?.place,
            )
        }
        .sortedByDescending { it.date ?: LocalDate.MIN }

internal fun photoGroupLabel(date: LocalDate?, today: LocalDate): String = when {
    date == null -> "日期未知"
    date == today -> "今天"
    date == today.minusDays(1) -> "昨天"
    date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
    else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
}

internal fun photoGridItemIndex(photos: List<MemoryPhoto>, source: String): Int? {
    var index = 0
    for (group in groupPhotosForAlbum(photos)) {
        index++ // Date heading spans the entire row but still occupies one lazy item.
        val position = group.photos.indexOfFirst { it.source == source }
        if (position >= 0) return index + position
        index += group.photos.size
    }
    return null
}
