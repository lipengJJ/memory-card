package com.example.memorycalendar

import org.junit.Assert.*
import org.junit.Test

class PhotoSelectionStateTest {
    @Test fun largePendingSelectionFitsSavedStateAndSurvivesRecreation() {
        val sources = (1..20_000).map { "content://media/external/images/media/$it" }.toSet()
        val saved = encodePhotoSelection(sources)
        assertTrue("Selections and pending batches must fit the saved-state budget", saved.size * 3 < 256_000)
        assertEquals(sources, decodePhotoSelection(saved))
    }

    @Test fun emptyAndNonMediaSourcesRoundTripWithoutLosingCharacters() {
        assertEquals(emptySet<String>(), decodePhotoSelection(encodePhotoSelection(emptySet())))
        val sources = setOf("welcome-1", "content://example/照片/hello%20world", "file:///tmp/a\nb.jpg")
        assertEquals(sources, decodePhotoSelection(encodePhotoSelection(sources)))
    }
}
