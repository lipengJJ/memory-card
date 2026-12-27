package com.example.memorycalendar

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PhotoTopicClassifierTest {
    private fun vector(vararg values: Float) = FloatArray(512) { values.getOrElse(it) { 0f } }
    private val classifier = PhotoTopicClassifier("test-v1", listOf(
        TopicPrototype("format", "screenshot", "截图", vector(1f)),
        TopicPrototype("format", "photo", "实拍", vector(0f, 1f)),
        TopicPrototype("topic", "animal", "动物", vector(1f)),
        TopicPrototype("topic", "landscape", "风景", vector(0f, 1f)),
    ), .22f, .015f)

    @Test fun screenshotCanAlsoContainAnAnimal() {
        val result = classifier.classify(vector(3f))
        assertEquals("screenshot", result.format.first.id)
        assertEquals("animal", result.topic.first.id)
        assertTrue(result.format.certain)
        assertEquals(1f, result.format.first.score, .0001f)
    }

    @Test fun fullFrameViewParticipatesInDecisionRatherThanBeingDiscarded() {
        val center = classifier.classify(vector(0f, 1f))
        val full = classifier.classify(vector(1f))
        val combined = classifier.classifyViews(listOf(center to 1f, full to 1.2f))
        assertEquals("screenshot", combined.format.first.id)
        assertEquals("animal", combined.topic.first.id)
    }

    @Test fun nearlyTiedOrWeakMatchesStayUncertain() {
        assertFalse(classifier.classify(vector(1f, 1f)).format.certain)
        val weak = classifier.classify(vector(.01f, 0f, 1f))
        assertFalse(weak.format.certain)
        assertEquals("待确认", weak.format.label)
        assertTrue(weak.format.matches.isNotEmpty())
    }

    @Test fun invalidEmbeddingsCannotProduceDecisions() {
        for (invalid in listOf(floatArrayOf(1f), FloatArray(512), vector(Float.NaN), vector(Float.POSITIVE_INFINITY))) {
            assertThrows(IllegalArgumentException::class.java) { classifier.classify(invalid) }
        }
    }

    @Test fun resultsRoundTripPreservesCandidatesAndUncertainty() {
        val result = classifier.classify(vector(1f, 1f))
        assertEquals(result, PhotoTopics.fromJson(result.toJson()))
    }

    @Test fun broadCategoriesMergePeopleAndSceneryWithoutAddingLabels() {
        val result = PhotoTopics(
            TopicAxis(listOf(TopicMatch("photo", "实拍", .35f)), true),
            TopicAxis(listOf(TopicMatch("group", "合照", .31f), TopicMatch("portrait", "人像", .30f),
                TopicMatch("building", "建筑", .20f)), false),
        ).categoryPreview()
        assertEquals("people", result.first.id)
        assertTrue(result.certain)
        assertEquals(listOf("people", "scenery"), result.matches.map { it.id })
        assertEquals(6, PhotoCategory.entries.size)
    }

    @Test fun screenshotOfPeopleIsGroupedAsDocumentWhenFormatIsConfident() {
        val result = PhotoTopics(
            TopicAxis(listOf(TopicMatch("chat", "聊天", .26f)), true),
            TopicAxis(listOf(TopicMatch("portrait", "人像", .35f), TopicMatch("animal", "动物", .20f)), true),
        ).categoryPreview()
        assertEquals("document", result.first.id)
        assertTrue(result.certain)
        assertTrue(result.matches.any { it.id == "people" })
    }

    @Test fun bundledPrototypesAreValidAndKeepAxesSeparate() {
        val bank = File("src/main/assets/models/topic_prototypes.json").readText()
        val bundled = PhotoTopicClassifier.fromJson(bank)
        assertEquals(17, bundled.prototypes.size)
        assertTrue(bundled.prototypes.any { it.axis == "format" && it.id == "identity" })
        assertTrue(bundled.prototypes.any { it.axis == "format" && it.id == "id_portrait" })
        for (prototype in bundled.prototypes) {
            val result = bundled.classify(prototype.vector)
            val axis = if (prototype.axis == "format") result.format else result.topic
            assertEquals(prototype.id, axis.first.id)
            assertEquals(1f, axis.first.score, .0001f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PhotoTopicClassifier.fromJson(bank.replace("shortest-256-center-crop-rgb-0-1", "different-preprocessing"))
        }
    }
}
