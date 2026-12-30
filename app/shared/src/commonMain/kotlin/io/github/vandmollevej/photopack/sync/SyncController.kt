package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** How often the phone is looked at for new photos while the app is open. */
private const val ROUND_MILLIS = 60_000L

/** The choices of the user for the upload, and the rounds of the sync while the app is open. */
class SyncController(
    private val store: SecureStore,
    val library: PhotoLibrary,
    private val ledger: Ledger,
    engineOf: (settings: () -> SyncSettings) -> SyncEngine,
) {
    private val mutableSettings = MutableStateFlow(SyncSettings.load(store))
    val settings: StateFlow<SyncSettings> = mutableSettings.asStateFlow()
    val engine = engineOf { mutableSettings.value }

    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Settings is open: nothing is removed from the phone while the limits are being typed. */
    var editing = false
        set(value) {
            field = value
            textBefore = settings.value.screenshotText
            if (!value) wake.trySend(Unit)
        }

    /** The text before the names of screenshots when Settings was opened: the only one of those typed that was in use. */
    private var textBefore = mutableSettings.value.screenshotText

    /** The own camera has taken something: a round runs at once. */
    fun cameraTaken() {
        wake.trySend(Unit)
    }

    fun photoIdOf(assetId: String): String? = ledger[assetId]?.photoId?.takeIf { it.isNotEmpty() }

    /** Saves a choice and lets the sync follow it. */
    fun choose(wanted: SyncSettings) {
        val before = mutableSettings.value
        val next = if (wanted.screenshotText == before.screenshotText) wanted else wanted.afterText(if (editing) textBefore else before.screenshotText)
        next.save(store)
        mutableSettings.value = next
        // Nothing is scheduled before the setup is done with, though the upload is on to begin with.
        val on = next.setupSeen && next.uploads
        if ((before.setupSeen && before.uploads) != on || before.usesMobile != next.usesMobile) {
            library.schedule(on, next.usesMobile)
        }
        wake.trySend(Unit)
    }

    /** Runs a round now, and again after a while, for as long as the caller lasts. */
    suspend fun rounds() {
        while (true) {
            engine.run(mayRemove = !editing, holdScreenshots = editing)
            // What the reminder counts its days from.
            val state = engine.state.value
            if (settings.value.setupSeen && settings.value.uploads && state.problem == null && state.waiting == 0) backedUp(store, nowMillis())
            withTimeoutOrNull(ROUND_MILLIS) { wake.receive() }
        }
    }

    /** Another user must not get what this one has chosen and sent. */
    fun forget() {
        library.schedule(enabled = false, mobileData = false)
        // What this user's camera has not yet sent stays on the phone, but is never sent as the next user's.
        library.cameraFolder()?.let { folder ->
            runCatching {
                SystemFileSystem.list(Path(folder))
                    .filter { it.name.startsWith("photo-") || it.name.startsWith("video-") }
                    .forEach { SystemFileSystem.atomicMove(it, Path(folder, "kept-" + it.name)) }
            }
        }
        SyncSettings().save(store)
        mutableSettings.value = SyncSettings()
        ledger.clear()
    }
}
