package io.github.vandmollevej.photopack.ui

import android.graphics.Bitmap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()

actual fun takeSquareJpeg(path: String, side: Int): ByteArray? {
    val file = File(path)
    return try {
        squareJpeg(file.readBytes(), side)
    } catch (e: Exception) {
        null
    } finally {
        file.delete()
    }
}

actual fun squareJpeg(bytes: ByteArray, side: Int): ByteArray? {
    // A big photo is read at a fraction of its size, so that it fits in memory.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val turn = Matrix()
    when (runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> turn.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> turn.postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> turn.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { turn.postRotate(90f); turn.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> turn.postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { turn.postRotate(270f); turn.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> turn.postRotate(270f)
    }
    val small = minOf(picture.width, picture.height)
    turn.preScale(side.toFloat() / small, side.toFloat() / small)
    val square = Bitmap.createBitmap(picture, (picture.width - small) / 2, (picture.height - small) / 2, small, small, turn, true)
    val out = ByteArrayOutputStream()
    square.compress(Bitmap.CompressFormat.JPEG, 80, out)
    return out.toByteArray()
}

actual val convertsHeic: Boolean = true

actual fun uprightJpeg(bytes: ByteArray, turn: Int, maxSide: Int): ByteArray? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.let { picture ->
        val turned = if (turn == 0) {
            picture
        } else {
            val matrix = Matrix().apply { postRotate(turn.toFloat()) }
            Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
        }
        ByteArrayOutputStream().also { turned.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}
