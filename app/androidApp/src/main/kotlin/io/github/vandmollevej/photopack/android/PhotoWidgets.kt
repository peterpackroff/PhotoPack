package io.github.vandmollevej.photopack.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.vandmollevej.photopack.net.AndroidSecureStore
import io.github.vandmollevej.photopack.widget.WidgetAlbum
import io.github.vandmollevej.photopack.widget.WidgetPicture
import io.github.vandmollevej.photopack.widget.widgetPicture
import java.util.concurrent.TimeUnit

/** A widget with one photo, which the next one takes over after an hour. */
abstract class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshWidgets(context)

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { keepAlbum(context, it, null) }

    override fun onDisabled(context: Context) {
        if (widgetIds(context, FeaturedWidget::class.java).isEmpty() && widgetIds(context, AlbumWidget::class.java).isEmpty()) {
            WorkManager.getInstance(context).cancelUniqueWork(HOURLY)
        }
    }
}

/** Photos taken on this day in earlier years. */
class FeaturedWidget : PhotoWidget()

/** The photos of one album, the favorites to begin with. */
class AlbumWidget : PhotoWidget()

private const val NOW = "widgets-now"
private const val HOURLY = "widgets-hourly"

/** Draws the widgets now, and again every hour. */
fun refreshWidgets(context: Context) {
    val work = WorkManager.getInstance(context)
    // The hourly one is asked for first: with nothing waiting, the work manager would set off a new update of the widgets.
    work.enqueueUniquePeriodicWork(HOURLY, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WidgetWorker>(1, TimeUnit.HOURS).build())
    work.enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WidgetWorker>().build())
}

/** After a logout or a change of the lock the widgets must not go on showing what they had. */
fun refreshShownWidgets(context: Context) {
    if (widgetIds(context, FeaturedWidget::class.java).isNotEmpty() || widgetIds(context, AlbumWidget::class.java).isNotEmpty()) refreshWidgets(context)
}

private fun widgetIds(context: Context, kind: Class<*>): IntArray =
    AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, kind))

private fun albums(context: Context) = context.getSharedPreferences("photopack_widgets", Context.MODE_PRIVATE)

/** The album of a widget; null is the favorites. */
fun albumOf(context: Context, id: Int): WidgetAlbum? {
    val parts = albums(context).getString("album_$id", null)?.split('\n') ?: return null
    return if (parts.size == 3) WidgetAlbum(parts[0], parts[1], parts[2]) else null
}

fun keepAlbum(context: Context, id: Int, album: WidgetAlbum?) {
    val edit = albums(context).edit()
    if (album == null) edit.remove("album_$id") else edit.putString("album_$id", "${album.folderId}\n${album.path}\n${album.title}")
    edit.apply()
}

class WidgetWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val manager = AppWidgetManager.getInstance(context)
        val store = AndroidSecureStore(context)
        val hour = (System.currentTimeMillis() / 3_600_000).toInt()
        for (featured in listOf(true, false)) {
            val kind = if (featured) FeaturedWidget::class.java else AlbumWidget::class.java
            for (id in widgetIds(context, kind)) {
                val album = if (featured) null else albumOf(context, id)
                val picture = widgetPicture(store, featured, album, hour + id)
                // Without the server the widget keeps what it shows.
                if (picture == WidgetPicture.Offline) continue
                val caption = if (featured) null else album?.title ?: context.getString(R.string.widget_favourites)
                manager.updateAppWidget(id, views(context, id, picture, caption))
            }
        }
        return Result.success()
    }
}

private fun views(context: Context, id: Int, picture: WidgetPicture, caption: String?): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_photo)
    val open = Intent(context, MainActivity::class.java).setData(Uri.parse("photopack://widget/$id"))
    val bitmap = (picture as? WidgetPicture.Photo)?.let { decode(it.jpeg) }
    if (picture is WidgetPicture.Photo && bitmap != null) {
        views.setImageViewBitmap(R.id.widget_picture, bitmap)
        views.setTextViewText(R.id.widget_caption, caption ?: picture.taken)
        views.setViewVisibility(R.id.widget_picture, View.VISIBLE)
        views.setViewVisibility(R.id.widget_caption, View.VISIBLE)
        views.setViewVisibility(R.id.widget_open, View.GONE)
        open.putExtra("photo_id", picture.id)
    } else {
        views.setViewVisibility(R.id.widget_picture, View.GONE)
        views.setViewVisibility(R.id.widget_caption, View.GONE)
        views.setViewVisibility(R.id.widget_open, View.VISIBLE)
    }
    val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    views.setOnClickPendingIntent(android.R.id.background, tap)
    return views
}

// A widget may only hold a small picture: at most about 800 pixels on the longer side.
private fun decode(jpeg: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
