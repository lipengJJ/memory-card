package com.example.memorycalendar

import org.junit.Assert.*
import org.junit.Test

class PhotoContentEvidenceTest {
    private fun raw(topic: String = "portrait", score: Float = .30f, document: Float = .16f) = PhotoTopics(
        TopicAxis(listOf(TopicMatch("photo", "实拍", .31f), TopicMatch("screenshot", "截图", document),
            TopicMatch("document", "文档", document - .01f)), true),
        TopicAxis(listOf(TopicMatch(topic, topic, score), TopicMatch("landscape", "风景", .20f),
            TopicMatch("object", "物品", .16f)), true),
    )

    @Test fun renamedChatScreenshotOverridesFacesAndSubject() {
        val evidence = ContentEvidence(OcrEvidence(180, 12, .2, 4, true), 3, .1, .2,
            listOf(ContentLabel("Crowd", .95f)))
        val result = resolvePhotoContent(raw(), evidence, "IMG_123.jpg", 2.1, false, false)
        assertEquals("document", result.categoryPreview().first.id)
        assertTrue(result.categoryPreview().certain)
    }

    @Test fun sparseShopSignDoesNotTurnRealPeopleIntoDocuments() {
        val evidence = ContentEvidence(OcrEvidence(12, 2, .03, 1), 2, .08, .12)
        val result = resolvePhotoContent(raw(), evidence, "camera.jpg", 1.4, true, false)
        assertEquals("people", result.categoryPreview().first.id)
        assertTrue(result.categoryPreview().certain)
    }

    @Test fun clockNeedsAdditionalInterfaceEvidence() {
        val evidence = ContentEvidence(OcrEvidence(10, 2, .02, 0, true))
        val result = resolvePhotoContent(raw("landscape", .34f), evidence, "night-sky.jpg", 2.0, true, false)
        assertEquals("scenery", result.categoryPreview().first.id)
    }

    @Test fun sensitiveDocumentRemainsDocumentDespitePortraitPhoto() {
        val result = resolvePhotoContent(raw(), ContentEvidence(OcrEvidence(sensitive = true), 1, .2, .2),
            "camera.jpg", 1.4, true, false)
        assertEquals("document", result.categoryPreview().first.id)
    }

    @Test fun animalLabelCanResolveWeakVectorMatch() {
        val input = PhotoTopics(raw().format, TopicAxis(listOf(TopicMatch("portrait", "人像", .25f),
            TopicMatch("animal", "动物", .24f), TopicMatch("landscape", "风景", .20f)), false))
        val result = resolvePhotoContent(input, ContentEvidence(labels = listOf(ContentLabel("Cat", .94f))),
            "IMG.jpg", 1.0, false, true)
        assertEquals("animal", result.categoryPreview().first.id)
        assertTrue(result.reviewed)
    }

    @Test fun unsupportedConflictingViewsRequireAutomaticReview() {
        val result = resolvePhotoContent(raw("portrait", .23f), ContentEvidence(), "IMG.jpg", 1.0, false, false)
        assertFalse(result.categoryPreview().certain)
    }

    @Test fun strongAnimalEvidenceStillGetsReviewWhenSceneWins() {
        val evidence = ContentEvidence(labels = listOf(ContentLabel("Cat", .92f)))
        val result = resolvePhotoContent(raw("landscape", .48f), evidence, "IMG.jpg", 1.0, true, false)
        assertEquals("scenery", result.categoryPreview().first.id)
        assertTrue(needsContentReview(result, evidence, true))
    }

    @Test fun regionFaceAreaIsMappedBackToFullImageAndCountsAreNotSummed() {
        val merged = mergeRegionEvidence(ContentEvidence(faceCount = 1, largestFace = .01, totalFace = .01),
            ContentEvidence(faceCount = 1, largestFace = .4, totalFace = .4), .1)
        assertEquals(1, merged.faceCount)
        assertEquals(.04, merged.largestFace, .00001)
    }

    @Test fun localDocumentEvidenceIsPreservedButBottomClockIsNotAStatusBar() {
        val region = ContentEvidence(OcrEvidence(200, 10, .6, 3, true, true))
        val bottom = mergeRegionEvidence(ContentEvidence(), region, .2, false)
        assertTrue(bottom.ocr.sensitive)
        assertFalse(bottom.ocr.topClock)
        assertEquals(.12, bottom.ocr.coverage, .00001)
        val highResMiss = mergeOcrEvidence(bottom.ocr, OcrEvidence())
        assertTrue(highResMiss.sensitive)
        assertTrue(mergeRegionEvidence(ContentEvidence(), region, .2, true).ocr.topClock)
    }

    @Test fun tinyBackgroundFaceDoesNotOverrideScenery() {
        val result = resolvePhotoContent(raw("landscape", .32f),
            ContentEvidence(faceCount = 1, largestFace = .001, totalFace = .001,
                labels = listOf(ContentLabel("Mountain", .95f))), "IMG.jpg", 1.0, true, true)
        assertEquals("scenery", result.categoryPreview().first.id)
    }

    @Test fun ocrAggregatesLayoutWithoutSavingTranscript() {
        val ocr = summarizeOcr(listOf(
            OcrLine("10:35", .02f, .01f, .10f, .04f),
            OcrLine("返回 搜索 微信 发送", .1f, .2f, .9f, .3f),
        ))
        assertTrue(ocr.topClock)
        assertEquals(4, ocr.uiWords)
        val stored = ContentEvidence(ocr).toJson()
        assertFalse(stored.contains("10:35"))
        assertFalse(stored.contains("微信"))
        assertEquals(ContentEvidence(ocr), ContentEvidence.fromJson(stored))
    }

    @Test fun reviewDecisionSurvivesStorageAndKeepsSixCategories() {
        val result = resolvePhotoContent(raw(), ContentEvidence(OcrEvidence(receipt = true)), "IMG.jpg", 1.0, false, true)
        val restored = PhotoTopics.fromJson(result.toJson())
        assertEquals(result, restored)
        assertEquals(6, restored.categoryPreview().matches.size)
    }

    @Test fun foodIsSeparateFromEverydayObjects() {
        val result = resolvePhotoContent(raw("food", .30f),
            ContentEvidence(labels = listOf(ContentLabel("Food", .96f))), "IMG.jpg", 1.0, true, false)
        assertEquals("food", result.categoryPreview().first.id)
        val objects = resolvePhotoContent(raw("object", .32f),
            ContentEvidence(labels = listOf(ContentLabel("Product", .95f))), "IMG.jpg", 1.0, true, false)
        assertEquals("life", objects.categoryPreview().first.id)
    }

    @Test fun foodScreenshotIsStillGroupedWithDocuments() {
        val result = resolvePhotoContent(raw("food", .35f),
            ContentEvidence(labels = listOf(ContentLabel("Food", .98f))), "Screenshot.jpg", 2.0, true, false)
        assertEquals("document", result.categoryPreview().first.id)
    }

    @Test fun edgeViewsCoverBothEndsWithoutLeavingImage() {
        for ((width, height) in listOf(1080 to 3600, 4000 to 1000, 100 to 100, 1 to 1)) {
            val regions = photoDetailRegions(width, height)
            assertTrue(regions.isNotEmpty())
            assertTrue(regions.any { it.left == 0 && it.top == 0 })
            assertTrue(regions.any { it.left + it.width == width && it.top + it.height == height })
            assertTrue(regions.all { it.width > 0 && it.height > 0 && it.left >= 0 && it.top >= 0 &&
                it.left + it.width <= width && it.top + it.height <= height })
        }
    }
}
