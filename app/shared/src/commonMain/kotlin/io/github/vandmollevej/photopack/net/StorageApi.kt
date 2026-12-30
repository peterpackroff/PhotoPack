package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the user has not been told yet about the room. */
enum class StorageNotice(internal val wire: String) { Warning("warning"), Full("full") }

/**
 * The room of the user, in bytes; a [limit] of 0 is none. [used] is with what lies in the recycle bin, which is [bin], and
 * is null when the server is from before it counted for those without a limit.
 */
data class Storage(val limit: Long, val used: Long?, val bin: Long?, val notice: StorageNotice?)

private fun readStorage(element: JsonElement): Storage? {
    val o = element as? JsonObject ?: return null
    fun number(key: String) = (o[key] as? JsonPrimitive)?.content?.toLongOrNull()
    val limit = number("limit") ?: return null
    val bin = number("bin")
    return Storage(
        limit = limit,
        used = number("used").takeIf { limit > 0 || bin != null },
        bin = bin,
        notice = StorageNotice.entries.firstOrNull { it.wire == o["notice"].asText() },
    )
}

/** Null when it could not be read, also from a server that does not know it yet. */
suspend fun PhotoPackApi.storage(): Storage? = (getJson("/storage", read = ::readStorage) as? ApiResult.Ok)?.value

/** The user has seen the notice, here; it is then not shown on another phone or on the web. */
suspend fun PhotoPackApi.storageTold(notice: StorageNotice): Boolean = putStorage { put("told", notice.wire) }

private suspend fun PhotoPackApi.putStorage(body: JsonObjectBuilder.() -> Unit): Boolean {
    val (status, _) = send(HttpMethod.Put, "/storage", body = buildJsonObject(body).toString()) ?: return false
    return status in 200..299
}
