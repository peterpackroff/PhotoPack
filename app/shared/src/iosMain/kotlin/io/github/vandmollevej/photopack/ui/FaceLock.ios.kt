package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberFaceLock(onLeave: () -> Unit): FaceLock {
    val leave by rememberUpdatedState(onLeave)
    var foreground by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val left = center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            foreground = false
            leave()
        }
        val back = center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            foreground = true
        }
        onDispose {
            center.removeObserver(left)
            center.removeObserver(back)
        }
    }
    val available = remember { LAContext().canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null) }
    return FaceLock(available, foreground) { onResult ->
        LAContext().evaluatePolicy(LAPolicyDeviceOwnerAuthentication, "Log in to PhotoPack") { ok, _ ->
            dispatch_async(dispatch_get_main_queue()) { onResult(ok) }
        }
    }
}
