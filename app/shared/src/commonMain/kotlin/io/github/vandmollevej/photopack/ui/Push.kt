package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import io.github.vandmollevej.photopack.net.AndroidPushApp

/** The address of this phone for notifications. [sandbox] is true for an iPhone app that Xcode installed. */
data class PushToken(val kind: String, val token: String, val sandbox: Boolean = false)

/** What a registration came to. Without a token and not [denied], notifications cannot be had on this phone now. */
data class PushResult(val token: PushToken?, val denied: Boolean = false)

interface PushRegistration {
    /** Asks the phone for permission, the first time, and for its address. [android] is what the server says about Firebase. */
    fun register(android: AndroidPushApp?, done: (PushResult) -> Unit)
}

@Composable
internal expect fun rememberPushRegistration(): PushRegistration
