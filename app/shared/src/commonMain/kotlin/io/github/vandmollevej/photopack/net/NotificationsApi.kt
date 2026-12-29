package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A folder (path "" is the folder itself) that the user is told about, with what is in the folders below it. */
data class NotifyFolder(val folderId: String, val path: String)

/** What Android needs to ask Firebase for the address of this phone. */
data class AndroidPushApp(val projectId: String, val appId: String, val apiKey: String, val senderId: String)

data class NotifyChoices(val folders: List<NotifyFolder>, val android: AndroidPushApp?, val iphone: Boolean)

/** The folder of a notification that was tapped, until the app has opened it. */
object PushOpen {
    val wanted = MutableStateFlow<NotifyFolder?>(null)

    fun open(folderId: String, path: String) {
        wanted.value = NotifyFolder(folderId, path)
    }
}

/** The key under which the address of this phone is kept, so that it can be taken back at logout. */
const val PushTokenKey = "push.token"

suspend fun PhotoPackApi.notifications(): NotifyChoices? {
    val (status, bytes) = send(HttpMethod.Get, "/notifications") ?: return null
    if (status != 200) return null
    val o = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    } ?: return null
    val folders = (o["folders"] as? JsonArray)?.mapNotNull { e ->
        val f = e as? JsonObject ?: return@mapNotNull null
        NotifyFolder(f.text("folder_id") ?: return@mapNotNull null, f.text("path").orEmpty())
    }.orEmpty()
    val android = (o["android"] as? JsonObject)?.let { a ->
        AndroidPushApp(a.text("project_id").orEmpty(), a.text("app_id").orEmpty(), a.text("api_key").orEmpty(), a.text("sender_id").orEmpty())
    }
    return NotifyChoices(folders, android, o.text("iphone") == "true")
}

suspend fun PhotoPackApi.setNotifications(folders: List<NotifyFolder>): Boolean {
    val body = buildJsonObject {
        put("folders", JsonArray(folders.map { f ->
            buildJsonObject {
                put("folder_id", f.folderId)
                put("path", f.path)
            }
        }))
    }
    return send(HttpMethod.Put, "/notifications", body = body.toString())?.first == 200
}

suspend fun PhotoPackApi.addPushDevice(kind: String, token: String, sandbox: Boolean, language: String): Boolean {
    val body = buildJsonObject {
        put("kind", kind)
        put("token", token)
        put("sandbox", sandbox)
        put("lang", language)
    }
    return send(HttpMethod.Put, "/notifications/device", body = body.toString())?.first == 204
}

suspend fun PhotoPackApi.removePushDevice(token: String) {
    send(HttpMethod.Delete, "/notifications/device", body = buildJsonObject { put("token", token) }.toString())
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.content
