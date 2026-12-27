package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.SecureStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The pictures kept on the phone and what the user has chosen for them. It lasts for as long as the app runs. */
class CacheController(private val store: SecureStore, files: FileStore) {
    private val mutableSettings = MutableStateFlow(CacheSettings.load(store))
    val settings: StateFlow<CacheSettings> = mutableSettings.asStateFlow()

    val cache = ThumbnailCache(files, mutableSettings.value.maxBytes)

    /** Saves the choices and lets the cache follow them at once. */
    suspend fun choose(settings: CacheSettings) {
        settings.save(store)
        cache.resize(settings.maxBytes)
        mutableSettings.value = settings
    }

    suspend fun clear() = cache.clear()
}
