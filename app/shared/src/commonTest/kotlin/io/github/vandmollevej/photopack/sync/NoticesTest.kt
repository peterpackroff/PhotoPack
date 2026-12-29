package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DAY = 24L * 60 * 60 * 1000
private const val GB = 1024L * 1024 * 1024

private class MapStore : SecureStore {
    val values = mutableMapOf<String, String>()
    override fun read(key: String) = values[key]
    override fun write(key: String, value: String) {
        values[key] = value
    }
    override fun delete(key: String) {
        values.remove(key)
    }
}

class NoticesTest {
    @Test
    fun remindsAfterThreeDaysOnlyWhenSomethingWaits() {
        val store = MapStore()
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0), 0))
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 2), 2 * DAY))
        assertEquals(listOf(Notice.Reminder), dueNotices(store, Round(waiting = 2), 3 * DAY))
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 2), 4 * DAY))
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0), 9 * DAY))
    }

    @Test
    fun aFullBinIsToldOnce() {
        val store = MapStore()
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0, binBytes = 3 * GB), 0))
        assertEquals(listOf(Notice.BinFull), dueNotices(store, Round(waiting = 0, binBytes = 4 * GB), 0))
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0, binBytes = 5 * GB), 0))
    }

    @Test
    fun errorsAreOffUntilChosen() {
        val store = MapStore()
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0, offline = true), 0))
        NoticeSettings(offline = true).save(store)
        assertEquals(emptyList(), dueNotices(store, Round(waiting = 0), 0))
        assertEquals(listOf(Notice.Offline), dueNotices(store, Round(waiting = 0, offline = true), 0))
    }
}
