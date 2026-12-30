package io.github.vandmollevej.photopack.net

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Answers from DSM and from Synology's QuickConnect server are read defensively: whatever is missing, or is of another
// type than expected, is simply left out.

internal fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A host name, or null for what Synology writes when there is none: nothing, or the word NULL. */
internal fun JsonElement?.asHost(): String? =
    asText()?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

internal fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.intOrNull

internal fun JsonElement?.asDouble(): Double? = (this as? JsonPrimitive)?.doubleOrNull

internal fun JsonElement?.asHosts(): List<String> = (this as? JsonArray)?.mapNotNull { it.asHost() } ?: emptyList()

internal fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

/** The most bytes read of an answer that comes before there is a login: from DSM's ping and login, and from QuickConnect. */
internal const val MAX_ANSWER_BYTES = 256 * 1024

/** The most objects and arrays inside one another in such an answer. The real ones have fewer than ten. */
internal const val MAX_JSON_DEPTH = 32

/**
 * The body as text, or null when it is longer than [limit] bytes. It counts the bytes as they arrive, after the engine has
 * unpacked them, and stops there, whatever the answer says about its own length. For a response of `execute`, which has
 * not been read into memory already.
 */
internal suspend fun HttpResponse.boundedText(limit: Int = MAX_ANSWER_BYTES): String? {
    val channel = bodyAsChannel()
    var buffer = ByteArray(minOf(8 * 1024, limit + 1))
    var size = 0
    while (true) {
        if (size == buffer.size) {
            if (size > limit) return null
            buffer = buffer.copyOf(minOf(size * 2, limit + 1))
        }
        val read = channel.readAvailable(buffer, size, buffer.size - size)
        if (read < 0) break
        size += read
    }
    return if (size > limit) null else buffer.decodeToString(0, size)
}

/** Whether no object or array in [text] is deeper than [maxDepth]. Looked at before parsing, which goes as deep as the text does. */
internal fun isShallowJson(text: String, maxDepth: Int = MAX_JSON_DEPTH): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    for (c in text) {
        when {
            escaped -> escaped = false
            inString -> when (c) {
                '\\' -> escaped = true
                '"' -> inString = false
            }
            c == '"' -> inString = true
            c == '{' || c == '[' -> if (++depth > maxDepth) return false
            c == '}' || c == ']' -> depth--
        }
    }
    return true
}
