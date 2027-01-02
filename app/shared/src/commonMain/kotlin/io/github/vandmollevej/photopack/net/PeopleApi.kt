package io.github.vandmollevej.photopack.net

import io.github.vandmollevej.photopack.people.FilterChoice
import io.github.vandmollevej.photopack.people.PersonFilters
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

// People and Face training (requirement R47): the part of the PhotoPack API that finds people in the photos. The server
// answers only from the folders that the logged-in user may read in DSM, so nothing here has to check that.

/** A person, or a group of faces that nobody has named yet ([name] is then null). The counts are those of what the user may see. */
data class Person(
    val id: String,
    val name: String?,
    val faces: Int,
    val photos: Int,
    val coverFaceId: String?,
    /** The day the person was born and died, "YYYY-MM-DD"; only the one person that is asked for has them. */
    val born: String? = null,
    val died: String? = null,
)

/** [total] is how many people all the pages hold together; an older server does not say. */
data class PeoplePage(val people: List<Person>, val nextCursor: String?, val total: Int? = null)

/**
 * How far the two face models are. The PhotoPack package does not carry them (it has to stay small): the server downloads them
 * once, the first time an administrator switches face recognition on. [state] is ready, missing, downloading or failed;
 * [doneBytes] of [totalBytes] have come; [error] is why the last try did not work, in the server's own plain words.
 */
data class FaceModels(val state: String, val doneBytes: Int, val totalBytes: Int, val error: String? = null) {
    companion object {
        /** What an older server, which does not say anything about its models, is taken to have. */
        val Ready = FaceModels(state = "ready", doneBytes = 0, totalBytes = 0)
    }
}

/**
 * Whether face recognition is on, and how far the reading of the photos has come. [state] is off, paused, preparing (it is
 * on, but the models are not here yet: see [models]), working or idle.
 */
data class PeopleStatus(
    val enabled: Boolean,
    val state: String,
    val photosTotal: Int,
    val photosDone: Int,
    val faces: Int,
    val photosWithFaces: Int,
    val canSetUp: Boolean,
    val models: FaceModels = FaceModels.Ready,
)

/** A named person that a group of faces looks like. */
data class NameSuggestion(val personId: String, val name: String, val similarity: Double, val coverFaceId: String? = null)

/** A group of faces that nobody has named, to ask the user about: up to five of its faces, and who it may be. */
data class TrainingItem(
    val personId: String,
    val faceIds: List<String>,
    val faces: Int,
    val photos: Int,
    val suggestions: List<NameSuggestion>,
    /** The photo of the first face; null when the server does not say. */
    val photoId: String? = null,
    /** The photos of the faces, in the same order; empty when the server does not say. */
    val photoIds: List<String> = emptyList(),
)

/** One face of a person, as the user sees it. [confirmed] means that a user has said that the face is this person. */
data class FaceRef(val id: String, val photoId: String, val confirmed: Boolean)

data class FacePage(val faces: List<FaceRef>, val nextCursor: String?)

/** What naming did. [mergedInto] is set when a person with that name already existed and the two became one. */
data class NameResult(val personId: String, val mergedInto: String?)

data class FaceFolder(val folderId: String, val name: String, val mode: String, val photosTotal: Int, val photosDone: Int)

/** The settings of face recognition, which only an administrator may read and change. */
data class FaceSettings(
    val enabled: Boolean,
    val paused: Boolean,
    val state: String,
    val folders: List<FaceFolder>,
    val models: FaceModels = FaceModels.Ready,
)

/** The answer to a request about people. */
sealed interface PeopleResult<out T> {
    data class Ok<T>(val value: T) : PeopleResult<T>

    /** Face recognition could not be started on the server (it says so with a 503), so it is not available on it. */
    data object NotSetUp : PeopleResult<Nothing>

    /** [message] is what the server said was wrong with the request (a name that is not valid, for example), when it said so. */
    data class Failed(val problem: Problem, val message: String? = null) : PeopleResult<Nothing>
}

private fun parsePerson(e: JsonElement): Person? {
    val o = e as? JsonObject ?: return null
    return Person(
        id = o["id"].asText() ?: return null,
        name = o["name"].asText()?.takeIf { it.isNotBlank() },
        faces = o["faces"].asInt() ?: 0,
        photos = o["photos"].asInt() ?: 0,
        coverFaceId = o["cover_face_id"].asText(),
        born = o["born"].asText()?.takeIf { it.isNotEmpty() },
        died = o["died"].asText()?.takeIf { it.isNotEmpty() },
    )
}

