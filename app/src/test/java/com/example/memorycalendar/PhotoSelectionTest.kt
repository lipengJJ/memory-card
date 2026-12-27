package com.example.memorycalendar

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSelectionTest {
    private val source = YearMonth.of(2025, 2)
    private val target = YearMonth.of(2026, 2)

    @Test fun exactDayWinsBeforeAnyNeighbourCanBorrowIt() {
        val candidates = listOf(
            candidate("exact", 2025, 2, 7, hash = 0x5555555555555555),
            candidate("neighbour", 2025, 2, 7, hash = 0x3333333333333333),
        )
        val picks = pickCalendar(candidates, target, source)
        assertEquals("exact", picks.first { it.date.dayOfMonth == 7 }.photo.source)
        assertEquals("neighbour", picks.first { it.date.dayOfMonth == 4 }.photo.source)
    }

    @Test fun scoreChoosesFavouriteAndNearDuplicateIsNotReused() {
        val candidates = listOf(
            candidate("a", 2025, 2, 1, hash = 0),
            candidate("favourite", 2025, 2, 1, favorite = true, hash = 1),
            candidate("same-shot", 2025, 2, 2, hash = 3),
        )
        assertEquals(listOf("favourite"), pickCalendar(candidates, target, source).map { it.photo.source })
    }

    @Test fun fallsBackOnlyToEarlierYearsOfTheSourceMonth() {
        val candidates = listOf(
            candidate("older", 2024, 2, 29, hash = 0x3333333333333333),
            candidate("wrong-month", 2025, 3, 1, hash = 0x5555555555555555),
            candidate("future", 2026, 2, 1, hash = 0x7777777777777777),
        )
        val picks = pickCalendar(candidates, target, source)
        assertEquals(listOf("older"), picks.map { it.photo.source })
        assertEquals(target.atDay(28), picks.single().date)
        assertTrue(picks.all { YearMonth.from(it.date) == target })
        assertTrue(pickCalendar(emptyList(), target, source).isEmpty())
    }

    @Test fun handlesLeapYearWithoutDuplicatingPhotos() {
        val leapTarget = YearMonth.of(2028, 2)
        val previous = YearMonth.of(2027, 2)
        val first28 = (1..28).map { day ->
            candidate("day-$day", 2027, 2, day, hash = day.toLong(), brightness = day * 25)
        }
        val picks = pickCalendar(first28, leapTarget, previous)
        assertEquals(28, picks.size)
        assertEquals(28, picks.map { it.photo.source }.distinct().size)
    }

    private fun candidate(id: String, year: Int, month: Int, day: Int, favorite: Boolean = false,
                          hash: Long, brightness: Int = 100) =
        PhotoCandidate(id, LocalDate.of(year, month, day), favorite, 0.0, null, hash, brightness)
}
