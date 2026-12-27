package com.example.memorycalendar

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ScannedImage(val photo: MemoryPhoto, val name: String?, val locationBucket: String?)

private data class Entry(val uri: Uri, val name: String? = null, val modified: Long = 0, val size: Long = 0)

// Only reuse metadata for files still enumerated by the provider with a known version.
private val recentImages by lazy { LruCache<Entry, ScannedImage>(12_000) }

internal suspend fun ContentResolver.scanAlbum(
    selection: AlbumSelection,
    onProgress: (Int, Int) -> Unit,
): AlbumScan = withContext(Dispatchers.IO) {
    val sources = when (selection) {
        is AlbumSelection.Folder -> imagesInFolder(selection.uri)
        is AlbumSelection.Files -> selection.uris.distinct().map { Entry(it) }
    }
    val images = sources.mapPhotos(4, onProgress) { entry ->
        val cacheable = entry.modified > 0 && entry.size > 0
        if (cacheable) recentImages.get(entry)?.let { return@mapPhotos it }
        try {
            readImage(entry)?.also { if (cacheable) recentImages.put(entry, it) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }.sortedWith(compareBy(nullsLast()) { it.photo.date })
    AlbumScan(selection, images, sources.size - images.size,
        (selection as? AlbumSelection.Folder)?.let { readFolderName(it.uri) })
}

/** A fixed number of workers, with stable output order even when later files finish first. */
internal suspend fun <T, R : Any> List<T>.mapPhotos(
    parallelism: Int,
    onProgress: (Int, Int) -> Unit,
    read: suspend (T) -> R?,
): List<R> = coroutineScope {
    require(parallelism > 0)
    val next = AtomicInteger()
    val results = MutableList<R?>(size) { null }
    var done = 0
    val step = maxOf(1, size / 200)
    onProgress(0, size)
    repeat(minOf(size, parallelism)) {
        launch(Dispatchers.IO) {
            while (true) {
                ensureActive()
                val index = next.getAndIncrement()
                if (index >= size) break
                results[index] = read(this@mapPhotos[index])
                synchronized(results) {
                    done++
                    if (done == size || done % step == 0) onProgress(done, size)
                }
            }
        }
    }
    // Wait for all children before compacting the indexed results.
    results
}.filterNotNull()

private fun ContentResolver.readImage(entry: Entry): ScannedImage? {
    // Reading bounds avoids allocating or decompressing a thumbnail for every file.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val descriptor = openFileDescriptor(entry.uri, "r") ?: return null
    val exif = descriptor.use { file ->
        BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        try {
            // Non-seekable providers need a fresh stream after the bounds read.
            if (file.statSize < 0) openInputStream(entry.uri)?.use { ExifInterface(it) }
            else ExifInterface(file.fileDescriptor)
        } catch (_: IOException) {
            null
        }
    }
    val raw = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        ?: exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
    val date = raw?.let { runCatching { LocalDate.parse(it.take(10).replace(':', '-')) }.getOrNull() }
    val location = exif?.latLong?.let { "${floor(it[0] * 20)}:${floor(it[1] * 20)}" }
    return ScannedImage(MemoryPhoto(entry.uri.toString(), date), entry.name, location)
}

private suspend fun ContentResolver.imagesInFolder(tree: Uri): List<Entry> {
    val directories = ArrayDeque<String>()
    val visited = mutableSetOf<String>()
    val photos = mutableListOf<Entry>()
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
    directories.add(DocumentsContract.getTreeDocumentId(tree))
    while (directories.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val parent = directories.removeFirst()
        if (!visited.add(parent)) continue
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val cursor = query(children, columns, null, null, null)
            ?: throw IOException("Cannot read the selected folder")
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val typeIndex = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            val name = it.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
            val modified = it.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
            val size = it.getColumnIndex(Document.COLUMN_SIZE)
            while (it.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = it.getString(idIndex)
                val type = it.getString(typeIndex)
                if (type == Document.MIME_TYPE_DIR) {
                    directories.add(id)
                } else if (type?.startsWith("image/") == true) {
                    photos.add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        if (name >= 0) it.getString(name) else null,
                        if (modified >= 0) it.getLong(modified) else 0,
                        if (size >= 0) it.getLong(size) else 0))
                }
            }
        }
    }
    return photos.distinctBy { it.uri }
}

private fun ContentResolver.readFolderName(tree: Uri): String? = runCatching {
    val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    query(folder, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull()
