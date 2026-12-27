package com.example.memorycalendar

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Find last year's same day, then the same day in each older month. */
internal fun openingStoryIndex(days: List<LocalDate?>, today: LocalDate): Int {
    val available = days.mapIndexedNotNull { index, day -> day?.let { index to it } }
    if (available.isEmpty()) return 0
    val anniversary = today.minusYears(1)
    val byDate = available.associate { (index, day) -> day to index }
    val oldestMonth = YearMonth.from(available.minOf { it.second })
    var month = YearMonth.from(anniversary)
    while (!month.isBefore(oldestMonth)) {
        val target = month.atDay(minOf(anniversary.dayOfMonth, month.lengthOfMonth()))
        byDate[target]?.let { return it }
        month = month.minusMonths(1)
    }
    // A sparse library may have no matching day of the month at all.
    return available.minWithOrNull(compareBy<Pair<Int, LocalDate>> {
        abs(ChronoUnit.DAYS.between(anniversary, it.second))
    }.thenBy { if (it.second.isAfter(anniversary)) 1 else 0 }
        .thenByDescending { it.second })!!.first
}
