package io.github.vandmollevej.photopack.ui

import android.widget.NumberPicker
import androidx.compose.ui.viewinterop.AndroidView
import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import io.github.vandmollevej.photopack.sync.PhotoAccess
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.vandmollevej.photopack.sync.AndroidPhotoLibrary
import io.github.vandmollevej.photopack.sync.PhotoLibrary
import io.github.vandmollevej.photopack.sync.dataFolderOf
import kotlinx.coroutines.CompletableDeferred

@Composable
actual fun rememberPhotoLibrary(): PhotoLibrary {
    val context = LocalContext.current.applicationContext
    val library = remember(context) { AndroidPhotoLibrary(context) }
    var waiting by remember { mutableStateOf<CompletableDeferred<Boolean?>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        waiting?.complete(result.resultCode == Activity.RESULT_OK)
        waiting = null
    }
    DisposableEffect(library, launcher) {
        library.confirm = { request, answer ->
            waiting = answer
            runCatching { launcher.launch(IntentSenderRequest.Builder(request.intentSender).build()) }
                .onFailure { answer.complete(false) }
        }
        onDispose {
            library.confirm = null
            // The phone was turned, for one: its question is still open, and may yet be answered with a yes.
            waiting?.complete(null)
        }
    }
    return library
}

@Composable
actual fun rememberDataFolder(): String {
    val context = LocalContext.current
    return remember(context) { dataFolderOf(context) }
}

/** An answer sooner than this after the question cannot come from a user. */
private const val NotAskedMillis = 500L

private tailrec fun Context.findActivity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.findActivity()

private fun permissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) {
        add(Manifest.permission.READ_MEDIA_IMAGES)
        add(Manifest.permission.READ_MEDIA_VIDEO)
        if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    } else {
        add(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT < 30) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACCESS_MEDIA_LOCATION)
}.toTypedArray()

@Composable
actual fun rememberPhotoAccess(library: PhotoLibrary): PhotoAccessRequest {
    var answered by remember { mutableStateOf(0) }
    val activity = LocalContext.current.findActivity()
    var asked by remember { mutableStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (library is AndroidPhotoLibrary && library.access() == PhotoAccess.None) {
            // A rationale is due after a clear no. Without one, an answer that comes at once means that the phone did not
            // ask at all, as the user has said no before; a question that was only closed is neither.
            val saidNo = activity != null && permissions().any(activity::shouldShowRequestPermissionRationale)
            val notAsked = !saidNo && SystemClock.elapsedRealtime() - asked < NotAskedMillis
            if (saidNo || notAsked) library.refused()
            if (notAsked) library.openSettings()
        }
        answered++
    }
    // Read again after every answer, and while this is open: it can also be changed in the settings of the phone.
    var access by remember(answered) { mutableStateOf(library.access()) }
    LaunchedEffect(answered) {
        while (true) {
            delay(1000)
            access = library.access()
        }
    }
    return PhotoAccessRequest(access) {
        asked = SystemClock.elapsedRealtime()
        launcher.launch(permissions())
    }
}

@Composable
actual fun NumberWheel(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    AndroidView(
        factory = { context ->
            NumberPicker(context).apply {
                descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                minValue = 0
                maxValue = labels.lastIndex
                displayedValues = labels.toTypedArray()
                value = selected
                wrapSelectorWheel = false
                setOnValueChangedListener { _, _, new -> onSelect(new) }
            }
        },
    )
}

@Composable
actual fun appVersion(): String {
    val context = LocalContext.current
    return remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
}
