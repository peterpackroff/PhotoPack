package io.github.vandmollevej.photopack.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

@Composable
actual fun rememberImageCopier(): (ByteArray) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { bytes ->
            runCatching {
                val folder = File(context.cacheDir, "copy").apply { mkdirs() }
                val file = File(folder, "copied.jpg").apply { writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".camera", file)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "PhotoPack", uri))
            }.isSuccess
        }
    }
}
