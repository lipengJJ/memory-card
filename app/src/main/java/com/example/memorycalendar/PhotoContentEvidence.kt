package com.example.memorycalendar

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal data class OcrEvidence(
    val characters: Int = 0, val lines: Int = 0, val coverage: Double = 0.0,
    val uiWords: Int = 0, val topClock: Boolean = false, val sensitive: Boolean = false,
    val receipt: Boolean = false,
)
internal data class ContentLabel(val name: String, val score: Float)
internal data class ContentEvidence(
    val ocr: OcrEvidence = OcrEvidence(),
    val faceCount: Int = 0, val largestFace: Double = 0.0, val totalFace: Double = 0.0,
    val labels: List<ContentLabel> = emptyList(),
    val aspect: Double = 1.0,
) {
    fun toJson(): String = JSONObject().apply {
        put("characters", ocr.characters); put("lines", ocr.lines); put("coverage", ocr.coverage)
        put("ui_words", ocr.uiWords); put("top_clock", ocr.topClock)
        put("sensitive", ocr.sensitive); put("receipt", ocr.receipt)
        put("face_count", faceCount); put("largest_face", largestFace); put("total_face", totalFace)
        put("aspect", aspect)
        put("labels", JSONArray().apply {
            labels.forEach { put(JSONObject().put("name", it.name).put("score", it.score.toDouble())) }
        })
    }.toString()
    companion object {
        fun fromJson(value: String): ContentEvidence {
            val json = JSONObject(value)
            val labels = json.getJSONArray("labels")
            return ContentEvidence(OcrEvidence(json.getInt("characters"), json.getInt("lines"),
                json.getDouble("coverage"), json.getInt("ui_words"), json.getBoolean("top_clock"),
                json.getBoolean("sensitive"), json.getBoolean("receipt")),
                json.getInt("face_count"), json.getDouble("largest_face"), json.getDouble("total_face"),
                List(labels.length()) { i -> labels.getJSONObject(i).let {
                    ContentLabel(it.getString("name"), it.getDouble("score").toFloat())
                } }, json.optDouble("aspect", 1.0))
        }
    }
}

internal data class OcrLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Retain derived counts only, never the OCR transcript. Coordinates are normalized to the full image. */
internal fun summarizeOcr(lines: List<OcrLine>): OcrEvidence {
    val text = lines.joinToString("") { it.text }.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
    val uiWords = listOf("返回", "搜索", "设置", "发送", "消息", "通讯录", "发现", "我的", "取消", "确认",
        "首页", "评论", "分享", "复制", "登录", "下载", "关注", "点赞", "编辑", "转发", "微信", "订单",
        "back", "search", "settings", "send", "cancel", "login", "sign in")
    val identity = listOf("公民身份号码", "居民身份证", "中华人民共和国护照").any(text::contains) ||
        (Regex("[1-9][0-9]{5}(19|20)[0-9]{2}[01][0-9][0-3][0-9][0-9]{3}[0-9x]").containsMatchIn(text) &&
            listOf("姓名", "住址", "出生", "身份证").any(text::contains))
    val receiptWords = listOf("增值税发票", "发票号码", "开票日期", "纳税人识别号", "银行交易流水", "交易单号", "实付款", "收款方")
    val receipt = receiptWords.count(text::contains) >= 2 ||
        ("支付成功" in text && listOf("交易", "金额", "收款", "付款").count(text::contains) >= 2)
    val clock = Regex("^(?:[01]?[0-9]|2[0-3])[:：][0-5][0-9](?:\\s.*)?$")
    return OcrEvidence(text.length, lines.size,
        lines.sumOf { ((it.right - it.left).coerceAtLeast(0f) * (it.bottom - it.top).coerceAtLeast(0f)).toDouble() }.coerceAtMost(1.0),
        uiWords.count(text::contains), lines.any { it.top < .12f && clock.matches(it.text.trim()) }, identity, receipt)
}

