package com.example.memorycalendar

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val Context.memoryPreferences by preferencesDataStore("memories")

@androidx.compose.runtime.Immutable
internal data class MemoryPhoto(
    val source: String,
    val date: LocalDate? = null,
    val title: String = "",
    val story: String = "",
    val place: String = "",
    val illustration: Int? = null,
    val sticker: String = "",
    val calendarDate: LocalDate? = null,
    val artworkPath: String = "",
    val addedAt: Long = 0L,
    val generatedCover: Boolean = false,
) {
    val artworkKey: String get() = if (artworkPath.isBlank()) source else artworkPath
    val displayTitle: String get() = title.ifBlank { "这一刻的回忆" }
}

internal val welcomePhotos = listOf(
    MemoryPhoto("welcome-1", LocalDate.of(2025, 12, 12), "藏在绿意里的我们",
        "走到树荫下，停一停，就有了这张合照。", "植物园", R.drawable.welcome_1, "🌿"),
    MemoryPhoto("welcome-2", LocalDate.of(2025, 12, 13), "刚好看向镜头",
        "没有特意准备，只是抬头笑了一下。", "家里", R.drawable.welcome_2, "🏡"),
    MemoryPhoto("welcome-3", LocalDate.of(2025, 12, 14), "花园里的那一天",
        "风轻轻掀起头纱，我们在树影里笑了好久。", "热带花园", R.drawable.welcome_3, "🌴"),
    MemoryPhoto("welcome-4", LocalDate.of(2025, 12, 15), "把海装进口袋",
        "站在山坡上，那天的海蓝得舍不得走。", "海边山崖", R.drawable.welcome_4, "🏝️"),
    MemoryPhoto("welcome-5", LocalDate.of(2025, 12, 16), "抱着花走向你",
        "阳光穿过树梢，刚好落在手捧花上。", "花园小径", R.drawable.welcome_5, "🌼"),
)

internal data class BackgroundPreference(val automatic: Boolean = true, val manual: Int = 80)

internal data class MemorySettings(
    val photos: List<MemoryPhoto> = emptyList(),
    val selection: AlbumSelection = AlbumSelection.Files(emptyList()),
    val month: String = "",
    val tornPaper: Boolean = false,
    val background: BackgroundPreference = BackgroundPreference(),
    val readFailed: Boolean = false,
    val batch: BatchPlan? = null,
    val geminiReady: Boolean = false,
    val showOriginal: Boolean = false,
    val memoryAlbum: Boolean = false,
)

internal data class ImportResult(val accepted: Int, val skipped: Int)

internal sealed interface AlbumSelection {
    data class Folder(val uri: Uri) : AlbumSelection
    data class Files(val uris: List<Uri>) : AlbumSelection
}

internal data class AlbumScan(
    val selection: AlbumSelection,
    val images: List<ScannedImage>,
    val unreadable: Int,
    val folderName: String? = null,
) {
    val photos = images.map { it.photo }
    val months: List<YearMonth> = photos.mapNotNull { it.date?.let(YearMonth::from) }.distinct().sortedDescending()

    fun forMonth(month: YearMonth?): List<MemoryPhoto> =
        if (month == null) photos else photos.filter { it.date?.let(YearMonth::from) == month }
}

internal class MemoryStore(private val context: Context) {
    private val store = context.applicationContext.memoryPreferences
    private val resolver = context.applicationContext.contentResolver
    private val importLock = albumMutationLock

    private object Keys {
        val photos = stringPreferencesKey("photos")
        val folder = stringPreferencesKey("photo_folder")
        val files = stringPreferencesKey("photo_files")
        val month = stringPreferencesKey("month")
        val torn = booleanPreferencesKey("torn_paper")
        val automatic = booleanPreferencesKey("automatic_background")
        val transparency = intPreferencesKey("manual_transparency")
        val batch = stringPreferencesKey("generation_batch")
        val encryptedKey = stringPreferencesKey("gemini_encrypted_key")
        val showOriginal = booleanPreferencesKey("show_original")
        val memoryAlbum = booleanPreferencesKey("memory_album")
        fun reserved(month: YearMonth) = intPreferencesKey("batch_budget_$month")
    }

