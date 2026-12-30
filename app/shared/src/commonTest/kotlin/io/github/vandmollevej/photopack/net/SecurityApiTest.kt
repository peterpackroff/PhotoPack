package io.github.vandmollevej.photopack.net

import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SecurityApiTest {
    private val session = Session(baseUrl = "https://nas.example.net:5001", account = "peter", sid = "SID-ABCD1234", synoToken = "TOKEN-ABCD1")

    private fun api(handler: MockRequestHandler) = PhotoPackApi(mockClient(handler), session)

    private val answer = """{"trusted_only":true,"devices":[{"id":"d1","name":"iPhone","at":"2026-12-30T13:02:00Z","place":"","home":true,"trusted":true,"current":true}],""" +
        """"logins":[{"at":"2026-12-29T19:15:00Z","device":"Pixel 8","place":"Copenhagen","home":false}]}"""

    @Test
    fun devicesAndLoginsAreRead() = runTest {
        val read = api { respond(answer, HttpStatusCode.OK, jsonHeaders()) }.security()
        assertEquals(listOf(TrustDevice("d1", "iPhone", "2026-12-30T13:02:00Z", "", home = true, trusted = true, current = true)), read?.devices)
        assertEquals(listOf(LoginSeen("2026-12-29T19:15:00Z", "Pixel 8", "Copenhagen", home = false)), read?.logins)
        assertEquals(true, read?.trustedOnly)
        assertEquals(true, read?.hasPlaces)
    }

    @Test
    fun aServerWithoutItAnswersNothing() = runTest {
        assertNull(api { respond("404 page not found", HttpStatusCode.NotFound) }.security())
    }

    @Test
    fun theLastTrustedDeviceStaysTrusted() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val api = api {
            seen += it
            respond("""{"error":"the last trusted device"}""", HttpStatusCode.Conflict, jsonHeaders())
        }
        assertEquals(SecurityAnswer(null, lastTrusted = true), api.setTrusted("d 1", false))
        assertEquals("PUT", seen.single().method.value)
        assertEquals("/security/devices/d%201", seen.single().url.encodedPath.substringAfter("/api/v1"))
    }

    @Test
    fun aDeviceThatIsNotTrustedIsToldApartFromOtherRefusals() = runTest {
        var trusted = false
        val api = api {
            if (trusted) respond("""[]""", HttpStatusCode.OK, jsonHeaders())
            else respond("""{"error":"this device is not trusted"}""", HttpStatusCode.Forbidden, jsonHeaders())
        }
        assertEquals(Problem.DeviceNotTrusted, assertIs<ApiResult.Failed>(api.folders()).problem)
        assertEquals(true, api.untrusted.value)
        assertEquals(false, api.trustedNow())
        trusted = true
        assertEquals(true, api.trustedNow())
        assertEquals(false, api.untrusted.value)
        val other = api { respond("""{"error":"no rights"}""", HttpStatusCode.Forbidden, jsonHeaders()) }
        other.folders()
        assertEquals(false, other.untrusted.value)
    }

    @Test
    fun onlyARuleThatDeletesSomethingNowIsAskedAbout() {
        val day = 86_400_000L
        val old = Recycled("f", "a.jpg", "a.jpg", deletedAt = "1970-01-01T00:00:00Z")
        val gigabyte = 1024L * 1024 * 1024
        assertEquals(false, RecycleRules(days = 30).deleteNow(listOf(old), 0, 29 * day))
        assertEquals(true, RecycleRules(days = 30).deleteNow(listOf(old), 0, 31 * day))
        assertEquals(false, RecycleRules(gigabytes = 1).deleteNow(emptyList(), gigabyte, 0))
        assertEquals(true, RecycleRules(gigabytes = 1).deleteNow(emptyList(), gigabyte + 1, 0))
        assertEquals(false, RecycleRules(photos = 1).deleteNow(listOf(old), 0, 0))
        assertEquals(true, RecycleRules(photos = 1).deleteNow(listOf(old, old), 0, 0))
        // Turning a rule off, or leaving it as it is, deletes nothing.
        assertEquals(RecycleRules(), RecycleRules(days = 30, photos = 100).changed(RecycleRules(photos = 100)))
    }
}
