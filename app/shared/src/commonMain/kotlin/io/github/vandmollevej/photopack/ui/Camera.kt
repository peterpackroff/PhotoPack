package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** True when the camera of the phone has both Photo and Video itself (iPhone). Elsewhere the app asks which first. */
internal expect val cameraHasVideoSwitch: Boolean

/** How taking a photo ended (requirement R25). */
enum class CameraResult {
    /** The photo was taken and kept in the app's own storage (not in the phone's gallery). */
    Saved,

    /** A video was recorded and kept in the app's own storage. */
    VideoSaved,

    /** The user left the camera without taking a photo. Nothing needs to be said. */
    Cancelled,

    /** The phone does not let PhotoPack use the camera. The person must allow it in the phone's settings. */
    PermissionDenied,

    /** There is no camera to open, or it could not be started. */
    Unavailable,
}

/**
 * Returns what opens the phone's camera (the camera app on Android, the camera of the system on iPhone). [onResult] is called
 * when it is closed again. Each platform does it in its own file. It is called with true to record a video, which only counts
 * where [cameraHasVideoSwitch] is false.
 */
@Composable
expect fun rememberCameraLauncher(
    /** When given, the photo is not kept: it is handed over as a file for the caller to use and remove. */
    onPhoto: ((path: String) -> Unit)? = null,
    onResult: (CameraResult) -> Unit,
): (video: Boolean) -> Unit