    val generationUsage = store.data.map { values ->
        val month = YearMonth.now()
        GenerationUsage(values[Keys.reserved(month)] ?: 0, values[tokenTotalKey(month)])
    }

    suspend fun recordUsage(job: String, counter: BatchTokenCounter) {
        val total = counter.total ?: return
        store.edit { it.recordBatchTokens(YearMonth.now(), job, total) }
    }

    val settings = store.data.map { preferences ->
        val photos = decodePhotos(preferences[Keys.photos]).sortedByDescending { it.addedAt }
        val month = preferences[Keys.month].orEmpty()
        MemorySettings(
            photos = photos,
            selection = preferences[Keys.folder]?.let { AlbumSelection.Folder(Uri.parse(it)) }
                ?: AlbumSelection.Files(decodeFiles(preferences[Keys.files]) ?: photos.map { Uri.parse(it.source) }),
            month = month,
            batch = decodeBatch(preferences[Keys.batch]),
            geminiReady = true, // 已内置默认密钥，无需再让用户填写
            showOriginal = preferences[Keys.showOriginal] ?: false,
            memoryAlbum = preferences[Keys.memoryAlbum] ?: false,
            tornPaper = preferences[Keys.torn] ?: false,
            background = BackgroundPreference(
                automatic = preferences[Keys.automatic] ?: true,
                manual = (preferences[Keys.transparency] ?: 80).coerceIn(0, 100),
            ),
        )
    }.flowOn(Dispatchers.Default).catch { error ->
        if (error is IOException) emit(MemorySettings(readFailed = true)) else throw error
    }

    suspend fun setPaper(torn: Boolean) {
        store.edit { it[Keys.torn] = torn }
    }

    suspend fun setBackground(preference: BackgroundPreference) {
        store.edit {
            it[Keys.automatic] = preference.automatic
            it[Keys.transparency] = preference.manual.coerceIn(0, 100)
        }
    }

    suspend fun setMemoryAlbum(value: Boolean) {
        store.edit { it[Keys.memoryAlbum] = value }
    }

    suspend fun setShowOriginal(value: Boolean) {
        store.edit { it[Keys.showOriginal] = value }
    }

    suspend fun removeMemories(sources: Set<String>) {
        if (sources.isEmpty()) return
        store.edit { preferences ->
            val photos = decodePhotos(preferences[Keys.photos])
            val kept = photos.filterNot { it.source in sources }
            if (kept.size != photos.size) preferences[Keys.photos] = encodePhotos(kept)
        }
    }

    suspend fun updateDetails(photo: MemoryPhoto) {
        store.edit { preferences ->
            val photos = decodePhotos(preferences[Keys.photos])
            preferences[Keys.photos] = encodePhotos(if (photos.none { it.source == photo.source }) photos + photo
                else photos.map { if (it.source == photo.source) photo else it })
        }
    }

