package com.example.memorycalendar

import androidx.datastore.preferences.core.mutablePreferencesOf
import java.time.YearMonth
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GenerationUsageTest {
    @Test fun posterBudgetRoundsDownAndNeverGoesNegative() {
        assertEquals(85, GenerationUsage(0, null).posters)
        assertEquals(33, GenerationUsage(1835, null).posters)
        assertEquals(0, GenerationUsage(2966, null).posters)
        assertEquals(1, GenerationUsage(2965, null).posters)
        assertEquals(0, GenerationUsage(3001, null).posters)
    }

    @Test fun countsTotalIncludingThinkingEvenWithoutImage() {
        val counter = BatchTokenCounter()
        decodeBatchImage("""{"key":"x","response":{}}""", counter)
        assertNull(counter.total)
        repeat(2) {
            decodeBatchImage("""{"key":"a","response":{"usageMetadata":{"promptTokenCount":5923,"candidatesTokenCount":1680,"thoughtsTokenCount":1808,"totalTokenCount":9411}}}""", counter)
        }
        counter.accept(JSONObject("""{"key":"b","response":{"usage_metadata":{"total_token_count":25}}}"""))
        assertEquals(9436L, counter.total)
    }

    @Test fun retryDoesNotDoubleCountAndNewMonthStartsFresh() {
        val prefs = mutablePreferencesOf()
        val month = YearMonth.of(2026, 12)
        repeat(2) { prefs.recordBatchTokens(month, "job", 100) }
        prefs.recordBatchTokens(month, "second", 50)
        assertEquals(150L, prefs[tokenTotalKey(month)])
        val next = month.plusMonths(1)
        prefs.recordBatchTokens(next, "job", 100)
        assertNull(prefs[tokenTotalKey(next)])
        prefs.recordBatchTokens(next, "third", 27)
        assertEquals(27L, prefs[tokenTotalKey(next)])
    }
}
