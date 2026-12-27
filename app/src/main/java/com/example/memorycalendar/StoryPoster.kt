package com.example.memorycalendar

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal const val STORY_POSTER_ASPECT = "9:16"
internal const val STORY_POSTER_SIZE = "2K"
internal const val STORY_POSTER_MAX_IMAGES = 5
internal const val STORY_POSTER_BUDGET_MILLS = 35

internal fun storyPosterPrompt(count: Int): String {
    require(count in 1..STORY_POSTER_MAX_IMAGES)
    val subject = if (count == 1) "这张照片" else "这 $count 张同一组回忆照片"
    val mapping = if (count == 1) "" else "图1是主图，图2–图$count 是同一组回忆的补充。"
    return """
        请把$subject 融合成一张“Q 版组合壁纸”。$mapping
        规则：
        - 不是拼贴、不是分格、不是多张照片并排；要画成一个连贯完整的场景。
        - 同一人物出现在多张图里时，合并成同一个角色，只出现一次；保留脸型、发型、眼镜、衣服的颜色、图案和款式、帽子和随身物品。不要更改衣服颜色，也不要添加原照片里没有的人。
        - 人物较多时保留主角和最重要的同行者，主要人物尽量不超过 4 位；最终画面里人物数量不要超过原照片中最多的一张。
        - 如果所有照片里都没有人物，就只画风景、建筑或物体，不要凭空添加人物。
        - 提取每张图里最有代表性的环境、地标、道具和光线，组合进同一个时刻；不要把白天、黄昏、夜景的光线混在一起。
        - 统一风格：温暖可爱的 Q 版插画，大头小身、柔和线条、细腻手绘质感。
        - 9:16 竖版手机壁纸；主体放在画面中下部，上方留出天空和时钟/图标安全区。
        - 不要任何文字、日期、数字、橙色日期戳、logo、水印、气泡、字幕；衣服和指示牌上的小字可以省略。
    """.trimIndent()
}

/** One Batch API JSONL request: five reference photos -> one 9:16 2K poster. */
internal fun storyPosterBatchRequestLine(key: String, jpegs: List<ByteArray>): String {
    require(jpegs.size in 1..STORY_POSTER_MAX_IMAGES)
    val parts = JSONArray().put(JSONObject().put("text", storyPosterPrompt(jpegs.size)))
    for (jpeg in jpegs) {
        parts.put(JSONObject().put("inlineData", JSONObject()
            .put("mimeType", "image/jpeg")
            .put("data", Base64.getEncoder().encodeToString(jpeg))))
    }
    val generationConfig = JSONObject()
        .put("responseModalities", JSONArray(listOf("TEXT", "IMAGE")))
        .put("imageConfig", JSONObject().put("aspectRatio", STORY_POSTER_ASPECT).put("imageSize", STORY_POSTER_SIZE))
    return JSONObject().put("key", key).put("request", JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        .put("generationConfig", generationConfig)).toString()
}

internal fun encodeStoryPosterPhotos(context: Context, story: MemoryStory, maxSide: Int = 1536): List<ByteArray> =
    story.photos.take(STORY_POSTER_MAX_IMAGES).map { photo ->
        val file = File(photo.file).takeIf { it.isFile }
        val bitmap = decodePhoto(context, file?.let { Uri.fromFile(it) } ?: Uri.parse(photo.source), maxSide)
        try {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)) throw IOException("照片压缩失败")
            output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

/** Persist a completed Batch poster and attach it to its story. Caller must run on an IO thread. */
internal fun saveStoryPosterBytes(context: Context, storyId: String, bytes: ByteArray): MemoryStory {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Google 返回的插画无法读取")
    val files = StoryFiles(File(context.filesDir, "stories"))
    val dir = File(files.directory(storyId), "art").apply { mkdirs() }
    val target = File(dir, "story-q.png")
    val temp = File(dir, ".poster-${java.util.UUID.randomUUID()}.tmp")
    try {
        temp.writeBytes(bytes)
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
    return StoryStore(context).use { it.setPoster(storyId, target.absolutePath) }
        ?: throw IllegalStateException("故事不存在或已被移除")
}

internal fun saveStoryPosterToGallery(context: Context, posterPath: String, baseName: String): String {
    val bytes = File(posterPath).takeIf { it.isFile }?.readBytes()
        ?: throw IOException("壁纸文件不存在")
    val png = bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    val extension = if (png) "png" else "jpg"
    val mime = if (png) "image/png" else "image/jpeg"
    val resolver = context.contentResolver
    val name = "$baseName.$extension"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/记忆日签")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("无法创建相册文件")
    try {
        resolver.openOutputStream(uri)?.use { stream -> stream.write(bytes) }
            ?: throw IOException("无法写入相册")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return name
    } catch (error: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}
