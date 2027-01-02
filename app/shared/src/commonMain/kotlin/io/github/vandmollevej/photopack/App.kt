package io.github.vandmollevej.photopack

import io.github.vandmollevej.photopack.ui.LocalMapStyle
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.ui.LocalReachable
import io.github.vandmollevej.photopack.ui.LocalStandardColumns
import io.github.vandmollevej.photopack.ui.OverlayTrigger
import io.github.vandmollevej.photopack.ui.veiled
import io.github.vandmollevej.photopack.ui.WindowVeil
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import io.github.vandmollevej.photopack.ui.SaveTimes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.domain.Route
import io.github.vandmollevej.photopack.i18n.AppLanguage
import io.github.vandmollevej.photopack.i18n.LanguageChoice
import io.github.vandmollevej.photopack.i18n.LanguageKey
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.i18n.WithLocale
import io.github.vandmollevej.photopack.i18n.deviceLanguage
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.vandmollevej.photopack.ui.FaceGate
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import io.github.vandmollevej.photopack.library.AlbumsController
import io.github.vandmollevej.photopack.library.CacheController
import io.github.vandmollevej.photopack.library.PlacesCache
import io.github.vandmollevej.photopack.library.KeptLibrary
import io.github.vandmollevej.photopack.library.FolderFileStore
import io.github.vandmollevej.photopack.library.LibraryController
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.LoginController
import io.github.vandmollevej.photopack.net.LoginPhase
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.vandmollevej.photopack.net.PushTokenKey
import io.github.vandmollevej.photopack.net.removePushDevice
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.net.createHttpClient
import io.github.vandmollevej.photopack.sync.ledgerIn
import io.github.vandmollevej.photopack.sync.SyncController
import io.github.vandmollevej.photopack.sync.SyncEngine
import io.github.vandmollevej.photopack.sync.nowMillis
import io.github.vandmollevej.photopack.theme.PhotoPackTheme
import io.github.vandmollevej.photopack.ui.rememberDataFolder
import io.github.vandmollevej.photopack.ui.rememberPhotoLibrary
import io.github.vandmollevej.photopack.ui.AppServices
import io.github.vandmollevej.photopack.ui.AppShell
import io.github.vandmollevej.photopack.ui.LoginScreen
import io.github.vandmollevej.photopack.ui.decodeImage
import io.github.vandmollevej.photopack.ui.memoryBytes
import io.github.vandmollevej.photopack.ui.uprightJpeg
import io.github.vandmollevej.photopack.ui.rememberCacheFolder
import io.github.vandmollevej.photopack.ui.UntrustedScreen

/**
 * The root of the app, shared by Android and iPhone. It shows the login until DSM has accepted it, then the app.
 * [secureStore] is where the platform keeps the remembered login (the Keychain on iPhone, the Keystore on Android).
 */
