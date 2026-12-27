package com.example.memorycalendar

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryPosterTest {
    @Test fun promptKeepsImageRolesAndAspect() {
        val prompt = storyPosterPrompt(5)
        assertTrue(prompt.contains("图1是主图"))
        assertTrue(prompt.contains("图2–图5"))
        assertTrue(prompt.contains("9:16"))
        assertTrue(prompt.contains("不要任何文字"))
    }

    @Test fun storyPosterPathSurvivesJsonRoundTrip() {
        val story = MemoryStory("id", "title", "summary", 1, 2, emptyList(), "source", emptyList(),
            1.0, posterPath = "/tmp/story-q.png")
        assertEquals(story, MemoryStory.fromJson(story.toJson()))
    }

    @Test fun batchRequestCarriesFivePhotosAnd2kConfig() {
        val line = storyPosterBatchRequestLine("story-1", List(5) { byteArrayOf(1, 2, 3) })
        val root = JSONObject(line)
        assertEquals("story-1", root.getString("key"))
        val request = root.getJSONObject("request")
        val parts = request.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals(6, parts.length())
        assertTrue(parts.getJSONObject(0).has("text"))
        for (i in 1..5) {
            assertEquals("image/jpeg", parts.getJSONObject(i).getJSONObject("inlineData").getString("mimeType"))
        }
        val imageConfig = request.getJSONObject("generationConfig").getJSONObject("imageConfig")
        assertEquals("9:16", imageConfig.getString("aspectRatio"))
        assertEquals("2K", imageConfig.getString("imageSize"))
        assertEquals(10, STORY_POSTER_CONCURRENCY)
    }

    @Test fun posterBecomesStoryCoverArtwork() {
        val poster = File.createTempFile("memory-poster", ".png")
        try {
            val photo = StoryPhoto("content://photo", "v1", 1, "2026-12-19", "people", "/missing.jpg")
            val story = MemoryStory("id", "title", "summary", 1, 2, emptyList(), photo.source,
                listOf(photo), 1.0, posterPath = poster.absolutePath)
            val cover = story.coverMemory(emptyMap(), emptySet())
            assertEquals(poster.absolutePath, cover?.artworkPath)
            assertTrue(cover?.generatedCover == true)
        } finally {
            poster.delete()
        }
    }

    @Test fun anySelectedPhotoQBecomesStoryCover() {
        val artwork = File.createTempFile("memory-single-q", ".img")
        try {
            val cover = StoryPhoto("content://cover", "v1", 1, "2026-12-19", "people", "/missing-cover.jpg")
            val other = StoryPhoto("content://other", "v1", 2, "2026-12-19", "scenery", "/missing-other.jpg")
            val saved = mapOf(other.source to MemoryPhoto(other.source, artworkPath = artwork.absolutePath))
            val story = MemoryStory("id", "title", "summary", 1, 2, emptyList(), cover.source,
                listOf(cover, other), 1.0)
            val result = story.coverMemory(saved, emptySet())
            assertEquals(artwork.absolutePath, result?.artworkPath)
            assertTrue(result?.generatedCover == true)
        } finally {
            artwork.delete()
        }
    }
}
