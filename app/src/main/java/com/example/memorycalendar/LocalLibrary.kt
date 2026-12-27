package com.example.memorycalendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val photoPermissions: Array<String> get() = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

internal fun Context.canReadPhotos() = photoPermissions.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

internal data class LibraryImage(
    val photo: MemoryPhoto,
    val name: String,
    val version: String,
    val favorite: Boolean,
    val reliableCaptureTime: Boolean = true,
    val aiGenerated: Boolean = false,
)

internal fun isAiGeneratedMetadata(xmp: String?): Boolean {
    val text = xmp?.lowercase().orEmpty()
    return listOf(
        "trainedalgorithmicmedia",
        "made with google ai",
        "ai-generated",
        "ai generated",
        "dall-e",
        "dall·e",
        "midjourney",
        "stable diffusion",
        "openai",
        "generative fill",
    ).any { it in text }
}

private fun readAiMetadata(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(512 * 1024)
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        if (total == 0) null else String(buffer, 0, total, Charsets.ISO_8859_1)
    }
}.getOrNull()

internal suspend fun Context.localImages(): List<LibraryImage> = withContext(Dispatchers.IO) {
    val collection = Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val projection = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.DATE_TAKEN, Media.DATE_ADDED,
        Media.DATE_MODIFIED, Media.SIZE, Media.GENERATION_MODIFIED, Media.IS_FAVORITE, Media.RELATIVE_PATH,
        MediaStore.MediaColumns.XMP)
    val zone = ZoneId.systemDefault()
    val result = mutableListOf<LibraryImage>()
    contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
        val xmpIndex = cursor.getColumnIndex(MediaStore.MediaColumns.XMP)
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
            val captureTime = cursor.getLong(2)
            val time = captureTime.takeIf { it > 0 } ?: cursor.getLong(3) * 1000
            val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
            val version = "${cursor.getLong(4)}-${cursor.getLong(5)}-${cursor.getLong(6)}-$FEATURE_VERSION"
            val relativePath = cursor.getString(8).orEmpty()
            val name = cursor.getString(1).orEmpty()
            // Generated images are usually exported to Downloads without capture time; avoid reading
            // the metadata blob for the thousands of ordinary camera JPEGs.
            val inspectMetadata = relativePath.startsWith("Download", ignoreCase = true) ||
                relativePath.startsWith("Pictures/记忆日签", ignoreCase = true) ||
                captureTime <= 0 && name.endsWith(".png", ignoreCase = true)
            val indexedXmp = if (inspectMetadata && xmpIndex >= 0) {
                cursor.getBlob(xmpIndex)?.toString(Charsets.UTF_8)
            } else null
            // The MediaStore XMP column is often redacted for third-party apps; fall back to reading
            // the leading metadata chunks directly for the small set of suspicious files.
            val xmp = indexedXmp?.takeIf { it.isNotBlank() }
                ?: if (inspectMetadata) readAiMetadata(this@localImages, uri) else null
            val aiGenerated = isAiGeneratedMetadata(xmp)
            result.add(LibraryImage(MemoryPhoto(uri.toString(), date, addedAt = time),
                relativePath + name, version, cursor.getInt(7) == 1,
                reliableCaptureTime = captureTime > 0, aiGenerated = aiGenerated))
        }
    } ?: throw java.io.IOException("无法读取系统相册")
    result.sortedByDescending { it.photo.addedAt }
}

internal data class Decision(
    val version: String,
    val hash: Long?,
    val brightness: Int,
    val embedding: FloatArray? = null,
    val aesthetic: Double = 0.0,
)

