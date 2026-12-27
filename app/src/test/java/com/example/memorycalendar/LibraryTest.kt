package com.example.memorycalendar

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val day = LocalDate.of(2026, 12, 17)
    private val photos = (1..10).map { MemoryPhoto("photo-$it", day) }

    @Test fun sevenSameDayPhotosHaveIndependentBatchKeys() {
        val cards = generationCards(photos.take(7))
        val data = cards.keyedCards()
        assertEquals(7, data.size)
        assertEquals(cards, data.values.toList())
        assertEquals(cards.first(), data[day.toString()])
    }

    @Test fun rejectInvalidGenerationRequestsWithoutTruncating() {
        for (invalid in listOf(emptyList(), photos.take(8), listOf(photos[0], photos[0]))) {
            assertThrows(IllegalArgumentException::class.java) { generationCards(invalid) }
        }
    }

    @Test fun keepsMoreThanSevenHighlightsOnOneDay() {
        val seen = mutableListOf<Pair<Long, Int>>()
        repeat(10) { i ->
            val candidate = PhotoCandidate("item-$i", day, false, .8, null, 63L shl (6*i), 128)
            assertTrue(isHighlight(candidate, seen))
            seen.add(candidate.hash to candidate.brightness)
            assertFalse(isHighlight(candidate, seen))
        }
    }

    @Test fun restoredDecisionsRequireSameVersionAndVisibleSource() {
        val images = photos.map { LibraryImage(it, "photo.jpg", "v2", false) }
        val decisions = mapOf(
            "photo-1" to Decision("v1", 10, 90),
            "photo-2" to Decision("v2", 20, 110),
            "photo-3" to Decision("v2", null, 0),
            "deleted" to Decision("v2", 30, 120),
        )
        val task = AlbumTask(images, decisions)
        assertEquals(listOf(photos[1]), task.selected.toList())
        assertFalse(task.complete)
        assertFalse(task.running)
    }

    @Test fun nearDuplicateEmbeddingIsRejectedAcrossDifferentBrightness() {
        val embedding = floatArrayOf(1f, 0f, 0f)
        val next = PhotoCandidate("next", day, false, .8, null, 7L, 250,
            aesthetic = 5.3, embedding = floatArrayOf(.999f, .01f, 0f))
        assertFalse(isHighlight(next, emptyList(), listOf(embedding)))
    }

    @Test fun lowAestheticIsSkippedUnlessFavouriteOrExpressive() {
        val flat = PhotoCandidate("flat", day, false, 0.1, null, 9L, 128, aesthetic = 4.2)
        assertFalse(isHighlight(flat, emptyList()))
        assertTrue(isHighlight(flat.copy(favorite = true), emptyList()))
        assertTrue(isHighlight(flat.copy(expression = .8), emptyList()))
    }

    @Test fun cosineSimilarityHandlesNullAndDifferentDimensions() {
        assertEquals(1f, embeddingCosine(floatArrayOf(1f, 2f), floatArrayOf(1f, 2f)), .0001f)
        assertEquals(0f, embeddingCosine(null, floatArrayOf(1f)), 0f)
        assertEquals(0f, embeddingCosine(floatArrayOf(1f), floatArrayOf(1f, 2f)), 0f)
    }

    @Test fun removedMemorySourcesAreRestoredAsHiddenAndCanBeDroppedLive() {
        val images = photos.map { LibraryImage(it, "photo.jpg", "v2", false) }
        val decisions = mapOf(
            "photo-1" to Decision("v2", 10, 90),
            "photo-2" to Decision("v2", 20, 110),
            "photo-3" to Decision("v2", 30, 130),
        )
        val task = AlbumTask(images, decisions, setOf("photo-3"))
        assertEquals(listOf(photos[0], photos[1]), task.selected.toList())
        task.removeMemories(setOf("photo-1"))
        assertEquals(listOf(photos[1]), task.selected.toList())
    }
}
