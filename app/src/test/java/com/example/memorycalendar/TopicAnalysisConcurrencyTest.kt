package com.example.memorycalendar

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TopicAnalysisConcurrencyTest {
    @Test fun resourceHeadroomAllowsTwoButHeatMemoryAndBatteryLimitToOne() {
        assertEquals(2, topicAnalysisParallelism(8, 0, 4096, 63, true))
        assertEquals(1, topicAnalysisParallelism(8, 1, 4096, 63, true))
        assertEquals(1, topicAnalysisParallelism(8, 0, 1024, 63, true))
        assertEquals(1, topicAnalysisParallelism(8, 0, 4096, 10, false))
        assertEquals(1, topicAnalysisParallelism(2, 0, 4096, 63, true))
        assertEquals(1, topicAnalysisParallelism(8, 0, 4096, 63, true, true))
    }

    @Test fun warmModeNeverRunsTwoPhotosAtOnce() = runBlocking {
        val gate = TopicAnalysisGate()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val jobs = List(6) {
            launch { gate.withSlot(1) {
                val count = active.incrementAndGet(); peak.updateAndGet { maxOf(it, count) }
                delay(5); active.decrementAndGet()
            } }
        }
        jobs.forEach { it.join() }
        assertEquals(1, peak.get())
    }

    @Test fun coolModeIsBoundedAndCancelledWaiterDoesNotLeakPermits() = runBlocking {
        val gate = TopicAnalysisGate()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val first = launch { gate.withSlot(2) { delay(30) } }
        val waiting = launch { gate.withSlot(1) { fail("Cancelled waiter entered work") } }
        delay(5); waiting.cancel(); waiting.join(); first.join()
        val jobs = List(6) {
            launch { gate.withSlot(2) {
                val count = active.incrementAndGet(); peak.updateAndGet { maxOf(it, count) }
                delay(5); active.decrementAndGet()
            } }
        }
        jobs.forEach { it.join() }
        assertEquals(2, peak.get())
    }
}
