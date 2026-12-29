package io.github.vandmollevej.photopack.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import io.github.vandmollevej.photopack.net.AndroidPushApp

@Composable
internal actual fun rememberPushRegistration(): PushRegistration {
    val context = LocalContext.current.applicationContext
    val waiting = remember { mutableStateOf<(() -> Unit)?>(null) }
    val refused = remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) waiting.value?.invoke() else refused.value?.invoke()
    }
    return object : PushRegistration {
        override fun register(android: AndroidPushApp?, done: (PushResult) -> Unit) {
            if (android == null) return done(PushResult(null))
            fun ask() {
                try {
                    // The values come from the server, so that no file of Google's is built into the app.
                    if (FirebaseApp.getApps(context).isEmpty()) {
                        FirebaseApp.initializeApp(
                            context,
                            FirebaseOptions.Builder().setProjectId(android.projectId).setApplicationId(android.appId)
                                .setApiKey(android.apiKey).setGcmSenderId(android.senderId).build(),
                        )
                    }
                    FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                        done(PushResult(if (task.isSuccessful) PushToken("fcm", task.result) else null))
                    }
                } catch (e: Exception) {
                    done(PushResult(null))
                }
            }
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                waiting.value = ::ask
                refused.value = { done(PushResult(null, denied = true)) }
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                ask()
            }
        }
    }
}
