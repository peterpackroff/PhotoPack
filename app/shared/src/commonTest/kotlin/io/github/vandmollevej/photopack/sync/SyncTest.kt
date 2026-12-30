package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.ExistingFile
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
        assertEquals(listOf("50"), removed(SyncSettings(useLimits = true, maxDays = 30)))
        assertEquals(listOf("10", "50"), removed(SyncSettings(useLimits = true, maxCount = 1)))
        assertEquals(listOf("50"), removed(SyncSettings(useLimits = true, maxGigabytes = 2)))
        assertEquals(listOf("10", "50"), removed(SyncSettings(useLimits = true, maxDays = 30, maxCount = 1)))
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
        assertEquals(true, d.photosWifi && d.photosMobile && d.videosWifi && d.videosMobile)
        assertEquals("", d.screenshotStart)
        val chosen = d.copy(videosMobile = false, usedTexts = listOf("Old "), galleryColumns = 5, useLimits = true, maxGigabytes = 50, folderId = "f", setupSeen = true)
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

    private fun loaded(json: String) = SyncSettings.load(MemorySecureStore().apply { write("settings.sync", json) })

    private fun ways(s: SyncSettings) = listOf(s.photosWifi, s.photosMobile, s.videosWifi, s.videosMobile)

    @Test
    fun whatWasChosenBeforePhotosAndVideosWereApartGoesOn() {
        assertEquals(listOf(true, true, true, true), ways(loaded("""{"setupSeen":true}""")))
        assertEquals(listOf(false, false, false, false), ways(loaded("""{"enabled":false,"mobileData":true,"videos":true}""")))
        assertEquals(listOf(true, false, true, false), ways(loaded("""{"enabled":true,"mobileData":false,"videos":true}""")))
        assertEquals(listOf(true, true, false, false), ways(loaded("""{"enabled":true,"mobileData":true,"videos":false}""")))
        assertEquals(listOf(true, true, true, false), ways(loaded("""{"enabled":true,"mobileData":true,"videos":true,"videosOnlyWifi":true}""")))
        // The new choices count when they are there, whatever stands beside them.
        assertEquals(listOf(false, true, false, true), ways(loaded("""{"enabled":true,"photosWifi":false,"photosMobile":true,"videosWifi":false,"videosMobile":true}""")))
    }

    @Test
    fun removalAndLimitsFromBeforeRemoveTheSamePhotos() {
        val limited = loaded("""{"remove":true,"useLimits":true,"maxDays":30}""")
        assertEquals(false, limited.remove)
        assertEquals(listOf("50"), removed(limited))
        assertEquals(listOf("1", "10", "50"), removed(loaded("""{"remove":true}""")))
        // A limit without the removal did nothing.
        assertEquals(emptyList(), removed(loaded("""{"remove":false,"useLimits":true,"maxDays":30}""")))
    }

    @Test
    fun anOffKindIsNeverSent() {
        val s = SyncSettings(photosWifi = true, photosMobile = false, videosWifi = false, videosMobile = false)
        assertEquals(true, s.maySend(video = false, onWifi = true))
        assertEquals(false, s.maySend(video = false, onWifi = false))
        assertEquals(false, s.maySend(video = true, onWifi = true))
        assertEquals(true, s.uploads)
        assertEquals(false, s.withoutUpload().uploads)
    }

    @Test
    fun theTextBeforeScreenshotsIsMadeSafe() {
        fun start(text: String) = SyncSettings(screenshotPrefix = true, screenshotText = text).screenshotStart
        assertEquals("Screenshot - ", SyncSettings(screenshotPrefix = true).screenshotStart)
        assertEquals("", SyncSettings(screenshotText = "a ").screenshotStart)
        assertEquals("a_b ", start(" a/b "))
        assertEquals("", start("  "))
        for (text in listOf("", "Screenshot - ", "Skærm ")) assertEquals("DateFirst" to text, partsOf(formOf("DateFirst", text)))
    }

    @Test
    fun aNewTextTakesThePlaceOfTheOneBefore() {
        val used = SyncSettings().afterText("Screenshot - ").afterText("Skærm ").afterText("Skærm ").afterText("Skærm - ").usedTexts
        assertEquals(listOf("Skærm ", "Skærm - "), used)
        assertEquals("IMG_1.jpg", withoutText("Skærm - IMG_1.jpg", used))
        assertEquals("IMG_1.jpg", withoutText("Screenshot - IMG_1.jpg", used))
        assertEquals("IMG_1.jpg", withoutText("IMG_1.jpg", used))
        assertEquals("Skærm .jpg", withoutText("Skærm .jpg", used))
    }

    private fun there(taken: Long, width: Int, height: Int, size: Long) =
        ExistingFile("other", size, Photo("p", taken, MediaKind.Photo, width, height), "", "")

    @Test
    fun aConflictIsSettledAsChosen() {
        val mine = LocalAsset("1", "a.jpg", 100, 10, "", width = 40, height = 30)
        fun of(choice: ConflictChoice, there: ExistingFile) = outcome(choice, mine, 10, there)
        val older = there(taken = 50, width = 20, height = 10, size = 99)
        val newer = there(taken = 150, width = 80, height = 60, size = 5)
        val unknown = ExistingFile("other", 5, null, "", "")
        assertEquals(Outcome.Both, of(ConflictChoice.KeepBoth, older))
        assertEquals(Outcome.Replace, of(ConflictChoice.Overwrite, newer))
        assertEquals(Outcome.Skip, of(ConflictChoice.Ignore, older))
        assertEquals(Outcome.Replace, of(ConflictChoice.KeepNewest, older))
        assertEquals(Outcome.Skip, of(ConflictChoice.KeepNewest, newer))
        assertEquals(Outcome.Both, of(ConflictChoice.KeepNewest, unknown))
        // The most pixels, whatever the bytes say; with as many the most bytes.
        assertEquals(Outcome.Replace, of(ConflictChoice.KeepBest, older))
        assertEquals(Outcome.Skip, of(ConflictChoice.KeepBest, newer))
        assertEquals(Outcome.Replace, of(ConflictChoice.KeepBest, there(100, 40, 30, 5)))
        assertEquals(Outcome.Skip, of(ConflictChoice.KeepBest, there(100, 40, 30, 50)))
        assertEquals(Outcome.Both, of(ConflictChoice.KeepBest, there(100, 30, 40, 10)))
    }

    @Test
    fun timesAreWrittenAsTheServerReadsThem() {
        assertEquals("1970-01-01T00:00:00Z", rfc3339(0))
        assertEquals("2024-02-29T13:05:09Z", rfc3339(1_709_211_909_000))
        assertEquals("a.heic", withExtension("a.HEIC", "heic").lowercase())
        assertEquals("a.jpg", withExtension("a.heic", "jpg"))
    }
}
