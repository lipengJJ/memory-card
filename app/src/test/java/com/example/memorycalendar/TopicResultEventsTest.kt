package com.example.memorycalendar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicResultEventsTest {
    @Test fun stoppedConsumerCannotBlockBackgroundClassification() = runBlocking {
        val events = topicResultEvents<Int>()
        val received = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val consumer = launch(start = CoroutineStart.UNDISPATCHED) {
            events.collect {
                received.complete(Unit)
                resume.await()
            }
        }
        try {
            events.emit(0)
            received.await()
            withTimeout(2000) {
                // Exceeds the buffer while a subscribed screen is unable to process updates.
                repeat(1000) { events.emit(it) }
            }
            assertTrue(events.tryEmit(1001))
        } finally { consumer.cancelAndJoin() }
    }

    @Test fun classificationDoesNotNeedAnyOpenScreen() {
        val events = topicResultEvents<Int>()
        repeat(1000) { assertTrue(events.tryEmit(it)) }
    }
}
