package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.net.SecureStore
import kotlin.math.exp

/**
 * How long each kind of save usually takes on this phone, so that the bar of [SavingPill] can move at the real pace.
 * The newest save counts for half, and the times are remembered between runs.
 */
internal object SaveTimes {
    private const val Unknown = 1700L
    private var store: SecureStore? = null
    private val times = mutableMapOf<String, Long>()

    fun use(secureStore: SecureStore) {
        store = secureStore
    }

    fun expected(kind: String): Long = times[kind] ?: store?.read(key(kind))?.toLongOrNull()?.also { times[kind] = it } ?: Unknown

    fun record(kind: String, millis: Long) {
        // Less than this was no save: the screen was left at once.
        if (millis < 100) return
        val before = times[kind] ?: store?.read(key(kind))?.toLongOrNull()
        val next = if (before == null) millis else (before + millis) / 2
        times[kind] = next
        store?.write(key(kind), next.toString())
    }

    /**
     * How full the bar is [elapsed] milliseconds into a save that is expected to take [expected]: even up to 95 % at the
     * expected time, and then slower and slower towards 99 %, so that it never stands still.
     */
    fun fill(elapsed: Long, expected: Long): Float {
        val part = elapsed.toFloat() / expected.coerceAtLeast(1L)
        return if (part <= 1f) 0.95f * part else 0.95f + 0.04f * (1f - exp(1f - part))
    }

    private fun key(kind: String) = "save_time_$kind"
}
