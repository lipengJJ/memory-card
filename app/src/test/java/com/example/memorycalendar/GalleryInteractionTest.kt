package com.example.memorycalendar

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GalleryInteractionTest {
    @Test fun allScrollingScreensMustStopBeforeBackgroundWorkResumes() = runBlocking {
        val budget = GalleryWorkBudget()
        val first = budget.session(); val second = budget.session()
        first.setScrolling(true); first.setScrolling(true); second.setScrolling(true)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { budget.awaitIdle(); true }
        assertFalse(waiting.isCompleted)
        first.close()
        assertFalse(waiting.isCompleted)
        second.setScrolling(false)
        assertTrue(waiting.await())
        second.close()
    }
    @Test fun leavingTheScreenReleasesItsLeaseAndClosedSessionsCannotBlockWork() = runBlocking {
        val budget = GalleryWorkBudget(); val session = budget.session()
        session.setScrolling(true)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { budget.awaitIdle() }
        session.close(); session.close(); session.setScrolling(true)
        waiting.await()
        budget.awaitIdle()
    }
    @Test fun sufficientThumbnailsAvoidSourceDecodeButWideOrSmallThumbnailsStillUpgrade() {
        assertFalse(needsSharperPreview(256, 256, 212, 212))
        assertFalse(needsSharperPreview(356, 356, 356, 356))
        assertTrue(needsSharperPreview(256, 128, 212, 212))
        assertTrue(needsSharperPreview(256, 256, 356, 356))
        assertTrue(needsSharperPreview(1000, 500, 830, 972))
    }
}
