package io.github.vandmollevej.photopack.net

import io.github.vandmollevej.photopack.domain.Photo
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A name to look up, with where the picture of the phone was taken, so that the server can name the place. */
data class NameQuery(val name: String, val latitude: Double?, val longitude: Double?, val album: String = "")

/** What the server has under a name. [photo] is null for a file that is not in the index yet. */
data class ExistingFile(
    val sha256: String,
    val size: Long,
    val photo: Photo?,
    /** Where the file on the server was taken, as the server knows it. */
    val serverPlace: String,
    /** Where the picture of the phone was taken, looked up by the server. */
    val phonePlace: String,
)

enum class OnConflict(val wire: String) { Fail("fail"), KeepBoth("keep_both"), Replace("replace") }

/** A file on the NAS that the server has confirmed. */
data class Uploaded(val name: String, val size: Long, val sha256: String, val photoId: String)

sealed interface UploadResult {
    data class Ok(val file: Uploaded) : UploadResult

    /** Another file has the name. */
    data object Conflict : UploadResult

    /** [message] is what the server said was wrong, when it said so. */
    data class Failed(val problem: Problem, val message: String? = null) : UploadResult
}

private fun messageOf(bytes: ByteArray): String? = try {
    (Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject)?.get("error").asText()
} catch (e: IllegalArgumentException) {
    null
}

private fun placeOf(o: JsonObject): String =
    listOfNotNull(o["place"].asText(), o["country"].asText()).filter { it.isNotEmpty() }.joinToString(", ")

/** Which of the names are taken in the folder, by album ("" is the folder itself) and name. At most 200 at a time. Null when the server could not be asked. */
suspend fun PhotoPackApi.checkUploads(folderId: String, names: List<NameQuery>): Map<Pair<String, String>, ExistingFile>? {
    val body = buildJsonObject {
        put(
            "items",
            JsonArray(
                names.map { q ->
                    buildJsonObject {
                        put("name", q.name)
                        if (q.album.isNotEmpty()) put("album", q.album)
                        if (q.latitude != null && q.longitude != null) {
                            put("latitude", q.latitude)
                            put("longitude", q.longitude)
                        }
                    }
                },
            ),
        )
    }
    val (status, bytes) = send(HttpMethod.Post, "/folders/$folderId/uploads/check", body = body.toString()) ?: return null
    if (status !in 200..299) return null
    val items = try {
        (Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject)?.get("items") as? JsonArray
    } catch (e: IllegalArgumentException) {
        null
    } ?: return null
    return items.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        if (o["exists"].asBool() != true) return@mapNotNull null
        val name = o["name"].asText() ?: return@mapNotNull null
        val photo = o["photo"] as? JsonObject
        val position = photo?.let {
            val lat = (it["latitude"] as? JsonPrimitive)?.doubleOrNull
            val lon = (it["longitude"] as? JsonPrimitive)?.doubleOrNull
            if (lat != null && lon != null) "$lat, $lon" else ""
        }.orEmpty()
        (o["album"].asText().orEmpty() to name) to ExistingFile(
            sha256 = o["sha256"].asText().orEmpty(),
            size = (o["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            photo = photo?.let(::parsePhoto),
            serverPlace = photo?.let(::placeOf)?.ifEmpty { position }.orEmpty(),
            phonePlace = placeOf(o),
        )
    }.toMap()
}

/** Sends a file of [size] bytes, read by [body], into the folder. */
suspend fun PhotoPackApi.upload(
    folderId: String,
    name: String,
    takenAt: String,
    onConflict: OnConflict,
    path: String,
    size: Long,
    album: String = "",
): UploadResult {
    val query = listOfNotNull(
        "name" to name,
        "taken_at" to takenAt,
        "on_conflict" to onConflict.wire,
        ("album" to album).takeIf { album.isNotEmpty() },
    )
    val (status, bytes) = putFile("/folders/$folderId/files", query, path, size) ?: return UploadResult.Failed(Problem.Unreachable)
    if (status == 409 && onConflict == OnConflict.Fail) return UploadResult.Conflict
    if (status == 507) return UploadResult.Failed(Problem.StorageFull)
    if (status !in 200..299) return UploadResult.Failed(problemForStatus(status) ?: Problem.Unexpected, messageOf(bytes))
    val o = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    } ?: return UploadResult.Failed(Problem.ServerVersion)
    return UploadResult.Ok(
        Uploaded(
            name = o["name"].asText() ?: return UploadResult.Failed(Problem.ServerVersion),
            size = (o["size"] as? JsonPrimitive)?.longOrNull ?: -1,
            sha256 = o["sha256"].asText().orEmpty(),
            photoId = o["photo_id"].asText().orEmpty(),
        ),
    )
}

