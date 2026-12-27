package com.example.memorycalendar

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class StorySelectionTest {
    private fun photo(id: String, minute: Int = 0, category: String = "scenery", quality: Double = .6) =
        StoryCandidate(MemoryPhoto(id, LocalDate.of(2026, 12, 1), addedAt = minute * 60_000L),
            "v1", category, ready = true, reliableTime = true, quality = quality)
    private fun five() = (0..4).map { photo("p$it", it * 5) }

    @Test fun readyPhotosAppearWithoutWaitingForOthersOnTheSameDay() {
        val ready = five()
        val days = storyEvents(ready + photo("pending").copy(ready = false))
        assertEquals(5, days.single().size)
        assertNotNull(selectStory(days.single()))
    }
    @Test fun sameDayMorningAndEveningShareOneStoryButDifferentYearsDoNot() {
        val a = photo("morning"); val b = photo("evening", 13 * 60)
        val lastYear = photo("lastYear").let { it.copy(photo = it.photo.copy(date = it.date.minusYears(1))) }
        val days = storyEvents(listOf(b, lastYear, a))
        assertEquals(2, days.size)
        assertEquals(listOf("morning", "evening"), days.first().map { it.source })
    }
    @Test fun missingCaptureTimeUsesTheLibraryFallbackDate() {
        assertEquals("a", storyEvents(listOf(photo("a").copy(reliableTime = false))).single().single().source)
    }
    @Test fun aShortRunningBurstCollapsesBeforeCreatingAStory() {
        val burst = (0..6).map { i ->
            photo("burst$i").let { p ->
                p.copy(photo = p.photo.copy(addedAt = i * 1_500L), embedding = floatArrayOf(1f, 0f))
            }
        }
        val day = storyEvents(burst).single()
        assertEquals(1, day.size)
        assertNull(selectStory(day))
    }
    @Test fun rapidPhotosWithDifferentContentAreNotCollapsed() {
        val rapid = (0..4).map { i ->
            photo("rapid$i").let { p ->
                p.copy(photo = p.photo.copy(addedAt = i * 1_500L),
                    embedding = FloatArray(5) { if (it == i) 1f else 0f })
            }
        }
        assertEquals(5, storyEvents(rapid).single().size)
    }
    @Test fun visualSimilarityDeduplicatesAcrossTheWholeDay() {
        val early = photo("early").let { it.copy(embedding = floatArrayOf(1f, 0f)) }
        val late = photo("late", 600).let { it.copy(embedding = floatArrayOf(1f, 0f)) }
        assertEquals(1, storyEvents(listOf(early, late)).single().size)
    }
    @Test fun separateDatesNeverMergeEvenWhenTheirTimestampsAreClose() {
        val a = photo("a"); val b = photo("b", 1).let { it.copy(photo = it.photo.copy(date = it.date.plusDays(1))) }
        assertEquals(2, storyEvents(listOf(a, b)).size)
    }
    @Test fun creationRequiresFiveDistinctEligibleSourcesIncludingForFavorites() {
        assertNull(selectStory(five().take(4)))
        assertNull(selectStory(listOf(photo("favorite").copy(favorite = true))))
        assertNull(selectStory(List(5) { photo("sameSource") }))
        assertNotNull(selectStory(five()))
    }
    @Test fun documentsSensitiveAndBrokenPhotosCannotFillTheMinimum() {
        val bad = listOf(photo("doc", category = "document"), photo("id").copy(sensitive = true), photo("broken", quality = -1.0))
        assertNull(selectStory(five().take(4) + bad))
        val story = selectStory(five() + bad)!!
        assertTrue(story.picks.all { it.source.startsWith("p") })
    }
    @Test fun burstKeepsBestPhotoRegardlessOfInputOrder() {
        val a = photo("weak", quality = .1).copy(perceptualHash = 0x1337L)
        val b = photo("best", 1, quality = .9).copy(perceptualHash = 0x1337L)
        val other = five().mapIndexed { i, p -> p.copy(perceptualHash = java.util.Random(i + 30L).nextLong()) }
        val story = selectStory(other.reversed() + b + a)!!
        assertEquals("best", story.cover.source)
        assertFalse(story.picks.any { it.source == "weak" })
    }
    @Test fun fiveNearCopiesStillContributeOnlyOneSelectedFrame() {
        val copies = five().map { it.copy(embedding = floatArrayOf(1f, 0f)) }
        assertEquals(1, selectStory(copies)!!.picks.size)
    }
    @Test fun smallSelectionIncludesDifferentScenesAndStaysBounded() {
        val candidates = (0..19).map { photo("p$it", it * 4, if (it == 19) "food" else "people") }
        val story = selectStory(candidates)!!
        assertEquals(5, story.picks.size)
        assertTrue(story.picks.any { it.category == "food" })
        assertTrue(storyQualityPool(candidates).size <= 16)
    }
    @Test fun moreThanTwentyQualifiedDaysAllProduceStoriesInDescendingOrder() {
        val days = (0 until 45).flatMap { day -> five().map { p ->
            p.copy(photo = p.photo.copy(source = "${p.source}-$day", date = LocalDate.of(2026, 1, 1).plusDays(day.toLong())))
        } }
        val stories = storyEvents(days.shuffled()).mapNotNull(::selectStory)
        assertEquals(45, stories.size)
        assertEquals(LocalDate.of(2026, 2, 14), stories.first().cover.date)
        assertEquals(LocalDate.of(2026, 1, 1), stories.last().cover.date)
    }
    @Test fun fifthPhotoCreatesTheDayAndSixthUpdatesWithoutDuplicatingIt() {
        assertNull(selectStory(five().take(4)))
        assertNotNull(selectStory(storyEvents(five()).single()))
        val days = storyEvents(five() + photo("sixth", 30, "food"))
        assertEquals(1, days.size)
        assertEquals(6, selectStory(days.single())!!.members.size)
    }
    @Test fun dayFingerprintIgnoresInputOrderAndInvalidatesOnlyForChangedInputs() {
        val a = photo("a"); val b = photo("b", 20)
        val key = storyInputFingerprint(listOf(a, b), "model-v1")
        assertEquals(key, storyInputFingerprint(listOf(b, a), "model-v1"))
        assertNotEquals(key, storyInputFingerprint(listOf(a, b, photo("c")), "model-v1"))
        assertNotEquals(key, storyInputFingerprint(listOf(a, b.copy(imageVersion = "v2")), "model-v1"))
        assertNotEquals(key, storyInputFingerprint(listOf(a, b), "model-v2"))
    }
    @Test fun titlesDoNotInventPeopleOrPlaces() {
        val s = selectStory(five())!!
        assertEquals("12月1日 · 风景片段", s.title)
        assertFalse(s.summary.contains("家人"))
    }

    @Test fun foodOnlyAndGenericObjectsStayOutOfAutomaticStories() {
        assertNull(selectStory((0..4).map { photo("meal$it", it, "food") }))
        assertNull(selectStory((0..4).map { photo("object$it", it, "life") }))
    }

    @Test fun oneClearSettingQualifiesAndIsIncludedEvenWhenFoodScoresHigher() {
        val food = (0..4).map { photo("meal$it", it, "food", .9).copy(favorite = true) }
        val room = photo("room", 10, "life", .2).copy(labels = setOf("Room"))
        val story = selectStory(food + room)!!
        assertEquals("room", story.picks.first().source)
    }

    @Test fun foodIsLimitedToOneWhenEnoughOtherPhotosExist() {
        val surroundings = (0..4).map { photo("place$it", it * 10) }
        val meals = (0..4).map { photo("meal$it", it * 10 + 2, "food", .9).copy(favorite = true) }
        val story = selectStory(surroundings + meals)!!
        assertTrue(story.picks.count { it.category == "food" } <= 1)
        assertEquals(5, story.picks.size)
    }
}
