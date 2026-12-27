package com.example.memorycalendar

import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetSelectionTest {
    @Test fun todayCardPrefersDisplayDayOverCaptureDay() {
        val photos = listOf(
            MemoryPhoto("a", date = LocalDate.of(2024, 6, 1), calendarDate = LocalDate.of(2025, 12, 15)),
            MemoryPhoto("b", date = LocalDate.of(2025, 12, 15)),
        )
        val card = cardForDay(photos, LocalDate.of(2025, 12, 15))
        assertEquals("a", card?.source)
    }

    @Test fun fallsBackToCaptureDateWhenNoDisplayDay() {
        val photos = listOf(
            MemoryPhoto("a", date = LocalDate.of(2024, 12, 15)),
            MemoryPhoto("b", date = LocalDate.of(2025, 3, 1)),
        )
        val card = cardForDay(photos, LocalDate.of(2025, 12, 15))
        assertEquals("a", card?.source)
    }

    @Test fun noMatchingDayRotatesThroughAlbumAcrossYearBoundary() {
        val photos = listOf(
            MemoryPhoto("a", date = LocalDate.of(2024, 3, 1)),
            MemoryPhoto("b", date = LocalDate.of(2025, 4, 2)),
        )
        val day = LocalDate.of(2025, 12, 31)
        val order = (0L..2L).map { cardForDay(photos, day.plusDays(it))?.source }
        assertEquals(setOf("a", "b"), order.toSet())
        assertEquals(order.first(), order.last())
        assertEquals(order.first(), cardForDay(photos, day)?.source)
    }

    @Test fun exactDisplayDayWinsEvenIfOtherCardsComeFirst() {
        val today = LocalDate.of(2026, 12, 17)
        val photos = listOf(
            MemoryPhoto("capture", date = today.minusYears(2)),
            MemoryPhoto("old-card", calendarDate = today.minusYears(1)),
            MemoryPhoto("today", calendarDate = today),
        )
        assertEquals("today", cardForDay(photos, today)?.source)
        assertEquals("old-card", cardForDay(photos.take(2), today)?.source)
    }

    @Test fun midnightFollowsLocalCalendarAcrossClockChanges() {
        for (start in listOf(
            "2026-12-31T23:59:57+08:00[Asia/Singapore]",
            "2026-03-08T00:00-05:00[America/New_York]",
            "2026-11-01T00:00-04:00[America/New_York]",
        )) {
            val now = ZonedDateTime.parse(start)
            val next = now.plusDays(1).withHour(0).withMinute(0).withSecond(0)
            assertEquals(next.toInstant().toEpochMilli(), nextWidgetMidnight(now))
        }
    }

    @Test fun undatedSinglePhotoIsStable() {
        val photos = listOf(MemoryPhoto("only"))
        assertEquals("only", cardForDay(photos, LocalDate.of(2028, 2, 29))?.source)
    }

    @Test fun emptyAlbumHasNoCard() {
        assertNull(cardForDay(emptyList(), LocalDate.of(2025, 12, 15)))
    }
}
