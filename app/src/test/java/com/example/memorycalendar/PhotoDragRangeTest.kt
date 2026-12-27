package com.example.memorycalendar

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoDragRangeTest {
    private val photos = listOf("a", "b", "c", "d", "e")
    @Test fun fastDragSelectsEveryIntermediatePhotoInEitherDirection() {
        assertEquals(setOf("b", "c", "d", "e"), PhotoDragRange(photos, "b", emptySet()).at("e"))
        assertEquals(setOf("b", "c", "d"), PhotoDragRange(photos, "d", emptySet()).at("b"))
    }
    @Test fun reversingRestoresBaselineOutsideTheCurrentRange() {
        val range = PhotoDragRange(photos, "b", setOf("e"))
        assertEquals(setOf("b", "c", "d", "e"), range.at("e"))
        assertEquals(setOf("b", "c", "e"), range.at("c"))
        assertEquals(setOf("a", "b", "e"), range.at("a"))
    }
    @Test fun startingOnSelectedPhotoDeselectsWithoutChangingOtherPicks() {
        val range = PhotoDragRange(photos, "b", setOf("a", "b", "c", "e"))
        assertEquals(setOf("a", "e"), range.at("d"))
        assertEquals(setOf("a", "c", "e"), range.at("b"))
    }
    @Test fun nonPhotoTargetsNeverBecomeSelected() {
        assertEquals(setOf("e"), PhotoDragRange(photos, "b", setOf("e")).at("group-today"))
    }
}
