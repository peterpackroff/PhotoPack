package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.i18n.LanguageKey
import io.github.vandmollevej.photopack.i18n.deviceLanguage
import io.github.vandmollevej.photopack.net.LoginController
import io.github.vandmollevej.photopack.net.LoginPhase
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.net.createHttpClient
import io.github.vandmollevej.photopack.net.recycleUsed
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val LOGIN_MILLIS = 60_000L

/**
 * One round while the app is closed, with the remembered login: the upload, and the messages that are due. Nothing is
 * removed and nothing is asked: that waits until the app is open. Without a remembered login only the login is tried.
 * [show] shows a message of the phone.
 */
suspend fun syncOnce(store: SecureStore, library: PhotoLibrary, dataFolder: String, show: (Notice, String) -> Unit) {
    val settings = SyncSettings.load(store)
    if (!settings.setupSeen) return
    val ledger = ledgerIn(dataFolder)
    var offline = false
    var failed = false
    var binBytes: Long? = null
    val http = createHttpClient(store)
    try {
        coroutineScope {
            val login = LoginController(store, this, http).apply { start() }
            val state = withTimeoutOrNull(LOGIN_MILLIS) { login.state.first { it.phase != LoginPhase.Working && it.phase != LoginPhase.Starting } }
            val session = state?.session
            if (state?.phase == LoginPhase.LoggedIn && session != null) {
                val api = PhotoPackApi(http, session)
                if (settings.enabled) {
                    val engine = SyncEngine(api, library, ledger, { settings }, ::nowMillis)
                    engine.run(mayRemove = false)
                    failed = engine.state.value.problem != null
                }
                binBytes = api.recycleUsed()
            } else {
                offline = true
            }
            // What the login started to follow the server around must not keep the round alive.
            coroutineContext.cancelChildren()
        }
    } finally {
        http.close()
    }
    val round = Round(if (settings.enabled) notBackedUp(library, ledger, settings) else 0, offline, failed, binBytes)
    val language = store.read(LanguageKey) ?: deviceLanguage()
    dueNotices(store, round, nowMillis()).forEach { show(it, noticeText(it, language)) }
}

/** How many photos of the phone are still to be sent. */
private suspend fun notBackedUp(library: PhotoLibrary, ledger: Ledger, settings: SyncSettings): Int {
    if (library.access() == PhotoAccess.None) return 0
    return library.assets().count {
        ledger[it.id] == null && (!settings.onlyNew || it.id !in ledger.old.orEmpty()) && (!it.isVideo || settings.videos)
    }
}
