package com.example.memorycalendar

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.time.YearMonth
import org.json.JSONObject

internal const val MONTHLY_IMAGE_BUDGET = 3_000

internal data class GenerationUsage(val reserved: Int, val tokens: Long?) {
    val remaining = (MONTHLY_IMAGE_BUDGET - reserved).coerceAtLeast(0)
    val posters = remaining / STORY_POSTER_BUDGET_MILLS
}

internal fun tokenTotalKey(month: YearMonth) = longPreferencesKey("batch_tokens_$month")
private fun countedJobs(month: YearMonth) = stringSetPreferencesKey("batch_counted_$month")

// Record the whole downloaded batch atomically, including retries across a month boundary.
internal fun MutablePreferences.recordBatchTokens(month: YearMonth, job: String, tokens: Long) {
    val jobs = this[countedJobs(month)].orEmpty()
    if (job in jobs || job in this[countedJobs(month.minusMonths(1))].orEmpty()) return
    this[countedJobs(month)] = jobs + job
    this[tokenTotalKey(month)] = (this[tokenTotalKey(month)] ?: 0L) + tokens
    remove(countedJobs(month.minusMonths(2)))
}

internal class BatchTokenCounter {
    private val counts = mutableMapOf<String, Long>()
    val total: Long? get() = counts.values.takeIf { it.isNotEmpty() }?.sum()

    fun accept(envelope: JSONObject) {
        val key = envelope.optString("key")
        val response = envelope.optJSONObject("response") ?: return
        val usage = response.optJSONObject("usageMetadata") ?: response.optJSONObject("usage_metadata") ?: return
        val tokens = usage.optLong("totalTokenCount", usage.optLong("total_token_count", -1L))
        if (key.isNotBlank() && tokens >= 0) counts[key] = tokens
    }
}
