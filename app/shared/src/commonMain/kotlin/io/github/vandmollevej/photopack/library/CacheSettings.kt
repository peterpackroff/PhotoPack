package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.SecureStore

private const val MEGABYTE = 1024L * 1024

/**
 * What the user has chosen for the pictures kept on the phone (requirement R22): how much room they may take, and how many
 * of the newest photos are fetched ahead, so that they show at once.
 */
data class CacheSettings(val maxMegabytes: Int = 20480, val newest: Int = 500) {
    val maxBytes: Long get() = maxMegabytes * MEGABYTE

    fun save(store: SecureStore) {
        store.write(MAX_KEY, maxMegabytes.toString())
        store.write(NEWEST_KEY, newest.toString())
    }

    companion object {
        val MAX_CHOICES = listOf(250, 500, 1024, 2048, 5120, 10240, 20480, 51200)
        val NEWEST_CHOICES = listOf(0, 100, 500, 1000, 3000)

        private const val MAX_KEY = "settings.cache.max"
        private const val NEWEST_KEY = "settings.cache.newest"

        fun load(store: SecureStore): CacheSettings {
            val fallback = CacheSettings()
            return CacheSettings(
                maxMegabytes = store.read(MAX_KEY)?.toIntOrNull()?.takeIf { it in MAX_CHOICES } ?: fallback.maxMegabytes,
                newest = store.read(NEWEST_KEY)?.toIntOrNull()?.takeIf { it in NEWEST_CHOICES } ?: fallback.newest,
            )
        }

        /** The one after [current], and the first after the last. */
        fun next(choices: List<Int>, current: Int): Int = choices[(choices.indexOf(current) + 1) % choices.size]
    }
}
