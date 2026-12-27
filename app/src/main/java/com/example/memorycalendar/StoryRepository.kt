package com.example.memorycalendar

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.ln
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

internal class StoryRepository(private val context: Context,
    private val onProgress: (MemoryStory) -> Unit = {},
) {
    suspend fun rebuild(): List<MemoryStory> {
        if (!context.canReadPhotos()) return StoryStore(context).use { it.active() }
        GalleryInteraction.budget.awaitIdle()
        val library = context.localImages()
        val aiSources = library.filter { it.aiGenerated }.mapTo(hashSetOf()) { it.photo.source }
        val settings = MemoryStore(context).settings.first()
        val saved = settings.photos.associateBy { it.source }
        val expected = topicPipelineVersion(PhotoClassificationEngine.classifier(context))
        val removed: Set<String>
        val decisions: Map<String, Decision>
        DiscoveryStore(context).use { removed = it.removed(); decisions = it.decisions() }
        val classified = PhotoTopicStore(context).use { topics ->
            val results = topics.results()
            val vectors = topics.storyVectors()
            val evidence = topics.storyEvidence()
            library.filterNot { it.photo.source in removed || it.aiGenerated }.map { image ->
                val source = image.photo.source
                val result = results[source]?.takeIf { it.imageVersion == image.version && it.classifierVersion == expected }?.result
                val content = evidence[source]?.takeIf { it.first == image.version }?.second
                val decision = decisions[source]?.takeIf { it.version == image.version }
                val personal = image.favorite || saved[source]?.artworkPath?.isNotBlank() == true
                StoryCandidate(saved[source]?.copy(date = image.photo.date, addedAt = image.photo.addedAt) ?: image.photo, image.version, result?.categoryPreview()?.first?.id ?: "life",
                    ready = result != null, reliableTime = image.reliableCaptureTime, favorite = personal,
                    faces = content?.faceCount ?: 0, sensitive = content?.ocr?.sensitive == true,
                    embedding = vectors[source]?.takeIf { it.first == image.version }?.second,
                    aesthetic = decision?.aesthetic ?: 0.0, perceptualHash = decision?.hash,
                    labels = content?.labels?.filter { it.score >= .75f }?.map { it.name }?.toSet().orEmpty())
            }
        }
        // Previously generated cards are explicit keeps, including imported photos without capture metadata.
        val legacy = settings.photos.filter { it.source !in removed && it.source !in aiSources &&
            it.artworkPath.isNotBlank() && File(it.artworkPath).isFile }
            .filter { photo -> classified.none { it.source == photo.source && it.ready && it.reliableTime } }
            .map { photo -> StoryCandidate(photo, "saved-${File(photo.artworkPath).lastModified()}", "life", ready = true,
                reliableTime = false, favorite = true) }
        val legacySources = legacy.map { it.source }.toSet()
        val inputs = classified.filterNot { it.source in legacySources } + legacy
        StoryStore(context).use { store ->
            val records = store.records()
            val hiddenDays = records.filter { it.hidden }.map { it.story.day }.toSet()
            val existing = records.filterNot { it.hidden || it.story.day in hiddenDays }
            val events = storyEvents(inputs).filterNot { event -> event.first().date.toString() in hiddenDays }
            val fingerprints = events.associate { it.first().date.toString() to storyInputFingerprint(it, expected) }
            val reusable = existing.sortedByDescending { it.active }.filter { record ->
                val s = record.story
                storyHasEnoughPhotos(s) && s.version == STORY_SELECTION_VERSION && s.inputFingerprint.isNotBlank() &&
                    s.inputFingerprint == fingerprints[s.day] && s.photos.all { File(it.file).isFile }
            }.distinctBy { it.story.day }.map { it.story }
            val reusableDays = reusable.map { it.day }.toSet()
            val draftEvents = events.filterNot { it.first().date.toString() in reusableDays }.mapNotNull { event ->
                val safe = event.filter { it.category != "document" && !it.sensitive }
                selectStory(safe)
            }.sortedByDescending { it.start }
            val used = reusable.mapTo(mutableSetOf()) { it.id }
            val output = reusable.toMutableList()
            // Process and checkpoint newest days first; an unlimited library need not finish in one run.
            for (initial in draftEvents) {
                GalleryInteraction.budget.awaitIdle()
                currentCoroutineContext().ensureActive()
                val checked = storyQualityPool(initial.members).map { p ->
                    GalleryInteraction.budget.awaitIdle()
                    val q = store.quality(p.source, p.imageVersion) ?: inspect(p).also { store.recordQuality(p.source, p.imageVersion, it) }
                    p.copy(quality = if (p.favorite && q.score < 0) .25 else q.score, perceptualHash = q.hash ?: p.perceptualHash)
                }
                val selection = selectStory(checked) ?: continue
                val draft = selection.copy(members = initial.members,
                    summary = if (initial.members.size == 1) selection.summary else "从这一天的 ${initial.members.size} 张照片中，精选 ${selection.picks.size} 个不同片段。")
                val old = existing.filter { it.story.id !in used && it.story.day == draft.cover.date.toString() }
                    .sortedWith(compareByDescending<StoryRecord> { it.story.edited }
                        .thenByDescending { it.story.generated }.thenByDescending { storyOverlap(draft.sources, it.story) })
                    .firstOrNull()?.story
                val id = old?.id ?: UUID.randomUUID().toString()
                used.add(id)
                val oldCover = old?.cover?.takeIf { saved[it.source]?.artworkPath?.isNotBlank() == true || saved[File(it.file).toURI().toString()]?.artworkPath?.isNotBlank() == true }
                    ?.let { cover -> draft.members.firstOrNull { it.source == cover.source } }
                val picks = if (oldCover != null) listOf(oldCover) + draft.picks.filterNot { it.source == oldCover.source }.take(STORY_PHOTO_LIMIT - 1) else draft.picks
                try {
                    val photos = store.files.snapshots(id, picks, old, ::writeSnapshot)
                    val posterPath = old?.posterPath?.takeIf { it.isNotBlank() && File(it).isFile }.orEmpty()
                    val generated = posterPath.isNotBlank() || photos.any { p -> saved[p.source]?.artworkPath?.isNotBlank() == true ||
                        saved[File(p.file).toURI().toString()]?.artworkPath?.isNotBlank() == true }
                    val story = MemoryStory(id, if (old?.edited == true) old.title else draft.title,
                        if (old?.edited == true) old.summary else draft.summary, draft.start, draft.end,
                        draft.sources, picks.first().source, photos, draft.score, old?.edited == true, generated,
                        inputFingerprint = fingerprints[draft.cover.date.toString()].orEmpty(), posterPath = posterPath)
                    mirrorArtwork(store, story, saved)
                    output.add(story)
                    store.publishOne(story)
                    onProgress(story)
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    if (failure !is IOException && failure !is SecurityException && failure !is IllegalArgumentException) throw failure
                    if (old != null) output.add(old)
                }
            }
            // Saved/edited stories remain accessible even when newer automatic stories enter the budget.
            val pinned = existing.filter { (it.story.edited || it.story.generated) && it.story.id !in used }
                .map { it.story }.filter { s -> storyHasEnoughPhotos(s) && s.photos.any { it.source !in removed } }
            output.addAll(pinned)
            // Do not discard a published event just because an incremental rescan is still classifying it.
            val pendingSources = inputs.filterNot { it.ready }.mapTo(hashSetOf()) { it.source }
            val pendingStories = existing.filter { it.active && it.story.id !in used &&
                !it.story.edited && !it.story.generated && it.story.related.any { source -> source in pendingSources } &&
                it.story.photos.none { p -> p.source in removed } }
                .map { it.story }.sortedByDescending { it.day }
            output.addAll(pendingStories)
            if (output.isEmpty() && inputs.any { !it.ready }) return store.active()
            currentCoroutineContext().ensureActive()
            val dailyStories = output.distinctBy { it.id }.groupBy { it.day }.values.map { sameDay ->
                if (sameDay.size == 1) sameDay.first() else store.files.mergeDay(sameDay)
            }
            store.publish(dailyStories)
            runCatching { store.prune() }
            return store.active()
        }
    }

    private fun inspect(p: StoryCandidate): StoryPixelQuality {
        val image = try { readPhoto(p, 192) }
        catch (_: IOException) { return StoryPixelQuality(-1.0, null) }
        catch (_: IllegalArgumentException) { return StoryPixelQuality(-1.0, null) }
        catch (_: SecurityException) { return StoryPixelQuality(-1.0, null) }
        try {
            val small = Bitmap.createScaledBitmap(image, 48, 48, true)
            val pixels = IntArray(48 * 48)
            small.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            if (small !== image) small.recycle()
            val grey = pixels.map { ((it shr 16 and 255) * 77 + (it shr 8 and 255) * 150 + (it and 255) * 29) shr 8 }
            val light = grey.average()
            var edges = 0.0
            for (y in 1..46) for (x in 1..46) {
                val i = y * 48 + x
                val delta = 4 * grey[i] - grey[i - 1] - grey[i + 1] - grey[i - 48] - grey[i + 48]
                edges += delta.toDouble() * delta
            }
            edges /= 46 * 46
            val sample = Bitmap.createScaledBitmap(image, 9, 8, true)
            fun grey(pixel: Int) = ((pixel shr 16 and 255) * 77 + (pixel shr 8 and 255) * 150 + (pixel and 255) * 29) shr 8
            var hash = 0L
            for (y in 0..7) for (x in 0..7) hash = (hash shl 1) or if (grey(sample.getPixel(x, y)) > grey(sample.getPixel(x + 1, y))) 1L else 0L
            if (sample !== image) sample.recycle()
            if (light < 12 || (light > 34 && edges < 4 && !p.favorite)) return StoryPixelQuality(-1.0, hash)
            val clarity = (ln(1 + edges) / 10).coerceIn(0.0, 1.0)
            val exposure = (1 - kotlin.math.abs(light - 128) / 128).coerceIn(0.0, 1.0)
            return StoryPixelQuality(clarity * .65 + exposure * .35, hash)
        } finally { image.recycle() }
    }
    private fun readPhoto(p: StoryCandidate, size: Int): Bitmap = try {
        decodePhoto(context, Uri.parse(p.source), size)
    } catch (failure: Exception) {
        if (failure !is IOException && failure !is SecurityException && failure !is IllegalArgumentException) throw failure
        val art = File(p.photo.artworkPath)
        if (!p.favorite || p.photo.artworkPath.isBlank() || !art.isFile) throw failure
        decodePhoto(context, Uri.fromFile(art), size)
    }
    private fun writeSnapshot(p: StoryCandidate, target: File) {
        val bitmap = readPhoto(p, 2560)
        try { target.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) throw IOException("无法保存故事照片") } }
        finally { bitmap.recycle() }
    }
    private fun mirrorArtwork(store: StoryStore, story: MemoryStory, saved: Map<String, MemoryPhoto>) {
        val cover = story.cover ?: return
        val path = (saved[cover.source]?.takeIf { it.artworkPath.isNotBlank() } ?: saved[File(cover.file).toURI().toString()])?.artworkPath.orEmpty()
        val source = File(path)
        if (path.isBlank() || !source.isFile) return
        val dir = File(store.files.directory(story.id), "art").apply { mkdirs() }
        val target = File(dir, "cover-q.png")
        val temp = File(dir, ".cover-${UUID.randomUUID()}.tmp")
        try {
            source.copyTo(temp, overwrite = true)
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
}
