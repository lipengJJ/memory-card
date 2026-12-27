package com.example.memorycalendar

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoGroupsTest {
    private val today = LocalDate.of(2026, 12, 16)

    @Test fun selectionEntryKeepsThePressedPhotoVisibleAcrossDateHeadings() {
        val photos = listOf(
            MemoryPhoto("older", date = today.minusDays(1), addedAt = 9),
            MemoryPhoto("first", date = today, addedAt = 20),
            MemoryPhoto("second", date = today, addedAt = 10),
        )
        assertEquals(1, photoGridItemIndex(photos, "first"))
        assertEquals(2, photoGridItemIndex(photos, "second"))
        assertEquals(4, photoGridItemIndex(photos, "older"))
        assertEquals(null, photoGridItemIndex(photos, "absent"))
    }

    @Test fun groupsNewestCaptureDateFirst() {
        val may = LocalDate.of(2026, 5, 23)
        val april = LocalDate.of(2026, 4, 1)
        val photos = listOf(
            MemoryPhoto("a", date = may, addedAt = 10),
            MemoryPhoto("b", date = april, addedAt = 100),
            MemoryPhoto("c", date = may, addedAt = 50),
        )
        val groups = groupPhotosForAlbum(photos)
        assertEquals(listOf(may, april), groups.map { it.date })
        assertEquals(listOf("c", "a"), groups.first { it.date == may }.photos.map { it.source })
        assertEquals(50L, groups.first().latestAddedAt)
    }

    @Test fun groupCarriesFirstNonBlankPlace() {
        val date = LocalDate.of(2026, 12, 13)
        val groups = groupPhotosForAlbum(
            listOf(
                MemoryPhoto("a", date = date, place = "", addedAt = 2),
                MemoryPhoto("b", date = date, place = "新加坡", addedAt = 1),
            ),
        )
        assertEquals("新加坡", groups.single().place)
    }

    @Test fun labelsRelativeDatesLikeGooglePhotos() {
        assertEquals("今天", photoGroupLabel(today, today))
        assertEquals("昨天", photoGroupLabel(today.minusDays(1), today))
        assertEquals("5月23日", photoGroupLabel(LocalDate.of(2026, 5, 23), today))
        assertEquals("2025年12月13日", photoGroupLabel(LocalDate.of(2025, 12, 13), today))
        assertEquals("日期未知", photoGroupLabel(null, today))
    }

    @Test fun photosWithoutDateFormOneUnknownGroup() {
        val groups = groupPhotosForAlbum(
            listOf(MemoryPhoto("a", addedAt = 3), MemoryPhoto("b", addedAt = 5)),
        )
        assertTrue(groups.single().date == null)
        assertEquals("日期未知", photoGroupLabel(groups.single().date, today))
    }
}
