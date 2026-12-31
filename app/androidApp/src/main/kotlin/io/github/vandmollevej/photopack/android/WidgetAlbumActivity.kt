package io.github.vandmollevej.photopack.android

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.vandmollevej.photopack.net.AndroidSecureStore
import io.github.vandmollevej.photopack.widget.WidgetAlbumPicker

/** Chooses the album of a widget, when it is put on the home screen and when it is edited. */
class WidgetAlbumActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val answer = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // Left without a choice, a new widget is not put on the home screen.
        setResult(RESULT_CANCELED, answer)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val store = AndroidSecureStore(applicationContext)
        setContent {
            WidgetAlbumPicker(
                store,
                title = getString(R.string.widget_album),
                favourites = getString(R.string.widget_favourites),
                chosen = albumOf(this, id),
            ) { album ->
                keepAlbum(applicationContext, id, album)
                refreshWidgets(applicationContext)
                setResult(RESULT_OK, answer)
                finish()
            }
        }
    }
}