    suspend fun configure(scan: AlbumScan, month: YearMonth?): ImportResult = importLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            val candidates = scan.forMonth(month)
            if (candidates.isEmpty()) return@withContext ImportResult(0, scan.unreadable)
            val alreadyGranted = resolver.persistedUriPermissions.map { it.uri }.toSet()
            val newlyGranted = mutableListOf<Uri>()
            val folder = (scan.selection as? AlbumSelection.Folder)?.uri
            val grants = folder?.let(::listOf) ?: scan.photos.map { Uri.parse(it.source) }
            var saved = false
            try {
                val retained = grants.filter { uri ->
                    if (uri in alreadyGranted) return@filter true
                    try {
                        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        newlyGranted += uri
                        true
                    } catch (_: SecurityException) {
                        false
                    }
                }
                val retainedSources = retained.map(Uri::toString).toSet()
                val selected = candidates.filter { photo ->
                    if (folder != null) folder in retained else photo.source in retainedSources
                }
                if (selected.isEmpty()) {
                    newlyGranted.forEach(::release)
                    return@withContext ImportResult(0, scan.unreadable + candidates.size)
                }
                store.edit { preferences ->
                    val existing = decodePhotos(preferences[Keys.photos])
                    val merged = mergeImportedPhotos(existing, selected)
                    preferences[Keys.photos] = encodePhotos(merged)
                    preferences[Keys.month] = month?.toString().orEmpty()
                    if (folder != null) {
                        preferences[Keys.folder] = folder.toString()
                        preferences.remove(Keys.files)
                    } else {
                        preferences.remove(Keys.folder)
                        preferences[Keys.files] = JSONArray(retained.map(Uri::toString)).toString()
                    }
                }
                saved = true
                val active = store.data.first()
                val pending = decodeBatch(active[Keys.batch])
                val needed = decodePhotos(active[Keys.photos]).map {
                    Uri.parse(persistedGrantForSource(it.source))
                }.toSet() + pending?.album?.grantedUris().orEmpty().toSet()
                (alreadyGranted + newlyGranted - needed).forEach(::release)
                ImportResult(selected.size, scan.unreadable + candidates.size - selected.size)
            } catch (error: Exception) {
                if (!saved) newlyGranted.forEach(::release)
                throw error
            }
        }
    }

    suspend fun saveGeminiKey(key: String) {
        val encrypted = withContext(Dispatchers.IO) { GeminiKeyVault.encrypt(key.trim()) }
        store.edit { it[Keys.encryptedKey] = encrypted }
    }

    suspend fun geminiKey(): String? = withContext(Dispatchers.IO) {
        store.data.first()[Keys.encryptedKey]?.let(GeminiKeyVault::decrypt) ?: DEFAULT_GEMINI_KEY
    }

    suspend fun startBatch(photos: List<MemoryPhoto>): BatchPlan = importLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            val cards = generationCards(photos)
            val month = YearMonth.from(cards.first().captured)
            // MediaStore URIs use the runtime permission, not persistable SAF grants.
            val plan = BatchPlan(java.util.UUID.randomUUID().toString(),
                AlbumSelection.Files(cards.map { Uri.parse(it.source) }), month, month, cards)
            store.edit { values ->
                check(values[Keys.batch] == null) { "已有批量任务，请先处理结果。" }
                val used = values[Keys.reserved(YearMonth.now())] ?: 0
                check(used + cards.size * BATCH_BUDGET_PER_IMAGE <= MONTHLY_IMAGE_BUDGET) { "本月批量生图预算已满。" }
                values[Keys.batch] = encodeBatch(plan)
            }
            enqueueBatch(context, plan.id)
            plan
        }
    }

    suspend fun currentBatch() = decodeBatch(store.data.first()[Keys.batch])

    suspend fun updateBatch(id: String, change: (BatchPlan) -> BatchPlan) {
        store.edit {
            val plan = decodeBatch(it[Keys.batch])
            if (plan?.id == id) it[Keys.batch] = encodeBatch(change(plan))
        }
    }

    suspend fun reserveSubmission(id: String): Boolean {
        var reserved = false
        store.edit { values ->
            val plan = decodeBatch(values[Keys.batch])
            if (plan?.id != id || plan.phase != BatchPhase.PREPARING) return@edit
            if (plan.reserved) {
                values[Keys.batch] = encodeBatch(plan.copy(phase = BatchPhase.SUBMITTING, message = ""))
                reserved = true
                return@edit
            }
            val bucket = Keys.reserved(YearMonth.now())
            val next = (values[bucket] ?: 0) + plan.cards.size * BATCH_BUDGET_PER_IMAGE
            if (next > MONTHLY_IMAGE_BUDGET) {
                values[Keys.batch] = encodeBatch(plan.copy(phase = BatchPhase.FAILED,
                    message = "本月批量生图预算已满，未提交给 Google。"))
                return@edit
            }
            values[bucket] = next
            values[Keys.batch] = encodeBatch(plan.copy(phase = BatchPhase.SUBMITTING, reserved = true, message = ""))
            reserved = true
        }
        return reserved
    }

    suspend fun reserveStoryPosterBudget(): Boolean {
        var allowed = false
        store.edit { values ->
            val bucket = Keys.reserved(YearMonth.now())
            val next = (values[bucket] ?: 0) + STORY_POSTER_BUDGET_MILLS
            if (next <= MONTHLY_IMAGE_BUDGET) {
                values[bucket] = next
                allowed = true
            }
        }
        return allowed
    }

    suspend fun finishBatch(id: String, useAlbum: Boolean) = importLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            var keepFiles: Set<String>? = null
            var dropped: BatchPlan? = null
            store.edit { values ->
                val plan = decodeBatch(values[Keys.batch])
                if (plan?.id != id || plan.phase !in setOf(BatchPhase.READY, BatchPhase.FAILED)) return@edit
                if (useAlbum) {
                    if (plan.phase != BatchPhase.READY) return@edit
                    val merged = mergeBatchPhotos(decodePhotos(values[Keys.photos]), plan.cards)
                    values[Keys.photos] = encodePhotos(merged)
                    values[Keys.month] = plan.sourceMonth.toString()
                    when (val album = plan.album) {
                        is AlbumSelection.Folder -> {
                            values[Keys.folder] = album.uri.toString()
                            values.remove(Keys.files)
                        }
                        is AlbumSelection.Files -> {
                            values.remove(Keys.folder)
                            values[Keys.files] = JSONArray(album.uris.map(Uri::toString)).toString()
                        }
                    }
                    keepFiles = merged.mapNotNull { it.artworkPath.takeIf(String::isNotBlank) }.toSet()
                } else {
                    dropped = plan
                }
                values.remove(Keys.batch)
            }
            val active = store.data.first()
            val activeGrants = decodePhotos(active[Keys.photos])
                .map { Uri.parse(persistedGrantForSource(it.source)) }.toSet() +
                decodeBatch(active[Keys.batch])?.album?.grantedUris().orEmpty().toSet()
            if (dropped != null || keepFiles != null) {
                resolver.persistedUriPermissions.map { it.uri }.filterNot(activeGrants::contains).forEach(::release)
                val output = java.io.File(context.filesDir, "batch-art")
                if (keepFiles != null) {
                    output.listFiles()?.filter { file ->
                        file.isDirectory && keepFiles?.none { it.startsWith(file.absolutePath + "/") } == true
                    }?.forEach { it.deleteRecursively() }
                } else {
                    java.io.File(output, id).deleteRecursively()
                }
            }
        }
    }

    private fun release(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // The provider can revoke the grant independently.
        }
    }
}

