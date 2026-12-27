package com.example.memorycalendar

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.unit.IntSize

/** A fast placeholder followed by a crop decoded to the actual display pixels. */
@Composable
internal fun photoPreviewBitmap(photo: MemoryPhoto, artwork: ArtworkLoader, original: Boolean, size: IntSize,
    highQuality: Boolean = true): State<Bitmap?> =
    produceState<Bitmap?>(null, photo.artworkKey, artwork, original, size, highQuality) {
        if (size.width <= 0 || size.height <= 0) return@produceState
        val cached = artwork.cachedPreview(photo, original, size.width, size.height)
        if (cached != null) { value = cached; return@produceState }
        val thumbnail = artwork.thumbnail(photo, original)
        value = thumbnail
        if (!highQuality) return@produceState
        if (thumbnail != null && !needsSharperPreview(thumbnail.width, thumbnail.height, size.width, size.height)) return@produceState
        artwork.preview(photo, original, size.width, size.height)?.let { value = it }
    }
