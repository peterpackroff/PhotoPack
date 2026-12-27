package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.AlbumResult
import io.github.vandmollevej.photopack.net.MoveResult
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.albumPhotos
import io.github.vandmollevej.photopack.net.albums
import io.github.vandmollevej.photopack.net.createAlbum
import io.github.vandmollevej.photopack.net.moveToAlbum
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlbumsState(
    val albums: List<Album> = emptyList(),
    val loading: Boolean = false,
    /** The key of the album whose photos [photos] are, or null when no album is open. */
    val open: String? = null,
    val photos: List<Photo> = emptyList(),
    val photosLoading: Boolean = false,
    /** Why the last thing that was asked for did not work. */
    val failure: AlbumResult.Failed? = null,
    /** What the last move did. */
    val moved: MoveResult? = null,
    /** A change is on its way to the server. */
    val busy: Boolean = false,
)

/** The albums as the server has them: the list, the photos of the open one, making one and moving photos into one. */
class AlbumsController(
    private val api: PhotoPackApi,
    private val scope: CoroutineScope,
    /** Photos got new places (and new ids), so the library is read again. */
    private val onMoved: () -> Unit = {},
) {
    private val mutableState = MutableStateFlow(AlbumsState())
    private var listJob: Job? = null
    private var photosJob: Job? = null

    val state: StateFlow<AlbumsState> = mutableState.asStateFlow()

    fun refresh() {
        listJob?.cancel()
        listJob = scope.launch {
            mutableState.update { it.copy(loading = true) }
            when (val result = api.albums()) {
                is AlbumResult.Ok -> mutableState.update { it.copy(albums = result.value, loading = false) }
                is AlbumResult.Failed -> mutableState.update { it.copy(failure = result, loading = false) }
            }
        }
    }

    fun open(folderId: String, path: String) {
        photosJob?.cancel()
        val key = "$folderId/$path"
        mutableState.update { it.copy(open = key, photos = if (it.open == key) it.photos else emptyList(), photosLoading = true) }
        photosJob = scope.launch {
            when (val result = api.albumPhotos(folderId, path)) {
                is AlbumResult.Ok -> mutableState.update { it.copy(photos = result.value, photosLoading = false) }
                is AlbumResult.Failed -> mutableState.update { it.copy(failure = result, photosLoading = false) }
            }
        }
    }

    fun close() {
        photosJob?.cancel()
        mutableState.update { it.copy(open = null, photos = emptyList(), photosLoading = false) }
    }

    /** Forgets what the last change said. */
    fun clearMessage() = mutableState.update { it.copy(failure = null, moved = null) }

    /** Moves the photos into the album. */
    fun move(album: Album, photoIds: List<String>) = change {
        moveNow(album, photoIds)
    }

    /** Makes an album and moves the photos, if any, into it. */
    fun create(folderId: String, name: String, photoIds: List<String>) = change {
        when (val result = api.createAlbum(folderId, name.trim())) {
            is AlbumResult.Failed -> mutableState.update { it.copy(failure = result) }
            is AlbumResult.Ok -> if (photoIds.isNotEmpty()) moveNow(result.value, photoIds)
        }
    }

    private suspend fun moveNow(album: Album, photoIds: List<String>) {
        when (val result = api.moveToAlbum(album, photoIds)) {
            is AlbumResult.Failed -> mutableState.update { it.copy(failure = result) }
            is AlbumResult.Ok -> mutableState.update { it.copy(moved = result.value) }
        }
        // Also after a failure: some of the photos may have been moved before it.
        onMoved()
    }

    private fun change(block: suspend () -> Unit) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, failure = null, moved = null) }
        scope.launch {
            block()
            mutableState.update { it.copy(busy = false) }
            refresh()
            val open = mutableState.value.open
            if (open != null) open(open.substringBefore('/'), open.substringAfter('/'))
        }
    }
}
