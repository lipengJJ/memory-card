package com.example.memorycalendar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionCacheTest {
    @Test fun concurrentDuplicatesShareOneRecognition() = runBlocking {
        val cache = VisionCache(4)
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val results = List(4) {
            async { cache.score("same") { calls++; gate.await(); 0.6 } }
        }
        yield()
        gate.complete(Unit)
        assertEquals(List(4) { 0.6 }, results.awaitAll())
        assertEquals(1, calls)
    }

    @Test fun sensitiveRemainsExcludedAndFailuresCanRetry() = runBlocking {
        val cache = VisionCache(2)
        assertNull(cache.score("private") { null })
        assertNull(cache.score("private") { error("must not rerun") })
        assertTrue(runCatching { cache.score("other") { error("temporary failure") } }.isFailure)
        assertEquals(0.4, cache.score("other") { 0.4 })
    }

    @Test fun workerCountIsBounded() {
        assertEquals(1, analysisWorkers(1, 128))
        assertEquals(2, analysisWorkers(8, 192))
        assertEquals(4, analysisWorkers(8, 256))
        assertEquals(4, analysisWorkers(16, 512))
    }
}