internal const val CONTENT_FEATURE_VERSION = "ocr1600-face640-label768-v1"
internal const val TOPIC_PIPELINE_VERSION = "content-fusion-v4-food"
internal const val FULL_VIEW_VERSION = "contain256-grey-v1"

internal fun mergeOcrEvidence(full: OcrEvidence, extra: OcrEvidence, areaFraction: Double = 1.0, includesTop: Boolean = true) = OcrEvidence(
    maxOf(full.characters, extra.characters), maxOf(full.lines, extra.lines),
    maxOf(full.coverage, extra.coverage * areaFraction), maxOf(full.uiWords, extra.uiWords),
    full.topClock || includesTop && extra.topClock, full.sensitive || extra.sensitive, full.receipt || extra.receipt,
)

internal fun mergeRegionEvidence(full: ContentEvidence, region: ContentEvidence, areaFraction: Double, includesTop: Boolean = false): ContentEvidence = full.copy(
    ocr = mergeOcrEvidence(full.ocr, region.ocr, areaFraction, includesTop),
    faceCount = maxOf(full.faceCount, region.faceCount),
    largestFace = maxOf(full.largestFace, region.largestFace * areaFraction),
    totalFace = maxOf(full.totalFace, region.totalFace * areaFraction),
    labels = (full.labels + region.labels.map { it.copy(score = it.score * .9f) })
        .groupBy { it.name.lowercase(Locale.ROOT) }.values.map { group -> group.maxBy { it.score } },
)

internal fun needsContentReview(result: PhotoTopics, evidence: ContentEvidence, viewsAgree: Boolean): Boolean {
    val category = result.categoryPreview()
    if (!category.certain) return true
    if (category.first.id == PhotoCategory.DOCUMENT.id) return false
    if (!viewsAgree) return true
    val animal = evidence.labels.any { it.score >= .7f && it.name.lowercase(Locale.ROOT) in
        setOf("animal", "pet", "dog", "cat", "bird", "wildlife", "horse", "fish", "mammal") }
    val food = evidence.labels.any { it.score >= .8f && it.name.lowercase(Locale.ROOT) in
        setOf("food", "meal", "cuisine", "dish", "dessert", "drink", "fruit", "vegetable") }
    return animal && category.first.id != PhotoCategory.ANIMAL.id ||
        food && category.first.id != PhotoCategory.FOOD.id ||
        evidence.largestFace >= .012 && category.first.id != PhotoCategory.PEOPLE.id
}

