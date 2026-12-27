package com.example.memorycalendar

import android.app.Activity
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri

internal val PhotoSourceSetSaver = Saver<Set<String>, ByteArray>(
    save = { encodePhotoSelection(it) }, restore = { runCatching { decodePhotoSelection(it) }.getOrNull() },
)

internal data class AlbumTrashResult(val trashed: Set<String>, val complete: Boolean, val error: String? = null)

/** Only system-confirmed batches are reported as removed. No direct ContentResolver.delete. */
@Composable
internal fun AlbumTrashRequest(sources: Set<String>, onResult: (AlbumTrashResult) -> Unit) {
    val context = LocalContext.current
    val batches = remember(sources) { sources.sorted().chunked(1000) }
    var step by rememberSaveable { mutableIntStateOf(0) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    var trashed by rememberSaveable(stateSaver = PhotoSourceSetSaver) { mutableStateOf(emptySet<String>()) }
    val result by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        waiting = false
        if (it.resultCode == Activity.RESULT_OK) {
            trashed = trashed + batches[step]
            if (step + 1 < batches.size) step++
            else result(AlbumTrashResult(trashed, true))
        } else result(AlbumTrashResult(trashed, false))
    }
    LaunchedEffect(step) {
        if (waiting) return@LaunchedEffect
        try {
            val uris = batches[step].map { it.toUri() }
            require(uris.all { it.scheme == "content" && it.authority == MediaStore.AUTHORITY && it.lastPathSegment?.toLongOrNull() != null })
            val request = MediaStore.createTrashRequest(context.contentResolver, uris, true)
            waiting = true
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } catch (failure: Exception) {
            waiting = false
            result(AlbumTrashResult(trashed, false, "无法打开系统回收站确认，请重新选择后重试"))
        }
    }
}
