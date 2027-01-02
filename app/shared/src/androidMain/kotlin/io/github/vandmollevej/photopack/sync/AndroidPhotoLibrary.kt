package io.github.vandmollevej.photopack.sync

import android.graphics.ImageDecoder
import android.Manifest
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val WORK = "photopack.sync"
private const val WIFI_WORK = "photopack.sync.wifi"
private const val DELETE_IN_ONE_REQUEST = 500

/** What a [SyncWorker] waits for, when it is not the one that runs by the hour. */
internal const val WAIT = "wait"
internal const val WAIT_WIFI = "wifi"
internal const val WAIT_LEAVE = "leave"

/**
 * A round as soon as the phone comes on Wi-Fi, so that what waits for it does not wait for the hour too. WorkManager only
 * tells that a network is there, so two jobs take turns: one waits for Wi-Fi and runs the round, and then one waits until
 * the phone is on mobile data again, as it would else run over and over on the same Wi-Fi.
 */
internal fun waitForWifi(context: Context, wait: String, policy: ExistingWorkPolicy) {
    val network = if (wait == WAIT_WIFI) NetworkType.UNMETERED else NetworkType.METERED
    val request = OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        .setInputData(workDataOf(WAIT to wait))
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(WIFI_WORK, policy, request)
}

/**
 * The photos of an Android phone (MediaStore). [confirm] shows the phone's own question about deleting and says whether
 * the user agreed, or null when the screen went away before the answer; it is itself null when no screen is open (the sync
 * in the background removes nothing).
 */
class AndroidPhotoLibrary(private val context: Context) : PhotoLibrary {
    var confirm: ((PendingIntent, CompletableDeferred<Boolean?>) -> Unit)? = null

