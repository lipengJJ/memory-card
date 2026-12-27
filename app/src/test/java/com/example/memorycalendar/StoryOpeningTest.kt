package com.example.memorycalendar

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class StoryOpeningTest {
    private fun day(value: String) = LocalDate.parse(value)

    @Test fun exactAnniversaryWinsOverNewerStories() {
        assertEquals(2, openingStoryIndex(listOf(day("2026-12-20"), day("2025-11-23"),
            day("2025-12-23")), day("2026-12-23")))
    }

    @Test fun searchesEarlierMonthsOnTheSameDay() {
        assertEquals(1, openingStoryIndex(listOf(day("2025-12-25"), day("2025-10-23"),
            day("2026-12-20")), day("2026-12-23")))
    }

    @Test fun shorterMonthUsesItsLastDay() {
        assertEquals(0, openingStoryIndex(listOf(day("2027-02-28"), day("2026-03-31")),
            day("2028-03-31")))
    }

    @Test fun sparseLibraryFallsBackToClosestDateAndPrefersOlderOnTie() {
        assertEquals(1, openingStoryIndex(listOf(day("2025-12-25"), day("2025-12-21"),
            day("2026-12-20")), day("2026-12-23")))
        assertEquals(0, openingStoryIndex(listOf(day("2026-01-03"), day("2026-12-20")),
            day("2026-12-23")))
    }

    @Test fun emptyListKeepsFirstPage() {
        assertEquals(0, openingStoryIndex(emptyList(), day("2026-12-23")))
    }
}
