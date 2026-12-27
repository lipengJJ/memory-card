package com.example.memorycalendar

import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoryFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private fun candidate(source: String, version: String = "v1") = StoryCandidate(
        MemoryPhoto(source, LocalDate.of(2026, 12, 1), addedAt = 123), version, "life", true, true)
    private fun story(photos: List<StoryPhoto>) = MemoryStory(id, "一次散步", "手写故事", 123, 456,
        photos.map { it.source }, photos.first().source, photos, 1.5, edited = true)

    @Test fun rescanReusesSnapshotsAndManifestRoundTrips() {
        val files = StoryFiles(temp.newFolder())
        val first = files.snapshots(id, listOf(candidate("a"), candidate("b")), null) { _, file -> file.writeText("image") }
        val old = story(first)
        files.writeManifest(old)
        assertEquals(old, MemoryStory.fromJson(files.manifest(id).readText()))
        val second = files.snapshots(id, listOf(candidate("a"), candidate("b")), old) { _, _ -> fail("Unchanged photo decoded again") }
        assertEquals(first, second)
        assertEquals(2, File(files.directory(id), "photos").listFiles()!!.size)
    }
    @Test fun changedVersionCreatesNewSnapshotWithoutBreakingPublishedStory() {
        val files = StoryFiles(temp.newFolder())
        val first = files.snapshots(id, listOf(candidate("a")), null) { _, f -> f.writeText("old") }
        val next = files.snapshots(id, listOf(candidate("a", "v2")), story(first)) { _, f -> f.writeText("new") }
        assertNotEquals(first.single().file, next.single().file)
        assertEquals("old", File(first.single().file).readText())
    }
    @Test fun failedWriteRollsBackOnlyNewFiles() {
        val files = StoryFiles(temp.newFolder())
        val first = files.snapshots(id, listOf(candidate("a")), null) { _, f -> f.writeText("keep") }
        val old = story(first); files.writeManifest(old)
        try {
            files.snapshots(id, listOf(candidate("a"), candidate("b"), candidate("c")), old) { p, f ->
                if (p.source == "c") throw IOException("No space")
                f.writeText("new")
            }
            fail("Expected error")
        } catch (_: IOException) { }
        assertEquals(old, MemoryStory.fromJson(files.manifest(id).readText()))
        assertEquals(listOf(File(first.single().file)), File(files.directory(id), "photos").listFiles()!!.toList())
    }
    @Test fun hideCleansOnlyOwnedFilesAndRejectsTitlesAsPaths() {
        val root = temp.newFolder(); val original = temp.newFile().apply { writeText("original") }
        val files = StoryFiles(root)
        files.snapshots(id, listOf(candidate(original.toURI().toString())), null) { _, f -> f.writeText("copy") }
        files.delete(id)
        assertFalse(files.directory(id).exists()); assertEquals("original", original.readText())
        try { files.directory("../outside"); fail("Invalid ID accepted") } catch (_: IllegalArgumentException) { }
    }
    @Test fun overlapAnchorsHiddenAndEditedEventsAcrossRescans() {
        val old = story(listOf(StoryPhoto("a", "1", 0, "2026-12-01", "life", "/tmp/a"),
            StoryPhoto("b", "1", 0, "2026-12-01", "life", "/tmp/b")))
        assertEquals(1.0, storyOverlap(listOf("a", "b", "c"), old), .001)
        assertEquals(.5, storyOverlap(listOf("b", "c"), old), .001)
        assertEquals(0.0, storyOverlap(listOf("x"), old), .001)
    }
    @Test fun oldSameDayCardsMergeIntoOneOwnedDirectoryWithRelatedPhotosPreserved() {
        val files = StoryFiles(temp.newFolder())
        val a = story(files.snapshots(id, listOf(candidate("a"), candidate("b")), null) { _, f -> f.writeText("first") })
        val otherId = UUID.randomUUID().toString()
        val otherPhotos = files.snapshots(otherId, listOf(candidate("c")), null) { _, f -> f.writeText("second") }
        val b = a.copy(id = otherId, coverSource = "c", photos = otherPhotos, related = listOf("c", "d"))
        val merged = files.mergeDay(listOf(a, b))
        assertEquals(id, merged.id)
        assertEquals(a.title, merged.title)
        assertEquals(setOf("a", "b", "c", "d"), merged.related.toSet())
        assertEquals(listOf("a", "b", "c"), merged.photos.map { it.source })
        assertTrue(merged.photos.all { File(it.file).parentFile == File(files.directory(id), "photos") })
        assertEquals("second", File(merged.photos.last().file).readText())
        assertTrue(File(otherPhotos.single().file).isFile)
    }
    @Test fun sourceFallsBackToSnapshotWhenOriginalUnavailable() {
        val p = StoryPhoto("content://lost", "1", 1, "2026-12-01", "life", "/tmp/copy.jpg")
        assertEquals(File(p.file).toURI().toString(), p.memory(emptyMap(), emptySet()).source)
        assertEquals(p.source, p.memory(emptyMap(), setOf(p.source)).source)
    }
}
