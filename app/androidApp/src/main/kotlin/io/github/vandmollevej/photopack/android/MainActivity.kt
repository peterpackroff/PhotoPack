package io.github.vandmollevej.photopack.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.vandmollevej.photopack.App
import io.github.vandmollevej.photopack.net.AndroidSecureStore
import io.github.vandmollevej.photopack.net.PhotoOpen
import io.github.vandmollevej.photopack.net.PushOpen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val secureStore = AndroidSecureStore(applicationContext)
        openNotified(intent)
        setContent { App(secureStore) }
    }

    override fun onStop() {
        super.onStop()
        refreshShownWidgets(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openNotified(intent)
    }

    // A tapped notification carries the folder to open, and a tapped widget the photo.
    private fun openNotified(intent: Intent?) {
        intent?.getStringExtra("photo_id")?.let {
            PhotoOpen.open(it)
            intent.removeExtra("photo_id")
        }
        val folder = intent?.getStringExtra("folder_id") ?: return
        PushOpen.open(folder, intent.getStringExtra("path").orEmpty())
        intent.removeExtra("folder_id")
    }
}
