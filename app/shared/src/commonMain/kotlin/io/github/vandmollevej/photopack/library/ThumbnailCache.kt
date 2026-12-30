package io.github.vandmollevej.photopack.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** The files of a folder of the app. Nothing here may throw: a folder that cannot be used simply keeps nothing. */
interface FileStore {
    /** The names and sizes of the files. */
    fun list(): List<Pair<String, Long>>

    fun read(name: String): ByteArray?

    fun write(name: String, data: ByteArray): Boolean

    fun delete(name: String)
}

/** [FileStore] in a real folder, the same on Android and iPhone. */
class FolderFileStore(private val folder: String) : FileStore {
    private fun path(name: String) = Path(folder, name)

    override fun list(): List<Pair<String, Long>> = runCatching {
        SystemFileSystem.list(Path(folder)).mapNotNull { file ->
            SystemFileSystem.metadataOrNull(file)?.let { file.name to it.size }
        }
    }.getOrDefault(emptyList())

    override fun read(name: String): ByteArray? = runCatching {
        SystemFileSystem.source(path(name)).buffered().use { it.readByteArray() }
    }.getOrNull()

    override fun write(name: String, data: ByteArray): Boolean = runCatching {
        SystemFileSystem.createDirectories(Path(folder))
        SystemFileSystem.sink(path(name)).buffered().use { it.write(data) }
    }.isSuccess

    override fun delete(name: String) {
        runCatching { SystemFileSystem.delete(path(name), mustExist = false) }
    }
}

// What ThumbnailLoader puts after the id of the photo: the size, the fit and the turn.
private val PictureKind = Regex("-[a-z]+-[a-z]+(-[0-9]+)?$")

/**
 * The thumbnails kept on the phone, never more than [maxBytes] of them. The pictures of the newest photos ([pin]) are the
 * last to go; of the others the one used longest ago goes first.
 */
class ThumbnailCache(private val files: FileStore, private var maxBytes: Long) {
    private val lock = Mutex()
    private var entries: LinkedHashMap<String, Long>? = null // name to size, oldest use first
    // Kept along the way: adding up many thousand sizes at every read made scrolling jerk.
    private var total = 0L
    private var pinned: List<String> = emptyList() // newest photo first
    private var pinnedSet: Set<String> = emptySet()
    private val mutableUsed = MutableStateFlow(0L)

    /** How much the kept pictures take. */
    val used: StateFlow<Long> = mutableUsed.asStateFlow()

    suspend fun get(name: String): ByteArray? = locked { kept ->
        val size = kept.remove(name) ?: return@locked null
        val data = files.read(name)
        if (data != null) kept[name] = size else total -= size // used now: last in line to go
        data
    }

    suspend fun has(name: String): Boolean = locked { name in it }

    /** Keeps a picture, if there is room for it without throwing out a picture that matters more. */
    suspend fun put(name: String, data: ByteArray): Boolean = locked { kept ->
        kept.remove(name)?.let {
            total -= it
            files.delete(name)
        }
        if (!makeRoom(kept, data.size.toLong(), name)) return@locked false
        if (!files.write(name, data)) return@locked false
        kept[name] = data.size.toLong()
        total += data.size
        true
    }

    /** The pictures of the newest photos, newest first. */
    suspend fun pin(names: List<String>) = locked {
        pinned = names
        pinnedSet = names.toSet()
    }

    suspend fun resize(bytes: Long) = locked { kept ->
        maxBytes = bytes
        makeRoom(kept, 0, null)
        Unit
    }

    /** Throws out the pictures whose names start so: those of one photo whose file has changed. */
    suspend fun remove(prefix: String) = locked { kept ->
        kept.keys.filter { it.startsWith(prefix) }.forEach {
            total -= kept.remove(it) ?: 0L
            files.delete(it)
        }
    }

    suspend fun clear() = locked { kept ->
        kept.keys.forEach(files::delete)
        kept.clear()
        total = 0
    }

    /** What the pictures of one photo take on average, of those kept now; 0 when nothing is kept. */
    suspend fun perPhoto(): Long = locked { kept ->
        val photos = kept.keys.distinctBy { it.replace(PictureKind, "") }.size
        if (photos == 0) 0 else kept.values.sum() / photos
    }

    /** Reads what the folder holds, so that [used] is right before anything has been asked for. */
    suspend fun open() = locked { }

    private fun makeRoom(kept: LinkedHashMap<String, Long>, needed: Long, name: String?): Boolean {
        if (needed > maxBytes) return false
        if (total + needed <= maxBytes) return true
        fun drop(victim: String) {
            total -= kept.remove(victim) ?: return
            files.delete(victim)
        }
        for (victim in kept.keys.filter { it !in pinnedSet }) {
            if (total + needed <= maxBytes) return true
            drop(victim)
        }
        // Only pictures of newest photos are left: the oldest of those go, and never one newer than the one that comes.
        val rank = if (name == null) -1 else pinned.indexOf(name)
        if (name != null && rank < 0) return total + needed <= maxBytes
        for (i in pinned.indices.reversed()) {
            if (total + needed <= maxBytes || i <= rank) break
            drop(pinned[i])
        }
        return total + needed <= maxBytes
    }

    private suspend fun <T> locked(work: (LinkedHashMap<String, Long>) -> T): T = withContext(Dispatchers.Default) {
        lock.withLock {
            val kept = entries ?: LinkedHashMap<String, Long>().also { map ->
                files.list().forEach { (name, size) -> map[name] = size }
                total = map.values.sum()
                entries = map
            }
            val result = work(kept)
            mutableUsed.value = total
            result
        }
    }
}
