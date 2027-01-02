package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.net.MonthHash
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Session
import io.github.vandmollevej.photopack.net.jsonHeaders
import io.github.vandmollevej.photopack.net.mockClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeptLibraryTest {
    private class Memory : FileStore {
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

    private fun item(id: String, day: String) = Json.parseToJsonElement("""{"id":"$id","taken_at":"${day}T10:00:00Z","media":"photo"}""")

    @Test
    fun whatIsKeptComesBackForTheSameAccountOnly() = runTest {
        val files = Memory()
        val months = KeptLibrary.group(
            listOf(MonthHash("2025-12", "a"), MonthHash("2025-11", "b")),
            listOf(item("p1", "2025-12-02"), item("p2", "2025-11-30")),
        )
        KeptLibrary(files, "peter@nas").write(months)

        val back = KeptLibrary(files, "peter@nas").read()!!
        assertEquals(listOf("2025-12" to "a", "2025-11" to "b"), back.map { it.month to it.hash })
        assertEquals(listOf("p1", "p2"), back.flatMap { it.photos }.map { it.id })
        assertNull(KeptLibrary(files, "anna@nas").read())

        KeptLibrary(files, "peter@nas").clear()
        assertNull(KeptLibrary(files, "peter@nas").read())
    }

    @Test
    fun onlyTheMonthThatChangedIsReadAgain() = runTest {
        val files = Memory()
        KeptLibrary(files, "peter@nas").write(
            KeptLibrary.group(
                listOf(MonthHash("2025-12", "old"), MonthHash("2025-11", "same")),
                listOf(item("p1", "2025-12-02"), item("p2", "2025-11-30")),
            ),
        )
        val asked = mutableListOf<String>()
        val client = mockClient { request ->
            val name = request.url.encodedPath.substringAfterLast('/')
            asked += name + request.url.parameters["from"]?.let { " $it" }.orEmpty()
            val body = when (name) {
                "info" -> """{"name":"PhotoPack","version":"0.1.0","api":"v1"}"""
                "me" -> """{"id":"u1","name":"Peter","is_admin":false,"groups":[]}"""
                "folders" -> "[]"
                "months" -> """{"items":[{"month":"2025-12","hash":"new"},{"month":"2025-11","hash":"same"}]}"""
                else -> """{"items":[{"id":"p3","taken_at":"2025-12-03T10:00:00Z","media":"photo"}]}"""
            }
            respond(body, HttpStatusCode.OK, jsonHeaders())
        }
        val library = LibraryController(
            PhotoPackApi(client, Session("https://nas.example.net:5001", "peter", "SID-ABCD1234", "TOKEN-ABCD1")),
            this,
            kept = KeptLibrary(files, "peter@nas"),
        )
        library.start()
        val state = library.state.first { it.complete }
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("p3", "p2"), state.photos.map { it.id })
        assertEquals(listOf("info", "me", "folders", "months", "photos 2025-12-01T00:00:00Z"), asked)
        library.stop()
    }

    @Test
    fun aMonthEndsWhereTheNextBegins() {
        assertEquals("2025-12-01T00:00:00Z" to "2026-01-01T00:00:00Z", KeptLibrary.span("2025-12"))
        assertEquals("2025-09-01T00:00:00Z" to "2025-10-01T00:00:00Z", KeptLibrary.span("2025-09"))
    }
}
