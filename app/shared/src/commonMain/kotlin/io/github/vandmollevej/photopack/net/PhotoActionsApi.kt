package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What an action on photos did: how many it changed, how many it could not, and the server's word for the first of those. */
data class ActionResult(val changed: Int, val failed: Int, val reason: String? = null)

private const val ActionChunk = 500

private suspend fun PhotoPackApi.act(path: String, ids: List<String>, extra: Map<String, JsonElement> = emptyMap()): ApiResult<ActionResult> {
    var total = ActionResult(0, 0)
    for (chunk in ids.chunked(ActionChunk)) {
        val body = JsonObject(extra + ("photo_ids" to JsonArray(chunk.map { JsonPrimitive(it) })))
        val result = postJson(path, body.toString()) { element ->
            val o = element as? JsonObject ?: return@postJson null
            val failed = parseFailed(o["failed"])
            ActionResult(o["changed"].asInt() ?: return@postJson null, failed.size, failed.firstOrNull()?.reason)
        }
        when (result) {
            is ApiResult.Failed -> return result
            is ApiResult.Ok -> total = ActionResult(
                total.changed + result.value.changed,
                total.failed + result.value.failed,
                total.reason ?: result.value.reason,
            )
        }
    }
    return ApiResult.Ok(total)
}

suspend fun PhotoPackApi.setFavorite(ids: List<String>, favorite: Boolean) =
    act("/photos/favorite", ids, mapOf("favorite" to JsonPrimitive(favorite)))

suspend fun PhotoPackApi.setHidden(ids: List<String>, hidden: Boolean) = act("/photos/hide", ids, mapOf("hidden" to JsonPrimitive(hidden)))

suspend fun PhotoPackApi.duplicate(ids: List<String>) = act("/photos/duplicate", ids)

suspend fun PhotoPackApi.setDate(ids: List<String>, takenAt: String) = act("/photos/date", ids, mapOf("taken_at" to JsonPrimitive(takenAt)))

/** What the large view shows of one photo beyond what the library has. */
data class PhotoDetails(
    val name: String,
    val width: Int,
    val height: Int,
    val tags: List<String>,
    val caption: String,
    val place: String?,
)

suspend fun PhotoPackApi.photoDetails(id: String): ApiResult<PhotoDetails> = getJson("/photos/${id.encodeURLPathPart()}") { element ->
    val o = element as? JsonObject ?: return@getJson null
    PhotoDetails(
        name = o["name"].asText() ?: return@getJson null,
        width = o["width"].asInt() ?: 0,
        height = o["height"].asInt() ?: 0,
        tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { it.asText() },
        caption = o["caption"].asText().orEmpty(),
        place = o["place"].asText()?.takeIf { it.isNotBlank() },
    )
}

/** A change that is answered with nothing to read. Null when it was made, else the server's sentence, or "" without one. */
internal suspend fun PhotoPackApi.change(path: String, body: JsonObject): String? {
    val (status, bytes) = send(HttpMethod.Post, path, body = body.toString()) ?: return ""
    if (status in 200..299) return null
    val json = try {
        Json.parseToJsonElement(bytes.decodeToString())
    } catch (e: IllegalArgumentException) {
        null
    }
    return (json as? JsonObject)?.get("error").asText().orEmpty()
}

suspend fun PhotoPackApi.setCaption(id: String, caption: String): String? =
    change("/photos/${id.encodeURLPathPart()}/caption", JsonObject(mapOf("caption" to JsonPrimitive(caption))))

/** Renames the file of the photo; the ending stays. */
suspend fun PhotoPackApi.renamePhoto(id: String, name: String): String? =
    change("/photos/${id.encodeURLPathPart()}/name", JsonObject(mapOf("name" to JsonPrimitive(name))))
