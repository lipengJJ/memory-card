package com.example.memorycalendar

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumMergeTest {
    @Test fun importedPhotosAppendWithoutReplacingEarlierOnes() {
        val existing = listOf(
            MemoryPhoto(
                "a",
                date = LocalDate.of(2025, 1, 1),
                title = "旧标题",
                artworkPath = "/art/a",
                calendarDate = LocalDate.of(2026, 1, 1),
                addedAt = 100,
            ),
            MemoryPhoto("old", date = LocalDate.of(2024, 12, 1), addedAt = 50),
        )
        val imported = listOf(
            MemoryPhoto("a", date = LocalDate.of(2025, 1, 1)),
            MemoryPhoto("b", date = LocalDate.of(2025, 2, 2)),
        )
        val merged = mergeImportedPhotos(existing, imported, now = 200)
        assertEquals(listOf("b", "a", "old"), merged.map { it.source })
        val a = merged.first { it.source == "a" }
        assertEquals("/art/a", a.artworkPath)
        assertEquals("旧标题", a.title)
        assertEquals(LocalDate.of(2026, 1, 1), a.calendarDate)
        assertEquals(100L, a.addedAt)
        assertEquals(200L, merged.first { it.source == "b" }.addedAt)
        assertEquals(1, merged.count { it.source == "a" })
    }

    @Test fun importedPhotoFillsMissingDateButKeepsMetadata() {
        val existing = listOf(MemoryPhoto("a", date = null, title = "标题", addedAt = 10))
        val imported = listOf(MemoryPhoto("a", date = LocalDate.of(2025, 3, 3)))
        val merged = mergeImportedPhotos(existing, imported, now = 20)
        val a = merged.single()
        assertEquals(LocalDate.of(2025, 3, 3), a.date)
        assertEquals("标题", a.title)
        assertEquals(10L, a.addedAt)
    }

    @Test fun batchCardsMergeIntoAlbumAndKeepUnrelatedPhotos() {
        val existing = listOf(
            MemoryPhoto(
                "a",
                date = LocalDate.of(2025, 5, 1),
                title = "标题",
                place = "海边",
                artworkPath = "/art/old-a",
                addedAt = 100,
            ),
            MemoryPhoto("other", date = LocalDate.of(2025, 6, 1), addedAt = 50),
        )
        val cards = listOf(
            BatchCard("a", LocalDate.of(2025, 5, 1), LocalDate.of(2026, 5, 1), "/art/new-a", "新故事"),
            BatchCard("c", LocalDate.of(2025, 5, 2), LocalDate.of(2026, 5, 2), "/art/c", "另一个故事"),
            BatchCard("failed", LocalDate.of(2025, 5, 3), LocalDate.of(2026, 5, 3), "", "失败口述"),
        )
        val merged = mergeBatchPhotos(existing, cards, now = 300)
        assertEquals(listOf("a", "c", "failed", "other"), merged.map { it.source })
        val a = merged.first { it.source == "a" }
        assertEquals("/art/new-a", a.artworkPath)
        assertEquals("标题", a.title)
        assertEquals("海边", a.place)
        assertEquals("新故事", a.story)
        assertEquals(LocalDate.of(2026, 5, 1), a.calendarDate)
        assertEquals(300L, a.addedAt)
        assertEquals(50L, merged.first { it.source == "other" }.addedAt)
        assertEquals("", merged.first { it.source == "failed" }.artworkPath)
    }

    @Test fun failedCardKeepsEarlierArtwork() {
        val existing = listOf(MemoryPhoto("a", artworkPath = "/art/old-a", addedAt = 100))
        val cards = listOf(BatchCard("a", LocalDate.of(2025, 5, 1), LocalDate.of(2026, 5, 1), "", "新故事"))
        val merged = mergeBatchPhotos(existing, cards, now = 300)
        val a = merged.single()
        assertEquals("/art/old-a", a.artworkPath)
        assertEquals("新故事", a.story)
    }

    @Test fun persistedGrantIsTreeUriForFolderDocuments() {
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3AFolder",
            persistedGrantForSource(
                "content://com.android.externalstorage.documents/tree/primary%3AFolder/document/primary%3AFolder%2F1.jpg",
            ),
        )
        assertEquals(
            "content://com.android.providers.media.documents/document/image%3A1",
            persistedGrantForSource("content://com.android.providers.media.documents/document/image%3A1"),
        )
    }
}
