package io.github.vandmollevej.photopack.ui

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The photo picker of Android. It needs no permission: only what is chosen can be read. */
@Composable
actual fun rememberPhotoPicker(onPicked: (List<PickedPhoto>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onPicked)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val photos = withContext(Dispatchers.IO) { uris.mapNotNull { copy(context, it) } }
                latest(photos)
            }
        }
    }
    return remember(pick) {
        { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    }
}

@Composable
actual fun rememberImagePicker(onPicked: (path: String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onPicked)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                withContext(Dispatchers.IO) { copy(context, uri) }?.let { latest(it.path) }
            }
        }
    }
    return remember(pick) {
        { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
}

/** A copy of the chosen file in the cache, or null when it cannot be read. */
private fun copy(context: Context, uri: Uri): PickedPhoto? = runCatching {
    var name: String? = null
    var taken: Long? = null
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0) name = cursor.getString(nameColumn)
            val takenColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
            if (takenColumn >= 0 && !cursor.isNull(takenColumn)) taken = cursor.getLong(takenColumn)
        }
    }
    val folder = File(context.cacheDir, "picked").apply { mkdirs() }
    val file = File(folder, UUID.randomUUID().toString())
    context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
    PickedPhoto(file.absolutePath, name ?: file.name, file.length(), taken?.takeIf { it > 0 } ?: System.currentTimeMillis())
}.getOrNull()
