package io.github.vandmollevej.photopack.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

@Composable
actual fun rememberFileSharer(): FileSharer {
    val context = LocalContext.current
    return remember(context) { AndroidFileSharer(context) }
}

private class AndroidFileSharer(private val context: Context) : FileSharer {
    private val folder = File(context.cacheDir, "share")
    private val files = mutableListOf<File>()

    override fun clear() {
        files.clear()
        folder.deleteRecursively()
    }

    override fun add(name: String, bytes: ByteArray): Boolean = runCatching {
        // A folder for each file, so that two photos with the same name both get through.
        val own = File(folder, files.size.toString()).apply { mkdirs() }
        files.add(File(own, name).apply { writeBytes(bytes) })
    }.isSuccess

    override fun open(): Boolean = runCatching {
        val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(context, context.packageName + ".camera", it) })
        val types = files.map { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.extension.lowercase()) ?: "*/*" }.distinct()
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
        send.type = types.singleOrNull() ?: if (types.all { it.startsWith("image/") }) "image/*" else "*/*"
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0]) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        // The clip data is what gives the chosen app, and the preview of the dialog, the right to read the files.
        val clip = ClipData.newUri(context.contentResolver, "PhotoPack", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null))
    }.isSuccess
}
