package com.example.memorycalendar

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

internal data class PhotoCandidate(
    val source: String,
    val date: LocalDate,
    val favorite: Boolean,
    val expression: Double,
    val locationBucket: String?,
    val hash: Long,
    val brightness: Int,
    val aesthetic: Double = 0.0,
    val embedding: FloatArray? = null,
)

internal fun embeddingCosine(first: FloatArray?, second: FloatArray?): Float {
    if (first == null || second == null || first.size != second.size || first.isEmpty()) return 0f
    var dot = 0f
    var left = 0f
    var right = 0f
    for (index in first.indices) {
        dot += first[index] * second[index]
        left += first[index] * first[index]
        right += second[index] * second[index]
    }
    val denominator = kotlin.math.sqrt(left) * kotlin.math.sqrt(right)
    return if (denominator == 0f) 0f else dot / denominator
}

internal data class DailyPick(val date: LocalDate, val photo: PhotoCandidate)

/** 当天的日签优先，其次是往年同日。没有匹配时按自然日轮换，重启不重置。 */
internal fun cardForDay(photos: List<MemoryPhoto>, today: LocalDate): MemoryPhoto? {
    if (photos.isEmpty()) return null
    fun LocalDate?.matchesToday() = this?.month == today.month && dayOfMonth == today.dayOfMonth
    return photos.firstOrNull { it.calendarDate == today }
        ?: photos.firstOrNull { it.calendarDate.matchesToday() }
        ?: photos.firstOrNull { it.calendarDate == null && it.date.matchesToday() }
        ?: photos[Math.floorMod(today.toEpochDay(), photos.size.toLong()).toInt()]
}

/** Preserve exact-day matches before allowing a neighbouring date to borrow a photo. */
internal fun pickCalendar(
    candidates: List<PhotoCandidate>,
    target: YearMonth,
    source: YearMonth,
): List<DailyPick> {
    val eligible = candidates.filter {
        it.date.month == source.month && it.date.year <= source.year
    }.distinctBy { it.source }
    val occurrences = eligible.mapNotNull { it.locationBucket }.groupingBy { it }.eachCount()
    fun score(photo: PhotoCandidate) =
        (if (photo.favorite) .35 else 0.0) + photo.expression * .25 +
            (photo.locationBucket?.let { .15 / occurrences.getValue(it) } ?: 0.0)

    val ranked = eligible.sortedWith(compareByDescending<PhotoCandidate> { score(it) }.thenBy { it.source })
    val recent = ranked.filter { it.date.year == source.year }
    val older = ranked.filter { it.date.year < source.year }
    val picks = sortedMapOf<LocalDate, PhotoCandidate>()
    val chosen = mutableListOf<PhotoCandidate>()
    val days = (1..target.lengthOfMonth()).map(target::atDay)

    fun add(day: LocalDate, options: List<PhotoCandidate>) {
        val next = options.firstOrNull { candidate ->
            chosen.none { existing ->
                existing.source == candidate.source ||
                    (abs(existing.brightness - candidate.brightness) <= 20 &&
                        java.lang.Long.bitCount(existing.hash xor candidate.hash) <= 4)
            }
        } ?: return
        picks[day] = next
        chosen.add(next)
    }
    for (day in days) add(day, recent.filter { it.date.dayOfMonth == day.dayOfMonth })
    for (day in days.filterNot(picks::containsKey)) {
        val neighbours = recent.filter { abs(it.date.dayOfMonth - day.dayOfMonth) <= 3 }
        add(day, neighbours.sortedBy { abs(it.date.dayOfMonth - day.dayOfMonth) })
    }
    val historical = older.sortedByDescending { it.date.year }
    for (day in days.filterNot(picks::containsKey)) {
        add(day, historical.filter { it.date.dayOfMonth == day.dayOfMonth })
    }
    for (photo in historical) {
        val nearest = days.filterNot(picks::containsKey)
            .minByOrNull { abs(it.dayOfMonth - photo.date.dayOfMonth) } ?: break
        add(nearest, listOf(photo))
    }
    return picks.map { (day, photo) -> DailyPick(day, photo) }
}