private fun JsonElement?.asIds(): List<String> = (this as? JsonArray)?.mapNotNull { it.asText() }.orEmpty()

private fun parseModels(e: JsonElement?): FaceModels {
    val o = e as? JsonObject ?: return FaceModels.Ready // an older server does not say, and has the models in its package
    return FaceModels(
        state = o["state"].asText() ?: "ready",
        doneBytes = o["done"].asInt() ?: 0,
        totalBytes = o["total"].asInt() ?: 0,
        error = o["error"].asText()?.takeIf { it.isNotBlank() },
    )
}

private fun parseStatus(e: JsonElement?): PeopleStatus? {
    val o = e as? JsonObject ?: return null
    return PeopleStatus(
        enabled = o["enabled"].asBool() ?: return null,
        state = o["state"].asText() ?: "off",
        photosTotal = o["photos_total"].asInt() ?: 0,
        photosDone = o["photos_done"].asInt() ?: 0,
        faces = o["faces"].asInt() ?: 0,
        photosWithFaces = o["photos_with_faces"].asInt() ?: 0,
        canSetUp = o["can_set_up"].asBool() == true,
        models = parseModels(o["models"]),
    )
}

private fun parseTraining(e: JsonElement): TrainingItem? {
    val o = e as? JsonObject ?: return null
    val suggestions = (o["suggestions"] as? JsonArray).orEmpty().mapNotNull { s ->
        val so = s as? JsonObject ?: return@mapNotNull null
        NameSuggestion(
            personId = so["person_id"].asText() ?: return@mapNotNull null,
            name = so["name"].asText().orEmpty(),
            similarity = (so["similarity"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            coverFaceId = so["cover_face_id"].asText()?.ifEmpty { null },
        )
    }
    return TrainingItem(
        personId = o["person_id"].asText() ?: return null,
        faceIds = o["face_ids"].asIds(),
        faces = o["faces"].asInt() ?: 0,
        photos = o["photos"].asInt() ?: 0,
        suggestions = suggestions,
        photoId = o["photo_id"].asText()?.ifEmpty { null },
        photoIds = o["photo_ids"].asIds(),
    )
}

private fun parseSettings(e: JsonElement?): FaceSettings? {
    val o = e as? JsonObject ?: return null
    val folders = (o["folders"] as? JsonArray).orEmpty().mapNotNull { f ->
        val fo = f as? JsonObject ?: return@mapNotNull null
        FaceFolder(
            folderId = fo["folder_id"].asText() ?: return@mapNotNull null,
            name = fo["name"].asText().orEmpty(),
            mode = fo["mode"].asText() ?: "off",
            photosTotal = fo["photos_total"].asInt() ?: 0,
            photosDone = fo["photos_done"].asInt() ?: 0,
        )
    }
    return FaceSettings(
        enabled = o["enabled"].asBool() ?: return null,
        paused = o["paused"].asBool() == true,
        state = o["state"].asText() ?: "off",
        folders = folders,
        models = parseModels(o["models"]),
    )
}

private suspend fun <T> PhotoPackApi.peopleCall(
    method: HttpMethod,
    path: String,
    query: List<Pair<String, String>> = emptyList(),
    body: JsonObject? = null,
    repeatable: Boolean = method == HttpMethod.Get,
    read: (JsonElement?) -> T?,
): PeopleResult<T> {
    val (status, bytes) = send(method, path, query, body?.toString(), repeatable = repeatable) ?: return PeopleResult.Failed(Problem.Unreachable)
    val json = try {
        Json.parseToJsonElement(bytes.decodeToString())
    } catch (e: IllegalArgumentException) {
        null // no body, or not JSON
    }
    if (status !in 200..299) {
        val message = (json as? JsonObject)?.get("error").asText()
        // PhotoPack says that it has no face models: not a login problem, although it is answered 503 too.
        if (status == 503 && message != null && message.contains("face recognition")) return PeopleResult.NotSetUp
        // 400, 403, 404 and 409 with a sentence are PhotoPack saying no to this request.
        if (message != null && status in listOf(400, 403, 404, 409)) return PeopleResult.Failed(Problem.Unexpected, message)
        // PhotoPack has answered before, so an unknown path means that it is older than the app.
        if (status == 404) return PeopleResult.Failed(Problem.ServerVersion)
        return PeopleResult.Failed(problemForStatus(status) ?: Problem.Unexpected)
    }
    return read(json)?.let { PeopleResult.Ok(it) } ?: PeopleResult.Failed(Problem.ServerVersion)
}

/** Whether face recognition is on, and how far it has come, as far as the folders of the user go. */
suspend fun PhotoPackApi.peopleStatus(): PeopleResult<PeopleStatus> =
    peopleCall(HttpMethod.Get, "/people/status") { e -> parseStatus(e) }

/**
 * One page of people: the people with a name first, then groups of faces that nobody has named and that hold at least
 * [minPhotos] photos; with [named] only the people with a name. [cursor] is the `nextCursor` of the page before.
 */
suspend fun PhotoPackApi.people(cursor: String?, limit: Int = 100, minPhotos: Int? = null, named: Boolean = false): PeopleResult<PeoplePage> =
    peopleCall(
        HttpMethod.Get,
        "/people",
        listOfNotNull("limit" to limit.toString(), minPhotos?.let { "min_photos" to it.toString() }, if (named) "filter" to "named" else null, cursor?.let { "cursor" to it }),
    ) { e ->
        val o = e as? JsonObject ?: return@peopleCall null
        val items = o["items"] as? JsonArray ?: return@peopleCall null
        PeoplePage(items.mapNotNull(::parsePerson), o["next_cursor"].asText()?.takeIf { it.isNotEmpty() }, o["total"].asInt())
    }

/** One page of the photos that a person is in, newest first. */
suspend fun PhotoPackApi.personPhotos(personId: String, cursor: String?, limit: Int = 100): PeopleResult<PhotoPage> =
    peopleCall(
        HttpMethod.Get,
        "/people/${personId.encodeURLPathPart()}/photos",
        listOfNotNull("limit" to limit.toString(), cursor?.let { "cursor" to it }),
    ) { e ->
        val o = e as? JsonObject ?: return@peopleCall null
        val items = o["items"] as? JsonArray ?: return@peopleCall null
        PhotoPage(items.mapNotNull(::parsePhoto), o["next_cursor"].asText()?.takeIf { it.isNotEmpty() })
    }

/** What the photos of a person can be narrowed to. */
suspend fun PhotoPackApi.personFilters(personId: String): PeopleResult<PersonFilters> =
    peopleCall(HttpMethod.Get, "/people/${personId.encodeURLPathPart()}/filters", read = ::filtersOf)

/** What the user's favorites can be narrowed to. */
suspend fun PhotoPackApi.favoriteFilters(): PeopleResult<PersonFilters> =
    peopleCall(HttpMethod.Get, "/favorites/filters", read = ::filtersOf)

private fun filtersOf(e: JsonElement?): PersonFilters? {
    val o = e as? JsonObject ?: return null
    val photos = o["photos"].asIds()
    fun choices(key: String) = (o[key] as? JsonArray).orEmpty().mapNotNull { line ->
        val c = line as? JsonObject ?: return@mapNotNull null
        FilterChoice(
            id = c["id"].asText() ?: return@mapNotNull null,
            name = c["name"].asText().orEmpty(),
            photos = (c["in"] as? JsonArray).orEmpty().mapNotNull { at -> at.asInt()?.let(photos::getOrNull) }.toSet(),
            coverFaceId = c["cover_face_id"].asText(),
            path = c["path"].asText(),
        )
    }
    return PersonFilters(choices("people"), choices("places"), choices("albums"), choices("tags"))
}

/** One page of the faces of a person that the user may see, the confirmed and the clearest first. */
suspend fun PhotoPackApi.personFaces(personId: String, cursor: String?, limit: Int = 100): PeopleResult<FacePage> =
    peopleCall(
        HttpMethod.Get,
        "/people/${personId.encodeURLPathPart()}/faces",
        listOfNotNull("limit" to limit.toString(), cursor?.let { "cursor" to it }),
    ) { e ->
        val o = e as? JsonObject ?: return@peopleCall null
        val items = o["items"] as? JsonArray ?: return@peopleCall null
        val faces = items.mapNotNull { item ->
            val f = item as? JsonObject ?: return@mapNotNull null
            FaceRef(f["id"].asText() ?: return@mapNotNull null, f["photo_id"].asText().orEmpty(), f["confirmed"].asBool() == true)
        }
        FacePage(faces, o["next_cursor"].asText()?.takeIf { it.isNotEmpty() })
    }

/** The next groups of faces to ask the user about, the biggest first. */
suspend fun PhotoPackApi.trainingNext(limit: Int = 5): PeopleResult<List<TrainingItem>> =
    peopleCall(HttpMethod.Get, "/people/training/next", listOf("limit" to limit.toString())) { e ->
        ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull(::parseTraining)
    }

/** Every name that is kept, also those that no face has now: what there is to choose from when a name is typed. */
suspend fun PhotoPackApi.peopleNames(): PeopleResult<List<Person>> =
    peopleCall(HttpMethod.Get, "/people", listOf("filter" to "names")) { e ->
        ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull(::parsePerson)
    }

/**
 * Gives a person a name. Of a group of faces only [faces], the ones that were shown, get it. When a person with that name
 * exists, they go to that one.
 */
suspend fun PhotoPackApi.nameGroup(personId: String, name: String, faces: List<String> = emptyList()): PeopleResult<NameResult> =
    peopleCall(
        HttpMethod.Post,
        "/people/${personId.encodeURLPathPart()}/name",
        body = buildJsonObject {
            put("name", JsonPrimitive(name))
            if (faces.isNotEmpty()) put("faces", JsonArray(faces.map(::JsonPrimitive)))
        },
    ) { e ->
        val o = e as? JsonObject ?: return@peopleCall null
        NameResult(o["person_id"].asText() ?: return@peopleCall null, o["merged_into"].asText())
    }

/** Everybody, and which of them the server takes to be the same one without being sure enough to put them together. */
data class WhoIsIt(val people: List<Person>, val links: List<List<String>>)

suspend fun PhotoPackApi.whoIsIt(): PeopleResult<WhoIsIt> =
    peopleCall(HttpMethod.Get, "/people/who") { e ->
        val o = e as? JsonObject ?: return@peopleCall null
        val items = o["items"] as? JsonArray ?: return@peopleCall null
        val links = (o["links"] as? JsonArray).orEmpty().map { it.asIds() }
        WhoIsIt(items.mapNotNull(::parsePerson), links)
    }

/** Says that a person is none of [others]: it leaves the link. */
suspend fun PhotoPackApi.unlinkPerson(personId: String, others: List<String>): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/people/${personId.encodeURLPathPart()}/unlink",
        body = buildJsonObject { put("others", JsonArray(others.map(::JsonPrimitive))) },
    ) { }

/** Gives linked people one name: they become one person, with all their photos. */
suspend fun PhotoPackApi.nameLinked(ids: List<String>, name: String): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/people/who/name",
        body = buildJsonObject {
            put("ids", JsonArray(ids.map(::JsonPrimitive)))
            put("name", JsonPrimitive(name))
        },
    ) { }

