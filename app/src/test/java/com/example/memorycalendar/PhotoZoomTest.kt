package com.example.memorycalendar

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoZoomTest {
    @Test fun zoomKeepsThePointBetweenFingersInPlace() {
        val zoom = PhotoZoom().transform(2f, 750f, 400f, 0f, 0f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(2f, zoom.scale)
        assertEquals(-250f, zoom.x)
        assertEquals(100f, zoom.y)
    }

    @Test fun zoomOutResetsPositionAndPanCannotRevealEmptyEdges() {
        val zoom = PhotoZoom(3f, -400f, 600f).transform(.01f, 0f, 0f, 100f, 100f, 1000f, 1000f, 1000f, 2000f)
        assertEquals(PhotoZoom(), zoom)
        val pan = PhotoZoom(2f).transform(1f, 500f, 500f, 9000f, -9000f, 1000f, 1000f, 1000f, 2000f)
        assertEquals(0f, pan.x)
        assertEquals(-500f, pan.y)
    }

    @Test fun scaleAndGridDensityHaveBounds() {
        assertEquals(5f, PhotoZoom().transform(100f, 0f, 0f, 0f, 0f, 100f, 100f, 100f, 100f).scale)
        assertEquals(3, nextAlbumColumns(5, true))
        assertEquals(7, nextAlbumColumns(5, false))
        assertEquals(2, nextAlbumColumns(2, true))
        assertEquals(7, nextAlbumColumns(7, false))
    }
}
