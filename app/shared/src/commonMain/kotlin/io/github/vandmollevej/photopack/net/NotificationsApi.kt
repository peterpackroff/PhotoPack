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

data class NotifyChoices(
    val folders: List<NotifyFolder>,
    val android: AndroidPushApp?,
    val iphone: Boolean,
    /** Days between the messages about folders; 0 is at once. */
    val folderDays: Int = 0,
    val unshared: Boolean = false,
    val unsharedOver: Int = 75,
    val unsharedDays: Int = 3,
    /** Whether the administrator's mail server works, so that mail can be offered. */
    val mail: Boolean = false,
    val emailOn: Boolean = false,
    val email: String = "",
)

/** The mail server as the administrator sees it. The password never comes back: only whether there is one. */
data class MailSetup(val host: String, val port: Int, val security: String, val user: String, val hasPassword: Boolean, val sender: String)

/** How a test mail went: to whom, or what went wrong. */
data class MailTest(val ok: Boolean, val to: String, val error: String)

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
    return NotifyChoices(
        folders,
        android,
        o.text("iphone") == "true",
        folderDays = o.text("folder_days")?.toIntOrNull() ?: 0,
        unshared = o.text("unshared") == "true",
        unsharedOver = o.text("unshared_over")?.toIntOrNull() ?: 75,
        unsharedDays = o.text("unshared_days")?.toIntOrNull() ?: 3,
        mail = o.text("mail") == "true",
        emailOn = o.text("email_on") == "true",
        email = o.text("email").orEmpty(),
    )
}

/** A folder that the user may read, and whether its photos, places and people are shown. */
data class ViewFolder(val id: String, val name: String, val kind: String, val shown: Boolean, val own: Boolean = false)

/** What the user has chosen to see, and whether to be told of new things that are shared with them. */
data class ViewChoices(val folders: List<ViewFolder>, val notify: Boolean)

private fun readView(o: JsonObject) = ViewChoices(
    (o["folders"] as? JsonArray)?.mapNotNull { e ->
        val f = e as? JsonObject ?: return@mapNotNull null
        ViewFolder(f.text("id") ?: return@mapNotNull null, f.text("name").orEmpty(), f.text("kind").orEmpty(), f.text("shown") == "true", f.text("own") == "true")
    }.orEmpty(),
    o.text("notify") == "true",
)

suspend fun PhotoPackApi.view(): ViewChoices? = answer(send(HttpMethod.Get, "/view"))?.let(::readView)

suspend fun PhotoPackApi.saveView(choices: ViewChoices): Boolean {
    val body = buildJsonObject {
        put("hidden", JsonArray(choices.folders.filter { !it.shown }.map { JsonPrimitive(it.id) }))
        put("notify", choices.notify)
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

private fun readMailSetup(o: JsonObject) = MailSetup(
    host = o.text("host").orEmpty(),
    port = o.text("port")?.toIntOrNull() ?: 587,
    security = o.text("security") ?: "starttls",
    user = o.text("user").orEmpty(),
    hasPassword = o.text("has_password") == "true",
    sender = o.text("sender").orEmpty(),
)

suspend fun PhotoPackApi.mailSetup(): MailSetup? = answer(send(HttpMethod.Get, "/admin/mail"))?.let(::readMailSetup)

suspend fun PhotoPackApi.setMailSetup(change: JsonObject): MailSetup? =
    answer(send(HttpMethod.Put, "/admin/mail", body = change.toString()))?.let(::readMailSetup)

suspend fun PhotoPackApi.testMail(): MailTest? = answer(send(HttpMethod.Post, "/admin/mail/test", body = "{}", slow = true))?.let {
    MailTest(it.text("ok") == "true", it.text("to").orEmpty(), it.text("error").orEmpty())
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
