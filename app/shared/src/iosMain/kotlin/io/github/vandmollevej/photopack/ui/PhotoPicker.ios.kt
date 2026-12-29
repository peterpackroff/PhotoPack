package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSItemProvider
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCurrent
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** The photo picker of the iPhone. It needs no permission: only what is chosen can be read. */
@Composable
actual fun rememberPhotoPicker(onPicked: (List<PickedPhoto>) -> Unit): () -> Unit {
    val latest by rememberUpdatedState(onPicked)
    // The picker only keeps a weak reference to its delegate, so it is kept here while the picker is open.
    val keep = remember { arrayOfNulls<Any>(1) }
    return remember { { openPicker(keep) { latest(it) } } }
}

@Composable
actual fun rememberImagePicker(onPicked: (path: String) -> Unit): () -> Unit {
    val latest by rememberUpdatedState(onPicked)
    val keep = remember { arrayOfNulls<Any>(1) }
    return remember { { openPicker(keep, oneImage = true) { latest(it.first().path) } } }
}

private fun openPicker(keep: Array<Any?>, oneImage: Boolean = false, done: (List<PickedPhoto>) -> Unit) {
    var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    if (top == null) return
    val configuration = PHPickerConfiguration()
    configuration.selectionLimit = if (oneImage) 1 else 0 // 0: no limit
    if (oneImage) configuration.filter = PHPickerFilter.imagesFilter
    configuration.preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCurrent
    val picker = PHPickerViewController(configuration = configuration)
    val delegate = object : NSObject(), PHPickerViewControllerDelegateProtocol {
        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, completion = null)
            keep[0] = null
            load(didFinishPicking.filterIsInstance<PHPickerResult>().map { it.itemProvider }, done)
        }
    }
    picker.delegate = delegate
    keep[0] = delegate
    top.presentViewController(picker, animated = true, completion = null)
}

/** Copies the chosen files one at a time, and calls [done] on the main thread when all are copied. */
private fun load(providers: List<NSItemProvider>, done: (List<PickedPhoto>) -> Unit) {
    val photos = mutableListOf<PickedPhoto>()
    fun next(index: Int) {
        if (index == providers.size) {
            if (photos.isNotEmpty()) done(photos)
            return
        }
        val provider = providers[index]
        val type = if (provider.hasItemConformingToTypeIdentifier("public.movie")) "public.movie" else "public.image"
        provider.loadFileRepresentationForTypeIdentifier(type) { url, _ ->
            // The file is removed when this block returns, so it is copied here.
            val photo = url?.let { copy(it, provider.suggestedName) }
            dispatch_async(dispatch_get_main_queue()) {
                photo?.let(photos::add)
                next(index + 1)
            }
        }
    }
    next(0)
}

@OptIn(ExperimentalForeignApi::class)
private fun copy(url: NSURL, suggested: String?): PickedPhoto? {
    val source = url.path ?: return null
    val extension = url.pathExtension.orEmpty()
    val base = suggested ?: url.URLByDeletingPathExtension?.lastPathComponent ?: NSUUID().UUIDString
    val name = if (extension.isEmpty()) base else "$base.$extension"
    val target = NSTemporaryDirectory() + "picked-" + NSUUID().UUIDString
    val files = NSFileManager.defaultManager
    if (!files.copyItemAtPath(source, toPath = target, error = null)) return null
    val attributes = files.attributesOfItemAtPath(target, error = null) ?: return null
    val size = (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: return null
    val date = attributes[NSFileModificationDate] as? NSDate ?: NSDate()
    return PickedPhoto(target, name, size, (date.timeIntervalSince1970 * 1000).toLong())
}
