package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Turns the bytes of a JPEG, PNG or other picture file into an image that can be drawn, or null when they are not a
 * picture. The platform does it (BitmapFactory on Android, Skia on iPhone). It runs off the main thread.
 */
expect fun decodeImage(bytes: ByteArray): ImageBitmap?

/** The side of the picture of a place, in pixels. */
const val PlacePictureSide = 256

/**
 * The middle of a picture as a square JPEG of [side] pixels, the right way up, or null when the bytes are not a picture.
 */
expect fun squareJpeg(bytes: ByteArray, side: Int = PlacePictureSide): ByteArray?

/** The same of a file, which is removed: it was only made for this. */
expect fun takeSquareJpeg(path: String, side: Int = PlacePictureSide): ByteArray?

/** Whether "Convert to jpg" and the note about HEIC are offered: on Android, not on iPhone. */
expect val convertsHeic: Boolean

/**
 * An upright JPEG of a picture file the platform can read, HEIC among them, turned [turn] degrees clockwise and at most
 * [maxSide] pixels on its longest side; null when it cannot be read.
 */
expect fun uprightJpeg(bytes: ByteArray, turn: Int, maxSide: Int = 4096): ByteArray?

/** [jpeg] with the date, the place and the camera of the picture [from] it was made of. */
expect fun keepExif(from: ByteArray, jpeg: ByteArray): ByteArray

/** What a decoded picture takes in memory (four bytes a pixel), for the budget of the thumbnail cache. */
fun ImageBitmap.memoryBytes(): Int = (width.toLong() * height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
