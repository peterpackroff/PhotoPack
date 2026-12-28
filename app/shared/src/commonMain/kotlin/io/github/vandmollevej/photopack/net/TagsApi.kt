package io.github.vandmollevej.photopack.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** A tag that photos have in their files, and how many of them. */
data class TagCount(val name: String, val count: Int)

/** What giving tags did: [tagged] files got them, and [failed] did not, with the server's word for why. */
data class TagChange(val tagged: Int, val failed: Int, val reason: String? = null)

/** The most photos the server tags in one request. */
private const val TAG_CHUNK = 500

/** The tags of all photos the user may see, by name. */
suspend fun PhotoPackApi.tags(): ApiResult<List<TagCount>> = getJson("/tags") { element ->
    (element as? JsonArray)?.mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        TagCount(o["name"].asText() ?: return@mapNotNull null, o["count"].asInt() ?: 0)
    }
}

/** Writes [tags] into the files of the photos, as their native tags. */
suspend fun PhotoPackApi.addTags(photoIds: List<String>, tags: List<String>): ApiResult<TagChange> {
    var total = TagChange(0, 0)
    for (chunk in photoIds.chunked(TAG_CHUNK)) {
        val body = buildJsonObject {
            put("photo_ids", JsonArray(chunk.map { JsonPrimitive(it) }))
            put("tags", JsonArray(tags.map { JsonPrimitive(it) }))
        }
        val result = postJson("/tags", body.toString()) { element ->
            val o = element as? JsonObject ?: return@postJson null
            val failed = (o["failed"] as? JsonArray).orEmpty()
            TagChange(o["tagged"].asInt() ?: return@postJson null, failed.size, (failed.firstOrNull() as? JsonObject)?.get("error").asText())
        }
        when (result) {
            is ApiResult.Ok -> total = TagChange(total.tagged + result.value.tagged, total.failed + result.value.failed, total.reason ?: result.value.reason)
            else -> return result
        }
    }
    return ApiResult.Ok(total)
}

/** Takes [tag] off a photo; a tag that no photo has any more is gone. True when the file was written. */
suspend fun PhotoPackApi.removeTag(photoId: String, tag: String): ApiResult<Boolean> {
    val body = buildJsonObject {
        put("photo_ids", JsonArray(listOf(JsonPrimitive(photoId))))
        put("tags", JsonArray(listOf(JsonPrimitive(tag))))
    }
    return postJson("/tags/remove", body.toString()) { element ->
        val o = element as? JsonObject ?: return@postJson null
        (o["failed"] as? JsonArray).orEmpty().isEmpty()
    }
}
