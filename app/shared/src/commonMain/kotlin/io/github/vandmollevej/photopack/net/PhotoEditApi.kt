package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

// Who is in a photo, and saving an edited picture.

/** A part of the upright picture, in fractions of it. */
data class PictureBox(val x: Float, val y: Float, val w: Float, val h: Float) {
    /** A person who is on the photo as a whole has no place in it. */
    val isWhole: Boolean get() = w <= 0f || h <= 0f
}

/** One person on a photo: a face that was found ([name] is null when nobody has named it) or one that was put there. */
data class PhotoTag(val faceId: String, val name: String?, val box: PictureBox, val manual: Boolean)

/** What was changed in a picture, in the order the server does it: turned, mirrored, straightened, cut, coloured. */
data class PictureChange(
    val rotate: Int = 0,
    val flip: Boolean = false,
    val angle: Float = 0f,
    val crop: PictureBox? = null,
    /** A 4 by 5 colour matrix, or null for the colours as they are. */
    val color: List<Float>? = null,
) {
    val isNothing: Boolean get() = rotate == 0 && !flip && angle == 0f && crop == null && color == null
}

private fun boxJson(box: PictureBox) = buildJsonObject {
    put("x", JsonPrimitive(box.x))
    put("y", JsonPrimitive(box.y))
    put("w", JsonPrimitive(box.w))
    put("h", JsonPrimitive(box.h))
}

private fun parseTag(e: JsonElement): PhotoTag? {
    val o = e as? JsonObject ?: return null
    val box = o["box"] as? JsonObject
    fun side(name: String) = (box?.get(name) as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0f
    return PhotoTag(
        faceId = o["face_id"].asText() ?: return null,
        name = o["name"].asText()?.takeIf { it.isNotBlank() },
        box = PictureBox(side("x"), side("y"), side("w"), side("h")),
        manual = o["manual"].asBool() == true,
    )
}

/** The body of the answer, or why there is none: the server's own sentence when it gave one. */
private suspend fun <T> PhotoPackApi.editCall(method: HttpMethod, path: String, body: JsonObject?, read: (JsonElement) -> T?): PeopleResult<T> {
    val (status, bytes) = send(method, path, body = body?.toString()) ?: return PeopleResult.Failed(Problem.Unreachable)
    val json = try {
        Json.parseToJsonElement(bytes.decodeToString())
    } catch (e: IllegalArgumentException) {
        null // no body, or not JSON
    }
    if (status !in 200..299) {
        val message = (json as? JsonObject)?.get("error").asText()
        if (status == 503 && message != null && message.contains("face recognition")) return PeopleResult.NotSetUp
        if (message != null && status in listOf(400, 403, 404, 409, 415)) return PeopleResult.Failed(Problem.Unexpected, message)
        return PeopleResult.Failed(problemForStatus(status) ?: Problem.Unexpected)
    }
    return json?.let(read)?.let { PeopleResult.Ok(it) } ?: PeopleResult.Failed(Problem.ServerVersion)
}

suspend fun PhotoPackApi.photoPeople(photoId: String): PeopleResult<List<PhotoTag>> =
    editCall(HttpMethod.Get, "/photos/${photoId.encodeURLPathPart()}/people", null) { e ->
        ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull(::parseTag)
    }

/** Puts a person on a photo: on a face that was found ([faceId]), on a marked part ([box]), or on the photo as a whole. */
suspend fun PhotoPackApi.addPhotoPerson(photoId: String, name: String, faceId: String? = null, box: PictureBox? = null): PeopleResult<PhotoTag> =
    editCall(
        HttpMethod.Post,
        "/photos/${photoId.encodeURLPathPart()}/people",
        buildJsonObject {
            put("name", JsonPrimitive(name))
            if (faceId != null) put("face_id", JsonPrimitive(faceId))
            if (faceId == null && box != null) put("box", boxJson(box))
        },
        ::parseTag,
    )

/** Saves a changed picture: in the place of the old one ([overwrite]), or as a new one next to it. */
suspend fun PhotoPackApi.saveEdit(photoId: String, change: PictureChange, overwrite: Boolean): PeopleResult<Unit> =
    editCall(
        HttpMethod.Post,
        "/photos/${photoId.encodeURLPathPart()}/edit",
        buildJsonObject {
            put("mode", JsonPrimitive(if (overwrite) "overwrite" else "copy"))
            put("rotate", JsonPrimitive(change.rotate))
            put("flip", JsonPrimitive(change.flip))
            put("angle", JsonPrimitive(change.angle))
            change.crop?.let { put("crop", boxJson(it)) }
            change.color?.let { matrix -> put("color", JsonArray(matrix.map { JsonPrimitive(it) })) }
        },
    ) { }
