package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import io.ktor.http.encodeURLPathPart

/** A device that the user has logged in on, last [at] (as the server writes a time) from [place], "" when it is not known. */
data class TrustDevice(
    val id: String,
    val name: String,
    val at: String,
    val place: String,
    /** On the same network as the server. */
    val home: Boolean,
    val trusted: Boolean,
    /** This phone. */
    val current: Boolean,
)

data class LoginSeen(val at: String, val device: String, val place: String, val home: Boolean)

/** With [trustedOnly] the photos are only shown on the devices that are trusted. */
data class SecurityChoices(val trustedOnly: Boolean, val devices: List<TrustDevice>, val logins: List<LoginSeen>) {
    /** The places come from a free list that must be named where it is used. */
    val hasPlaces: Boolean get() = devices.any { it.place.isNotEmpty() } || logins.any { it.place.isNotEmpty() }
}

/** The answer to a change: what the server has now, or null when it was not changed; [lastTrusted] says why. */
data class SecurityAnswer(val now: SecurityChoices?, val lastTrusted: Boolean = false)

private fun readSecurity(element: JsonElement): SecurityChoices? {
    val o = element as? JsonObject ?: return null
    fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun list(key: String) = (o[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    return SecurityChoices(
        trustedOnly = o["trusted_only"].asBool() ?: return null,
        devices = list("devices").map {
            TrustDevice(it.text("id"), it.text("name"), it.text("at"), it.text("place"), it["home"].asBool() == true, it["trusted"].asBool() == true, it["current"].asBool() == true)
        },
        logins = list("logins").map { LoginSeen(it.text("at"), it.text("device"), it.text("place"), it["home"].asBool() == true) },
    )
}

/** Null when it could not be read, also from a server that does not know it yet. */
suspend fun PhotoPackApi.security(): SecurityChoices? = (getJson("/security", read = ::readSecurity) as? ApiResult.Ok)?.value

/** Turning it on trusts this phone. */
suspend fun PhotoPackApi.setTrustedOnly(on: Boolean): SecurityAnswer = change("/security", "trusted_only", on)

suspend fun PhotoPackApi.setTrusted(deviceId: String, on: Boolean): SecurityAnswer =
    change("/security/devices/${deviceId.encodeURLPathPart()}", "trusted", on)

private suspend fun PhotoPackApi.change(path: String, key: String, on: Boolean): SecurityAnswer {
    val (status, bytes) = send(HttpMethod.Put, path, body = buildJsonObject { put(key, on) }.toString()) ?: return SecurityAnswer(null)
    if (status !in 200..299) return SecurityAnswer(null, lastTrusted = status == 409)
    return SecurityAnswer(
        try {
            readSecurity(Json.parseToJsonElement(bytes.decodeToString()))
        } catch (e: IllegalArgumentException) {
            null
        },
    )
}
