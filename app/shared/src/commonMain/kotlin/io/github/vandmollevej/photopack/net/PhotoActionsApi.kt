package io.github.vandmollevej.photopack.net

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

/** Moves the files to the recycle bin of their shared folder. */
suspend fun PhotoPackApi.deletePhotos(ids: List<String>) = act("/photos/delete", ids)

suspend fun PhotoPackApi.setDate(ids: List<String>, takenAt: String) = act("/photos/date", ids, mapOf("taken_at" to JsonPrimitive(takenAt)))