private fun decodeFiles(value: String?): List<Uri>? {
    if (value == null) return null
    return runCatching {
        val array = JSONArray(value)
        List(array.length()) { Uri.parse(array.getString(it)) }
    }.getOrNull()
}

private fun decodePhotos(value: String?): List<MemoryPhoto> {
    val array = try {
        JSONArray(value ?: "[]")
    } catch (_: org.json.JSONException) {
        return emptyList()
    }
    return List(array.length()) { array.optJSONObject(it) }.mapNotNull { photo ->
        val source = photo?.optString("source").orEmpty()
        if (photo == null || source.isBlank()) return@mapNotNull null
        MemoryPhoto(
            source = source,
            date = photo.optString("date").takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            title = photo.optString("title"),
            story = photo.optString("story"),
            place = photo.optString("place"),
            calendarDate = photo.optString("calendarDate").takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            artworkPath = photo.optString("artworkPath"),
            addedAt = photo.optLong("addedAt"),
        )
    }
}

private fun encodePhotos(photos: List<MemoryPhoto>): String = JSONArray().apply {
    photos.forEach { photo ->
        put(JSONObject().apply {
            put("source", photo.source)
            photo.date?.let { put("date", it.toString()) }
            put("title", photo.title)
            put("place", photo.place)
            put("story", photo.story)
            photo.calendarDate?.let { put("calendarDate", it.toString()) }
            put("artworkPath", photo.artworkPath)
            put("addedAt", photo.addedAt)
        })
    }
}.toString()

private val albumMutationLock = Mutex()

private fun AlbumSelection.grantedUris(): List<Uri> = when (this) {
    is AlbumSelection.Folder -> listOf(uri)
    is AlbumSelection.Files -> uris
}