/** One person, with the day the person was born and died. */
suspend fun PhotoPackApi.person(personId: String): PeopleResult<Person> =
    peopleCall(HttpMethod.Get, "/people/${personId.encodeURLPathPart()}", read = { e -> e?.let(::parsePerson) })

/** Saves the day a person was born and died ("YYYY-MM-DD"); null takes a day away. */
suspend fun PhotoPackApi.setPersonDates(personId: String, born: String?, died: String?): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Put,
        "/people/${personId.encodeURLPathPart()}/dates",
        body = buildJsonObject {
            put("born", JsonPrimitive(born.orEmpty()))
            put("died", JsonPrimitive(died.orEmpty()))
        },
    ) { }

/** Says that the shown [faces] of a group are the same person as [intoId]. */
suspend fun PhotoPackApi.mergeGroup(personId: String, intoId: String, faces: List<String> = emptyList()): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/people/${personId.encodeURLPathPart()}/merge",
        body = buildJsonObject {
            put("into", JsonPrimitive(intoId))
            if (faces.isNotEmpty()) put("faces", JsonArray(faces.map(::JsonPrimitive)))
        },
    ) { }

/** Says that the shown [faces] of a group are not [notPersonId]. */
suspend fun PhotoPackApi.rejectGroup(personId: String, notPersonId: String, faces: List<String> = emptyList()): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/people/${personId.encodeURLPathPart()}/reject",
        body = buildJsonObject {
            put("person_id", JsonPrimitive(notPersonId))
            if (faces.isNotEmpty()) put("faces", JsonArray(faces.map(::JsonPrimitive)))
        },
    ) { }

