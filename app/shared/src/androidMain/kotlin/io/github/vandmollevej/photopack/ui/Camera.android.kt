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

/**
 * Opens the camera app of the phone and has it write the photo into the app's own folder `camera` (through a FileProvider), so
 * the photo is not put in the gallery. The app asks for no camera permission of its own: the camera app that takes the photo has it.
 */
@Composable
actual fun rememberCameraLauncher(onPhoto: ((path: String) -> Unit)?, onResult: (CameraResult) -> Unit): () -> Unit {
    val photo by rememberUpdatedState(onPhoto)
    val context = LocalContext.current
    val latest by rememberUpdatedState(onResult)
    var pending by remember { mutableStateOf<File?>(null) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = pending
        pending = null
        if (taken) {
            if (file != null) photo?.invoke(file.absolutePath)
            latest(CameraResult.Saved)
        } else {
            file?.delete()
            latest(CameraResult.Cancelled)
        }
    }
    return remember(context, take) {
        {
            try {
                val folder = File(context.filesDir, "camera").apply { mkdirs() }
                val file = File(folder, "photo-${System.currentTimeMillis()}.jpg")
                pending = file
                take.launch(FileProvider.getUriForFile(context, context.packageName + ".camera", file))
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
