package com.example.memorycalendar

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Only owned snapshot files are touched; source URIs are never moved or deleted here. */
internal class StoryFiles(val root: File) {
    init { if (!root.isDirectory && !root.mkdirs()) throw IOException("无法创建故事目录") }
    fun directory(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(root, id)
    }
    fun manifest(id: String) = File(directory(id), "story.json")
    fun writeManifest(story: MemoryStory) {
        val dir = directory(story.id)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建故事目录")
        val temp = File(dir, ".story-${UUID.randomUUID()}.tmp")
        try {
            temp.writeText(story.toJson())
            Files.move(temp.toPath(), manifest(story.id).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    fun snapshots(id: String, picks: List<StoryCandidate>, old: MemoryStory?, writer: (StoryCandidate, File) -> Unit): List<StoryPhoto> {
        val dir = File(directory(id), "photos")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建故事照片目录")
        val created = mutableListOf<File>()
        try {
            return picks.map { p ->
                val previous = old?.photos?.firstOrNull { it.source == p.source && it.version == p.imageVersion }
                val previousFile = previous?.let { File(it.file) }?.takeIf {
                    it.isFile && it.canonicalPath.startsWith(dir.canonicalPath + File.separator)
                }
                val destination = previousFile ?: File(dir, "${UUID.randomUUID()}.jpg").also { target ->
                    val temp = File(dir, ".${target.name}.tmp")
                    try {
                        writer(p, temp)
                        if (temp.length() == 0L) throw IOException("故事照片为空")
                        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        created.add(target)
                    } finally { temp.delete() }
                }
                StoryPhoto(p.source, p.imageVersion, p.time, p.date.toString(), p.category, destination.absolutePath)
            }
        } catch (failure: Exception) {
            created.forEach { it.delete() }
            throw failure
        }
    }
    /** Consolidate the previous event cards into one calendar-day card, copying only owned snapshots. */
    fun mergeDay(stories: List<MemoryStory>): MemoryStory {
        require(stories.isNotEmpty() && stories.map { it.day }.distinct().size == 1)
        val primary = stories.first()
        val sources = (listOfNotNull(primary.cover) + stories.flatMap { it.photos }).distinctBy { it.source }.take(STORY_PHOTO_LIMIT)
        val originals = sources.associateBy { it.source }
        val picks = sources.map { p -> StoryCandidate(MemoryPhoto(p.source, java.time.LocalDate.parse(p.date), addedAt = p.capturedAt),
            p.version, p.category, true, true) }
        val photos = snapshots(primary.id, picks, primary) { p, destination ->
            val source = File(originals.getValue(p.source).file)
            if (!source.isFile || !source.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw IOException("故事照片缺失")
            source.copyTo(destination, overwrite = true)
        }
        return primary.copy(startedAt = stories.minOf { it.startedAt }, endedAt = stories.maxOf { it.endedAt },
            related = stories.flatMap { it.related }.distinct(), photos = photos, coverSource = photos.first().source,
            summary = if (primary.edited) primary.summary else "精选 ${photos.size} 张照片，记录这一天的不同片段。",
            generated = stories.any { it.generated }, version = STORY_SELECTION_VERSION,
            posterPath = stories.firstOrNull { it.posterPath.isNotBlank() && File(it.posterPath).isFile }?.posterPath.orEmpty())
    }
    fun delete(id: String) {
        val dir = directory(id)
        if (!dir.exists()) return
        Files.walk(dir.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}