/** A decision belongs to one revision of one MediaStore item. No OCR text or face data is stored. */
internal class DiscoveryStore(context: Context) : SQLiteOpenHelper(context, "discovery.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE decisions(source TEXT PRIMARY KEY, version TEXT, hash INTEGER, brightness INTEGER, day TEXT, embedding BLOB, aesthetic REAL)")
        db.execSQL("CREATE TABLE removed_memories(source TEXT PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE decisions ADD COLUMN embedding BLOB")
            db.execSQL("ALTER TABLE decisions ADD COLUMN aesthetic REAL")
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE TABLE IF NOT EXISTS removed_memories(source TEXT PRIMARY KEY)")
        }
    }

    fun decisions(): Map<String, Decision> = buildMap {
        readableDatabase.rawQuery("SELECT source,version,hash,brightness,embedding,aesthetic FROM decisions ORDER BY rowid", null).use {
            while (it.moveToNext()) put(it.getString(0), Decision(it.getString(1),
                if (it.isNull(2)) null else it.getLong(2), it.getInt(3),
                if (it.isNull(4)) null else it.getBlob(4).toFloats(), it.getDouble(5)))
        }
    }

    fun record(entry: LibraryImage, candidate: PhotoCandidate?, pick: PhotoCandidate?) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO decisions VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any?>(entry.photo.source, entry.version, pick?.hash, candidate?.brightness ?: 0,
                entry.photo.date.toString(), candidate?.embedding?.toBytes(), candidate?.aesthetic ?: 0.0))
    }

    fun embedding(entry: LibraryImage): FloatArray? = readableDatabase.rawQuery(
        "SELECT embedding FROM decisions WHERE source=? AND version=?",
        arrayOf(entry.photo.source, entry.version),
    ).use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) decodeTopicEmbedding(cursor.getBlob(0)) else null
    }

    fun reconcile(images: List<LibraryImage>): Map<String, Decision> {
        val rows = decisions()
        val versions = images.associate { it.photo.source to it.version }
        val stale = rows.keys.filter { rows[it]?.version != versions[it] }
        if (stale.isNotEmpty()) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (uri in stale) db.delete("decisions", "source=?", arrayOf(uri))
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        return rows
    }

    fun removed(): Set<String> = buildSet {
        readableDatabase.rawQuery("SELECT source FROM removed_memories", null).use { cursor ->
            while (cursor.moveToNext()) add(cursor.getString(0))
        }
    }

    fun hideSelected(sources: Set<String>) {
        if (sources.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (source in sources) {
                db.execSQL("INSERT OR IGNORE INTO removed_memories(source) VALUES(?)", arrayOf(source))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun selected(): List<MemoryPhoto> = buildList {
        readableDatabase.rawQuery(
            "SELECT source,day FROM decisions WHERE hash IS NOT NULL AND source NOT IN (SELECT source FROM removed_memories) ORDER BY rowid",
            null,
        ).use {
            while (it.moveToNext()) add(MemoryPhoto(it.getString(0), java.time.LocalDate.parse(it.getString(1))))
        }
    }
}

internal const val Q_BATCH_LIMIT = 7
internal const val FEATURE_VERSION = "mc1"

private fun ByteArray.toFloats(): FloatArray {
    val buffer = java.nio.ByteBuffer.wrap(this)
    return FloatArray(size / 4) { buffer.float }
}

private fun FloatArray.toBytes(): ByteArray {
    val buffer = java.nio.ByteBuffer.allocate(size * 4)
    for (value in this) buffer.putFloat(value)
    return buffer.array()
}

internal fun generationCards(photos: List<MemoryPhoto>): List<BatchCard> {
    require(photos.size in 1..Q_BATCH_LIMIT && photos.distinctBy { it.source }.size == photos.size) {
        "每次请选择 1 至 $Q_BATCH_LIMIT 张不同的回忆。"
    }
    return photos.map {
        val day = requireNotNull(it.date)
        BatchCard(it.source, day, day)
    }
}

// Keep date keys for already submitted jobs, and disambiguate multiple shots on the same day.
internal fun List<BatchCard>.keyedCards(): Map<String, BatchCard> {
    val counts = mutableMapOf<String, Int>()
    return associateBy { card ->
        val day = card.day.toString()
        val index = counts.getOrDefault(day, 0)
        counts[day] = index + 1
        if (index == 0) day else "$day-$index"
    }
}
