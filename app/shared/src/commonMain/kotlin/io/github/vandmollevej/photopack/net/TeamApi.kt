package io.github.vandmollevej.photopack.net

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

// Shared albums (requirements R74 and R75): the albums of the user's DSM groups, what is shared to them, and taking it back.

/** A folder of a shared album, [path] below its top, such as "2026/Summer". */
data class TeamFolder(val path: String, val count: Int)

data class TeamAlbum(
    val group: String,
    val folderId: String,
    val name: String,
    val count: Int,
    val covers: List<String>,
    val folders: List<TeamFolder>,
    val canEdit: Boolean,
    val canMkdir: Boolean,
    /** False in an album that the user only looks at. */
    val canUpload: Boolean = true,
    /** Whether the user may invite somebody to see the album. */
    val canInvite: Boolean = false,
) {
    /** The folders right below [sub]; "" is the album itself. */
    fun foldersIn(sub: String): List<TeamFolder> = folders.filter {
        (sub.isEmpty() || it.path.startsWith("$sub/")) && '/' !in it.path.drop(if (sub.isEmpty()) 0 else sub.length + 1)
    }
}

/** Whether new photos are shared by themselves, and to which folder of each group ("." is the album itself). */
data class TeamAuto(val enabled: Boolean = false, val destinations: Map<String, String> = emptyMap())

data class TeamInfo(val albums: List<TeamAlbum> = emptyList(), val auto: TeamAuto = TeamAuto())

/** What is shared: single photos, or a whole album of an ordinary folder. */
sealed interface TeamSource {
    data class Photos(val ids: List<String>) : TeamSource

    data class WholeAlbum(val folderId: String, val path: String) : TeamSource
}

private fun parseTeamAlbum(e: JsonElement): TeamAlbum? {
    val o = e as? JsonObject ?: return null
    return TeamAlbum(
        group = o["group"].asText() ?: return null,
        folderId = o["folder_id"].asText() ?: return null,
        name = o["name"].asText() ?: return null,
        count = o["count"].asInt() ?: 0,
        covers = (o["covers"] as? JsonArray)?.mapNotNull { it.asText() }.orEmpty(),
        folders = (o["folders"] as? JsonArray)?.mapNotNull { folder ->
            val f = folder as? JsonObject ?: return@mapNotNull null
            TeamFolder(f["path"].asText() ?: return@mapNotNull null, f["count"].asInt() ?: 0)
        }.orEmpty(),
        canEdit = o["can_edit"].asBool() == true,
        canMkdir = o["can_mkdir"].asBool() == true,
        canUpload = o["can_upload"].asBool() != false,
        canInvite = o["can_invite"].asBool() == true,
    )
}

private fun parseTeamAuto(e: JsonElement?): TeamAuto? {
    val o = e as? JsonObject ?: return null
    return TeamAuto(
        enabled = o["enabled"].asBool() == true,
        destinations = (o["destinations"] as? JsonObject)?.mapNotNull { (group, path) -> path.asText()?.let { group to it } }?.toMap().orEmpty(),
    )
}

internal fun parseTeam(e: JsonElement?): TeamInfo? {
    val o = e as? JsonObject ?: return null
    val albums = o["albums"] as? JsonArray ?: return null
    return TeamInfo(albums.mapNotNull(::parseTeamAlbum), parseTeamAuto(o["auto"]) ?: TeamAuto())
}

private fun parseChanged(e: JsonElement?): ActionResult? {
    val o = e as? JsonObject ?: return null
    val failed = (o["failed"] as? JsonArray).orEmpty()
    return ActionResult(o["changed"].asInt() ?: return null, failed.size, (failed.firstOrNull() as? JsonObject)?.get("error").asText())
}

/** The shared albums of the user. The server follows the files of each for it, so it is given longer than other requests. */
suspend fun PhotoPackApi.team(): AlbumResult<TeamInfo> = albumCall(HttpMethod.Get, "/team", slow = true, read = ::parseTeam)

/** Copies the photos into the folder [path] ("" is the album itself) of the shared album of [group]; [create] makes it first. */
suspend fun PhotoPackApi.shareToTeam(group: String, path: String, create: Boolean, source: TeamSource): AlbumResult<ActionResult> {
    val body = buildJsonObject {
        put("group", JsonPrimitive(group))
        put("path", JsonPrimitive(path))
        put("create", JsonPrimitive(create))
        when (source) {
            is TeamSource.Photos -> put("photo_ids", JsonArray(source.ids.take(MOVE_CHUNK).map { JsonPrimitive(it) }))
            is TeamSource.WholeAlbum -> {
                put("source_folder_id", JsonPrimitive(source.folderId))
                put("source_album", JsonPrimitive(source.path))
            }
        }
    }
    return albumCall(HttpMethod.Post, "/team/share", body = body, slow = true, read = ::parseChanged)
}

/** Takes photos back: the copies are removed from the shared albums, the originals stay. */
suspend fun PhotoPackApi.revokeFromTeam(photoIds: List<String>): ApiResult<ActionResult> {
    var total = ActionResult(0, 0, null)
    for (chunk in photoIds.chunked(MOVE_CHUNK)) {
        val body = buildJsonObject { put("photo_ids", JsonArray(chunk.map { JsonPrimitive(it) })) }
        when (val result = albumCall(HttpMethod.Post, "/team/revoke", body = body, slow = true, read = ::parseChanged)) {
            is AlbumResult.Failed -> return ApiResult.Failed(result.problem)
            is AlbumResult.Ok -> total = ActionResult(
                total.changed + result.value.changed,
                total.failed + result.value.failed,
                total.reason ?: result.value.reason,
            )
        }
    }
    return ApiResult.Ok(total)
}

suspend fun PhotoPackApi.setTeamAuto(auto: TeamAuto): AlbumResult<TeamAuto> {
    val body = buildJsonObject {
        put("enabled", JsonPrimitive(auto.enabled))
        put("destinations", JsonObject(auto.destinations.mapValues { JsonPrimitive(it.value) }))
    }
    return albumCall(HttpMethod.Put, "/team/auto", body = body, read = ::parseTeamAuto)
}

/** Makes the folder [path] in the shared album of [group]. */
suspend fun PhotoPackApi.createTeamFolder(group: String, path: String): AlbumResult<Unit> {
    val body = buildJsonObject {
        put("group", JsonPrimitive(group))
        put("path", JsonPrimitive(path))
    }
    return albumCall(HttpMethod.Post, "/team/folders", body = body) { }
}

/** Changes what the apps call the shared album of [group]. */
suspend fun PhotoPackApi.renameTeamAlbum(group: String, name: String): AlbumResult<Unit> {
    val body = buildJsonObject {
        put("group", JsonPrimitive(group))
        put("name", JsonPrimitive(name))
    }
    return albumCall(HttpMethod.Put, "/team/name", body = body) { }
}

/** The users who can be invited to see the shared album of [group]. */
suspend fun PhotoPackApi.teamInvitable(group: String): AlbumResult<List<String>> =
    albumCall(HttpMethod.Get, "/team/people", listOf("group" to group)) { e -> (e as? JsonArray)?.mapNotNull { it.asText() } }
