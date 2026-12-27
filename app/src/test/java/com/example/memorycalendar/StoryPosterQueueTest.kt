package com.example.memorycalendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryPosterQueueTest {
    private fun job(id: Int, phase: StoryPosterPhase, createdAt: Long = id.toLong()) =
        StoryPosterJob(id.toString(), "story-$id", "story $id", phase, createdAt = createdAt)

    @Test fun promotesAtMostTenConcurrentJobs() {
        val jobs = (0 until 12).map { job(it, StoryPosterPhase.QUEUED) }
        assertEquals(10, storyPosterJobsToPromote(jobs).size)
    }

    @Test fun leavesQueuedJobsWhenTenAreAlreadyInFlight() {
        val active = (0 until 10).map { job(it, StoryPosterPhase.WAITING) }
        val queued = (10 until 13).map { job(it, StoryPosterPhase.QUEUED) }
        assertTrue(storyPosterJobsToPromote(active + queued).isEmpty())
    }

    @Test fun fillsOnlyTheAvailableConcurrencySlots() {
        val active = (0 until 7).map { job(it, StoryPosterPhase.WAITING) }
        val queued = (7 until 12).map { job(it, StoryPosterPhase.QUEUED) }
        assertEquals((7 until 10).map { it.toString() }, storyPosterJobsToPromote(active + queued).map { it.id })
    }
}
