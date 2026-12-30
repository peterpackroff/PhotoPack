package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Session
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.mockClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class ThumbnailLoaderTest {
    private val session = Session("https://nas.example.net:5001", "peter", "SID-ABCD1234", null)

    /** A made-up server: a photo id gives a picture of that name (the bytes of the id), 'video' has none, 'down' fails, 'new' is not found the first time. */
    private class Server {
        val requests = mutableListOf<String>()
        val client = mockClient { request ->
            val id = request.url.encodedPath.removePrefix("/photopack/api/v1/photos/").substringBefore('/')
            requests += id + "|" + request.url.encodedQuery
            when (id) {
                "video" -> respond("", HttpStatusCode.UnsupportedMediaType)
                "down" -> respond("", HttpStatusCode.ServiceUnavailable)
                "new" -> if (requests.count { it.startsWith("new|") } < 2) respond("", HttpStatusCode.NotFound) else respond(id.encodeToByteArray(), HttpStatusCode.OK)
                "broken" -> respond("garbage", HttpStatusCode.OK)
                else -> respond(id.encodeToByteArray(), HttpStatusCode.OK)
            }
        }
    }

    private fun loader(server: Server, budget: Long = 1_000) = ThumbnailLoader<String>(
        api = PhotoPackApi(server.client, session),
        decode = { bytes -> bytes.decodeToString().takeIf { it != "garbage" } },
        weigh = { it.length },
        budgetBytes = budget,
        clock = clock,
    )

    private val clock = TestTimeSource()

    @Test
    fun aPictureIsFetchedOnceAndThenKept() = runTest {
        val server = Server()
        val l = loader(server)
        assertEquals("abc", l.load("abc", ThumbSize.Medium, ThumbFit.Square))
        assertEquals("abc", l.load("abc", ThumbSize.Medium, ThumbFit.Square))
        assertEquals(1, server.requests.size)
        assertEquals("abc|size=medium&fit=square", server.requests[0])
    }

    @Test
    fun anotherSizeOrShapeIsAnotherPicture() = runTest {
        val server = Server()
        val l = loader(server)
        l.load("abc", ThumbSize.Medium, ThumbFit.Square)
        l.load("abc", ThumbSize.Large, ThumbFit.Square)
        l.load("abc", ThumbSize.Medium, ThumbFit.Original)
        assertEquals(3, server.requests.size)
    }

    @Test
    fun aPhotoWithoutAThumbnailIsRememberedAsThat() = runTest {
        val server = Server()
        val l = loader(server)
        assertNull(l.load("video", ThumbSize.Medium, ThumbFit.Square))
        assertNull(l.load("video", ThumbSize.Medium, ThumbFit.Square))
        assertEquals(1, server.requests.size)
    }

    @Test
    fun aPhotoWithoutAThumbnailIsAskedForAgainLater() = runTest {
        val server = Server()
        val l = loader(server)
        assertNull(l.load("video", ThumbSize.Medium, ThumbFit.Square))
        clock += 2.minutes
        assertNull(l.load("video", ThumbSize.Medium, ThumbFit.Square))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun twoWhoAskAtTheSameTimeMakeOneRequest() = runTest {
        val server = Server()
        val l = loader(server)
        val both = List(2) { async { l.load("abc", ThumbSize.Medium, ThumbFit.Square) } }.awaitAll()
        assertEquals(listOf<String?>("abc", "abc"), both)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun aPictureInMemoryIsReadyAtOnce() = runTest {
        val l = loader(Server())
        assertNull(l.ready("abc", ThumbSize.Medium, ThumbFit.Square))
        l.load("abc", ThumbSize.Medium, ThumbFit.Square)
        assertEquals("abc", l.ready("abc", ThumbSize.Medium, ThumbFit.Square))
    }

    @Test
    fun aPictureThatCannotBeDecodedIsRememberedAsWithoutAThumbnail() = runTest {
        val server = Server()
        val l = loader(server)
        assertNull(l.load("broken", ThumbSize.Medium, ThumbFit.Square))
        assertNull(l.load("broken", ThumbSize.Medium, ThumbFit.Square))
        assertEquals(1, server.requests.size)
    }

    @Test
    fun aPhotoThatIsNotThereYetIsAskedForAgain() = runTest {
        val l = loader(Server())
        assertNull(l.load("new", ThumbSize.Medium, ThumbFit.Square))
        assertFalse(l.hasNone("new", ThumbSize.Medium, ThumbFit.Square))
        assertEquals("new", l.load("new", ThumbSize.Medium, ThumbFit.Square))
        assertNull(l.load("video", ThumbSize.Medium, ThumbFit.Square))
        assertTrue(l.hasNone("video", ThumbSize.Medium, ThumbFit.Square))
    }

    @Test
    fun aFailureIsNotRememberedSoTheNextTryAsksAgain() = runTest {
        val server = Server()
        val l = loader(server)
        assertNull(l.load("down", ThumbSize.Medium, ThumbFit.Square))
        assertNull(l.load("down", ThumbSize.Medium, ThumbFit.Square))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun whenTheBudgetIsFullTheOneUsedLongestAgoGoes() = runTest {
        val server = Server()
        val l = loader(server, budget = 13) // two pictures of six characters fit, three do not
        l.load("aaaaaa", ThumbSize.Small, ThumbFit.Square)
        l.load("bbbbbb", ThumbSize.Small, ThumbFit.Square)
        l.load("aaaaaa", ThumbSize.Small, ThumbFit.Square) // used again: now b is the oldest
        assertEquals(2, server.requests.size)
        l.load("cccccc", ThumbSize.Small, ThumbFit.Square) // over budget: b goes
        assertEquals(3, server.requests.size)
        l.load("aaaaaa", ThumbSize.Small, ThumbFit.Square)
        assertEquals(3, server.requests.size) // a was kept
        l.load("bbbbbb", ThumbSize.Small, ThumbFit.Square)
        assertEquals(4, server.requests.size) // b has to be fetched again
    }

    @Test
    fun aPictureThatAloneIsOverTheBudgetIsStillShown() = runTest {
        val server = Server()
        val l = loader(server, budget = 3)
        assertEquals("toolong", l.load("toolong", ThumbSize.Small, ThumbFit.Square))
        assertEquals("toolong", l.load("toolong", ThumbSize.Small, ThumbFit.Square))
        assertEquals(1, server.requests.size)
    }
}
