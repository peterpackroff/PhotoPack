package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGContextRotateCTM
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.create
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.drawInRect
import org.jetbrains.skia.Image
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.PI
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** How much may be decoded before the pictures that are no longer used are cleared away. */
private const val CollectAfterBytes = 96L * 1024 * 1024

@OptIn(ExperimentalAtomicApi::class)
private val decodedSinceCollect = AtomicLong(0L)

// The pixels of a picture lie outside what Kotlin counts, so it sees no reason to collect while they pile up, and iOS
// closes an app that takes too much memory. Fast scrolling through albums does just that.
@OptIn(ExperimentalAtomicApi::class, NativeRuntimeApi::class)
private fun collectWhenDue(picture: ImageBitmap) {
    if (decodedSinceCollect.addAndFetch(picture.memoryBytes().toLong()) < CollectAfterBytes) return
    decodedSinceCollect.store(0L)
    GC.collect()
}

actual fun decodeImage(bytes: ByteArray): ImageBitmap? = try {
    // Closed at once: its memory is outside what Kotlin counts, and it piles up when scrolling fast.
    val picture = Image.makeFromEncoded(bytes)
    try {
        picture.toComposeImageBitmap().also(::collectWhenDue)
    } finally {
        picture.close()
    }
} catch (e: Exception) {
    null // not a picture
}

@OptIn(ExperimentalForeignApi::class)
actual fun takeSquareJpeg(path: String, side: Int): ByteArray? {
    val made = UIImage.imageWithContentsOfFile(path)?.let { square(it, side) }
    NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    return made
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun squareJpeg(bytes: ByteArray, side: Int): ByteArray? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    return UIImage.imageWithData(data)?.let { square(it, side) }
}

/** The middle of [picture], drawn into a square: drawing follows the way up that the picture says. */
@OptIn(ExperimentalForeignApi::class)
private fun square(picture: UIImage, side: Int): ByteArray? {
    val (width, height) = picture.size.useContents { width to height }
    if (width <= 0 || height <= 0) return null
    val scale = side / minOf(width, height)
    UIGraphicsBeginImageContextWithOptions(CGSizeMake(side.toDouble(), side.toDouble()), true, 1.0)
    picture.drawInRect(CGRectMake((side - width * scale) / 2, (side - height * scale) / 2, width * scale, height * scale))
    val made = UIGraphicsGetImageFromCurrentImageContext()
    UIGraphicsEndImageContext()
    val jpeg = made?.let { UIImageJPEGRepresentation(it, 0.8) } ?: return null
    return jpeg.bytes?.readBytes(jpeg.length.toInt())
}

actual val convertsHeic: Boolean = false

// An iPhone never converts a download: the file is saved as it is.
actual fun keepExif(from: ByteArray, jpeg: ByteArray): ByteArray = jpeg

// UIKit reads HEIC and turns it as the file says; drawing it anew makes the pixels themselves upright.
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun uprightJpeg(bytes: ByteArray, turn: Int, maxSide: Int): ByteArray? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    val image = UIImage.imageWithData(data) ?: return null
    val (width, height) = image.size.useContents { width to height }
    if (width <= 0.0 || height <= 0.0) return null
    val scale = minOf(1.0, maxSide / maxOf(width, height))
    val w = width * scale
    val h = height * scale
    val onItsSide = turn == 90 || turn == 270
    val canvasWidth = if (onItsSide) h else w
    val canvasHeight = if (onItsSide) w else h
    UIGraphicsBeginImageContextWithOptions(CGSizeMake(canvasWidth, canvasHeight), true, 1.0)
    val context = UIGraphicsGetCurrentContext()
    CGContextTranslateCTM(context, canvasWidth / 2, canvasHeight / 2)
    CGContextRotateCTM(context, turn * PI / 180)
    image.drawInRect(CGRectMake(-w / 2, -h / 2, w, h))
    val drawn = UIGraphicsGetImageFromCurrentImageContext()
    UIGraphicsEndImageContext()
    val jpeg = drawn?.let { UIImageJPEGRepresentation(it, 0.9) } ?: return null
    return jpeg.bytes?.readBytes(jpeg.length.toInt())
}
