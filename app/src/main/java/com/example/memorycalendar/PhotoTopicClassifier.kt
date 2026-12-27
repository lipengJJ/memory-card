package com.example.memorycalendar

import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

internal data class TopicPrototype(val axis: String, val id: String, val label: String, val vector: FloatArray)
internal data class TopicMatch(val id: String, val label: String, val score: Float)
internal data class TopicAxis(val matches: List<TopicMatch>, val certain: Boolean) {
    val first: TopicMatch get() = matches.first()
    val label: String get() = if (certain) first.label else "待确认"
}

internal enum class PhotoCategory(val id: String, val label: String) {
    PEOPLE("people", "人物"), ANIMAL("animal", "动物"), SCENERY("scenery", "风景"),
    FOOD("food", "食物"),
    LIFE("life", "生活"), DOCUMENT("document", "截图/文档");
}

/** Present album categories while retaining the cached model evidence. */
internal fun PhotoTopics.categoryPreview(): TopicAxis {
    classification?.let { return it }
    fun category(id: String): PhotoCategory? = when (id) {
        "portrait", "group", "id_portrait" -> PhotoCategory.PEOPLE
        "animal" -> PhotoCategory.ANIMAL
        "landscape", "building", "plant" -> PhotoCategory.SCENERY
        "food" -> PhotoCategory.FOOD
        "object", "illustration" -> PhotoCategory.LIFE
        "screenshot", "chat", "document", "identity", "receipt", "text" -> PhotoCategory.DOCUMENT
        else -> null
    }
    val evidence = topic.matches + listOfNotNull(format.first.takeIf { category(it.id) != null })
    val ranked = evidence.mapNotNull { match -> category(match.id)?.let { it to match.score } }
        .groupBy({ it.first }, { it.second }).map { (category, scores) ->
            TopicMatch(category.id, category.label, scores.max())
        }.sortedWith(compareByDescending<TopicMatch> { it.score }.thenBy { it.id })
        .ifEmpty { listOf(TopicMatch(PhotoCategory.LIFE.id, PhotoCategory.LIFE.label, 0f)) }
    // A confident screenshot/document decision takes precedence over subjects inside it.
    val preferred = if (format.certain && category(format.first.id) == PhotoCategory.DOCUMENT)
        ranked.first { it.id == PhotoCategory.DOCUMENT.id } else ranked.first()
    val ordered = listOf(preferred) + ranked.filterNot { it.id == preferred.id }
    val certain = if (preferred.id == PhotoCategory.DOCUMENT.id && format.certain &&
        category(format.first.id) == PhotoCategory.DOCUMENT) true
    else preferred.score >= .22f && (ordered.getOrNull(1)?.let { preferred.score - it.score >= .015f } ?: true)
    return TopicAxis(ordered, certain)
}

internal data class PhotoTopics(
    val format: TopicAxis,
    val topic: TopicAxis,
    val classification: TopicAxis? = null,
    val reasons: List<String> = emptyList(),
    val reviewed: Boolean = false,
) {
    fun toJson(): String = JSONObject().apply {
        for ((name, axis) in listOfNotNull("format" to format, "topic" to topic, classification?.let { "classification" to it })) {
            put(name, JSONObject().put("certain", axis.certain).put("matches", JSONArray().apply {
                axis.matches.forEach { put(JSONObject().put("id", it.id).put("label", it.label).put("score", it.score.toDouble())) }
            }))
        }
        put("reasons", JSONArray(reasons))
        put("reviewed", reviewed)
    }.toString()

    companion object {
        fun fromJson(value: String): PhotoTopics {
            val json = JSONObject(value)
            fun axis(name: String): TopicAxis {
                val data = json.getJSONObject(name)
                val matches = data.getJSONArray("matches")
                require(matches.length() > 0)
                return TopicAxis(List(matches.length()) { i ->
                    val item = matches.getJSONObject(i)
                    val score = item.getDouble("score").toFloat()
                    require(score.isFinite())
                    TopicMatch(item.getString("id"), item.getString("label"), score)
                }, data.getBoolean("certain"))
            }
            val reasons = json.optJSONArray("reasons")
            return PhotoTopics(axis("format"), axis("topic"),
                if (json.has("classification")) axis("classification") else null,
                if (reasons == null) emptyList() else List(reasons.length()) { reasons.getString(it) },
                json.optBoolean("reviewed", false))
        }
    }
}

