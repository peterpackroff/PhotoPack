package io.github.vandmollevej.photopack.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** A tag that photos have in their files, and how many of them. */
data class TagCount(
    val name: String,
    val count: Int,
    val icon: String? = null,
    val category: String? = null,
    val created: Long = 0,
    /** Made on the page of all tags, before any photo had it. */
    val made: Boolean = false,
    /** Where it is, when it is a place that has been given a location. */
    val place: TagPlace? = null,
)

/** The location of a tag that is a place: a circle on the earth, [radius] in metres, and the address that was searched for. */
data class TagPlace(val position: PlacePosition, val radius: Double, val address: String)

private fun parseTagPlace(e: JsonElement?): TagPlace? {
    val o = e as? JsonObject ?: return null
    return TagPlace(
        PlacePosition(o["latitude"].asDouble() ?: return null, o["longitude"].asDouble() ?: return null),
        o["radius"].asDouble() ?: return null,
        o["address"].asText().orEmpty(),
    )
}

private fun TagPlace.json() = buildJsonObject {
    put("latitude", JsonPrimitive(position.latitude))
    put("longitude", JsonPrimitive(position.longitude))
    put("radius", JsonPrimitive(radius))
    put("address", JsonPrimitive(address))
}

/** What giving tags did: [tagged] files got them, and [failed] did not, with the server's word for why. */
data class TagChange(val tagged: Int, val failed: Int, val reason: String? = null)

/** One change to the tags of all photos, as the log has it. [to] is empty when the tags were deleted. */
data class TagRun(val id: String, val user: String, val date: String, val from: List<String>, val to: String, val state: String, val total: Int, val changed: Int, val failed: Int) {
    val working: Boolean get() = state == "running" || state == "undoing"
    val canUndo: Boolean get() = !working && state != "undone" && (changed > 0 || state == "stopped")
}

/** What those who may manage tags see: the tags, the log, whether the server may write into the files, and whether the user has the log on. */
data class TagAdmin(val tags: List<TagCount>, val runs: List<TagRun>, val writable: Boolean, val log: Boolean = true)

/** The most photos the server tags in one request. */
private const val TAG_CHUNK = 500

/** The tags of all photos the user may see, by name. */
suspend fun PhotoPackApi.tags(): ApiResult<List<TagCount>> = getJson("/tags") { element ->
    (element as? JsonArray)?.mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        TagCount(
            o["name"].asText() ?: return@mapNotNull null,
            o["count"].asInt() ?: 0,
            o["icon"].asText(),
            o["category"].asText(),
            o["created"].asInt()?.toLong() ?: 0,
        )
    }
}

/** Writes [tags] into the files of the photos, as their native tags. */
suspend fun PhotoPackApi.addTags(photoIds: List<String>, tags: List<String>): ApiResult<TagChange> = changeTags("/tags", photoIds, tags)

/** Takes [tags] out of the files of the photos. */
suspend fun PhotoPackApi.removeTags(photoIds: List<String>, tags: List<String>): ApiResult<TagChange> =
    changeTags("/tags/remove", photoIds, tags)

/** Gives a tag its icon, for everybody; the server's sentence when it could not. */
suspend fun PhotoPackApi.setTagIcon(name: String, icon: String): String? = change(
    "/tags/icon",
    buildJsonObject {
        put("name", JsonPrimitive(name))
        put("icon", JsonPrimitive(icon))
    },
)

private suspend fun PhotoPackApi.changeTags(path: String, photoIds: List<String>, tags: List<String>): ApiResult<TagChange> {
    var total = TagChange(0, 0)
    for (chunk in photoIds.chunked(TAG_CHUNK)) {
        val body = buildJsonObject {
            put("photo_ids", JsonArray(chunk.map { JsonPrimitive(it) }))
            put("tags", JsonArray(tags.map { JsonPrimitive(it) }))
        }
        val result = postJson(path, body.toString()) { element ->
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

suspend fun PhotoPackApi.tagAdmin(): ApiResult<TagAdmin> = getJson("/admin/tags") { element ->
    val o = element as? JsonObject ?: return@getJson null
    val tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { e ->
        val t = e as? JsonObject ?: return@mapNotNull null
        TagCount(t["name"].asText() ?: return@mapNotNull null, t["count"].asInt() ?: 0, category = t["category"].asText(), made = t["made"].asBool() == true, place = parseTagPlace(t["place"]))
    }
    val runs = (o["runs"] as? JsonArray).orEmpty().mapNotNull { e ->
        val r = e as? JsonObject ?: return@mapNotNull null
        TagRun(
            id = r["id"].asText() ?: return@mapNotNull null,
            user = r["user"].asText().orEmpty(),
            date = r["created_at"].asText().orEmpty().take(10),
            from = (r["from"] as? JsonArray).orEmpty().mapNotNull { it.asText() },
            to = r["to"].asText().orEmpty(),
            state = r["state"].asText().orEmpty(),
            total = r["total"].asInt() ?: 0,
            changed = r["changed"].asInt() ?: 0,
            failed = r["failed"].asInt() ?: 0,
        )
    }
    TagAdmin(tags, runs, o["write_files"].asBool() == true, o["log"].asBool() != false)
}

/**
 * Renames [from] to [to], merges several into [to], or deletes them when [to] is empty; [category] is the main category
 * [to] gets, and [place] its location when it is a place. The server's sentence when it could not.
 */
suspend fun PhotoPackApi.changeAllTags(from: List<String>, to: String, category: String = "", place: TagPlace? = null): String? = change(
    "/admin/tags/change",
    buildJsonObject {
        put("from", JsonArray(from.map { JsonPrimitive(it) }))
        put("to", JsonPrimitive(to))
        put("category", JsonPrimitive(category))
        if (place != null) put("place", place.json())
    },
)

/** Makes a tag that no photo has yet; one of the category Places can have a location. The server's sentence when it could not. */
suspend fun PhotoPackApi.newTag(name: String, category: String, place: TagPlace? = null): String? = change(
    "/admin/tags/new",
    buildJsonObject {
        put("name", JsonPrimitive(name))
        put("category", JsonPrimitive(category))
        if (place != null) put("place", place.json())
    },
)

/** Gives the photos of a change the tags they had before. */
suspend fun PhotoPackApi.undoTagRun(id: String): String? = change("/admin/tags/runs/$id/undo", buildJsonObject {})