/** Leaves a group of faces alone for a day. */
suspend fun PhotoPackApi.skipGroup(personId: String, faces: List<String> = emptyList()): PeopleResult<Unit> =
    peopleCall(HttpMethod.Post, "/people/${personId.encodeURLPathPart()}/skip", body = shownFaces(faces)) { }

/** Says that a face is not the person that it is placed in. */
suspend fun PhotoPackApi.unassignFace(faceId: String): PeopleResult<Unit> =
    peopleCall(HttpMethod.Post, "/faces/${faceId.encodeURLPathPart()}/unassign") { }

/** Hides a person or a group for good: never asked about, never listed. */
suspend fun PhotoPackApi.ignorePerson(personId: String, faces: List<String> = emptyList()): PeopleResult<Unit> =
    peopleCall(HttpMethod.Post, "/people/${personId.encodeURLPathPart()}/ignore", body = shownFaces(faces)) { }

/** The whole group is not a person: all its faces are ignored. */
suspend fun PhotoPackApi.notAPerson(personId: String, faces: List<String> = emptyList()): PeopleResult<Unit> =
    peopleCall(HttpMethod.Post, "/people/${personId.encodeURLPathPart()}/not-a-person", body = shownFaces(faces)) { }

/** The faces that the program placed in a person and that nobody has answered about. */
suspend fun PhotoPackApi.checkFaces(personId: String, limit: Int = 30): PeopleResult<List<String>> =
    peopleCall(HttpMethod.Get, "/people/${personId.encodeURLPathPart()}/check", listOf("limit" to limit.toString())) { e ->
        ((e as? JsonObject)?.get("face_ids") as? JsonArray)?.mapNotNull { it.asText() }
    }

