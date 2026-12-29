package io.github.vandmollevej.photopack.ui

import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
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

// Android reads HEIC from version 9 on.
actual val convertsHeic: Boolean = Build.VERSION.SDK_INT >= 28

private val KeptExif = listOf(
    "DateTime", "DateTimeOriginal", "DateTimeDigitized", "OffsetTime", "OffsetTimeOriginal", "Make", "Model", "LensModel",
    "FNumber", "ExposureTime", "ISOSpeedRatings", "FocalLength", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude",
    "GPSLongitudeRef", "GPSAltitude", "GPSAltitudeRef", "GPSDateStamp", "GPSTimeStamp",
)

actual fun keepExif(from: ByteArray, jpeg: ByteArray): ByteArray {
    var file: File? = null
    return try {
        val source = ExifInterface(ByteArrayInputStream(from))
        val made = File.createTempFile("exif", ".jpg").also { file = it }
        made.writeBytes(jpeg)
        val target = ExifInterface(made.absolutePath)
        KeptExif.forEach { tag -> source.getAttribute(tag)?.let { target.setAttribute(tag, it) } }
        target.saveAttributes()
        made.readBytes()
    } catch (e: Exception) {
        jpeg
    } finally {
        file?.delete()
    }
}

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
