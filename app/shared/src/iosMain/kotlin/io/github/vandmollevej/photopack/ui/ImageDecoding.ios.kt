package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.addAndFetch
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** How much may be decoded before the pictures that are no longer used are cleared away. */
private const val CollectAfterBytes = 48L * 1024 * 1024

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
