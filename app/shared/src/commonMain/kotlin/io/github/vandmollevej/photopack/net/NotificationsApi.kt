package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonElement

/** A folder (path "" is the folder itself) that the user is told about, with what is in the folders below it. */
data class NotifyFolder(val folderId: String, val path: String)

/** What the user can be told about, as push and as mail; [Login] only as mail. */
enum class NotifyKind(internal val wire: String) {
    Shared("shared"), Folders("folders"), Unshared("unshared"), Storage("storage"), Bin("bin"), Login("login")
}

/** What Android needs to ask Firebase for the address of this phone. */
data class AndroidPushApp(val projectId: String, val appId: String, val apiKey: String, val senderId: String)

data class NotifyChoices(
    val folders: List<NotifyFolder>,
    val android: AndroidPushApp?,
    val iphone: Boolean,
    /** Days between the messages about folders; 0 is at once. */
    val folderDays: Int = 0,
    val unsharedOver: Int = 75,
    val unsharedDays: Int = 3,
    /** Whether the administrator's mail server works, so that mail can be offered. */
    val mail: Boolean = false,
    val email: String = "",
    /** What the phone is told, and what is mailed. */
    val push: Set<NotifyKind> = emptySet(),
    val mailOn: Set<NotifyKind> = emptySet(),
)

/** The folder of a notification that was tapped, until the app has opened it. */
object PushOpen {
    val wanted = MutableStateFlow<NotifyFolder?>(null)

    fun open(folderId: String, path: String) {
        wanted.value = NotifyFolder(folderId, path)
    }
}

/** The photo of a widget that was tapped, until the app has opened it. */
object PhotoOpen {
    val wanted = MutableStateFlow<String?>(null)

    fun open(photoId: String) {
        wanted.value = photoId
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
    return NotifyChoices(
        folders,
        android,
        o.text("iphone") == "true",
        folderDays = o.text("folder_days")?.toIntOrNull() ?: 0,
        unsharedOver = o.text("unshared_over")?.toIntOrNull() ?: 75,
        unsharedDays = o.text("unshared_days")?.toIntOrNull() ?: 3,
        mail = o.text("mail") == "true",
        email = o.text("email").orEmpty(),
        // A server from before this has only two of them.
        push = readKinds(o["push"])
            ?: setOfNotNull(NotifyKind.Folders.takeIf { folders.isNotEmpty() }, NotifyKind.Unshared.takeIf { o.text("unshared") == "true" }),
        mailOn = readKinds(o["mail_on"]).orEmpty(),
    )
}

private fun readKinds(element: JsonElement?): Set<NotifyKind>? {
    val o = element as? JsonObject ?: return null
    return NotifyKind.entries.filterTo(LinkedHashSet()) { o.text(it.wire) == "true" }
}

/** A folder that the user may read, and whether its photos, places and people are shown. */
data class ViewFolder(val id: String, val name: String, val kind: String, val shown: Boolean, val own: Boolean = false)

/** What the user has chosen to see. */
data class ViewChoices(val folders: List<ViewFolder>)

private fun readView(o: JsonObject) = ViewChoices(
    (o["folders"] as? JsonArray)?.mapNotNull { e ->
        val f = e as? JsonObject ?: return@mapNotNull null
        ViewFolder(f.text("id") ?: return@mapNotNull null, f.text("name").orEmpty(), f.text("kind").orEmpty(), f.text("shown") == "true", f.text("own") == "true")
    }.orEmpty(),
)

suspend fun PhotoPackApi.view(): ViewChoices? = answer(send(HttpMethod.Get, "/view"))?.let(::readView)

suspend fun PhotoPackApi.saveView(choices: ViewChoices): Boolean {
    val body = buildJsonObject {
        put("hidden", JsonArray(choices.folders.filter { !it.shown }.map { JsonPrimitive(it.id) }))
    }
    return answer(send(HttpMethod.Put, "/view", body = body.toString())) != null
}

/** Changes what is in [change] and leaves the rest. */
suspend fun PhotoPackApi.setNotificationSettings(change: JsonObject): Boolean =
    send(HttpMethod.Put, "/notifications/settings", body = change.toString())?.first == 204

private fun answer(reply: Pair<Int, ByteArray>?): JsonObject? {
    if (reply == null || reply.first != 200) return null
    return try {
        Json.parseToJsonElement(reply.second.decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    }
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
