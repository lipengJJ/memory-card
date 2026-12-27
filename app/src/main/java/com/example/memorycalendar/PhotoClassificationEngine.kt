package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal fun topicPipelineVersion(bank: PhotoTopicClassifier) = "${bank.version}:$TOPIC_PIPELINE_VERSION"

/** One engine for foreground scanning and persistent WorkManager recovery. */
internal object PhotoClassificationEngine {
    private val lock = Mutex()
    private val clipSlot = Semaphore(1)
    @Volatile var running: Boolean = false
        private set
    @Volatile private var bank: PhotoTopicClassifier? = null

    fun classifier(context: Context): PhotoTopicClassifier = bank ?: synchronized(this) {
        bank ?: context.assets.open("models/topic_prototypes.json").bufferedReader().use {
            PhotoTopicClassifier.fromJson(it.readText())
        }.also { bank = it }
    }

    suspend fun run(context: Context, limit: Int, progress: (TopicScanStatus) -> Unit = {}): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            if (!context.canReadPhotos() || TopicScanSession.paused(context)) return@withContext false
            val classifier = classifier(context)
            val version = topicPipelineVersion(classifier)
            val images = context.localImages()
            PhotoTopicStore(context).use { store ->
                DiscoveryStore(context).use { discovery ->
                    val pending = store.pending(images, version)
                    var completed = images.size - store.pending(images, version, Long.MAX_VALUE).size
                    var failed = 0
                    var lastStoryCompleted = completed
                    var lastStoryAt = android.os.SystemClock.elapsedRealtime()
                    fun publish(running: Boolean, message: String = "") {
                        val state = TopicScanStatus(running, completed, images.size, failed, message)
                        TopicScanSession.status.value = state
                        progress(state)
                        val now = android.os.SystemClock.elapsedRealtime()
                        val delta = completed - lastStoryCompleted
                        if (!running || (delta >= STORY_MIN_PHOTOS && now - lastStoryAt >= 2000) ||
                            (delta > 0 && now - lastStoryAt >= 15_000)) {
                            StorySession.enqueue(context)
                            lastStoryCompleted = completed
                            lastStoryAt = now
                        }
                    }
                    running = true
                    var clip: MobileClipAnalyzer? = null
                    var vision: PhotoContentAnalyzer? = null
                    try {
                        publish(true)
                        // Initialize once: model initialization failure must stop/retry the batch,
                        // not repeatedly initialize a broken model for every photo.
                        if (pending.isNotEmpty()) {
                            clip = MobileClipAnalyzer(context)
                            vision = PhotoContentAnalyzer()
                        }
                        val gate = TopicAnalysisGate()
                        val budget = TopicRuntimeBudget(context)
                        val progressLock = Mutex()
                        pending.take(limit).mapPhotos(2, { _, _ -> }) { entry ->
                            gate.withSlot(budget.parallelism()) {
                                GalleryInteraction.budget.awaitIdle()
                                currentCoroutineContext().ensureActive()
                                if (TopicScanSession.paused(context) || !context.canReadPhotos()) return@withSlot false
                                var success = false
                                try {
                                    classifyOne(context, entry, classifier, requireNotNull(clip), requireNotNull(vision), store, discovery, version)
                                    success = true
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    android.util.Log.w("PhotoClassification", "Photo stage failed: ${failure.javaClass.simpleName}")
                                    store.recordFailure(entry)
                                }
                                progressLock.withLock {
                                    if (success) completed++ else failed++
                                    publish(true)
                                }
                                true
                            }
                        }
                        val remaining = store.pending(images, version).isNotEmpty()
                        publish(false, when {
                            TopicScanSession.paused(context) -> "已暂停，已完成的结果已保存"
                            completed == images.size -> "分类完成，新照片会自动识别"
                            remaining -> "正在安排后续识别"
                            else -> "部分照片稍后自动重试"
                        })
                        remaining
                    } finally {
                        clip?.close()
                        vision?.close()
                        running = false
                        TopicScanSession.status.value = TopicScanSession.status.value.copy(running = false)
                    }
                }
            }
        }
    }

    private suspend fun classifyOne(
        context: Context, entry: LibraryImage, bank: PhotoTopicClassifier, clip: MobileClipAnalyzer,
        vision: PhotoContentAnalyzer, store: PhotoTopicStore, discovery: DiscoveryStore, version: String,
    ) {
        var bitmap: Bitmap? = null
        fun image(): Bitmap = bitmap ?: decodePhoto(context, entry.photo.source.toUri(), 1600).also { bitmap = it }
        suspend fun checkpoint() { currentCoroutineContext().ensureActive() }
        try {
            val center = store.vector(entry, "center-v1") ?: store.embedding(entry) ?: discovery.embedding(entry) ?: clipSlot.withPermit { clip.embed(image()) }
                ?.also { store.recordVector(entry, "center-v1", it) }
                ?: throw java.io.IOException("无法提取图片向量")
            val full = store.vector(entry, FULL_VIEW_VERSION) ?: clipSlot.withPermit { clip.embedFull(image()) }
                ?.also { store.recordVector(entry, FULL_VIEW_VERSION, it) }
                ?: throw java.io.IOException("无法分析完整画面")
            checkpoint()
            val evidence = store.feature(entry, CONTENT_FEATURE_VERSION) ?: vision.analyze(image()).also {
                checkpoint()
                store.recordFeature(entry, CONTENT_FEATURE_VERSION, it)
            }
            val centerResult = bank.classify(center)
            val fullResult = bank.classify(full)
            val views = mutableListOf(centerResult to 1f, fullResult to 1.2f)
            var combined = bank.classifyViews(views)
            val aspect = evidence.aspect
            val agree = centerResult.categoryPreview().first.id == fullResult.categoryPreview().first.id
            var result = resolvePhotoContent(combined, evidence, entry.name, aspect, agree, false)
            if (needsContentReview(result, evidence, agree)) {
                var regionEvidence = evidence
                // A second pass includes both omitted image edges and higher-resolution text.
                for ((index, region) in photoDetailRegions(image().width, image().height).withIndex()) {
                    checkpoint()
                    val key = "edge-v1-$index"
                    val vector = store.vector(entry, key) ?: run {
                        val crop = Bitmap.createBitmap(image(), region.left, region.top, region.width, region.height)
                        try { clipSlot.withPermit { clip.embed(crop) } ?: throw java.io.IOException("局部识别失败") }
                        finally { if (crop !== bitmap) crop.recycle() }
                    }.also { store.recordVector(entry, key, it) }
                    views.add(bank.classify(vector) to .35f)
                    val regionKind = "$CONTENT_FEATURE_VERSION-edge-$index-v1"
                    val localEvidence = store.feature(entry, regionKind) ?: run {
                        val crop = Bitmap.createBitmap(image(), region.left, region.top, region.width, region.height)
                        try { vision.analyze(crop) }
                        finally { if (crop !== bitmap) crop.recycle() }
                    }.also { checkpoint(); store.recordFeature(entry, regionKind, it) }
                    regionEvidence = mergeRegionEvidence(regionEvidence, localEvidence,
                        region.width.toDouble() * region.height / (image().width.toDouble() * image().height), region.top == 0)
                }
                val reviewKind = "$CONTENT_FEATURE_VERSION-ocr2304-v1"
                val reviewOcr = store.feature(entry, reviewKind) ?: run {
                    val high = decodePhoto(context, entry.photo.source.toUri(), 2304)
                    try { ContentEvidence(ocr = vision.recognize(high)) }
                    finally { high.recycle() }
                }.also { checkpoint(); store.recordFeature(entry, reviewKind, it) }
                combined = bank.classifyViews(views)
                result = resolvePhotoContent(combined, regionEvidence.copy(ocr = mergeOcrEvidence(regionEvidence.ocr, reviewOcr.ocr)), entry.name, aspect, agree, true)
            }
            checkpoint()
            store.record(entry, version, center, result)
            TopicScanSession.updates.tryEmit(TopicResultUpdate(entry.photo.source, entry.version, result))
        } finally { bitmap?.recycle() }
    }
}
