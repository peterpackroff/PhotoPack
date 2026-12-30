package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One change in the user's own log, of a [kind]: "tags" ([from] became [to], which is empty when they were deleted), "names"
 * (of the files in [folder]), "places" ([action] is "set", to [to], "clear" or "reset") or "deleted" (photos were put in the
 * recycle bin). [undo] is the address that takes it back, null when it cannot be.
 */
data class OwnChange(
    val id: String,
    val kind: String,
    val date: String,
    val user: String,
    val state: String,
    val from: List<String>,
    val to: String,
    val folder: String,
    val action: String,
    val changed: Int,
    val failed: Int,
    val undo: String?,
) {
    val working: Boolean get() = state == "running" || state == "undoing"
}

/** The user's own log: whether changes are kept, how many of them (0 is all), and those there are, the newest first. */
data class OwnLog(val on: Boolean, val size: Int, val items: List<OwnChange>)

suspend fun PhotoPackApi.ownLog(): ApiResult<OwnLog> = getJson("/log") { element ->
    val o = element as? JsonObject ?: return@getJson null
    OwnLog(
        on = o["on"].asBool() ?: return@getJson null,
        size = o["size"].asInt() ?: return@getJson null,
        items = (o["items"] as? JsonArray).orEmpty().mapNotNull { e ->
            val c = e as? JsonObject ?: return@mapNotNull null
            OwnChange(
                id = c["id"].asText() ?: return@mapNotNull null,
                kind = c["kind"].asText().orEmpty(),
                date = c["at"].asText().orEmpty().take(10),
                user = c["user"].asText().orEmpty(),
                state = c["state"].asText().orEmpty(),
                from = (c["from"] as? JsonArray).orEmpty().mapNotNull { it.asText() },
                to = c["to"].asText()?.takeIf { it.isNotEmpty() } ?: c["country_name"].asText().orEmpty(),
                folder = c["folder"].asText().orEmpty(),
                action = c["action"].asText().orEmpty(),
                changed = c["changed"].asInt() ?: 0,
                failed = c["failed"].asInt() ?: 0,
                undo = c["undo"].asText()?.takeIf { it.isNotEmpty() },
            )
        },
    )
}

suspend fun PhotoPackApi.keepLog(on: Boolean): Boolean = putLog { put("on", on) }

/** [size] is how many changes are kept, 0 for all; the server deletes the oldest when there are more. */
suspend fun PhotoPackApi.setLogSize(size: Int): Boolean = putLog { put("size", size) }

private suspend fun PhotoPackApi.putLog(body: JsonObjectBuilder.() -> Unit): Boolean {
    val (status, _) = send(HttpMethod.Put, "/log", body = buildJsonObject(body).toString()) ?: return false
    return status in 200..299
}

/** Deletes everything in the user's own log. */
suspend fun PhotoPackApi.clearLog(): Boolean {
    val (status, _) = send(HttpMethod.Delete, "/log") ?: return false
    return status in 200..299
}

/** Takes a change back; the server's sentence when it could not. */
suspend fun PhotoPackApi.undoChange(undo: String): String? = change("/$undo", JsonObject(emptyMap()))
