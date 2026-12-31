package io.github.vandmollevej.photopack.widget

import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.AlbumResult
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.LoginController
import io.github.vandmollevej.photopack.net.LoginPhase
import io.github.vandmollevej.photopack.net.PhotoFilter
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.ThumbnailResult
import io.github.vandmollevej.photopack.net.albums
import io.github.vandmollevej.photopack.net.createHttpClient
import io.github.vandmollevej.photopack.sync.SyncSettings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** An album that a widget can show; the favorites are the choice without one. */
data class WidgetAlbum(val folderId: String, val path: String, val title: String)

/** What a widget can show. */
sealed interface WidgetPicture {
    /** [jpeg] is the picture, [taken] the day it was taken, written out. */
    class Photo(val jpeg: ByteArray, val id: String, val taken: String) : WidgetPicture

    /** Nobody is logged in, or the photos are locked behind Face ID at every opening: the widget shows none. */
    data object Closed : WidgetPicture

    data object Empty : WidgetPicture

    /** The server cannot be had now: the widget keeps what it shows. */
    data object Offline : WidgetPicture
}

private const val LOGIN_MILLIS = 30_000L

/** Runs [block] with the remembered login; null when there is none. */
private suspend fun <T> withLogin(store: SecureStore, block: suspend (PhotoPackApi) -> T): T? {
    val http = createHttpClient(store)
    try {
        return coroutineScope {
            val login = LoginController(store, this, http).apply { start() }
            val state = withTimeoutOrNull(LOGIN_MILLIS) { login.state.first { it.phase != LoginPhase.Working && it.phase != LoginPhase.Starting } }
            var session = state?.session.takeIf { state?.phase == LoginPhase.LoggedIn }
            var api = session?.let { PhotoPackApi(http, it) }
            // DSM may have ended the login since the app was last open: it is made again first.
            val probe = api?.folders()
            if (probe is ApiResult.Failed && probe.problem == Problem.SessionEnded) {
                val old = session
                login.sessionEnded()
                session = withTimeoutOrNull(LOGIN_MILLIS) { login.state.first { it.session != old } }?.session
                api = session?.let { PhotoPackApi(http, it) }
            }
            val result = api?.let { block(it) }
            coroutineContext.cancelChildren()
            result
        }
    } finally {
        http.close()
    }
}

/** True when the photos may not be shown outside the app. */
private fun closed(store: SecureStore): Boolean = SyncSettings.load(store).let { it.setupSeen && it.faceEvery }

/** The albums that a widget can be set to. */
suspend fun widgetAlbums(store: SecureStore): List<WidgetAlbum> = if (closed(store)) emptyList() else withLogin(store) { api ->
    (api.albums() as? AlbumResult.Ok)?.value.orEmpty().map { WidgetAlbum(it.folderId, it.path, it.title) }
}.orEmpty()

/**
 * The picture of a widget for this [turn]; the next turn takes the next photo. [featured] is photos taken on this day in
 * earlier years, and else favorites, and else the newest; without it the photos of [album], or the favorites.
 */
suspend fun widgetPicture(store: SecureStore, featured: Boolean, album: WidgetAlbum?, turn: Int): WidgetPicture {
    if (closed(store)) return WidgetPicture.Closed
    return try {
        withLogin(store) { api ->
            val asked = if (featured) {
                val now = Calendar.getInstance()
                val day = String.format(Locale.ROOT, "%02d-%02d", now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
                listOf(
                    PhotoFilter(day = day, to = "${now.get(Calendar.YEAR)}-01-01T00:00:00Z"),
                    PhotoFilter(favorite = true),
                    PhotoFilter(),
                )
            } else {
                listOf(album?.let { PhotoFilter(folderId = it.folderId, album = it.path) } ?: PhotoFilter(favorite = true))
            }
            var found = emptyList<Photo>()
            for (filter in asked) {
                val page = api.photos(null, limit = 500, filter = filter) as? ApiResult.Ok ?: return@withLogin WidgetPicture.Offline
                // Still pictures that the server can make: no videos, screenshots or HEIC.
                found = page.value.photos.filter { it.kind != MediaKind.Video && !it.isScreenshot && !it.heic }
                if (found.isNotEmpty()) break
            }
            if (found.isEmpty()) return@withLogin WidgetPicture.Empty
            val photo = found[Math.floorMod(turn, found.size)]
            when (val picture = api.thumbnail(photo.id, ThumbSize.Large, ThumbFit.Original)) {
                is ThumbnailResult.Bytes -> WidgetPicture.Photo(picture.data, photo.id, written(photo.takenAtEpochMillis))
                else -> WidgetPicture.Offline
            }
        } ?: WidgetPicture.Closed
    } catch (e: java.io.IOException) {
        WidgetPicture.Offline
    }
}

/** "25 December 2025". */
private fun written(millis: Long): String =
    SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
