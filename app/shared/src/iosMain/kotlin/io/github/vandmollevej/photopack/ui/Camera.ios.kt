package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVAuthorizationStatusDenied
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVAuthorizationStatusRestricted
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.writeToFile
import io.github.vandmollevej.photopack.sync.iosCameraFolder
import io.github.vandmollevej.photopack.sync.nowMillis
import platform.Foundation.pathExtension
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerMediaURL
import platform.UIKit.UIImagePickerControllerQualityType
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

internal actual val cameraHasVideoSwitch: Boolean = true

/**
 * Opens the camera of the iPhone (the system's camera screen) and keeps the photo as a JPEG in the app's own Documents folder
 * `camera`, not in the Photos library. The camera has both Photo and Video; a video is kept there too.
 * A caller that wants the photo itself gets photos only. If the person has refused the camera, [CameraResult.PermissionDenied] says so (the app
 * cannot ask again: the person must allow it in the phone's Settings). The first time, iOS asks.
 */
@Composable
actual fun rememberCameraLauncher(onPhoto: ((path: String) -> Unit)?, onResult: (CameraResult) -> Unit): (video: Boolean) -> Unit {
    val latest by rememberUpdatedState(onResult)
    val photo by rememberUpdatedState(onPhoto)
    // The picker only keeps a weak reference to its delegate, so it is kept here while the camera is open.
    val keep = remember { arrayOfNulls<Any>(1) }
    return remember { { _: Boolean -> openCamera(keep, photo) { latest(it) } } }
}

private const val IMAGE_TYPE = "public.image"
private const val MOVIE_TYPE = "public.movie"

@OptIn(ExperimentalForeignApi::class)
private fun openCamera(keep: Array<Any?>, photo: ((String) -> Unit)?, done: (CameraResult) -> Unit) {
    val camera = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
    if (!UIImagePickerController.isSourceTypeAvailable(camera)) {
        done(CameraResult.Unavailable) // the simulator has no camera
        return
    }
    when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
        AVAuthorizationStatusDenied, AVAuthorizationStatusRestricted -> done(CameraResult.PermissionDenied)
        AVAuthorizationStatusNotDetermined -> AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
            dispatch_async(dispatch_get_main_queue()) {
                if (granted) present(keep, photo, done) else done(CameraResult.PermissionDenied)
            }
        }
        else -> present(keep, photo, done)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun present(keep: Array<Any?>, photo: ((String) -> Unit)?, done: (CameraResult) -> Unit) {
    val picker = UIImagePickerController()
    picker.sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
    if (photo == null) {
        picker.mediaTypes = listOf(IMAGE_TYPE, MOVIE_TYPE)
        picker.videoQuality = UIImagePickerControllerQualityType.UIImagePickerControllerQualityTypeHigh
    }
    val delegate = object : NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
        override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
            val movie = didFinishPickingMediaWithInfo[UIImagePickerControllerMediaURL] as? NSURL
            if (movie != null) {
                val kept = keepMovie(movie)
                picker.dismissViewControllerAnimated(true, completion = null)
                keep[0] = null
                done(if (kept) CameraResult.VideoSaved else CameraResult.Unavailable)
                return
            }
            val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
            // A photo for the caller is not kept among the photos of the app.
            val path = image?.let { keepJpeg(it, temporary = photo != null) }
            picker.dismissViewControllerAnimated(true, completion = null)
            keep[0] = null
            if (path != null) photo?.invoke(path)
            done(if (path != null) CameraResult.Saved else CameraResult.Unavailable)
        }

        override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
            picker.dismissViewControllerAnimated(true, completion = null)
            keep[0] = null
            done(CameraResult.Cancelled)
        }
    }
    picker.delegate = delegate
    keep[0] = delegate
    var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    if (top == null) {
        keep[0] = null
        done(CameraResult.Unavailable)
    } else {
        top.presentViewController(picker, animated = true, completion = null)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun keepJpeg(image: UIImage, temporary: Boolean): String? {
    val data = UIImageJPEGRepresentation(image, 0.9) ?: return null
    val folder = (if (temporary) NSTemporaryDirectory() + "camera" else iosCameraFolder()) ?: return null
    NSFileManager.defaultManager.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
    val path = "$folder/photo-${nowMillis()}.jpg"
    return path.takeIf { data.writeToFile(it, atomically = true) }
}

/** Moves the recording out of the camera's temporary folder. A move is at once whole, so no half video is ever sent. */
@OptIn(ExperimentalForeignApi::class)
private fun keepMovie(movie: NSURL): Boolean {
    val folder = iosCameraFolder() ?: return false
    NSFileManager.defaultManager.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
    val ending = movie.pathExtension?.lowercase()?.ifEmpty { null } ?: "mov"
    return NSFileManager.defaultManager.moveItemAtURL(movie, NSURL.fileURLWithPath("$folder/video-${nowMillis()}.$ending"), error = null)
}