/** Yes or no to "is this face that person?". A new answer replaces the one before. */
suspend fun PhotoPackApi.answerFace(faceId: String, personId: String, yes: Boolean): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/faces/${faceId.encodeURLPathPart()}/answer",
        body = buildJsonObject {
            put("person_id", JsonPrimitive(personId))
            put("yes", JsonPrimitive(yes))
        },
        // The same answer a second time changes nothing.
        repeatable = true,
    ) { }

/** Takes the latest answer about the face and the person back. */
suspend fun PhotoPackApi.takeBackAnswer(faceId: String, personId: String): PeopleResult<Unit> =
    peopleCall(HttpMethod.Delete, "/faces/${faceId.encodeURLPathPart()}/answer?person_id=${personId.encodeURLParameter()}") { }

/** The number of photos a group must be in before it is shown or asked about, as this user has chosen it. */
suspend fun PhotoPackApi.minPhotos(): PeopleResult<Int> =
    peopleCall(HttpMethod.Get, "/people/preferences") { e -> (e as? JsonObject)?.get("min_photos").asInt() }

/** Whether only faces seen from the front are suggested to this user. */
suspend fun PhotoPackApi.frontOnly(): PeopleResult<Boolean> =
    peopleCall(HttpMethod.Get, "/people/preferences") { e -> (e as? JsonObject)?.get("front_only").asBool() }

suspend fun PhotoPackApi.setFrontOnly(on: Boolean): PeopleResult<Unit> =
    peopleCall(HttpMethod.Put, "/people/preferences", body = buildJsonObject { put("front_only", JsonPrimitive(on)) }) { }

suspend fun PhotoPackApi.setMinPhotos(number: Int): PeopleResult<Unit> =
    peopleCall(HttpMethod.Put, "/people/preferences", body = buildJsonObject { put("min_photos", JsonPrimitive(number)) }) { }

/** Takes back the choices that this user has made about one person. */
suspend fun PhotoPackApi.resetPersonChoices(personId: String): PeopleResult<Unit> =
    peopleCall(HttpMethod.Delete, "/people/${personId.encodeURLPathPart()}/choices") { }

/** Says that this is not a face. */
suspend fun PhotoPackApi.ignoreFace(faceId: String): PeopleResult<Unit> =
    peopleCall(HttpMethod.Post, "/faces/${faceId.encodeURLPathPart()}/ignore") { }

