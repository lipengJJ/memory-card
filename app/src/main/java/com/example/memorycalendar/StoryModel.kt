package com.example.memorycalendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

internal const val STORY_SELECTION_VERSION = "days-v5-context"
internal const val STORY_PHOTO_LIMIT = 5
internal const val STORY_MIN_PHOTOS = 5

internal data class StoryPhoto(
    val source: String,
    val version: String,
    val capturedAt: Long,
    val date: String,
    val category: String,
    val file: String,
) {
    fun memory(saved: Map<String, MemoryPhoto>, originals: Set<String>): MemoryPhoto {
        val local = java.io.File(file).toURI().toString()
        val previous = saved[source]?.takeIf { it.artworkPath.isNotBlank() } ?: saved[local] ?: saved[source]
        return MemoryPhoto(if (source in originals) source else local, LocalDate.parse(date),
            artworkPath = previous?.artworkPath.orEmpty(), addedAt = capturedAt)
    }
}

internal data class MemoryStory(
    val id: String,
    val title: String,
    val summary: String,
    val startedAt: Long,
    val endedAt: Long,
    val related: List<String>,
    val coverSource: String,
    val photos: List<StoryPhoto>,
    val score: Double,
    val edited: Boolean = false,
    val generated: Boolean = false,
    val version: String = STORY_SELECTION_VERSION,
    val inputFingerprint: String = "",
    val posterPath: String = "",
) {
    val day: String get() = cover?.date ?: Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    val cover: StoryPhoto? get() = photos.firstOrNull { it.source == coverSource } ?: photos.firstOrNull()
    fun coverMemory(saved: Map<String, MemoryPhoto>, originals: Set<String>): MemoryPhoto? {
        val base = cover?.memory(saved, originals) ?: return null
        val poster = posterPath.takeIf { it.isNotBlank() && java.io.File(it).isFile }
        val generated = poster ?: base.artworkPath.takeIf { it.isNotBlank() }
            ?: photos.asSequence().map { it.memory(saved, originals) }
                .mapNotNull { it.artworkPath.takeIf(String::isNotBlank) }.firstOrNull()
        return base.copy(title = title, story = summary, artworkPath = generated ?: base.artworkPath,
            generatedCover = generated != null)
    }

    fun toJson(): String = JSONObject().apply {
        put("id", id); put("title", title); put("summary", summary)
        put("started_at", startedAt); put("ended_at", endedAt)
        put("related", JSONArray(related)); put("cover", coverSource); put("score", score)
        put("edited", edited); put("generated", generated); put("version", version); put("input_fingerprint", inputFingerprint)
        put("poster", posterPath)
        put("photos", JSONArray().apply { photos.forEach { p -> put(JSONObject().apply {
            put("source", p.source); put("version", p.version); put("time", p.capturedAt)
            put("date", p.date); put("category", p.category); put("file", p.file)
        }) } })
    }.toString()

    companion object {
        fun fromJson(value: String): MemoryStory {
            val j = JSONObject(value)
            val related = j.getJSONArray("related")
            val photos = j.getJSONArray("photos")
            return MemoryStory(j.getString("id"), j.getString("title"), j.getString("summary"),
                j.getLong("started_at"), j.getLong("ended_at"), List(related.length()) { related.getString(it) },
                j.getString("cover"), List(photos.length()) { index -> photos.getJSONObject(index).let {
                    StoryPhoto(it.getString("source"), it.getString("version"), it.getLong("time"),
                        it.getString("date"), it.getString("category"), it.getString("file"))
                } }, j.getDouble("score"), j.optBoolean("edited"), j.optBoolean("generated"),
                j.optString("version", STORY_SELECTION_VERSION), j.optString("input_fingerprint", ""),
                j.optString("poster", ""))
        }
    }
}

internal data class StoryCandidate(
    val photo: MemoryPhoto,
    val imageVersion: String,
    val category: String,
    val ready: Boolean,
    val reliableTime: Boolean,
    val favorite: Boolean = false,
    val faces: Int = 0,
    val sensitive: Boolean = false,
    val embedding: FloatArray? = null,
    val aesthetic: Double = 0.0,
    val quality: Double? = null,
    val perceptualHash: Long? = null,
    val labels: Set<String> = emptySet(),
) {
    val source get() = photo.source
    val time get() = photo.addedAt
    val date get() = photo.date ?: Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
}

internal data class StoryDraft(val members: List<StoryCandidate>, val picks: List<StoryCandidate>,
    val title: String, val summary: String, val score: Double) {
    val cover get() = picks.first()
    val start get() = members.minOf { it.time }
    val end get() = members.maxOf { it.time }
    val sources get() = members.map { it.source }
}

/** Used for migration and hidden-event matching, independently of display order. */
internal fun storyOverlap(sources: Collection<String>, old: MemoryStory): Double {
    if (sources.isEmpty() || old.related.isEmpty()) return 0.0
    val ids = sources.toHashSet()
    return old.related.count { it in ids }.toDouble() / minOf(ids.size, old.related.size)
}

/** Stable per-day cache key: a new/changed photo invalidates only its calendar day. */
internal fun storyInputFingerprint(members: List<StoryCandidate>, pipelineVersion: String): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    fun field(value: Any) {
        val bytes = value.toString().toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    field(STORY_SELECTION_VERSION); field(pipelineVersion)
    for (p in members.sortedBy { it.source }) {
        field(p.source); field(p.imageVersion); field(p.time); field(p.date); field(p.category)
        field(p.ready); field(p.reliableTime); field(p.favorite); field(p.faces); field(p.sensitive)
        field(p.aesthetic); field(p.embedding?.contentHashCode() ?: 0); field(p.labels.sorted().joinToString("\n"))
        field(p.photo.artworkPath)
        field(if (p.photo.artworkPath.isBlank()) 0 else java.io.File(p.photo.artworkPath).lastModified())
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun storyHasEnoughPhotos(story: MemoryStory): Boolean = story.related.distinct().size >= STORY_MIN_PHOTOS

internal fun mergeStoryCatalog(current: List<MemoryStory>, additions: List<MemoryStory>): List<MemoryStory> =
    (additions + current).filter(::storyHasEnoughPhotos).distinctBy { it.day }.sortedByDescending { it.day }

/** Coalesce queued refreshes while allowing one follow-up for changes during a running pass. */
internal class StoryRefreshQueue {
    private var pending = false
    @Synchronized fun request(): Boolean {
        if (pending) return false
        pending = true
        return true
    }
    @Synchronized fun started() { pending = false }
}
