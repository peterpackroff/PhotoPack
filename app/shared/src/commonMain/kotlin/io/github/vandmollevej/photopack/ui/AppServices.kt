package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.ImageBitmap
import io.github.vandmollevej.photopack.library.AlbumsController
import io.github.vandmollevej.photopack.library.CacheController
import io.github.vandmollevej.photopack.library.PlacesCache
import io.github.vandmollevej.photopack.library.LibraryController
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.sync.SyncController

/**
 * What the screens that the burger menu opens get from the app: the PhotoPack server of the logged-in user ([api]), the
 * library read from it (folders and photos) and the thumbnails. It is one object, so that a screen that needs more does not
 * change the signatures of the screens and the shell around it: add the new thing here and where `App` makes this object.
 */
class AppServices(
    val api: PhotoPackApi,
    val library: LibraryController,
    val thumbnails: ThumbnailLoader<ImageBitmap>,
    /** The albums on the server. */
    val albums: AlbumsController,
    /** Where the phone keeps what the user has chosen for the app itself, such as the buttons of the left column. */
    val store: SecureStore,
    /** The pictures kept on the phone, and what the user has chosen for them. */
    val cache: CacheController,
    /** The upload from the phone and what the user has chosen for it. */
    val sync: SyncController,
    /** The list of places and the pins of the map, as they were last read. */
    val places: PlacesCache,
) {
    /** What the search looks among, as it was last read. */
    internal var searchable = Searchable()
}
