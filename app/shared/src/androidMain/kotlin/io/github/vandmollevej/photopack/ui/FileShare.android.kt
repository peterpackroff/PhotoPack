package io.github.vandmollevej.photopack.ui

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

@Composable
actual fun rememberMediaSaver(): MediaSaver {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        waiting?.complete(it)
        waiting = null
    }
    return remember(context) {
        AndroidMediaSaver(context) {
            val answer = CompletableDeferred<Boolean>()
            waiting = answer
            ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            answer.await()
        }
    }
}

private class AndroidMediaSaver(private val context: Context, private val askToWrite: suspend () -> Boolean) : MediaSaver {
    // Android 10 and newer let an app add its own files without asking.
    override suspend fun allowed(): Boolean = Build.VERSION.SDK_INT >= 29 ||
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
        askToWrite()

    override suspend fun save(name: String, bytes: ByteArray, isVideo: Boolean, live: Pair<String, ByteArray>?): List<String>? {
        val first = add(name, bytes, isVideo) ?: return null
        if (live == null) return listOf(first)
        val second = add(live.first, live.second, true) ?: return null
        return listOf(first, second)
    }

    private suspend fun add(name: String, bytes: ByteArray, isVideo: Boolean): String? = withContext(Dispatchers.IO) {
        runCatching {
            val extension = name.substringAfterLast('.', "").lowercase()
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?: if (isVideo) "video/quicktime" else "image/" + extension.ifEmpty { "jpeg" }
            val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, type)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PhotoPack")
                values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PhotoPack")
                folder.mkdirs()
                var file = File(folder, name)
                var number = 1
                while (file.exists()) file = File(folder, name.substringBeforeLast('.') + " (" + number++ + ")." + extension)
                @Suppress("DEPRECATION")
                values.put(MediaStore.MediaColumns.DATA, file.absolutePath)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: return@runCatching null
            try {
                resolver.openOutputStream(uri)!!.use { it.write(bytes) }
                if (Build.VERSION.SDK_INT >= 29) {
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                }
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            (if (isVideo) "v:" else "i:") + ContentUris.parseId(uri)
        }.getOrNull()
    }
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
