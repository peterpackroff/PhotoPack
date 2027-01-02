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

/** The picture of a deleted file, or null when there is none; [large] is the whole picture in its own shape. */
suspend fun PhotoPackApi.recycledThumbnail(item: Recycled, large: Boolean = false): ByteArray? {
    val query = listOf("folder_id" to item.folderId, "path" to item.path) + if (large) listOf("size" to "large") else emptyList()
    val (status, bytes) = send(HttpMethod.Get, "/recycle/thumbnail", query) ?: return null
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

/** The rules that empty the recycle bin of what the user deleted; 0 is off. They are kept by the server, which applies them. */
data class RecycleRules(val days: Int = 0, val gigabytes: Int = 0, val photos: Int = 0) {
    /** The rules of [next] that are others than these. */
    fun changed(next: RecycleRules) = RecycleRules(
        days = if (next.days != days) next.days else 0,
        gigabytes = if (next.gigabytes != gigabytes) next.gigabytes else 0,
        photos = if (next.photos != photos) next.photos else 0,
    )

    /** Whether they delete something of [items], which take [used] bytes, right away. */
    fun deleteNow(items: List<Recycled>, used: Long, now: Long): Boolean =
        (gigabytes > 0 && used > gigabytes * GIGABYTE) ||
            (photos > 0 && items.size > photos) ||
            (days > 0 && items.any { item -> parseRfc3339Millis(item.deletedAt)?.let { it < now - days * DAY } == true })

    private companion object {
        const val GIGABYTE = 1024L * 1024 * 1024
        const val DAY = 86_400_000L
    }
}

/** Whether the change from [before] to [next] deletes photos for good right away. Taken to do so when the server could not be asked. */
suspend fun PhotoPackApi.rulesDeleteNow(before: RecycleRules, next: RecycleRules, now: Long): Boolean {
    val changed = before.changed(next)
    if (changed == RecycleRules()) return false
    val items = if (changed.days > 0 || changed.photos > 0) (recycled() as? ApiResult.Ok)?.value ?: return true else emptyList()
    val used = if (changed.gigabytes > 0) recycleUsed() ?: return true else 0
    return changed.deleteNow(items, used, now)
}

private fun readRules(o: JsonObject): RecycleRules? {
    fun number(key: String) = (o[key] as? JsonPrimitive)?.content?.toIntOrNull()
    return RecycleRules(
        days = number("older_than_days") ?: return null,
        gigabytes = number("max_gigabytes") ?: return null,
        photos = number("max_photos") ?: return null,
    )
}

/** How much room what the user has in the recycle bin takes, or null when the server could not be asked. */
suspend fun PhotoPackApi.recycleUsed(): Long? =
    (getJson("/recycle/size") { ((it as? JsonObject)?.get("bytes") as? JsonPrimitive)?.content?.toLongOrNull() } as? ApiResult.Ok)?.value

suspend fun PhotoPackApi.recycleRules(): ApiResult<RecycleRules> = getJson("/recycle/rules") { (it as? JsonObject)?.let(::readRules) }

/** Turns the rules on or off. False when the server did not take them. */
suspend fun PhotoPackApi.saveRecycleRules(rules: RecycleRules): Boolean {
    val body = buildJsonObject {
        put("older_than_days", rules.days)
        put("max_gigabytes", rules.gigabytes)
        put("max_photos", rules.photos)
    }
    val (status, _) = send(HttpMethod.Put, "/recycle/rules", body = body.toString()) ?: return false
    return status in 200..299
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