/** The small picture of a face, or none (the face is not there for this user, or its picture is gone). */
suspend fun PhotoPackApi.faceCrop(faceId: String): ThumbnailResult {
    val (status, bytes) = send(HttpMethod.Get, "/faces/${faceId.encodeURLPathPart()}/crop") ?: return ThumbnailResult.Failed(Problem.Unreachable)
    return when {
        status == 200 && bytes.isNotEmpty() -> ThumbnailResult.Bytes(bytes)
        status == 200 || status == 404 -> ThumbnailResult.None
        else -> ThumbnailResult.Failed(problemForStatus(status) ?: Problem.Unexpected)
    }
}

/** The settings of face recognition (administrators only). */
suspend fun PhotoPackApi.faceSettings(): PeopleResult<FaceSettings> =
    peopleCall(HttpMethod.Get, "/admin/people") { e -> parseSettings(e) }

/**
 * Switches face recognition on for every folder, with the people shared between them (administrators only). The first time,
 * the server starts to download the face models.
 */
suspend fun PhotoPackApi.switchOnFaces(): PeopleResult<FaceSettings> =
    peopleCall(
        HttpMethod.Put,
        "/admin/people",
        body = buildJsonObject {
            put("enabled", JsonPrimitive(true))
            put("all_folders", JsonPrimitive("global"))
        },
    ) { e -> parseSettings(e) }

/**
 * Asks the server to download the face models again, after the download failed (administrators only). It is "on" once more
 * and nothing else: the modes of the folders are left as they are.
 */
suspend fun PhotoPackApi.retryFaceModels(): PeopleResult<FaceSettings> =
    peopleCall(
        HttpMethod.Put,
        "/admin/people",
        body = buildJsonObject { put("enabled", JsonPrimitive(true)) },
    ) { e -> parseSettings(e) }

/**
 * A group of named people that a user has made ("Family"). Only its owner changes it ([mine]); others see it, with the
 * people of it that are on shared photos, and [ownerName] says whose it is.
 */
data class PeopleGroup(val id: String, val name: String, val mine: Boolean, val ownerName: String, val people: List<Person>)

/** The groups of people that the user sees, by name. */
suspend fun PhotoPackApi.peopleGroups(): PeopleResult<List<PeopleGroup>> =
    peopleCall(HttpMethod.Get, "/people-groups") { e ->
        ((e as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            PeopleGroup(
                id = o["id"].asText() ?: return@mapNotNull null,
                name = o["name"].asText().orEmpty(),
                mine = o["mine"].asBool() == true,
                ownerName = o["owner_name"].asText().orEmpty(),
                people = (o["people"] as? JsonArray).orEmpty().mapNotNull(::parsePerson),
            )
        }
    }

/** Makes a new, empty group and returns its id. */
suspend fun PhotoPackApi.createPeopleGroup(name: String): PeopleResult<String> =
    peopleCall(HttpMethod.Post, "/people-groups", body = buildJsonObject { put("name", JsonPrimitive(name)) }) { e ->
        (e as? JsonObject)?.get("id").asText()
    }

suspend fun PhotoPackApi.renamePeopleGroup(groupId: String, name: String): PeopleResult<Unit> =
    peopleCall(
        HttpMethod.Post,
        "/people-groups/${groupId.encodeURLPathPart()}/name",
        body = buildJsonObject { put("name", JsonPrimitive(name)) },
    ) { }

/** Removes a group. The people and the photos stay. */
suspend fun PhotoPackApi.deletePeopleGroup(groupId: String): PeopleResult<Unit> =
    peopleCall(HttpMethod.Delete, "/people-groups/${groupId.encodeURLPathPart()}") { }

/** Puts a person into a group, or takes the person out of it. */
suspend fun PhotoPackApi.setGroupMember(groupId: String, personId: String, member: Boolean): PeopleResult<Unit> =
    peopleCall(
        if (member) HttpMethod.Put else HttpMethod.Delete,
        "/people-groups/${groupId.encodeURLPathPart()}/people/${personId.encodeURLPathPart()}",
    ) { }

/** The faces that the user was shown, which an answer is about; null sends nothing. */
private fun shownFaces(faces: List<String>) = if (faces.isEmpty()) null else buildJsonObject {
    put("faces", JsonArray(faces.map(::JsonPrimitive)))
}
