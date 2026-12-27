package com.example.memorycalendar

import java.io.File
import java.io.IOException
import java.io.Reader
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

internal const val BATCH_MODEL = "gemini-nano-banana-3"
internal const val BATCH_BUDGET_PER_IMAGE = 35 // local 2K reservation shared with story posters

// 自用默认密钥。注意：写在代码里会被打进 APK，任何拿到安装包的人都可能提取；
// 若要把仓库推送到公开远端，请先删除或替换这一行。
internal const val DEFAULT_GEMINI_KEY = BuildConfig.GEMINI_API_KEY

internal class GoogleBatchHttpError(val status: Int) : IOException("Google Batch HTTP $status") {
    val retryable get() = status == 408 || status == 429 || status >= 500
}

internal data class GoogleBatchStatus(
    val state: String,
    val resultFile: String?,
    val total: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val pending: Int = 0,
    val createdAtMillis: Long? = null,
)

internal fun isBatchSuccess(state: String): Boolean = state in setOf(
    "BATCH_STATE_SUCCEEDED", "BATCH_STATE_PARTIALLY_SUCCEEDED",
    "JOB_STATE_SUCCEEDED", "JOB_STATE_PARTIALLY_SUCCEEDED",
)

internal fun isBatchFailure(state: String): Boolean = state in setOf(
    "BATCH_STATE_FAILED", "BATCH_STATE_CANCELLED", "BATCH_STATE_EXPIRED",
    "JOB_STATE_FAILED", "JOB_STATE_CANCELLED", "JOB_STATE_EXPIRED",
)
internal data class GoogleBatchImage(val key: String, val imageData: String, val story: String)