/** Independent visual/OCR evidence resolves conflicts; no user labeling is required. */
internal fun resolvePhotoContent(
    raw: PhotoTopics, evidence: ContentEvidence, name: String, aspect: Double,
    viewsAgree: Boolean, reviewed: Boolean,
): PhotoTopics {
    val baseline = raw.categoryPreview()
    val scores = PhotoCategory.entries.associate { category ->
        category.id to (baseline.matches.firstOrNull { it.id == category.id }?.score ?: 0f).coerceAtLeast(0f)
    }.toMutableMap()
    val reasons = mutableListOf<String>()
    val supported = mutableSetOf<String>()
    val ocr = evidence.ocr
    val formatDocument = raw.format.matches.filter { it.id in setOf("screenshot", "chat", "document", "identity", "receipt") }
        .maxOfOrNull { it.score } ?: 0f
    fun label(vararg names: String): Float = evidence.labels.filter { label -> names.any { it.equals(label.name, true) } }
        .maxOfOrNull { it.score } ?: 0f
    val namedScreenshot = Regex("screenshot|screenrecord|截[屏图]|录屏", RegexOption.IGNORE_CASE).containsMatchIn(name)
    val clockUi = ocr.topClock && aspect > 1.5 && ocr.lines >= 4 &&
        (ocr.uiWords >= 2 || formatDocument >= .18f)
    val interfaceText = ocr.uiWords >= 3 && ocr.lines >= 8
    val denseDocument = ocr.characters > 120 && ocr.lines >= 8 && ocr.coverage > .13 &&
        (formatDocument >= .18f || label("Document", "Receipt", "Text") >= .75f)
    val document = namedScreenshot || ocr.sensitive || ocr.receipt || clockUi || interfaceText || denseDocument
    if (document) {
        scores[PhotoCategory.DOCUMENT.id] = .95f
        reasons.add(when {
            ocr.sensitive -> "证件文字与版式特征"
            ocr.receipt -> "票据与交易信息特征"
            namedScreenshot -> "截图来源特征"
            clockUi -> "状态栏与界面文字特征"
            interfaceText -> "多项界面文字与布局特征"
            else -> "密集文字与文档画面特征"
        })
    } else {
        val animal = label("Animal", "Pet", "Dog", "Cat", "Bird", "Wildlife", "Horse", "Fish", "Insect", "Reptile", "Mammal")
        val scenery = label("Landscape", "Natural landscape", "Mountain", "Beach", "Lake", "Forest", "Sky", "Architecture", "Building", "Flower", "Plant")
        val food = label("Food", "Meal", "Cuisine", "Dish", "Dessert", "Drink", "Fruit", "Vegetable", "Baked goods")
        val life = label("Product", "Furniture", "Toy", "Gadget")
        val person = label("Person", "Selfie", "Crowd", "Portrait")
        val prominentFaces = evidence.largestFace >= .012 || evidence.faceCount >= 2 && evidence.totalFace >= .02
        if (animal >= .75f) {
            supported.add(PhotoCategory.ANIMAL.id)
            scores[PhotoCategory.ANIMAL.id] = scores.getValue(PhotoCategory.ANIMAL.id) + .10f
            reasons.add("动物模型与画面特征")
        }
        if (prominentFaces) {
            supported.add(PhotoCategory.PEOPLE.id)
            scores[PhotoCategory.PEOPLE.id] = scores.getValue(PhotoCategory.PEOPLE.id) +
                if (evidence.largestFace >= .04 || evidence.faceCount >= 2) .14f else .09f
            reasons.add("人物面部与主体占比")
        } else if (person >= .8f) {
            supported.add(PhotoCategory.PEOPLE.id)
            scores[PhotoCategory.PEOPLE.id] = scores.getValue(PhotoCategory.PEOPLE.id) + .07f
            reasons.add("人物场景识别")
        }
        if (scenery >= .8f && !prominentFaces) {
            supported.add(PhotoCategory.SCENERY.id)
            scores[PhotoCategory.SCENERY.id] = scores.getValue(PhotoCategory.SCENERY.id) + .07f
            reasons.add("自然或建筑场景特征")
        }
        if (food >= .8f) {
            supported.add(PhotoCategory.FOOD.id)
            scores[PhotoCategory.FOOD.id] = scores.getValue(PhotoCategory.FOOD.id) + .08f
            reasons.add("食物与饮品特征")
        }
        if (life >= .8f) {
            supported.add(PhotoCategory.LIFE.id)
            scores[PhotoCategory.LIFE.id] = scores.getValue(PhotoCategory.LIFE.id) + .08f
            reasons.add("日常物品特征")
        }
    }
    val ranked = PhotoCategory.entries.map { TopicMatch(it.id, it.label, scores.getValue(it.id).coerceAtMost(1f)) }
        .sortedWith(compareByDescending<TopicMatch> { it.score }.thenBy { it.id })
    val gap = ranked[0].score - ranked[1].score
    val independent = ranked.first().id in supported
    val certain = document || ranked[0].score >= .23f && gap >= .025f && (viewsAgree || independent)
    if (reasons.isEmpty()) reasons.add(if (reviewed) "完整画面与局部画面综合识别" else "完整画面与中心画面识别")
    if (reviewed) reasons.add("已完成自动精细复核")
    return raw.copy(classification = TopicAxis(ranked, certain), reasons = reasons, reviewed = reviewed)
}
