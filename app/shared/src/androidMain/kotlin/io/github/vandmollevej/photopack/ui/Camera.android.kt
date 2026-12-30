package io.github.vandmollevej.photopack.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

internal actual val cameraHasVideoSwitch: Boolean = false

/**
 * Opens the camera app of the phone and has it write the photo into the app's own folder `camera` (through a FileProvider), so
 * the photo is not put in the gallery. It is written under a name that is not sent, and gets its own name
 * when the camera is done, so that no half file is uploaded. The app asks for no camera permission of its own: the camera app that takes the photo has it.
 */
@Composable
actual fun rememberCameraLauncher(onPhoto: ((path: String) -> Unit)?, onResult: (CameraResult) -> Unit): (video: Boolean) -> Unit {
    val photo by rememberUpdatedState(onPhoto)
    val context = LocalContext.current
    val latest by rememberUpdatedState(onResult)
    var pending by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }
    fun ended(done: Boolean) {
        val file = pending
        pending = null
        // Some camera apps say no for a video that they have written.
        if (file != null && (done || (recording && file.length() > 0))) {
            val handOver = photo
            if (handOver != null && !recording) {
                handOver(file.absolutePath)
                latest(CameraResult.Saved)
                return
            }
            val kept = File(file.parentFile, file.name.removePrefix(PENDING))
            latest(
                when {
                    !file.renameTo(kept) -> CameraResult.Unavailable
                    recording -> CameraResult.VideoSaved
                    else -> CameraResult.Saved
                },
            )
        } else {
            file?.delete()
            latest(CameraResult.Cancelled)
        }
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ended(it) }
    val record = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ended(it) }
    return remember(context, take, record) {
        { video: Boolean ->
            try {
                val folder = File(context.filesDir, "camera").apply { mkdirs() }
                val name = if (video) "video-${System.currentTimeMillis()}.mp4" else "photo-${System.currentTimeMillis()}.jpg"
                val file = File(folder, PENDING + name)
                pending = file
                recording = video
                val target = FileProvider.getUriForFile(context, context.packageName + ".camera", file)
                if (video) record.launch(target) else take.launch(target)
            } catch (e: ActivityNotFoundException) {
                pending = null
                latest(CameraResult.Unavailable) // no camera app
            } catch (e: SecurityException) {
                pending = null
                latest(CameraResult.PermissionDenied)
            } catch (e: Exception) {
                pending = null
                latest(CameraResult.Unavailable)
            }
        }
    }
}

private const val PENDING = "pending-"
