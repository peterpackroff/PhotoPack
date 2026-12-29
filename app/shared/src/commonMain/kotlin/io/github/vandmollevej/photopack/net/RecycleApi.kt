package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A photo or video that the user deleted through PhotoPack and that still lies in the recycle bin. */
data class Recycled(val folderId: String, val path: String, val name: String, val takenAt: String = "", val deletedAt: String = "")

/** What the user has deleted, newest first; nobody else's deletions are in it. */
suspend fun PhotoPackApi.recycled(): ApiResult<List<Recycled>> = getJson("/recycle") { element ->
    ((element as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        Recycled(
            folderId = o["folder_id"].asText() ?: return@mapNotNull null,
            path = o["path"].asText() ?: return@mapNotNull null,
            name = o["name"].asText().orEmpty(),
            takenAt = o["taken_at"].asText().orEmpty(),
            deletedAt = o["deleted_at"].asText().orEmpty(),
        )
    }
}

/** The picture of a deleted file, or null when there is none. */
suspend fun PhotoPackApi.recycledThumbnail(item: Recycled): ByteArray? {
    val (status, bytes) = send(HttpMethod.Get, "/recycle/thumbnail", listOf("folder_id" to item.folderId, "path" to item.path)) ?: return null
    return bytes.takeIf { status == 200 && it.isNotEmpty() }
}

/** Puts files back where they lay. Returns how many could not be; null when the server could not be asked. */
suspend fun PhotoPackApi.restore(items: List<Recycled>): Int? = inChunks("/recycle/restore", "restored", items)

/** Deletes these files of the recycle bin for good. Returns as [restore] does. */
suspend fun PhotoPackApi.purge(items: List<Recycled>): Int? = inChunks("/recycle/purge", "purged", items)

/** Deletes everything that the user has in the recycle bin for good. Returns as [restore] does. */
suspend fun PhotoPackApi.emptyRecycleBin(): Int? {
    val o = post("/recycle/purge", buildJsonObject { put("all", true) }) ?: return null
    return (o["failed"] as? JsonArray)?.size
}

private suspend fun PhotoPackApi.inChunks(route: String, done: String, items: List<Recycled>): Int? {
    var failed = 0
    for (chunk in items.chunked(500)) {
        val body = buildJsonObject {
            put("items", JsonArray(chunk.map { item ->
                buildJsonObject {
                    put("folder_id", item.folderId)
                    put("path", item.path)
                }
            }))
        }
        val o = post(route, body) ?: return null
        val count = (o[done] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        failed += chunk.size - count
    }
    return failed
}

private suspend fun PhotoPackApi.post(route: String, body: JsonObject): JsonObject? {
    val (status, bytes) = send(HttpMethod.Post, route, body = body.toString()) ?: return null
    if (status !in 200..299) return null
    return try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    }
}
