package com.example.memorycalendar

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumScannerTest {
    @Test fun boundedWorkersPreserveOrderAndCountSkippedFiles() = runBlocking {
        val input = (1..1000).toList()
        val active = AtomicInteger()
        val progress = mutableListOf<Int>()
        val result = input.mapPhotos(3, { done, size ->
            assertEquals(input.size, size)
            progress.add(done)
        }) {
            assertTrue(active.incrementAndGet() <= 3)
            if (it % 10 == 1) Thread.sleep(1)
            active.decrementAndGet()
            it.takeUnless { value -> value % 4 == 0 }
        }
        assertEquals(input.filterNot { it % 4 == 0 }, result)
        assertEquals(0, progress.first())
        assertEquals(input.size, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun cancellationStopsTakingNewFiles() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val count = AtomicInteger()
        val job = launch {
            (1..1000).toList().mapPhotos(2, { _, _ -> }) {
                count.incrementAndGet()
                started.complete(Unit)
                Thread.sleep(10)
                it
            }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(count.get() < 1000)
    }
}
