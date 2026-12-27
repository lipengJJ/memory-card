package com.example.memorycalendar

import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Publish ready photos per day without waiting for the rest of that day or library. */
internal fun storyEvents(inputs: List<StoryCandidate>): List<List<StoryCandidate>> {
    return inputs.filter { it.ready }.groupBy { it.date }
        .toSortedMap(compareByDescending { it })
        .values.map { day ->
            val sorted = day.sortedWith(compareBy<StoryCandidate> { it.time }.thenBy { it.source })
            storyRepresentatives(sorted)
        }
}

private fun candidateScore(p: StoryCandidate): Double =
    (if (p.favorite) 2.0 else 0.0) + (p.quality ?: .5) +
        (if (p.category == "people") .35 else 0.0) + (if (p.faces >= 2) .15 else 0.0) +
        (p.aesthetic / 10).coerceIn(0.0, 1.0) * .15

private val storyContextLabels = setOf(
    "person", "selfie", "crowd", "portrait",
    "landscape", "natural landscape", "mountain", "beach", "lake", "forest",
    "architecture", "building", "park", "street", "city", "room", "restaurant", "trail",
    "running", "cycling", "hiking", "swimming", "dancing", "concert", "sport", "sports",
)

/** A story needs a visible person, activity or setting beyond close-ups of objects and meals. */
internal fun storyHasContext(p: StoryCandidate): Boolean = when (p.category) {
    "people", "scenery" -> true
    "life" -> p.labels.any { it.lowercase() in storyContextLabels }
    else -> false
}

private fun nearDuplicate(a: StoryCandidate, b: StoryCandidate): Boolean =
    (a.perceptualHash != null && b.perceptualHash != null &&
        java.lang.Long.bitCount(a.perceptualHash xor b.perceptualHash) <= 4) ||
        (a.embedding != null && b.embedding != null && embeddingCosine(a.embedding, b.embedding) >= .88f)

/** Same-day visual clusters contribute once; retain the best photo rather than whichever finishes first. */
internal fun storyRepresentatives(members: List<StoryCandidate>): List<StoryCandidate> {
    val groups = mutableListOf<MutableList<StoryCandidate>>()
    for (p in members.sortedBy { it.time }) {
        val group = groups.takeLast(12).firstOrNull { g -> nearDuplicate(p, g.last()) }
        if (group == null) groups.add(mutableListOf(p)) else group.add(p)
    }
    return groups.map { group -> group.sortedWith(compareByDescending<StoryCandidate>(::candidateScore)
        .thenBy { it.source }).first() }
}

/** A bounded, diverse pool for inexpensive pixel-quality inspection. */
internal fun storyQualityPool(members: List<StoryCandidate>): List<StoryCandidate> {
    val ranked = members.filter { it.ready && !it.sensitive && it.category != "document" }
        .sortedWith(compareByDescending<StoryCandidate>(::candidateScore).thenBy { it.time }.thenBy { it.source })
    if (ranked.size <= 16) return ranked
    val chosen = linkedSetOf<StoryCandidate>()
    chosen.addAll(ranked.take(6))
    val chronological = ranked.sortedBy { it.time }
    repeat(10) { i -> chosen.add(chronological[i * chronological.lastIndex / 9]) }
    return chosen.toList().take(16)
}

internal fun selectStory(members: List<StoryCandidate>): StoryDraft? {
    val safe = members.filter { it.ready && !it.sensitive && it.category != "document" && it.quality != -1.0 }
    if (safe.distinctBy { it.source }.size < STORY_MIN_PHOTOS) return null
    val representatives = storyRepresentatives(safe)
    if (representatives.none(::storyHasContext)) return null
    val ranked = representatives.sortedWith(compareByDescending<StoryCandidate>(::candidateScore)
        .thenBy { it.source })
    val picks = mutableListOf(ranked.first(::storyHasContext))
    val enoughNonFood = ranked.count { it.category != "food" } >= STORY_PHOTO_LIMIT - 1
    while (picks.size < STORY_PHOTO_LIMIT) {
        val next = ranked.filter { p ->
            picks.none { it.source == p.source || nearDuplicate(it, p) } &&
                (!enoughNonFood || p.category != "food" || picks.none { it.category == "food" })
        }
            .map { p ->
                val categoryGain = if (picks.none { it.category == p.category }) .6 else 0.0
                val timeGain = minOf(1.0, picks.minOf { abs(p.time - it.time) }.toDouble() / (60 * 60_000)) * .4
                val similarity = picks.mapNotNull { chosen -> if (p.embedding != null && chosen.embedding != null)
                    embeddingCosine(p.embedding, chosen.embedding).toDouble() else null }.maxOrNull()
                val novelty = similarity?.let { (1 - it).coerceIn(0.0, 1.0) } ?: .2
                p to (candidateScore(p) * .35 + categoryGain + timeGain + novelty)
            }.sortedWith(compareByDescending<Pair<StoryCandidate, Double>> { it.second }.thenBy { it.first.source }).firstOrNull()
            ?: break
        if (next.second < .2) break
        picks.add(next.first)
    }
    val categories = representatives.map { it.category }.distinct()
    val labels = safe.flatMap { it.labels }.map { it.lowercase() }.toSet()
    val theme = when {
        labels.any { it in setOf("beach", "sea", "coast") } -> "海边片段"
        labels.any { it in setOf("mountain", "mountains") } -> "山间片段"
        safe.any { it.faces >= 2 } -> "这天的相聚"
        categories.size >= 2 -> "这一天的片段"
        categories.singleOrNull() == "scenery" -> "风景片段"
        categories.singleOrNull() == "people" -> "人像片段"
        categories.singleOrNull() == "food" -> "食物片段"
        categories.singleOrNull() == "animal" -> "动物片段"
        else -> "日常片段"
    }
    val date = safe.first().date
    val title = "${date.format(DateTimeFormatter.ofPattern("M月d日"))} · $theme"
    val description = if (safe.size == 1) "留下一张值得回看的照片。"
        else "从这段时间的 ${members.size} 张照片中，精选 ${picks.size} 个不同片段，串起这一天的回忆。"
    val score = (if (safe.any { it.favorite }) 4.0 else 0.0) +
        minOf(4, representatives.size) * .55 + minOf(3, categories.size) * .65 +
        (if (safe.any { it.faces >= 2 }) .8 else 0.0) + picks.map { it.quality ?: .5 }.average()
    return StoryDraft(members, picks, title, description, score)
}
