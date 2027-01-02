package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.library.MemoryFiles
import io.github.vandmollevej.photopack.net.ExistingFile
import io.github.vandmollevej.photopack.net.MemorySecureStore
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Session
import io.github.vandmollevej.photopack.net.jsonHeaders
import io.github.vandmollevej.photopack.net.mockClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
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

    /** A phone that deletes the first [deletes] photos it is asked to, and then answers [answer]. */
    private class FakePhone(count: Int, val deletes: Int, val answer: Boolean?) : PhotoLibrary {
        var here = (1..count).map { LocalAsset("$it", "$it.jpg", it.toLong(), 1, "") }

        override fun access() = PhotoAccess.Full
        override suspend fun assets() = here
        override suspend fun export(id: String, livePart: Boolean): ExportedFile? = null
        override fun release(file: ExportedFile) = Unit
        override suspend fun location(id: String): Pair<Double, Double>? = null
        override suspend fun thumbnail(id: String): ByteArray? = null
        override suspend fun delete(ids: List<String>): Boolean? {
            val gone = ids.take(deletes).toSet()
            here = here.filterNot { it.id in gone }
            return answer
        }
        override fun onWifi() = true
        override fun schedule(enabled: Boolean, mobileData: Boolean) = Unit
    }

    /** Clears [count] uploaded photos off the phone, runs a round after it, and gives what the server was asked to delete. */
    private fun askedToDeleteAfterClear(phone: FakePhone, count: Int, meanwhile: () -> Unit = {}): List<String> {
        val asked = mutableListOf<String>()
        runTest {
            val api = PhotoPackApi(
                mockClient { request ->
                    if (request.url.encodedPath.endsWith("/photos/delete")) asked += request.body.toByteArray().decodeToString()
                    respond("""{"deleted":[],"failed":0}""", HttpStatusCode.OK, jsonHeaders())
                },
                Session("https://nas.example.net:5001", "peter", "SID-ABCD1234", "TOKEN-ABCD1"),
            )
            val ledger = Ledger(MemoryFiles())
            (1..count).forEach { ledger["$it"] = LedgerEntry("p$it") }
            // Something else that is known is still on the phone, as it always is.
            phone.here += LocalAsset("other", "other.jpg", 0, 1, "")
            ledger["other"] = LedgerEntry("pother")
            val settings = SyncSettings(setupSeen = true, folderId = "f", deleteOnServer = true)
            val engine = SyncEngine(api, phone, ledger, { settings }, { 0L })
            engine.clear((1..count).map { "$it" })
            meanwhile()
            engine.run(mayRemove = true)
        }
        return asked
    }

    @Test
    fun whatIsClearedOffThePhoneIsNeverDeletedOnTheServer() {
        for ((deletes, answer) in listOf(800 to true, 500 to false, 0 to false, 500 to null, 0 to null)) {
            assertEquals(emptyList(), askedToDeleteAfterClear(FakePhone(800, deletes, answer), 800), "$deletes deleted, answer $answer")
        }
        // The phone was turned while it asked, and the user says yes only after that.
        val turned = FakePhone(800, 0, null)
        assertEquals(emptyList(), askedToDeleteAfterClear(turned, 800) { turned.here = turned.here.filter { it.id == "other" } })
    }

    @Test
    fun aPhotoTheUserDeletesLaterStillFollowsOnTheServer() {
        // The user said no to clearing, and then deletes one photo in the phone's own album.
        val phone = FakePhone(3, 0, false)
        val asked = askedToDeleteAfterClear(phone, 3) { phone.here = phone.here.filterNot { it.id == "2" } }
        assertEquals(1, asked.size)
        assertEquals(true, "\"p2\"" in asked.single() && "\"p1\"" !in asked.single() && "\"p3\"" !in asked.single())
    }

    @Test
    fun theDateInANameCanBeWrittenFourWays() {
        val stamp = "2026-12-27_14.05.09"
        assertEquals(
            listOf("2026,12,27 a.jpg", "2026-12-27 a.jpg", "27-12-2026 a.jpg", "12-27-2026 a.jpg"),
            DateStyle.entries.map { NameFormat.DateFirst.apply(stamp, "a.jpg", it) },
        )
        assertEquals("27-12-2026_14.05 a.jpg", NameFormat.DateTimeFirst.apply(stamp, "a.jpg", DateStyle.Danish))
        assertEquals(DateStyle.Comma, SyncSettings.load(MemorySecureStore()).dateStyle)
        val before = MemorySecureStore()
        before.write("settings.sync", """{"dateInName":true}""")
        assertEquals(DateStyle.Iso, SyncSettings.load(before).dateStyle)
    }

    @Test
    fun timesAreWrittenAsTheServerReadsThem() {
        assertEquals("1970-01-01T00:00:00Z", rfc3339(0))
        assertEquals("2024-02-29T13:05:09Z", rfc3339(1_709_211_909_000))
        assertEquals("a.heic", withExtension("a.HEIC", "heic").lowercase())
        assertEquals("a.jpg", withExtension("a.heic", "jpg"))
    }
}
