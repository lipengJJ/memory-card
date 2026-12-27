package com.example.memorycalendar

import org.junit.Assert.*
import org.junit.Test

class StoryCatalogTest {
    private fun story(day: String, size: Int = 5, title: String = day) = MemoryStory(day, title, "", 0, 0,
        (1..size).map { "$day-$it" }, "$day-1", listOf(StoryPhoto("$day-1", "1", 0, day, "life", "/tmp/snapshot")), 1.0)

    @Test fun eachPublishedStoryIsVisibleImmediatelyWithoutReplacingTheExistingCache() {
        val old = story("2026-12-01")
        val first = mergeStoryCatalog(listOf(old), listOf(story("2026-12-03")))
        assertEquals(listOf("2026-12-03", "2026-12-01"), first.map { it.day })
        val second = mergeStoryCatalog(first, listOf(story("2026-12-02")))
        assertEquals(3, second.size)
        assertEquals(listOf("2026-12-03", "2026-12-02", "2026-12-01"), second.map { it.day })
    }
    @Test fun progressReplacesTheSameDayAndFiltersOldUnderMinimumCards() {
        val output = mergeStoryCatalog(listOf(story("2026-12-01"), story("2026-12-02", 4)),
            listOf(story("2026-12-01", 6, "updated")))
        assertEquals(1, output.size)
        assertEquals("updated", output.single().title)
    }
    @Test fun refreshRequestsAreCoalescedWithOneFollowUpDuringARunningPass() {
        val queue = StoryRefreshQueue()
        assertTrue(queue.request())
        repeat(1000) { assertFalse(queue.request()) }
        queue.started()
        assertTrue(queue.request())
        repeat(1000) { assertFalse(queue.request()) }
        queue.started()
        assertTrue(queue.request())
    }
}
