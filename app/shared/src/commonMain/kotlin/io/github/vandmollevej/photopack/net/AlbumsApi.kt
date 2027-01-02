package io.github.vandmollevej.photopack.net

import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.Photo
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** The answer to a request about albums. [message] is what the server said was wrong, when it said so. */
sealed interface AlbumResult<out T> {
    data class Ok<T>(val value: T) : AlbumResult<T>

    data class Failed(val problem: Problem, val message: String? = null) : AlbumResult<Nothing>
}

/** What a move did: how many photos were moved, and how many were not, with the first reason the server gave. */
data class MoveResult(val moved: Int, val failed: Int, val reason: String? = null)

/** The most photos the server moves in one request. */
internal const val MOVE_CHUNK = 500

internal suspend fun <T> PhotoPackApi.albumCall(
    method: HttpMethod,
    path: String,
    query: List<Pair<String, String>> = emptyList(),
    body: JsonObject? = null,
    slow: Boolean = false,
    read: (JsonElement?) -> T?,
): AlbumResult<T> {
    val (status, bytes) = send(method, path, query, body?.toString(), slow) ?: return AlbumResult.Failed(Problem.Unreachable)
    val json = try {
        Json.parseToJsonElement(bytes.decodeToString())
    } catch (e: IllegalArgumentException) {
        null // no body, or not JSON
    }
    if (status !in 200..299) {
        val message = (json as? JsonObject)?.get("error").asText()
        if (message != null && status in listOf(400, 403, 404, 409)) return AlbumResult.Failed(Problem.Unexpected, message)
        return AlbumResult.Failed(problemForStatus(status) ?: Problem.Unexpected)
    }
    return read(json)?.let { AlbumResult.Ok(it) } ?: AlbumResult.Failed(Problem.ServerVersion)
}

private fun parseAlbum(e: JsonElement): Album? {
    val o = e as? JsonObject ?: return null
    return Album(
        folderId = o["folder_id"].asText() ?: return null,
        path = o["path"].asText() ?: return null,
        name = o["name"].asText() ?: return null,
        count = o["count"].asInt() ?: 0,
        covers = (o["covers"] as? JsonArray)?.mapNotNull { it.asText() }.orEmpty(),
        writable = o["writable"].asBool() == true,
        created = o["created"].asText().orEmpty(),
        day = o["day"].asText().orEmpty(),
    )
}

/** The albums of the answer of the server, or null when it is not one. */
internal fun parseAlbums(e: JsonElement?): List<Album>? = ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull(::parseAlbum)

/**
 * The albums of all folders the user may read, by name. The server goes through every folder for it, so it is given longer
 * than other requests. [keep] gets the answer as text, to show at once the next time.
 */
suspend fun PhotoPackApi.albums(keep: (String) -> Unit = {}): AlbumResult<List<Album>> = albumCall(HttpMethod.Get, "/albums", slow = true) { e ->
    parseAlbums(e)?.also { keep(e.toString()) }
}

/** Makes a new album, a folder directly in the attached folder [folderId]. */
suspend fun PhotoPackApi.createAlbum(folderId: String, name: String): AlbumResult<Album> {
    val body = buildJsonObject {
        put("folder_id", JsonPrimitive(folderId))
        put("name", JsonPrimitive(name))
    }
    return albumCall(HttpMethod.Post, "/albums", body = body) { e -> e?.let(::parseAlbum) }
}

/** Moves an album that holds nothing to the recycle bin. */
suspend fun PhotoPackApi.deleteAlbum(folderId: String, path: String): AlbumResult<Unit> {
    val body = buildJsonObject {
        put("folder_id", JsonPrimitive(folderId))
        put("path", JsonPrimitive(path))
    }
    return albumCall(HttpMethod.Post, "/albums/delete", body = body) { }
}

/** Moves the files of the photos into the album, [MOVE_CHUNK] photos at a time. */
suspend fun PhotoPackApi.moveToAlbum(album: Album, photoIds: List<String>): AlbumResult<MoveResult> {
    var total = MoveResult(0, 0)
    for (chunk in photoIds.chunked(MOVE_CHUNK)) {
        val body = buildJsonObject {
            put("folder_id", JsonPrimitive(album.folderId))
            put("path", JsonPrimitive(album.path))
            put("photo_ids", JsonArray(chunk.map { JsonPrimitive(it) }))
        }
        val result = albumCall(HttpMethod.Post, "/albums/move", body = body) { e ->
            val o = e as? JsonObject ?: return@albumCall null
            val failed = (o["failed"] as? JsonArray).orEmpty()
            MoveResult(o["moved"].asInt() ?: return@albumCall null, failed.size, (failed.firstOrNull() as? JsonObject)?.get("error").asText())
        }
        when (result) {
            is AlbumResult.Failed -> return result
            is AlbumResult.Ok -> total = MoveResult(
                total.moved + result.value.moved,
                total.failed + result.value.failed,
                total.reason ?: result.value.reason,
            )
        }
    }
    return AlbumResult.Ok(total)
}

/** All photos that lie directly in the album, newest first. */
suspend fun PhotoPackApi.albumPhotos(folderId: String, path: String): AlbumResult<List<Photo>> {
    val photos = mutableListOf<Photo>()
    var cursor: String? = null
    var pages = 0
    do {
        val query = listOfNotNull(
            "folder_id" to folderId,
            // Without it the whole folder comes, which is the top of a shared album.
            path.takeIf { it.isNotEmpty() }?.let { "album" to it },
            "limit" to PhotoPackApi.PAGE_SIZE.toString(),
            cursor?.let { "cursor" to it },
        )
        val result = albumCall(HttpMethod.Get, "/photos", query) { e ->
            val o = e as? JsonObject ?: return@albumCall null
            val items = o["items"] as? JsonArray ?: return@albumCall null
            PhotoPage(items.mapNotNull(::parsePhoto), o["next_cursor"].asText()?.takeIf { it.isNotEmpty() })
        }
        val page = when (result) {
            is AlbumResult.Failed -> return result
            is AlbumResult.Ok -> result.value
        }
        photos += page.photos
        val next = page.nextCursor?.takeIf { it != cursor }
        cursor = next
    } while (cursor != null && ++pages < 2_000)
    return AlbumResult.Ok(photos)
}
