package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image

actual fun decodeImage(bytes: ByteArray): ImageBitmap? = try {
    // Closed at once: its memory is outside what Kotlin counts, and it piles up when scrolling fast.
    val picture = Image.makeFromEncoded(bytes)
    try {
        picture.toComposeImageBitmap()
    } finally {
        picture.close()
    }
} catch (e: Exception) {
    null // not a picture
}
