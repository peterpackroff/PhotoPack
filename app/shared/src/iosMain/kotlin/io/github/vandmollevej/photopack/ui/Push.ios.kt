package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.vandmollevej.photopack.net.AndroidPushApp
import platform.UIKit.UIApplication
import platform.UIKit.registerForRemoteNotifications
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Between the app delegate in Swift, which iOS gives the address of the phone to, and the screens. */
object PushBridge {
    private val waiting = mutableListOf<(PushResult) -> Unit>()

    /** [sandbox] is true when the app was signed for development. */
    fun registered(token: String, sandbox: Boolean) = answer(PushResult(PushToken("apns", token, sandbox)))

    fun failed() = answer(PushResult(null))

    internal fun register(done: (PushResult) -> Unit) {
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound,
        ) { granted, _ ->
            dispatch_async(dispatch_get_main_queue()) {
                if (!granted) {
                    done(PushResult(null, denied = true))
                } else {
                    waiting.add(done)
                    UIApplication.sharedApplication.registerForRemoteNotifications()
                }
            }
        }
    }

    private fun answer(result: PushResult) {
        val all = waiting.toList()
        waiting.clear()
        all.forEach { it(result) }
    }
}

@Composable
internal actual fun rememberPushRegistration(): PushRegistration = remember {
    object : PushRegistration {
        override fun register(android: AndroidPushApp?, done: (PushResult) -> Unit) = PushBridge.register(done)
    }
}
