package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.MemorySecureStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class MemoryFiles : FileStore {
    val files = mutableMapOf<String, ByteArray>()

    override fun list() = files.map { it.key to it.value.size.toLong() }

    override fun read(name: String) = files[name]

    override fun write(name: String, data: ByteArray): Boolean {
        files[name] = data
        return true
    }

    override fun delete(name: String) {
        files.remove(name)
    }
}

class ThumbnailCacheTest {
    private val files = MemoryFiles()

    @Test
    fun theOneUsedLongestAgoGoesFirst() = runTest {
        val cache = ThumbnailCache(files, 30)
        cache.put("a", ByteArray(10))
        cache.put("b", ByteArray(10))
        cache.put("c", ByteArray(10))
        cache.get("a")
        cache.put("d", ByteArray(10))
        assertEquals(setOf("a", "c", "d"), files.files.keys)
        assertEquals(30L, cache.used.value)
    }

    @Test
    fun theNewestPhotosStayAndTheSizeIsNeverPassed() = runTest {
        val cache = ThumbnailCache(files, 20)
        cache.pin(listOf("new1", "new2", "new3"))
        assertTrue(cache.put("new1", ByteArray(10)))
        assertTrue(cache.put("new2", ByteArray(10)))
        assertFalse(cache.put("new3", ByteArray(10))) // older than what is kept
        assertFalse(cache.put("other", ByteArray(10)))
        assertEquals(setOf("new1", "new2"), files.files.keys)
        cache.resize(10)
        assertEquals(setOf("new1"), files.files.keys)
        cache.clear()
        assertEquals(0L, cache.used.value)
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun theRoomIsToldInPhotos() = runTest {
        val cache = ThumbnailCache(files, 1000)
        assertEquals(0L, cache.perPhoto())
        // Three pictures of two photos.
        cache.put("p-1-medium-square", ByteArray(10))
        cache.put("p-1-zoom-original-2", ByteArray(50))
        cache.put("p-2-medium-square", ByteArray(20))
        assertEquals(40L, cache.perPhoto())
        assertEquals(listOf(0L, 7L, 99L, 120L, 84000L), listOf(0L, 7L, 99L, 123L, 84213L).map(::roughly))
    }

    @Test
    fun whatIsUsedFollowsEveryChange() = runTest {
        files.write("old-1", ByteArray(7))
        val cache = ThumbnailCache(files, 100)
        cache.open()
        assertEquals(7L, cache.used.value)
        cache.put("a", ByteArray(10))
        cache.put("a", ByteArray(4)) // the same picture again
        assertEquals(11L, cache.used.value)
        cache.remove("old-")
        assertEquals(4L, cache.used.value)
        files.delete("a") // taken away by the phone
        cache.get("a")
        assertEquals(0L, cache.used.value)
    }

    @Test
    fun theChoicesAreRemembered() {
        val store = MemorySecureStore()
        assertEquals(CacheSettings(20480, 500), CacheSettings.load(store))
        CacheSettings(2048, 0).save(store)
        assertEquals(CacheSettings(2048, 0), CacheSettings.load(store))
        assertEquals(250, CacheSettings.next(CacheSettings.MAX_CHOICES, 51200))
    }
}
