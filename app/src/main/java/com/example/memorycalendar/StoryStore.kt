package com.example.memorycalendar

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

internal data class StoryRecord(val story: MemoryStory, val hidden: Boolean, val active: Boolean, val updated: Long)
internal data class StoryPixelQuality(val score: Double, val hash: Long?)

internal class StoryStore(context: Context) : SQLiteOpenHelper(context, "story-memory.db", null, 1) {
    val files = StoryFiles(File(context.filesDir, "stories"))
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE stories(id TEXT PRIMARY KEY, manifest TEXT NOT NULL, hidden INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE story_quality(source TEXT PRIMARY KEY, version TEXT NOT NULL, score REAL NOT NULL, hash INTEGER)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    fun records(): List<StoryRecord> = buildList {
        readableDatabase.rawQuery("SELECT manifest,hidden,active,updated FROM stories", null).use { c ->
            while (c.moveToNext()) runCatching {
                val story = MemoryStory.fromJson(c.getString(0))
                files.directory(story.id) // Validate owned directory IDs before any file operations.
                add(StoryRecord(story, c.getInt(1) != 0, c.getInt(2) != 0, c.getLong(3)))
            }
        }
    }
    fun active(): List<MemoryStory> {
        val rows = records()
        val hiddenDays = rows.filter { it.hidden }.map { it.story.day }.toSet()
        return rows.filter { it.active && !it.hidden && it.story.day !in hiddenDays }.map { it.story }.filter(::storyHasEnoughPhotos)
            .sortedByDescending { it.day }.distinctBy { it.day }
    }
    fun quality(source: String, version: String): StoryPixelQuality? = readableDatabase.rawQuery(
        "SELECT score,hash FROM story_quality WHERE source=? AND version=?", arrayOf(source, version),
    ).use { if (it.moveToFirst()) StoryPixelQuality(it.getDouble(0), if (it.isNull(1)) null else it.getLong(1)) else null }
    fun recordQuality(source: String, version: String, q: StoryPixelQuality) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO story_quality VALUES(?,?,?,?)", arrayOf<Any?>(source, version, q.score, q.hash))
    }
    fun publishOne(story: MemoryStory) {
        val manifest = story.toJson()
        val unchanged = readableDatabase.rawQuery("SELECT manifest,hidden,active FROM stories WHERE id=?", arrayOf(story.id)).use {
            if (!it.moveToFirst()) false
            else if (it.getInt(1) != 0) return
            else it.getString(0) == manifest && it.getInt(2) != 0 && files.manifest(story.id).isFile
        }
        if (unchanged) return
        files.writeManifest(story)
        writableDatabase.execSQL("INSERT INTO stories VALUES(?,?,0,1,?) ON CONFLICT(id) DO UPDATE SET manifest=excluded.manifest,active=1,updated=excluded.updated WHERE stories.hidden=0",
            arrayOf<Any?>(story.id, manifest, System.currentTimeMillis()))
    }
    fun publish(stories: List<MemoryStory>, deactivateMissing: Boolean = true) {
        // Each manifest is committed only after all its selected snapshot files exist.
        val previous = records().associateBy { it.story.id }
        val ids = stories.map { it.id }.toSet()
        val changed = stories.filter { previous[it.id]?.story != it || !files.manifest(it.id).isFile }
        changed.forEach { files.writeManifest(it) }
        val db = writableDatabase
        db.beginTransaction()
        try {
            previous.values.filter { deactivateMissing && it.active && it.story.id !in ids }.forEach {
                db.execSQL("UPDATE stories SET active=0 WHERE id=?", arrayOf(it.story.id))
            }
            val changedIds = changed.map { it.id }.toSet()
            stories.filter { it.id in changedIds || previous[it.id]?.active != true }.forEach { s -> db.execSQL("INSERT INTO stories VALUES(?,?,0,1,?) ON CONFLICT(id) DO UPDATE SET manifest=excluded.manifest,active=1,updated=excluded.updated WHERE stories.hidden=0",
                arrayOf<Any?>(s.id, s.toJson(), System.currentTimeMillis())) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun hide(ids: Set<String>) {
        val rows = records()
        val days = rows.filter { it.story.id in ids }.map { it.story.day }.toSet()
        val dayIds = rows.filter { it.story.day in days }.map { it.story.id }.toSet() + ids
        val db = writableDatabase
        db.beginTransaction()
        try {
            dayIds.forEach { db.execSQL("UPDATE stories SET hidden=1,active=0,updated=? WHERE id=?", arrayOf<Any?>(System.currentTimeMillis(), it)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        // Hidden manifests remain in SQLite so a later rescan cannot recreate the event.
        dayIds.forEach { runCatching { files.delete(it) } }
    }
    fun edit(id: String, title: String, summary: String) {
        val record = records().firstOrNull { it.story.id == id && !it.hidden } ?: return
        val updated = record.story.copy(title = title.trim().take(80).ifBlank { record.story.title }, summary = summary.trim().take(1000), edited = true)
        files.writeManifest(updated)
        writableDatabase.execSQL("UPDATE stories SET manifest=?,updated=? WHERE id=?", arrayOf<Any?>(updated.toJson(), System.currentTimeMillis(), id))
    }
    fun setPoster(id: String, path: String): MemoryStory? {
        val record = records().firstOrNull { it.story.id == id && !it.hidden } ?: return null
        val updated = record.story.copy(posterPath = path, generated = true)
        files.writeManifest(updated)
        writableDatabase.execSQL("UPDATE stories SET manifest=?,updated=? WHERE id=?", arrayOf<Any?>(updated.toJson(), System.currentTimeMillis(), id))
        return updated
    }
    fun removePhotoReferences(sources: Set<String>) {
        for (record in records().filter { !it.hidden }) {
            val story = record.story
            val remaining = story.photos.filterNot { it.source in sources }
            if (remaining.size == story.photos.size && story.related.none { it in sources }) continue
            if (remaining.isEmpty()) { hide(setOf(story.id)); continue }
            val updated = story.copy(photos = remaining, related = story.related.filterNot { it in sources },
                summary = if (story.edited) story.summary else "精选 ${remaining.size} 张照片，记录这段时间的片段。",
                coverSource = story.coverSource.takeIf { source -> remaining.any { it.source == source } } ?: remaining.first().source)
            files.writeManifest(updated)
            writableDatabase.execSQL("UPDATE stories SET manifest=?,updated=? WHERE id=?", arrayOf<Any?>(updated.toJson(), System.currentTimeMillis(), story.id))
            story.photos.filter { it.source in sources }.forEach { p ->
                val file = File(p.file)
                if (file.canonicalPath.startsWith(files.directory(story.id).canonicalPath + File.separator)) file.delete()
            }
        }
    }
    fun prune() {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
        val rows = records()
        val known = rows.map { it.story.id }.toSet()
        files.root.listFiles()?.filter { it.isDirectory && it.name !in known && it.lastModified() < cutoff }?.forEach {
            runCatching { files.delete(it.name) }
        }
        for (r in rows) {
            if (r.hidden || (!r.active && !r.story.edited && !r.story.generated && r.updated < cutoff)) files.delete(r.story.id)
            if (!r.hidden && r.active) {
                val used = r.story.photos.map { File(it.file).canonicalPath }.toSet()
                File(files.directory(r.story.id), "photos").listFiles()?.filter { it.isFile && it.lastModified() < cutoff && it.canonicalPath !in used }?.forEach { it.delete() }
            }
        }
    }
}