/** Zero-shot content matching. Scores are cosine similarities, not probabilities. */
internal class PhotoTopicClassifier(
    val version: String,
    val prototypes: List<TopicPrototype>,
    private val minimumScore: Float,
    private val minimumMargin: Float,
) {
    init {
        require(version.isNotBlank())
        require(minimumScore.isFinite() && minimumMargin.isFinite() && minimumMargin >= 0)
        require(prototypes.isNotEmpty() && prototypes.map { it.id }.distinct().size == prototypes.size)
        require(prototypes.all { it.axis in setOf("format", "topic") && validEmbedding(it.vector) })
        require(listOf("format", "topic").all { axis -> prototypes.count { it.axis == axis } >= 2 })
    }

    fun classify(embedding: FloatArray): PhotoTopics {
        require(validEmbedding(embedding)) { "图片向量无效" }
        fun axis(name: String): TopicAxis {
            val ranked = prototypes.filter { it.axis == name }.map {
                TopicMatch(it.id, it.label, embeddingCosine(embedding, it.vector).coerceIn(-1f, 1f))
            }.sortedWith(compareByDescending<TopicMatch> { it.score }.thenBy { it.id })
            return TopicAxis(ranked, ranked[0].score >= minimumScore &&
                ranked[0].score - ranked[1].score >= minimumMargin)
        }
        return PhotoTopics(axis("format"), axis("topic"))
    }

    fun classifyViews(views: List<Pair<PhotoTopics, Float>>): PhotoTopics {
        require(views.isNotEmpty() && views.all { it.second > 0 && it.second.isFinite() })
        fun combine(name: String): TopicAxis {
            val total = views.sumOf { it.second.toDouble() }.toFloat()
            val combined = views.flatMap { (result, weight) ->
                (if (name == "format") result.format else result.topic).matches.map { it to weight }
            }.groupBy { it.first.id }.map { (_, entries) ->
                val first = entries.first().first
                first.copy(score = entries.sumOf { (it.first.score * it.second).toDouble() }.toFloat() / total)
            }.sortedWith(compareByDescending<TopicMatch> { it.score }.thenBy { it.id })
            return TopicAxis(combined, combined.first().score >= minimumScore &&
                combined.first().score - combined[1].score >= minimumMargin)
        }
        return PhotoTopics(combine("format"), combine("topic"))
    }

    companion object {
        const val EMBEDDING_DIM = 512
        const val PREPROCESSING = "shortest-256-center-crop-rgb-0-1"
        fun validEmbedding(vector: FloatArray): Boolean = vector.size == EMBEDDING_DIM &&
            vector.all { it.isFinite() } && sqrt(vector.sumOf { (it * it).toDouble() }) > 1e-8

        fun fromJson(value: String): PhotoTopicClassifier {
            val json = JSONObject(value)
            require(json.getInt("dimension") == EMBEDDING_DIM)
            require(json.getString("model") == "RuteNL/MobileCLIP2-S0-OpenCLIP-ONNX")
            require(json.getString("image_preprocessing") == PREPROCESSING)
            require(json.getString("revision") == "2a4361b87cd76f8493625cc31f36031ee9d52110")
            val rows = json.getJSONArray("categories")
            val prototypes = List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                val vector = row.getJSONArray("vector")
                TopicPrototype(row.getString("axis"), row.getString("id"), row.getString("label"),
                    FloatArray(vector.length()) { vector.getDouble(it).toFloat() })
            }
            return PhotoTopicClassifier(json.getString("version"), prototypes,
                json.getDouble("minimum_score").toFloat(), json.getDouble("minimum_margin").toFloat())
        }
    }
}
