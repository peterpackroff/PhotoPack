package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

@Composable
actual fun rememberFileSharer(): FileSharer = remember { IosFileSharer() }

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class IosFileSharer : FileSharer {
    private val folder = NSTemporaryDirectory() + "share"
    private val files = mutableListOf<NSURL>()

    override fun clear() {
        files.clear()
        NSFileManager.defaultManager.removeItemAtPath(folder, error = null)
    }

    override fun add(name: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        // A folder for each file, so that two photos with the same name both get through.
        val own = "$folder/${files.size}"
        NSFileManager.defaultManager.createDirectoryAtPath(own, withIntermediateDirectories = true, attributes = null, error = null)
        val path = "$own/$name"
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        if (!data.writeToFile(path, atomically = true)) return false
        files.add(NSURL.fileURLWithPath(path))
        return true
    }

    override fun open(): Boolean {
        var top: UIViewController? = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        if (top == null || files.isEmpty()) return false
        val sheet = UIActivityViewController(activityItems = files.toList(), applicationActivities = null)
        // An iPad shows the sheet as a popover, which must be told where to point.
        sheet.popoverPresentationController?.let { popover ->
            popover.sourceView = top.view
            top.view.bounds.useContents {
                popover.sourceRect = CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0)
            }
        }
        top.presentViewController(sheet, animated = true, completion = null)
        return true
    }
}
