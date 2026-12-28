package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.MemorySecureStore
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncTest {
    private fun sha(text: String) = Sha256().apply { update(text.encodeToByteArray()) }.hex()

    @Test
    fun sha256MatchesTheStandard() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha("abc"))
        // Longer than one block, with the length in a block of its own.
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
    }

    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day
    private val assets = listOf(1, 10, 50).map { age -> LocalAsset("$age", "$age.jpg", now - age * day, 1024L * 1024 * 1024, "") }

    private fun removed(settings: SyncSettings) = removable(assets, settings, now) { true }

    @Test
    fun aPhotoGoesWhenOneLimitIsPassed() {
        assertEquals(listOf("1", "10", "50"), removed(SyncSettings(remove = true)))
        assertEquals(listOf("50"), removed(SyncSettings(remove = true, useLimits = true, maxDays = 30)))
        assertEquals(listOf("10", "50"), removed(SyncSettings(remove = true, useLimits = true, maxCount = 1)))
        assertEquals(listOf("50"), removed(SyncSettings(remove = true, useLimits = true, maxGigabytes = 2)))
        assertEquals(listOf("10", "50"), removed(SyncSettings(remove = true, useLimits = true, maxDays = 30, maxCount = 1)))
    }

    @Test
    fun nothingUnconfirmedOrOldIsRemovedWhenOnlyNewAre() {
        val chosen = SyncSettings(remove = true, removeOnlyNew = true)
        assertEquals(listOf("1"), removable(assets, chosen, now, isNew = { it != "10" }) { it != "50" })
    }

    @Test
    fun theDefaultsKeepEverythingOnThePhoneAndItsName() {
        val store = MemorySecureStore()
        val d = SyncSettings.load(store)
        assertEquals(false, d.remove)
        assertEquals(false, d.dateInName)
        assertEquals(true, d.mobileData)
        val chosen = d.copy(enabled = true, useLimits = true, maxGigabytes = 50, folderId = "f", setupSeen = true)
        chosen.save(store)
        assertEquals(chosen, SyncSettings.load(store))
    }

    @Test
    fun screenshotsHaveAFolderOfTheirOwnUnlessSetUpBefore() {
        assertEquals("Screenshots", SyncSettings().screenshotAlbum)
        assertEquals("Screenshots", SyncSettings(screenshotFolder = " ").screenshotAlbum)
        assertEquals("a_b", SyncSettings(screenshotFolder = "a/b").screenshotAlbum)
        assertEquals("", SyncSettings(screenshotsApart = false).screenshotAlbum)
        assertEquals("2026/Summer/Screenshots", SyncSettings(folderPath = "2026/Summer").screenshotAlbum)
        val store = MemorySecureStore()
        store.write("settings.sync", """{"setupSeen":true}""")
        assertEquals(false, SyncSettings.load(store).screenshotsApart)
    }

    @Test
    fun timesAreWrittenAsTheServerReadsThem() {
        assertEquals("1970-01-01T00:00:00Z", rfc3339(0))
        assertEquals("2024-02-29T13:05:09Z", rfc3339(1_709_211_909_000))
        assertEquals("a.heic", withExtension("a.HEIC", "heic").lowercase())
        assertEquals("a.jpg", withExtension("a.heic", "jpg"))
    }
}
