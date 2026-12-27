package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.LoginController
import io.github.vandmollevej.photopack.net.LoginPhase
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.net.createHttpClient
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val LOGIN_MILLIS = 60_000L

/**
 * One round of the upload while the app is closed, with the remembered login. Nothing is removed and nothing is asked:
 * that waits until the app is open. Without a remembered login nothing happens.
 */
suspend fun syncOnce(store: SecureStore, library: PhotoLibrary, dataFolder: String) {
    val settings = SyncSettings.load(store)
    if (!settings.setupSeen || !settings.enabled) return
    val http = createHttpClient()
    try {
        coroutineScope {
            val login = LoginController(store, this, http).apply { start() }
            val state = withTimeoutOrNull(LOGIN_MILLIS) { login.state.first { it.phase != LoginPhase.Working && it.phase != LoginPhase.Starting } }
            val session = state?.session
            if (state?.phase == LoginPhase.LoggedIn && session != null) {
                SyncEngine(PhotoPackApi(http, session), library, ledgerIn(dataFolder), { settings }, ::nowMillis).run(mayRemove = false)
            }
            // What the login started to follow the NAS around must not keep the round alive.
            coroutineContext.cancelChildren()
        }
    } finally {
        http.close()
    }
}