/** What a deletion on the server did; [reason] is the first reason the server gave for one that was not deleted. */
data class DeleteResult(val deleted: List<String>, val reason: String?)

/** Moves photos to the recycle bin of their shared folder. Null when the server could not be asked. */
suspend fun PhotoPackApi.deletePhotos(photoIds: List<String>): DeleteResult? {
    val done = mutableListOf<String>()
    var reason: String? = null
    for (chunk in photoIds.chunked(500)) {
        val body = buildJsonObject { put("photo_ids", JsonArray(chunk.map { JsonPrimitive(it) })) }
        val (status, bytes) = send(HttpMethod.Post, "/photos/delete", body = body.toString()) ?: return null
        if (status !in 200..299) return null
        val o = try {
            Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        val failed = (o["failed"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val failedIds = failed.mapNotNull { it["photo_id"].asText() }.toSet()
        done += chunk.filter { it !in failedIds }
        reason = reason ?: failed.firstOrNull()?.get("error").asText()
    }
    return DeleteResult(done, reason)
}

/** What a move of screenshots did: the new ids by the old ones, and the photos to try again. */
data class MoveScreenshotsResult(val ids: Map<String, String>, val again: Set<String>)

/**
 * Moves photos that lie directly in the folder into its folder [album], which is made when it is not there. At most 500 at
 * a time. Null when the server could not be asked or would not.
 */
suspend fun PhotoPackApi.moveScreenshots(folderId: String, album: String, photoIds: List<String>): MoveScreenshotsResult? {
    val body = buildJsonObject {
        put("folder_id", folderId)
        put("path", album)
        put("create", true)
        put("unsorted_only", true)
        put("photo_ids", JsonArray(photoIds.map { JsonPrimitive(it) }))
    }
    val (status, bytes) = send(HttpMethod.Post, "/albums/move", body = body.toString()) ?: return null
    if (status !in 200..299) return null
    val o = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    } ?: return null
    val ids = (o["ids"] as? JsonObject).orEmpty().mapNotNull { (old, new) -> new.asText()?.let { old to it } }.toMap()
    val again = (o["failed"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .filter { it["error"].asText() in setOf("could not move", "no write access") }
        .mapNotNull { it["photo_id"].asText() }
        .toSet()
    return MoveScreenshotsResult(ids, again)
}

/** What a renaming did: how many got their new name, and the photos to try again. */
data class RenameResult(val renamed: Int, val again: Set<String>)

/**
 * Gives photos a new name, without its ending, where they are. At most 500 at a time. Null when the server could not be
 * asked or would not.
 */
suspend fun PhotoPackApi.renamePhotos(names: List<Pair<String, String>>): RenameResult? {
    val body = buildJsonObject {
        put(
            "items",
            JsonArray(
                names.map { (id, name) ->
                    buildJsonObject {
                        put("photo_id", id)
                        put("name", name)
                    }
                },
            ),
        )
    }
    val (status, bytes) = send(HttpMethod.Post, "/photos/rename", body = body.toString()) ?: return null
    if (status !in 200..299) return null
    val o = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    } ?: return null
    val again = (o["failed"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .filter { it["error"].asText() in setOf("could not rename", "no write access") }
        .mapNotNull { it["photo_id"].asText() }
        .toSet()
    return RenameResult((o["renamed"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0, again)
}
