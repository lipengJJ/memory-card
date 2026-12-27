package com.example.memorycalendar

import org.junit.Assert.*
import org.junit.Test

class PhotoPreviewSizingTest {
    @Test fun portraitCardCoversBothEdgesWithoutUpscalingTheDecodedBitmap() {
        val plan = photoPreviewDecodePlan(3000, 6000, 850, 1000)
        assertTrue(plan.width >= 850 && plan.height >= 1000)
        assertEquals(850, plan.cropWidth)
        assertEquals(1000, plan.cropHeight)
    }
    @Test fun panoramaRetainsDetailInTheVisibleCropInsteadOfDecodingAn1100PixelStrip() {
        val plan = photoPreviewDecodePlan(12000, 3000, 900, 1000)
        assertEquals(1000, plan.height)
        assertEquals(900, plan.cropWidth)
        assertEquals(1000, plan.cropHeight)
        assertTrue(plan.left > 0)
    }
    @Test fun gridPreviewMatchesActualThreeColumnCellPixels() {
        val plan = photoPreviewDecodePlan(4000, 3000, 357, 357)
        assertEquals(357, plan.cropWidth)
        assertEquals(357, plan.cropHeight)
    }
    @Test fun smallSourcesAreNotArtificiallyEnlargedAndLargeScreensHaveABitmapBudget() {
        val small = photoPreviewDecodePlan(120, 100, 800, 1000)
        assertEquals(120, small.width)
        assertEquals(100, small.height)
        val large = photoPreviewDecodePlan(12000, 9000, 4000, 4000)
        assertEquals(1600, large.cropWidth)
        assertEquals(1600, large.cropHeight)
    }
}
