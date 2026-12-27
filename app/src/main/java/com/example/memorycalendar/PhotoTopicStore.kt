package com.example.memorycalendar

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer

internal data class StoredPhotoTopics(val imageVersion: String, val classifierVersion: String, val result: PhotoTopics)

/** Separate experiment cache: classification does not mutate discovery decisions or memories. */
internal class PhotoTopicStore(context: Context) : SQLiteOpenHelper(context, "photo-topics.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE topics(source TEXT PRIMARY KEY, image_version TEXT NOT NULL, classifier_version TEXT NOT NULL, result TEXT NOT NULL, embedding BLOB NOT NULL)")
        createStages(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createStages(db)
    }

    private fun createStages(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE topic_vectors(source TEXT, image_version TEXT NOT NULL, view_key TEXT, embedding BLOB NOT NULL, PRIMARY KEY(source,view_key))")
        db.execSQL("CREATE TABLE topic_features(source TEXT, image_version TEXT NOT NULL, kind TEXT, data TEXT NOT NULL, PRIMARY KEY(source,kind))")
        db.execSQL("CREATE TABLE topic_failures(source TEXT PRIMARY KEY, image_version TEXT NOT NULL, attempts INTEGER NOT NULL, next_retry INTEGER NOT NULL)")
    }

    fun pending(images: List<LibraryImage>, version: String, now: Long = System.currentTimeMillis()): List<LibraryImage> {
        val ready = mutableMapOf<String, Pair<String, String>>()
        readableDatabase.rawQuery("SELECT source,image_version,classifier_version FROM topics", null).use { c ->
            while (c.moveToNext()) ready[c.getString(0)] = c.getString(1) to c.getString(2)
        }
        val blocked = mutableMapOf<String, Pair<String, Long>>()
        readableDatabase.rawQuery("SELECT source,image_version,next_retry FROM topic_failures", null).use { c ->
            while (c.moveToNext()) blocked[c.getString(0)] = c.getString(1) to c.getLong(2)
        }
        return images.filter { image ->
            ready[image.photo.source] != (image.version to version) &&
                blocked[image.photo.source]?.let { it.first == image.version && it.second > now } != true
        }
    }

    fun vector(image: LibraryImage, key: String): FloatArray? = readableDatabase.rawQuery(
        "SELECT embedding FROM topic_vectors WHERE source=? AND image_version=? AND view_key=?",
        arrayOf(image.photo.source, image.version, key),
    ).use { if (it.moveToFirst()) decodeTopicEmbedding(it.getBlob(0)) else null }

    fun recordVector(image: LibraryImage, key: String, vector: FloatArray) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO topic_vectors VALUES(?,?,?,?)", arrayOf<Any>(
            image.photo.source, image.version, key, topicEmbeddingBytes(vector)))
    }

    fun feature(image: LibraryImage, kind: String): ContentEvidence? = readableDatabase.rawQuery(
        "SELECT data FROM topic_features WHERE source=? AND image_version=? AND kind=?",
        arrayOf(image.photo.source, image.version, kind),
    ).use { if (it.moveToFirst()) runCatching { ContentEvidence.fromJson(it.getString(0)) }.getOrNull() else null }

    fun recordFeature(image: LibraryImage, kind: String, evidence: ContentEvidence) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO topic_features VALUES(?,?,?,?)", arrayOf<Any>(
            image.photo.source, image.version, kind, evidence.toJson()))
    }

    fun recordFailure(image: LibraryImage, now: Long = System.currentTimeMillis()) {
        val attempts = readableDatabase.rawQuery("SELECT attempts FROM topic_failures WHERE source=? AND image_version=?",
            arrayOf(image.photo.source, image.version)).use { if (it.moveToFirst()) it.getInt(0) + 1 else 1 }
        val delay = (5 * 60_000L * (1L shl (attempts - 1).coerceIn(0, 7))).coerceAtMost(6 * 60 * 60_000L)
        writableDatabase.execSQL("INSERT OR REPLACE INTO topic_failures VALUES(?,?,?,?)", arrayOf<Any>(
            image.photo.source, image.version, attempts, now + delay))
    }

    fun results(): Map<String, StoredPhotoTopics> = buildMap {
        readableDatabase.rawQuery("SELECT source,image_version,classifier_version,result FROM topics", null).use { cursor ->
            while (cursor.moveToNext()) {
                val result = runCatching { PhotoTopics.fromJson(cursor.getString(3)) }.getOrNull() ?: continue
                put(cursor.getString(0), StoredPhotoTopics(cursor.getString(1), cursor.getString(2), result))
            }
        }
    }

    fun embedding(image: LibraryImage): FloatArray? = readableDatabase.rawQuery(
        "SELECT embedding FROM topics WHERE source=? AND image_version=?",
        arrayOf(image.photo.source, image.version),
    ).use { cursor -> if (cursor.moveToFirst()) decodeTopicEmbedding(cursor.getBlob(0)) else null }

    fun storyVectors(): Map<String, Pair<String, FloatArray>> = buildMap {
        readableDatabase.rawQuery("SELECT source,image_version,embedding FROM topic_vectors WHERE view_key=?", arrayOf(FULL_VIEW_VERSION)).use { c ->
            while (c.moveToNext()) decodeTopicEmbedding(c.getBlob(2))?.let { put(c.getString(0), c.getString(1) to it) }
        }
    }

    fun storyEvidence(): Map<String, Pair<String, ContentEvidence>> = buildMap {
        readableDatabase.rawQuery("SELECT source,image_version,data FROM topic_features WHERE kind=?", arrayOf(CONTENT_FEATURE_VERSION)).use { c ->
            while (c.moveToNext()) runCatching { ContentEvidence.fromJson(c.getString(2)) }.getOrNull()
                ?.let { put(c.getString(0), c.getString(1) to it) }
        }
    }

    fun record(image: LibraryImage, classifierVersion: String, embedding: FloatArray, result: PhotoTopics) {
        require(PhotoTopicClassifier.validEmbedding(embedding))
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO topics VALUES(?,?,?,?,?)", arrayOf<Any>(
                image.photo.source, image.version, classifierVersion, result.toJson(), topicEmbeddingBytes(embedding)))
            db.delete("topic_failures", "source=?", arrayOf(image.photo.source))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}

private fun topicEmbeddingBytes(vector: FloatArray): ByteArray {
    require(PhotoTopicClassifier.validEmbedding(vector))
    val buffer = ByteBuffer.allocate(vector.size * 4)
    vector.forEach { buffer.putFloat(it) }
    return buffer.array()
}

internal fun decodeTopicEmbedding(bytes: ByteArray?): FloatArray? {
    if (bytes == null || bytes.size != PhotoTopicClassifier.EMBEDDING_DIM * 4) return null
    val buffer = ByteBuffer.wrap(bytes)
    return FloatArray(PhotoTopicClassifier.EMBEDDING_DIM) { buffer.float }
        .takeIf(PhotoTopicClassifier::validEmbedding)
}
