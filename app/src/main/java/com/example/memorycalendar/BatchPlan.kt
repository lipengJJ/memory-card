package com.example.memorycalendar

import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.time.LocalDate
import java.time.YearMonth
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal enum class BatchPhase { PREPARING, SUBMITTING, WAITING, READY, FAILED }

internal data class BatchCard(
    val source: String,
    val captured: LocalDate,
    val day: LocalDate,
    val art: String = "",
    val story: String = "",
)

internal data class BatchPlan(
    val id: String,
    val album: AlbumSelection,
    val sourceMonth: YearMonth,
    val displayMonth: YearMonth,
    val cards: List<BatchCard>,
    val phase: BatchPhase = BatchPhase.PREPARING,
    val inputFile: String = "",
    val remoteJob: String = "",
    val message: String = "",
    val reserved: Boolean = false,
    val total: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val remoteState: String = "",
    val createdAtMillis: Long = 0L,
) {
    val label get() = "memory-calendar-$id"
}

internal fun encodeBatch(plan: BatchPlan): String = JSONObject()
    .put("id", plan.id)
    .put("sourceMonth", plan.sourceMonth.toString())
    .put("displayMonth", plan.displayMonth.toString())
    .put("phase", plan.phase.name)
    .put("inputFile", plan.inputFile)
    .put("remoteJob", plan.remoteJob)
    .put("message", plan.message)
    .put("reserved", plan.reserved)
    .put("total", plan.total)
    .put("succeeded", plan.succeeded)
    .put("failed", plan.failed)
    .put("remoteState", plan.remoteState)
    .put("createdAtMillis", plan.createdAtMillis)
    .apply {
        when (val album = plan.album) {
            is AlbumSelection.Folder -> put("folder", album.uri.toString())
            is AlbumSelection.Files -> put("files", JSONArray(album.uris.map(Uri::toString)))
        }
    }
    .put("cards", JSONArray(plan.cards.map { card ->
        JSONObject().put("source", card.source).put("captured", card.captured.toString())
            .put("day", card.day.toString()).put("art", card.art).put("story", card.story)
    })).toString()

internal fun decodeBatch(encoded: String?): BatchPlan? = encoded?.let {
    val data = JSONObject(it)
    val cards = data.getJSONArray("cards")
    val files = data.optJSONArray("files")
    val folder = data.optString("folder")
    BatchPlan(
        id = data.getString("id"),
        album = if (folder.isNotBlank()) AlbumSelection.Folder(Uri.parse(folder))
            else AlbumSelection.Files(List(files?.length() ?: 0) { i -> Uri.parse(files!!.getString(i)) }),
        sourceMonth = YearMonth.parse(data.getString("sourceMonth")),
        displayMonth = YearMonth.parse(data.getString("displayMonth")),
        cards = List(cards.length()) { index ->
            val card = cards.getJSONObject(index)
            BatchCard(card.getString("source"), LocalDate.parse(card.getString("captured")),
                LocalDate.parse(card.getString("day")), card.optString("art"), card.optString("story"))
        },
        phase = BatchPhase.valueOf(data.getString("phase")),
        inputFile = data.optString("inputFile"),
        remoteJob = data.optString("remoteJob"),
        message = data.optString("message"),
        reserved = data.optBoolean("reserved"),
        total = data.optInt("total"),
        succeeded = data.optInt("succeeded"),
        failed = data.optInt("failed"),
        remoteState = data.optString("remoteState"),
        createdAtMillis = data.optLong("createdAtMillis"),
    )
}

internal object GeminiKeyVault {
    private const val alias = "memory-calendar-gemini-api"
    private const val algorithm = "AES/GCM/NoPadding"

    @Synchronized
    fun encrypt(value: String): String {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return listOf(cipher.iv, body).joinToString(".") { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    fun decrypt(value: String): String {
        val (iv, body) = value.split(".", limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.DECRYPT_MODE, keyStore.getKey(alias, null), GCMParameterSpec(128, iv))
        return cipher.doFinal(body).toString(Charsets.UTF_8)
    }
}
