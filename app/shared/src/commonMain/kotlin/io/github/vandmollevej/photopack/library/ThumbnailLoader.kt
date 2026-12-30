package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.ThumbnailResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Fetches thumbnails from the server for the photo overview and keeps the latest ones, so scrolling back does not ask again.
 *
 * - A few requests run at the same time ([parallel]); the rest wait. A request whose cell has scrolled away is cancelled
 *   with its coroutine, so the queue never fills up with pictures that nobody sees.
 * - What is kept is limited by size ([budgetBytes], measured by [weigh]), and the one that was used longest ago goes first.
 * - A photo that has no thumbnail (a video, a format the server cannot read) is remembered as such for [noneLasts]: the
 *   server may get one later, as for a photo that was just uploaded. A request that failed for another reason (no
 *   connection, a server error, a photo that is not there yet) is not remembered, so the next try asks again.
 *
 * [T] is the decoded picture: an `ImageBitmap` in the app, anything in the tests.
 */
class ThumbnailLoader<T : Any>(
    private val api: PhotoPackApi,
    private val decode: (ByteArray) -> T?,
    private val weigh: (T) -> Int,
    private val budgetBytes: Long = 160L * 1024 * 1024,
    parallel: Int = 6,
    /** The pictures kept on the phone between runs; null keeps none. */
    private val disk: ThumbnailCache? = null,
    /** Makes an upright JPEG of an original file, turned by the degrees; null when the phone cannot read the file. */
    private val upright: (ByteArray, Int) -> ByteArray? = { _, _ -> null },
    private val noneLasts: Duration = 1.minutes,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private class Turn(val mutex: Mutex = Mutex(), var users: Int = 0)

    private class Entry<T>(val image: T?, val weight: Int, val since: TimeMark)

    private val gate = Semaphore(parallel)

    // Apart from the requests, so that a picture that is on the phone never waits for the network.
    private val reads = Semaphore(3)
    private val lock = Mutex()
    private val entries = LinkedHashMap<String, Entry<T>>() // oldest use first
    private val turns = HashMap<String, Turn>()
    private var used = 0L

    /**
     * The picture if it is in memory, at once: a cell that scrolls into view draws it in its first frame. [load] answers a
     * frame later, and that empty frame is seen as flicker.
     */
    fun ready(photoId: String, size: ThumbSize, fit: ThumbFit, turn: Int = 0): T? {
        // Another thread holds the lock only for moments; if it still does after a few tries, load answers instead.
        repeat(LockTries) {
            if (lock.tryLock()) {
                try {
                    return take(name(photoId, size, fit, turn))?.image
                } finally {
                    lock.unlock()
                }
            }
        }
        return null
    }

    /** The picture, or null when there is none (yet): the cell keeps its empty frame. */
    suspend fun load(photoId: String, size: ThumbSize, fit: ThumbFit, turn: Int = 0): T? {
        val key = name(photoId, size, fit, turn)
        lookup(key)?.let { return it.image }
        return alone(key) { fetch(key, photoId, size, fit) }
    }

    /** A cell and the reading ahead ask for the same picture: the second waits for the first, and then finds it in memory. */
    private suspend fun <R> alone(key: String, work: suspend () -> R): R {
        val turn = lock.withLock { turns.getOrPut(key) { Turn() }.also { it.users++ } }
        try {
            return turn.mutex.withLock { work() }
        } finally {
            withContext(NonCancellable) { lock.withLock { if (--turn.users == 0) turns.remove(key) } }
        }
    }

    private suspend fun fetch(key: String, photoId: String, size: ThumbSize, fit: ThumbFit): T? {
        lookup(key)?.let { return it.image }
        if (disk != null) {
            reads.withPermit {
                val image = disk.get(key)?.let { data -> withContext(Dispatchers.Default) { decodeOrNull(data) } }
                if (image != null) {
                    keep(key, image)
                    return image
                }
            }
        }
        return gate.withPermit {
            when (val result = api.thumbnail(photoId, size, fit)) {
                is ThumbnailResult.Bytes -> {
                    val image = withContext(Dispatchers.Default) { decodeOrNull(result.data) }
                    keep(key, image)
                    if (image != null) disk?.put(key, result.data)
                    image
                }
                ThumbnailResult.None -> {
                    keep(key, null)
                    null
                }
                ThumbnailResult.NotFound, is ThumbnailResult.Failed -> null
            }
        }
    }

    /** True when the server has said that this photo has no thumbnail; false while there is one, or one may still come. */
    suspend fun hasNone(photoId: String, size: ThumbSize, fit: ThumbFit, turn: Int = 0): Boolean =
        lookup(name(photoId, size, fit, turn))?.let { it.image == null } ?: false

    /** The picture to zoom into. The server makes it, except of HEIC, which the phone makes from the original. */
    suspend fun sharp(photoId: String, turn: Int, heic: Boolean): T? {
        if (!heic) return load(photoId, ThumbSize.Zoom, ThumbFit.Original, turn)
        converted(photoId, turn)?.let { return it }
        val jpeg = makeJpeg(photoId, turn) ?: return null
        disk?.put(name(photoId, ThumbSize.Zoom, ThumbFit.Original, turn), jpeg)
        val image = withContext(Dispatchers.Default) { decodeOrNull(jpeg) } ?: return null
        keep(name(photoId, ThumbSize.Zoom, ThumbFit.Original, turn), image)
        return image
    }

    /** The sharp picture, if it is already on the phone. */
    suspend fun converted(photoId: String, turn: Int): T? {
        val key = name(photoId, ThumbSize.Zoom, ThumbFit.Original, turn)
        lookup(key)?.let { return it.image }
        val data = disk?.get(key) ?: return null
        val image = withContext(Dispatchers.Default) { decodeOrNull(data) } ?: return null
        keep(key, image)
        return image
    }

    /** "Convert to jpg": keeps a sharp JPEG of a HEIC photo on this phone only. False when it could not be made. */
    suspend fun convert(photoId: String, turn: Int): Boolean {
        val cache = disk ?: return false
        val key = name(photoId, ThumbSize.Zoom, ThumbFit.Original, turn)
        if (cache.has(key)) return true
        val jpeg = makeJpeg(photoId, turn) ?: return false
        return cache.put(key, jpeg)
    }

    // One at a time: a whole original takes much memory while it is made into a picture.
    private val originals = Mutex()

    private suspend fun makeJpeg(photoId: String, turn: Int): ByteArray? = originals.withLock {
        val bytes = api.original(photoId)?.bytes ?: return@withLock null
        withContext(Dispatchers.Default) { upright(bytes, turn) }
    }

    /**
     * Fetches the pictures of these photos (newest first) to the phone ahead of time, one at a time, so that the ones on
     * the screen are never kept waiting. It stops when the chosen room is full or the server cannot be reached.
     */
    suspend fun prefetch(photoIds: List<String>, size: ThumbSize, fit: ThumbFit, turns: Map<String, Int> = emptyMap()) {
        val cache = disk ?: return
        cache.pin(photoIds.map { name(it, size, fit, turns[it] ?: 0) })
        for (id in photoIds) {
            val key = name(id, size, fit, turns[id] ?: 0)
            if (cache.has(key)) continue
            when (val result = gate.withPermit { api.thumbnail(id, size, fit) }) {
                is ThumbnailResult.Bytes -> if (!cache.put(key, result.data)) return
                ThumbnailResult.None, ThumbnailResult.NotFound -> {}
                is ThumbnailResult.Failed -> return
            }
        }
    }

    /** Forgets every picture of one photo, after its file has been changed. */
    suspend fun drop(photoId: String) {
        lock.withLock {
            entries.keys.filter { it.startsWith("$photoId-") }.forEach { used -= entries.remove(it)?.weight ?: 0 }
        }
        disk?.remove("$photoId-")
    }

    /** Forgets the pictures held in memory, after the user has emptied the cache. */
    suspend fun forget() = lock.withLock {
        entries.clear()
        used = 0
    }

    // A picture that the server has come to turn gets a new name, so that the one kept from before is not shown.
    private fun name(photoId: String, size: ThumbSize, fit: ThumbFit, turn: Int) =
        "$photoId-${size.wire}-${fit.wire}" + if (turn == 0) "" else "-$turn"

    private fun decodeOrNull(bytes: ByteArray): T? = try {
        decode(bytes)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun lookup(key: String): Entry<T>? = lock.withLock { take(key) }

    /** Only with the [lock]. */
    private fun take(key: String): Entry<T>? {
        val entry = entries.remove(key) ?: return null
        if (entry.image == null && entry.since.elapsedNow() >= noneLasts) return null
        entries[key] = entry // used now: last in line to go
        return entry
    }

    private suspend fun keep(key: String, image: T?) {
        val weight = if (image == null) 0 else weigh(image)
        lock.withLock {
            entries.remove(key)?.let { used -= it.weight }
            entries[key] = Entry(image, weight, clock.markNow())
            used += weight
            // The newest stays even when it alone is over the budget.
            while (used > budgetBytes && entries.size > 1) {
                val oldest = entries.entries.iterator()
                // Read before removing: on the iPhone the entry cannot be read afterwards, and the app stops.
                used -= oldest.next().value.weight
                oldest.remove()
            }
        }
    }

    private companion object {
        const val LockTries = 50
    }
}