internal class GeminiBatchClient(
    private val key: String,
    private val base: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl(),
    private val http: OkHttpClient = client,
) {
    private val json = "application/json".toMediaType()

    fun upload(file: File, name: String): String {
        val start = request("upload/v1beta/files")
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Type", "application/jsonl")
            .header("X-Goog-Upload-Header-Content-Length", file.length().toString())
            .post(JSONObject().put("file", JSONObject().put("display_name", name)).toString().toRequestBody(json))
            .build()
        val url = execute(start) { response ->
            response.header("X-Goog-Upload-URL")?.toHttpUrlOrNull()
        } ?: throw IOException("Google 未返回上传地址")
        if (url.scheme != base.scheme || url.host != base.host || url.port != base.port) {
            throw IOException("Google 返回了不受支持的上传地址")
        }
        val finish = Request.Builder().url(url)
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .post(file.asRequestBody("application/jsonl".toMediaType()))
            .build()
        return execute(finish) { response ->
            requireResource(readJson(response).optJSONObject("file")?.optString("name").orEmpty(), "files")
        }
    }

    fun submit(inputFile: String, name: String): String {
        val payload = JSONObject().put("batch", JSONObject()
            .put("display_name", name)
            .put("input_config", JSONObject().put("file_name", requireResource(inputFile, "files"))))
        return execute(request("v1beta/models/$BATCH_MODEL:batchGenerateContent")
            .post(payload.toString().toRequestBody(json)).build()) { response ->
            requireResource(readJson(response).optString("name"), "batches")
        }
    }

    fun findJob(name: String): String? {
        val listing = execute(request("v1beta/batches?pageSize=50").build(), ::readJson)
        val jobs = listing.optJSONArray("operations") ?: listing.optJSONArray("batches") ?: return null
        repeat(jobs.length()) { index ->
            val job = jobs.optJSONObject(index) ?: return@repeat
            val metadata = job.optJSONObject("metadata") ?: job
            if (metadata.optString("displayName") == name || metadata.optString("display_name") == name) {
                return requireResource(job.optString("name"), "batches")
            }
        }
        return null
    }

    fun status(job: String): GoogleBatchStatus =
        execute(request("v1beta/${requireResource(job, "batches")}").build()) { response ->
            val result = readJson(response)
            val metadata = result.optJSONObject("metadata")
            val payload = result.optJSONObject("response")
            val destination = result.optJSONObject("dest") ?: payload?.optJSONObject("dest")
            val output = metadata?.optJSONObject("output")
            val file = listOfNotNull(
                payload?.optString("responsesFile"),
                output?.optString("responsesFile"),
                destination?.optString("fileName"),
            )
                .firstOrNull(String::isNotBlank)
            val state = metadata?.optString("state").orEmpty().ifBlank { result.optString("state") }
                .ifBlank {
                    when {
                        result.has("error") -> "JOB_STATE_FAILED"
                        result.optBoolean("done") && file != null -> "JOB_STATE_SUCCEEDED"
                        else -> "JOB_STATE_PENDING"
                    }
                }
            val stats = metadata?.optJSONObject("batchStats")
            GoogleBatchStatus(
                state = state,
                resultFile = file,
                total = stats.count("requestCount"),
                succeeded = stats.count("successfulRequestCount"),
                failed = stats.count("failedRequestCount"),
                pending = stats.count("pendingRequestCount"),
                createdAtMillis = metadata?.timeMillis("createTime"),
            )
        }

    fun download(file: String, consume: (Reader) -> Unit) {
        val path = "download/v1beta/${requireResource(file, "files")}:download?alt=media"
        execute(request(path).build()) { response ->
            val body = response.body ?: throw IOException("Google 未返回批量结果")
            body.charStream().use(consume)
        }
    }

    fun removeFile(file: String) {
        execute(request("v1beta/${requireResource(file, "files")}").delete().build()) { }
    }

    private fun request(path: String) = Request.Builder()
        .url(requireNotNull(base.resolve(path))).header("x-goog-api-key", key)

    private fun <T> execute(request: Request, body: (Response) -> T): T =
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw GoogleBatchHttpError(response.code)
            body(response)
        }

    private fun readJson(response: Response): JSONObject {
        try {
            return JSONObject(response.body?.string().orEmpty())
        } catch (_: org.json.JSONException) {
            throw IOException("Google 返回的数据格式不正确")
        }
    }

    private fun requireResource(value: String, type: String): String {
        if (!value.matches(Regex("$type/[A-Za-z0-9_-]+"))) throw IOException("Google 返回的任务或文件编号无效")
        return value
    }

    private companion object {
        val client = OkHttpClient.Builder()
            .callTimeout(120, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(100, TimeUnit.SECONDS)
            .writeTimeout(100, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

private fun JSONObject?.count(name: String): Int =
    this?.optString(name)?.toLongOrNull()?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0

private fun JSONObject.timeMillis(name: String): Long? =
    optString(name).takeIf(String::isNotBlank)
        ?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }

internal fun batchRequestLine(key: String, jpeg: String): String {
    val prompt = "把这张照片画成温暖可爱的 Q 版插画，大头小身、柔和线条。保留原人物数量及每个人的脸型、发型、眼镜、衣服和姿势，" +
        "保留场景和主要物体。没有人时不要添加人物，不要添加文字。附一句不超过 45 字的简体中文回忆小句，" +
        "只写从照片中能看出的内容，不要猜具体地点、时间或人物关系。不要为小句加标题。"
    val parts = JSONArray()
        .put(JSONObject().put("text", prompt))
        .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", jpeg)))
    val generationConfig = JSONObject()
        .put("responseModalities", JSONArray(listOf("TEXT", "IMAGE")))
        .put("imageConfig", JSONObject().put("aspectRatio", "3:4").put("imageSize", "2K"))
        .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))
    return JSONObject().put("key", key).put("request", JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        .put("generationConfig", generationConfig)).toString()
}

internal fun decodeBatchImage(row: String, counter: BatchTokenCounter? = null): GoogleBatchImage? {
    val envelope = JSONObject(row)
    counter?.accept(envelope)
    val key = envelope.optString("key")
    val candidates = envelope.optJSONObject("response")?.optJSONArray("candidates") ?: return null
    for (index in 0 until candidates.length()) {
        val parts = candidates.optJSONObject(index)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
        var image = ""
        val story = StringBuilder()
        for (partIndex in 0 until parts.length()) {
            val part = parts.optJSONObject(partIndex) ?: continue
            if (part.optBoolean("thought")) continue
            val data = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
            if (image.isBlank() && data != null) {
                val type = data.optString("mimeType", data.optString("mime_type"))
                if (type in listOf("image/png", "image/jpeg", "image/webp")) image = data.optString("data")
            }
            story.append(part.optString("text"))
        }
        if (key.isNotBlank() && image.isNotBlank()) {
            return GoogleBatchImage(key, image, story.toString().trim().take(180))
        }
    }
    return null
}