@Composable
fun App(secureStore: SecureStore) {
    PhotoPackTheme {
        remember(secureStore) { SaveTimes.use(secureStore) }
        val scope = rememberCoroutineScope()
        val http = remember { createHttpClient(secureStore) }
        DisposableEffect(http) { onDispose { http.close() } }
        val controller = remember(secureStore) { LoginController(secureStore, scope, http).apply { start() } }
        val folder = rememberCacheFolder()
        val cache = remember(secureStore, folder) { CacheController(secureStore, FolderFileStore(folder)) }
        val state by controller.state.collectAsState()
        // The language: the one of the phone until the user chooses another one.
        var language by remember(secureStore) {
            mutableStateOf(AppLanguage.of(secureStore.read(LanguageKey) ?: deviceLanguage()).also(AppLanguage::use))
        }
        // Set when the language was just chosen in Settings, so that the app comes back to them.
        var reopen by remember { mutableStateOf<Route?>(null) }
        val choice = LanguageChoice(language) { next ->
            if (next != language) {
                secureStore.write(LanguageKey, next.code)
                AppLanguage.use(next)
                reopen = Route.Settings
                language = next
            }
        }
        val photoLibrary = rememberPhotoLibrary()
        val dataFolder = rememberDataFolder()
        val ledger = remember(dataFolder) { ledgerIn(dataFolder) }

        // Whoever has just typed the password is not asked for Face ID too.
        var typed by remember { mutableStateOf(false) }
        if (state.phase == LoginPhase.Form) typed = true
        val session = state.session
        if (state.phase == LoginPhase.LoggedIn && session != null) {
            // A new login (the first, or after DSM has ended the old one) is a new session, and so a new library.
            val api = remember(session) { PhotoPackApi(http, session) }
            val kept = remember(session, dataFolder) { KeptLibrary(FolderFileStore(dataFolder), "${session.account}@${session.baseUrl}") }
            val library = remember(api) { LibraryController(api, scope, onSessionEnded = controller::sessionEnded, kept = kept) }
            val thumbnails = remember(api) {
                ThumbnailLoader<ImageBitmap>(api, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes, disk = cache.cache, upright = { bytes, turn -> uprightJpeg(bytes, turn) })
            }
            // The newest photos are fetched ahead, once the list is whole, and again when the choice changes.
            val libraryState by library.state.collectAsState()
            val cacheSettings by cache.settings.collectAsState()
            LaunchedEffect(thumbnails, libraryState.complete, cacheSettings) {
                if (libraryState.complete) {
                    val newest = libraryState.photos.take(cacheSettings.newest).map { it.id }
                    val turns = libraryState.photos.filter { it.turn != 0 }.associate { it.id to it.turn }
                    thumbnails.prefetch(newest, ThumbSize.Medium, ThumbFit.Square, turns)
                }
            }
            DisposableEffect(library) {
                library.start()
                onDispose { library.stop() }
            }
            val places = remember(session, dataFolder) {
                PlacesCache(FolderFileStore(dataFolder), "${session.account}@${session.baseUrl}")
            }
            val albums = remember(library) { AlbumsController(api, scope, onMoved = library::reload, cache = places) }
            val sync = remember(api) {
                SyncController(
                    store = secureStore,
                    library = photoLibrary,
                    ledger = ledger,
                    engineOf = { settings -> SyncEngine(api, photoLibrary, ledger, settings, ::nowMillis, onChanged = library::reload) },
                )
            }
            // The rounds run while the app is open and somebody is logged in.
            LaunchedEffect(sync) { sync.rounds() }
            val services = remember(api, library, thumbnails, albums, sync) {
                AppServices(api, library, thumbnails, albums, secureStore, cache, sync, places)
            }
            val logOut: () -> Unit = {
                // What one person has seen is not left on the phone for the next.
                scope.launch { cache.clear() }
                places.clear()
                kept.clear()
                sync.forget()
                val pushToken = secureStore.read(PushTokenKey)
                if (pushToken == null) {
                    controller.logout()
                } else {
                    // The server forgets this phone while the session still holds.
                    scope.launch {
                        withTimeoutOrNull(3_000) { api.removePushDevice(pushToken) }
                        secureStore.delete(PushTokenKey)
                        controller.logout()
                    }
                }
            }
            // A phone that is not trusted keeps no pictures either.
            val untrusted by api.untrusted.collectAsState()
            LaunchedEffect(untrusted) {
                if (untrusted) {
                    cache.clear()
                    thumbnails.forget()
                    places.clear()
                    kept.clear()
                }
            }
            // Kept outside the language: a change of it must not lock the app.
            val locked = remember { mutableStateOf(true) }
            // A password that was just typed is followed by Face ID too, also for who is not asked every time.
            val atLogin = remember { mutableStateOf(typed) }
            Translated(choice) {
                FaceGate(sync, locked, atLogin, onOtherAccount = logOut) {
                    // Blurred behind a window of its own; the boxes inside the app blur what is behind them themselves.
                    Box(
                        Modifier.fillMaxSize().veiled(WindowVeil.open > 0).pointerInput(Unit) {
                            // Every new touch, before any button has it: see OverlayTrigger.
                            awaitPointerEventScope {
                                while (true) {
                                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) OverlayTrigger.forget()
                                }
                            }
                        },
                    ) {
                        if (untrusted) {
                            UntrustedScreen(
                                onRetry = { if (api.trustedNow()) library.reload() },
                                onLogOut = logOut,
                            )
                        } else {
                            CompositionLocalProvider(
                                LocalReachable provides { api.info() is ApiResult.Ok },
                                LocalMapStyle provides services.sync.settings.collectAsState().value.mapStyle,
                                LocalStandardColumns provides services.sync.settings.collectAsState().value.galleryColumns,
                            ) {
                                AppShell(services = services, startRoute = reopen, onLogout = logOut)
                            }
                        }
                    }
                }
            }
        } else {
            Translated(choice) {
                LoginScreen(state, onChange = controller::update, onSubmit = controller::submit)
            }
        }
    }
}

/** Draws [content] again from the start in the language of [choice]. */
@Composable
private fun Translated(choice: LanguageChoice, content: @Composable () -> Unit) {
    WithLocale(choice.current.code) {
        CompositionLocalProvider(LocalLanguage provides choice) {
            key(choice.current) { content() }
        }
    }
}