    private val resolver get() = context.contentResolver

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun access(): PhotoAccess = when {
        Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) ->
            PhotoAccess.Full
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.Limited
        Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> PhotoAccess.Full
        else -> PhotoAccess.None
    }

    private val preferences get() = context.getSharedPreferences("photo-access", Context.MODE_PRIVATE)

    /** Android does not say whether the user has said no, so the answer to its question is kept (see rememberPhotoAccess). */
    override fun accessDenied(): Boolean = preferences.getBoolean("refused", false)

    fun refused() = preferences.edit().putBoolean("refused", true).apply()

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private val collection: Uri get() = MediaStore.Files.getContentUri("external")

    private fun uri(id: String): Uri {
        val number = id.drop(2).toLong()
        val base = if (id.startsWith("v:")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return ContentUris.withAppendedId(base, number)
    }

    override suspend fun assets(): List<LocalAsset> = withContext(Dispatchers.IO) {
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            "datetaken",
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            // The name of the folder of the phone: Android has no mark on a screenshot, only the folder Screenshots.
            "bucket_display_name",
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
        )
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val format = SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", Locale.US)
        val out = mutableListOf<LocalAsset>()
        resolver.query(collection, columns, "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN ($image, $video)", null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val taken = c.getLong(2).takeIf { it > 0 } ?: (c.getLong(3) * 1000)
                val prefix = if (c.getInt(5) == video) "v:" else "i:"
                val screenshot = c.getInt(5) == image && c.getString(6)?.equals("Screenshots", ignoreCase = true) == true
                out += LocalAsset(prefix + c.getLong(0), name, taken, c.getLong(4), format.format(Date(taken)), isScreenshot = screenshot, isVideo = prefix == "v:", width = c.getInt(7), height = c.getInt(8))
            }
        }
        out
    }

    /** The file as it is stored, with the place it was taken still in it. */
    private fun original(id: String): Uri {
        val uri = uri(id)
        return if (Build.VERSION.SDK_INT >= 29 && granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            MediaStore.setRequireOriginal(uri)
        } else {
            uri
        }
    }

    override suspend fun export(id: String, livePart: Boolean): ExportedFile? = withContext(Dispatchers.IO) {
        // Android keeps the movement of a motion photo inside the picture file, so there is no part of its own.
        if (livePart) return@withContext null
        val folder = File(context.cacheDir, "upload").apply { mkdirs() }
        val file = File(folder, UUID.randomUUID().toString())
        runCatching {
            val extension = resolver.query(uri(id), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0).substringAfterLast('.', "") else ""
            }.orEmpty()
            resolver.openInputStream(original(id))!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            ExportedFile(file.absolutePath, file.length(), extension)
        }.getOrElse {
            file.delete()
            null
        }
    }

    override suspend fun toJpeg(file: ExportedFile): ExportedFile? = withContext(Dispatchers.IO) {
        // Android reads HEIC from version 9.
        if (Build.VERSION.SDK_INT < 28) return@withContext null
        val jpeg = File(file.path + ".jpg")
        runCatching {
            // The picture comes out upright.
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(file.path))) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            jpeg.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            bitmap.recycle()
            val from = ExifInterface(file.path)
            val to = ExifInterface(jpeg.absolutePath)
            for (tag in KEPT_EXIF) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            to.saveAttributes()
            ExportedFile(jpeg.absolutePath, jpeg.length(), "jpg")
        }.getOrElse {
            jpeg.delete()
            null
        }
    }

    override fun release(file: ExportedFile) {
        File(file.path).delete()
    }

    override suspend fun location(id: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        if (id.startsWith("v:")) return@withContext null
        runCatching {
            resolver.openInputStream(original(id))?.use { input ->
                val position = FloatArray(2)
                @Suppress("DEPRECATION")
                if (ExifInterface(input).getLatLong(position)) position[0].toDouble() to position[1].toDouble() else null
            }
        }.getOrNull()
    }

    override suspend fun thumbnail(id: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = if (Build.VERSION.SDK_INT >= 29) {
                resolver.loadThumbnail(uri(id), Size(600, 600), null)
            } else {
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                resolver.openInputStream(uri(id))!!.use { BitmapFactory.decodeStream(it, null, options)!! }
            }
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }.getOrNull()
    }

    override suspend fun delete(ids: List<String>): Boolean? {
        if (Build.VERSION.SDK_INT >= 30) {
            // A request holds at most some thousands of photos: each group is a question of its own.
            for (group in ids.chunked(DELETE_IN_ONE_REQUEST)) {
                val ask = confirm ?: return false
                val answer = CompletableDeferred<Boolean?>()
                ask(MediaStore.createDeleteRequest(resolver, group.map(::uri)), answer)
                val agreed = answer.await()
                if (agreed != true) return agreed
            }
            return true
        }
        if (confirm == null) return false
        return withContext(Dispatchers.IO) {
            runCatching { ids.forEach { resolver.delete(uri(it), null, null) } }.isSuccess
        }
    }

    override fun cameraFolder(): String = java.io.File(context.filesDir, "camera").absolutePath

    override fun stampOf(millis: Long): String = SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", Locale.US).format(java.util.Date(millis))

    override fun onWifi(): Boolean =
        !(context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    override fun schedule(enabled: Boolean, mobileData: Boolean) {
        val work = WorkManager.getInstance(context)
        if (!enabled) {
            work.cancelUniqueWork(WORK)
            work.cancelUniqueWork(WIFI_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED)
                    .build(),
            )
            .build()
        work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        waitForWifi(context, WAIT_WIFI, ExistingWorkPolicy.REPLACE)
    }

    override fun canDeleteWithoutAsking(): Boolean = Build.VERSION.SDK_INT >= 31 && !MediaStore.canManageMedia(context)

    override fun mayDeleteWithoutAsking(): Boolean = Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(context)

    override fun askToDeleteWithoutAsking() {
        if (Build.VERSION.SDK_INT >= 31) {
            val intent = Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}

/** What a JPG copy keeps of the picture: when and where it was taken, and with what. */
private val KEPT_EXIF = listOf(
    "DateTime",
    "DateTimeOriginal",
    "DateTimeDigitized",
    "OffsetTime",
    "OffsetTimeOriginal",
    "Make",
    "Model",
    "GPSLatitude",
    "GPSLatitudeRef",
    "GPSLongitude",
    "GPSLongitudeRef",
    "GPSAltitude",
    "GPSAltitudeRef",
    "FNumber",
    "ExposureTime",
    "FocalLength",
)
