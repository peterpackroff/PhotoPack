package io.github.vandmollevej.photopack.net

import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.decodeURLPart
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.doubleOrNull

/** What the server says about itself. */
data class ServerInfo(val name: String, val version: String, val api: String)

/** The logged-in user as PhotoPack knows it. [isAdmin] decides whether the setup of PhotoPack is shown. */
data class Me(val id: String, val name: String, val isAdmin: Boolean, val groups: List<String>, val manageTags: Boolean = false)

/** What the user may do in a folder, as DSM says. */
data class FolderRights(val read: Boolean, val upload: Boolean, val delete: Boolean, val share: Boolean)

/**
 * A folder the user may see. [reading] is the server saying that the first reading of the folder is not done: the photos
 * come as they are found, so the list of them is not whole yet.
 */
/** A file of the server, under its own name. */
class OriginalFile(val name: String, val bytes: ByteArray)

/** The name in a Content-Disposition header, without any path; null when there is none. */
internal fun fileName(header: String?): String? {
    if (header == null) return null
    val parsed = runCatching { ContentDisposition.parse(header) }.getOrNull() ?: return null
    // Go writes a name with other letters than the English ones as filename*=utf-8''..., percent encoded.
    val encoded = parsed.parameter("filename*")?.substringAfter("''", "")?.takeIf { it.isNotEmpty() }
    val name = encoded?.let { runCatching { it.decodeURLPart() }.getOrNull() } ?: parsed.parameter("filename")
    return name?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() && it != "." && it != ".." }
}

data class LibraryFolder(val id: String, val name: String, val kind: String, val rights: FolderRights, val reading: Boolean = false, val own: Boolean = false)

/** One page of the photo list, newest first. [nextCursor] is null on the last page. */
data class PhotoPage(val photos: List<Photo>, val nextCursor: String?, val raw: List<JsonElement> = emptyList())

/** What the photos of one month ("2025-12", in UTC) of the whole list hash to on the server. */
data class MonthHash(val month: String, val hash: String)

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    data class Failed(val problem: Problem) : ApiResult<Nothing>
}

enum class ThumbSize(val wire: String) { Small("small"), Medium("medium"), Large("large"), Zoom("zoom") }

/** Square crops the picture on the server; Original keeps its shape. */
enum class ThumbFit(val wire: String) { Square("square"), Original("original") }

sealed interface ThumbnailResult {
    class Bytes(val data: ByteArray) : ThumbnailResult

    /** The server has no thumbnail for this file (a video, a format it cannot read) or cannot make one. Asking again does not help. */
    data object None : ThumbnailResult

    /** The photo was not found just now. A photo that has just been uploaded can be on its way, so it is asked for again. */
    data object NotFound : ThumbnailResult

    data class Failed(val problem: Problem) : ThumbnailResult
}

private sealed interface Fetched {
    class Reply(val status: Int, val body: ByteArray) : Fetched

    class Failed(val problem: Problem) : Fetched
}

/**
 * The PhotoPack server, reached through DSM's own address (`<DSM>/photopack/api/v1`, see docs/OPEN-DECISIONS.md). The
 * DSM session goes with every request as the cookie `id` and the header `X-SYNO-TOKEN`, never in an address. PhotoPack has
 * no login of its own: DSM says who the session belongs to, and what that user may see.
 */
class PhotoPackApi(private val http: HttpClient, private val session: Session) {
    private val base = session.baseUrl.trimEnd('/') + "/photopack/api/v1"

    private val mutableUntrusted = MutableStateFlow(false)

    /** The server shows no photos on this phone, because the user has not trusted it. Any answer can say so. */
    val untrusted: StateFlow<Boolean> = mutableUntrusted.asStateFlow()

    /** Asks again whether this phone may show the photos. False when it may not, or when the server could not be asked. */
    suspend fun trustedNow(): Boolean = (folders() is ApiResult.Ok).also { if (it) mutableUntrusted.value = false }

    private fun refusesDevice(status: Int, body: ByteArray): Boolean =
        (status == 403 && NOT_TRUSTED in body.decodeToString()).also { if (it) mutableUntrusted.value = true }

    private fun problemOf(reply: Fetched.Reply, probe: Boolean = false): Problem? =
        if (refusesDevice(reply.status, reply.body)) Problem.DeviceNotTrusted else problemForStatus(reply.status, probe)

    /**
     * Who answers at `/photopack`. Needs no login, which makes it the test for "is PhotoPack there at all": whatever
     * comes back that is not PhotoPack's own answer says that it is not there (or not running), never "unexpected".
     */
    suspend fun info(): ApiResult<ServerInfo> = getJson("/info", probe = true) { element ->
        val o = element as? JsonObject ?: return@getJson null
        val name = o["name"].asText()
        val version = o["version"].asText()
        val api = o["api"].asText()
        if (name == null || version == null || api == null) null else ServerInfo(name, version, api)
    }

    suspend fun me(): ApiResult<Me> = getJson("/me") { element ->
        val o = element as? JsonObject ?: return@getJson null
        val id = o["id"].asText()
        val name = o["name"].asText()
        if (id == null || name == null) {
            null
        } else {
            Me(id, name, o["is_admin"].asBool() == true, (o["groups"] as? JsonArray).orEmpty().mapNotNull { it.asText() }, o["manage_tags"].asBool() == true)
        }
    }

    /** Tells the server that the setup of the first login is done, so that the web page does not ask again. */
    suspend fun setupDone() {
        send(HttpMethod.Put, "/me/setup")
    }

    /** Whether the user is to be asked where the PhotoPack folder shall be. */
    suspend fun myFolder(): ApiResult<MyFolderQuestion> = getJson("/myfolder") { element ->
        val o = element as? JsonObject ?: return@getJson null
        MyFolderQuestion(o["ask"].asBool() == true, o["can_choose"].asBool() == true)
    }

    /** The folders the PhotoPack folder can be made in: those inside [path], the shared folders when it is "". */
    suspend fun myFolderPlaces(path: String): ApiResult<List<Place>> = getJson("/myfolder/places", query = listOf("path" to path)) { element ->
        (element as? JsonArray)?.mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            Place(o["path"].asText() ?: return@mapNotNull null, o["name"].asText() ?: return@mapNotNull null)
        }
    }

    /** Makes the PhotoPack folder in [parent] and gives its id. */
    suspend fun makeMyFolder(parent: String): ApiResult<String> =
        postJson("/myfolder", buildJsonObject { put("parent", JsonPrimitive(parent)) }.toString()) { element ->
            (element as? JsonObject)?.get("id").asText()
        }

    /** The folders the user may see, with what the user may do in each. */
    suspend fun folders(): ApiResult<List<LibraryFolder>> = getJson("/folders") { element ->
        (element as? JsonArray)?.mapNotNull(::parseFolder)
    }

    /**
     * One page of photos from all folders the user may read. [cursor] is the `nextCursor` of the page before. [filter] asks
     * for the photos in a country or a place, or the ones with no place, in a period.
     */
    suspend fun photos(cursor: String?, limit: Int = PAGE_SIZE, filter: PhotoFilter = PhotoFilter()): ApiResult<PhotoPage> = getJson(
        "/photos",
        query = listOfNotNull("limit" to limit.toString(), cursor?.let { "cursor" to it }) + filter.query(),
    ) { element ->
        val o = element as? JsonObject ?: return@getJson null
        val items = o["items"] as? JsonArray ?: return@getJson null
        PhotoPage(items.mapNotNull(::parsePhoto), o["next_cursor"].asText()?.takeIf { it.isNotEmpty() }, items)
    }

    /** The months of the whole list, newest first. A server from before 2027 has no such thing and answers with a failure. */
    suspend fun photoMonths(): ApiResult<List<MonthHash>> = getJson("/photos/months") { element ->
        ((element as? JsonObject)?.get("items") as? JsonArray)?.map {
            val o = it as? JsonObject ?: return@getJson null
            MonthHash(o["month"].asText() ?: return@getJson null, o["hash"].asText() ?: return@getJson null)
        }
    }

    /** Where the photos are: how many in each country and each place of it, and from when to when (requirement R61). */
    suspend fun places(): ApiResult<PlacesSummary> = getJson("/places") { parsePlaces(it) }

    /** [places] with the server's own text too, which the app keeps to show the list at once the next time. */
    internal suspend fun placesWithText(): ApiResult<Pair<PlacesSummary, String>> =
        getJson("/places") { element -> parsePlaces(element)?.let { it to element.toString() } }

    /** Where the pins of the map go (requirement R61), with the server's own text to keep. */
    internal suspend fun mapPoints(): ApiResult<Pair<List<MapPoint>, String>> = getJson("/places/map") { element ->
        (element as? JsonArray)?.let { list -> list.mapNotNull(::parseMapPoint) to element.toString() }
    }

    /**
     * Cities found by the beginning of their name, with where they are (requirement R66), the biggest first. The text is looked
     * up on the NAS, in data inside PhotoPack, and goes nowhere else.
     */
    suspend fun cities(text: String, limit: Int = 20): ApiResult<List<CityMatch>> = getJson(
        "/cities",
        query = listOf("q" to text, "limit" to limit.toString()),
    ) { element -> (element as? JsonArray)?.mapNotNull(::parseCity) }

    /** The places that people made, and the addresses used last. */
    suspend fun ownPlaces(): ApiResult<OwnPlaces> = getJson("/myplaces") { parseOwnPlaces(it) }

    /** Makes a place: a circle of [radius] metres round [position]. [address] is the one searched for, if any. */
    suspend fun addOwnPlace(
        name: String,
        icon: String,
        position: PlacePosition,
        radius: Double,
        address: String?,
        picture: String = "",
    ): ApiResult<OwnPlace> = postJson(
        "/myplaces",
        JsonObject(
            listOfNotNull(
                "name" to JsonPrimitive(name),
                "icon" to JsonPrimitive(icon),
                "latitude" to JsonPrimitive(position.latitude),
                "longitude" to JsonPrimitive(position.longitude),
                "radius" to JsonPrimitive(radius),
                "address" to JsonPrimitive(address.orEmpty()),
                // Only sent when there is one: a server from before does not know the field.
                if (picture.isEmpty()) null else "picture" to JsonPrimitive(picture),
            ).toMap(),
        ).toString(),
    ) { parseOwnPlace(it) }

    /** Addresses found by a text. The NAS asks OpenStreetMap (or Google) for them. */
    suspend fun addresses(text: String): ApiResult<List<Address>> = getJson("/addresses", query = listOf("q" to text)) { element ->
        (element as? JsonArray)?.mapNotNull(::parseAddress)
    }

    /** The address at a position: none (at sea) or one. */
    suspend fun addressAt(position: PlacePosition): ApiResult<List<Address>> =
        getJson("/addresses", query = listOf("lat" to position.latitude.toString(), "lon" to position.longitude.toString())) { element ->
            (element as? JsonArray)?.mapNotNull(::parseAddress)
        }

    /** One vector tile of the street map, or null when it cannot be had. */
    suspend fun tile(z: Int, x: Int, y: Int): ByteArray? =
        (fetch("/tiles/$z/$x/$y", emptyList(), accept = "*/*") as? Fetched.Reply)?.takeIf { it.status == 200 }?.body

    /** The countries that a place can be given in, by name (requirement R66). */
    suspend fun countries(): ApiResult<List<CountryName>> = getJson("/countries") { element ->
        (element as? JsonArray)?.mapNotNull(::parseCountryName)
    }

    /**
     * Gives photos a place, takes it away, or gives them back the place of their files (requirement R66). The place is kept by
     * PhotoPack; the files are only changed when [writeFiles] is asked for (and then only JPEG files, and only with a
     * [position]): the server then writes the position into them and says which files it could not write. The server says
     * which photos it changed and which it did not, and names the change, so that [undoPlaces] can take it back, files
     * included. [country] is a code from [countries] or from [cities], and [place] is optional; they, [position] and
     * [writeFiles] are only for [PlaceAction.Set].
     */
    suspend fun changePlaces(
        photoIds: List<String>,
        action: PlaceAction,
        country: String? = null,
        place: String? = null,
        position: PlacePosition? = null,
        writeFiles: Boolean = false,
    ): ApiResult<PlaceChange> {
        val fields = mutableMapOf<String, JsonElement>(
            "photo_ids" to JsonArray(photoIds.map { JsonPrimitive(it) }),
            "action" to JsonPrimitive(action.wire),
        )
        if (action == PlaceAction.Set) {
            fields["country"] = JsonPrimitive(country.orEmpty())
            if (!place.isNullOrBlank()) fields["place"] = JsonPrimitive(place.trim())
            if (position != null) {
                fields["latitude"] = JsonPrimitive(position.latitude)
                fields["longitude"] = JsonPrimitive(position.longitude)
                // Writing the position into the files of the photos needs a position, and is only asked for with one.
                if (writeFiles) fields["write_files"] = JsonPrimitive(true)
            }
        }
        return postJson("/geotags", JsonObject(fields).toString()) { parsePlaceChange(it) }
    }

    /** Takes back a change of places that was made with [changePlaces]. A change that has been undone already gives nothing back. */
    suspend fun undoPlaces(batchId: String): ApiResult<UndoResult> = postJson(
        "/geotags/${batchId.encodeURLPathPart()}/undo",
        "{}",
        onStatus = { status -> if (status == 409) UndoResult(0, 0) else null },
    ) { parseUndoResult(it) }

    suspend fun thumbnail(photoId: String, size: ThumbSize, fit: ThumbFit): ThumbnailResult {
        val reply = when (
            val fetched = fetch(
                "/photos/${photoId.encodeURLPathPart()}/thumbnail",
                listOf("size" to size.wire, "fit" to fit.wire),
                accept = "image/*",
            )
        ) {
            is Fetched.Failed -> return ThumbnailResult.Failed(fetched.problem)
            is Fetched.Reply -> fetched
        }
        return when (reply.status) {
            200 -> if (reply.body.isEmpty()) ThumbnailResult.None else ThumbnailResult.Bytes(reply.body)
            // Not found, or not allowed: the server does not tell them apart.
            404 -> ThumbnailResult.NotFound
            // No thumbnail for this type, cannot be decoded.
            415, 422 -> ThumbnailResult.None
            else -> ThumbnailResult.Failed(problemOf(reply) ?: Problem.Unexpected)
        }
    }

    /** The file of a photo as it lies on the server, with its name; null when it cannot be had. */
    suspend fun original(photoId: String): OriginalFile? = try {
        val response = http.get(base + "/photos/${photoId.encodeURLPathPart()}/original") {
            header(HttpHeaders.Cookie, "id=${session.sid}")
            session.synoToken?.let { header("X-SYNO-TOKEN", it) }
            // A big video takes longer than any other request.
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
        }
        if (response.status.value != 200) {
            null
        } else {
            OriginalFile(fileName(response.headers[HttpHeaders.ContentDisposition]) ?: "$photoId.jpg", response.body<ByteArray>())
        }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        null
    }

    /**
     * Runs a request that does no harm when it is made twice, and makes it once more when the connection fails: the phone
     * closes the connections of an app that is left, so the first request after coming back can fail on a good network.
     * A time limit that ran out is not tried again.
     */
    private suspend fun <T> again(request: suspend () -> T): T = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        delay(AGAIN_MILLIS)
        request()
    }

    private suspend fun fetch(path: String, query: List<Pair<String, String>>, accept: String): Fetched = try {
        val response = again {
            http.get(base + path) {
                header(HttpHeaders.Cookie, "id=${session.sid}")
                session.synoToken?.let { header("X-SYNO-TOKEN", it) }
                header(HttpHeaders.Accept, accept)
                query.forEach { (name, value) -> parameter(name, value) }
            }
        }
        Fetched.Reply(response.status.value, response.body<ByteArray>())
    } catch (e: CancellationException) {
        // Either the caller gave up (then this throws, and the cancellation goes on), or Ktor's time limit ran out.
        currentCoroutineContext().ensureActive()
        Fetched.Failed(Problem.Unreachable)
    } catch (e: Exception) {
        Fetched.Failed(e.toProblem())
    }

    private suspend fun post(path: String, body: String): Fetched = try {
        val response = http.post(base + path) {
            header(HttpHeaders.Cookie, "id=${session.sid}")
            session.synoToken?.let { header("X-SYNO-TOKEN", it) }
            header(HttpHeaders.Accept, "application/json")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        Fetched.Reply(response.status.value, response.body<ByteArray>())
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        Fetched.Failed(Problem.Unreachable)
    } catch (e: Exception) {
        Fetched.Failed(e.toProblem())
    }

    /**
     * Posts a JSON text and reads the JSON answer. [onStatus] may turn a status that is not a success into a result of its
     * own (a change that has been undone already is not a failure).
     */
    internal suspend fun <T> postJson(
        path: String,
        body: String,
        onStatus: (Int) -> T? = { null },
        read: (JsonElement) -> T?,
    ): ApiResult<T> {
        val reply = when (val fetched = post(path, body)) {
            is Fetched.Failed -> return ApiResult.Failed(fetched.problem)
            is Fetched.Reply -> fetched
        }
        onStatus(reply.status)?.let { return ApiResult.Ok(it) }
        problemOf(reply)?.let { return ApiResult.Failed(it) }
        val parsed = try {
            Json.parseToJsonElement(reply.body.decodeToString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ApiResult.Failed(Problem.PhotoPackMissing) // not JSON at all: DSM answering for a path it does not know
        }
        if (parsed !is JsonObject && parsed !is JsonArray) return ApiResult.Failed(Problem.PhotoPackMissing)
        val value = read(parsed)
        return if (value != null) ApiResult.Ok(value) else ApiResult.Failed(Problem.ServerVersion)
    }

    /**
     * [probe] is for the one call that asks whether PhotoPack is there at all. Everything that comes back from it and is
     * not PhotoPack's own answer says "not there"; for the other calls PhotoPack has been seen to answer already, so
     * the same thing says that the app and the package do not fit together.
     */
    internal suspend fun <T> getJson(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        probe: Boolean = false,
        read: (JsonElement) -> T?,
    ): ApiResult<T> {
        val reply = when (val fetched = fetch(path, query, accept = "application/json")) {
            is Fetched.Failed -> return ApiResult.Failed(fetched.problem)
            is Fetched.Reply -> fetched
        }
        problemOf(reply, probe)?.let { return ApiResult.Failed(it) }
        val parsed = try {
            Json.parseToJsonElement(reply.body.decodeToString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not JSON at all. DSM's own page for a path it does not know is HTML, and a package that is stopped answers nothing.
            return ApiResult.Failed(Problem.PhotoPackMissing)
        }
        // A bare word or number is not what a PhotoPack answers either: a page of HTML without a space in it reads as one.
        if (parsed !is JsonObject && parsed !is JsonArray) return ApiResult.Failed(Problem.PhotoPackMissing)
        val value = read(parsed)
        return if (value != null) {
            ApiResult.Ok(value)
        } else {
            ApiResult.Failed(if (probe) Problem.PhotoPackMissing else Problem.ServerVersion)
        }
    }

    /** A request of any method with the session, for the other parts of the API (sharing). The body is JSON. */
    internal suspend fun send(
        method: HttpMethod,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: String? = null,
        /** For an answer the server is long in making. */
        slow: Boolean = false,
        /** The request does no harm when it is made twice. */
        repeatable: Boolean = method == HttpMethod.Get,
    ): Pair<Int, ByteArray>? = try {
        val request: suspend () -> HttpResponse = {
            http.request(base + path) {
                this.method = method
                if (slow) {
                    timeout {
                        requestTimeoutMillis = SLOW_MILLIS
                        socketTimeoutMillis = SLOW_MILLIS
                    }
                }
                header(HttpHeaders.Cookie, "id=${session.sid}")
                session.synoToken?.let { header("X-SYNO-TOKEN", it) }
                query.forEach { (name, value) -> parameter(name, value) }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }
        }
        val response = if (repeatable) again(request) else request()
        (response.status.value to response.body<ByteArray>()).also { (status, answer) -> refusesDevice(status, answer) }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        null
    }

    /** Sends the file at [path] as the body of a PUT, a piece at a time, so that a long video is never held in memory. */
    internal suspend fun putFile(path: String, query: List<Pair<String, String>>, file: String, size: Long): Pair<Int, ByteArray>? = try {
        val response = http.put(base + path) {
            header(HttpHeaders.Cookie, "id=${session.sid}")
            session.synoToken?.let { header("X-SYNO-TOKEN", it) }
            query.forEach { (name, value) -> parameter(name, value) }
            // A big video takes longer than any other request.
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = UPLOAD_SILENCE_MILLIS
            }
            setBody(FileBody(file, size))
        }
        (response.status.value to response.body<ByteArray>()).also { (status, answer) -> refusesDevice(status, answer) }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        null
    }

    companion object {
        /** What the server says on a device that is not trusted, whatever is asked for. */
        private const val NOT_TRUSTED = "this device is not trusted"

        /** The most the server gives in one page. */
        const val PAGE_SIZE = 500
        private const val SLOW_MILLIS = 180_000L
        private const val AGAIN_MILLIS = 700L

        /** How long an upload may stand still before it is given up. */
        private const val UPLOAD_SILENCE_MILLIS = 120_000L
    }
}

/**
 * What an answer's status means for the person using the app. DSM's web server answers for PhotoPack, so a 404 or a
 * redirect means the path is not PhotoPack's, 502 and 504 mean the package is not running, 503 is PhotoPack saying that
 * it could not ask DSM about the login, and 403 is the web server turning a phone away that is not on the home network
 * (`spk/package/nginx/photopack-dsm.conf`; a path that DSM does not know may be answered the same way, which the sentence
 * for it says too). Only what nothing above stands for is [Problem.Unexpected].
 *
 * The [probe] (`/info`) needs no login and is only asked to find out whether PhotoPack is there: an answer to it that is
 * not PhotoPack's own is DSM answering for a path it does not know, so it never means "session ended" or "unexpected".
 */
internal fun problemForStatus(status: Int, probe: Boolean = false): Problem? = when (status) {
    in 200..299 -> null
    401 -> if (probe) Problem.PhotoPackMissing else Problem.SessionEnded
    403 -> Problem.HomeNetworkOnly
    404, in 300..399 -> Problem.PhotoPackMissing
    502, 504 -> Problem.PhotoPackDown
    503 -> if (probe) Problem.PhotoPackDown else Problem.LoginCheckFailed
    in 500..599 -> Problem.ServerFailed
    else -> if (probe) Problem.PhotoPackMissing else Problem.Unexpected
}

/** The version of the PhotoPack API that this app speaks: `api` in the answer of `/info` is "v1". */
private const val SUPPORTED_API = 1

private val ApiVersion = Regex("v([0-9]{1,6})")

/**
 * Whether the server speaks the API that this app speaks (`api` in the answer of `/info`). Null when it does; otherwise
 * which of the two is the older, or [Problem.ServerVersion] when the version is not one that can be compared.
 */
internal fun problemForApi(api: String): Problem? {
    val number = ApiVersion.matchEntire(api)?.groupValues?.get(1)?.toIntOrNull() ?: return Problem.ServerVersion
    return when {
        number > SUPPORTED_API -> Problem.ServerTooNew
        number < SUPPORTED_API -> Problem.ServerTooOld
        else -> null
    }
}

private fun parseFolder(e: JsonElement): LibraryFolder? {
    val o = e as? JsonObject ?: return null
    val id = o["id"].asText() ?: return null
    val name = o["name"].asText() ?: return null
    val rights = o["rights"] as? JsonObject
    return LibraryFolder(
        id = id,
        name = name,
        kind = o["kind"].asText().orEmpty(),
        rights = FolderRights(
            read = rights?.get("read").asBool() == true,
            upload = rights?.get("upload").asBool() == true,
            delete = rights?.get("delete").asBool() == true,
            share = rights?.get("share").asBool() == true,
        ),
        // The server leaves it out when it is false.
        reading = o["reading"].asBool() == true,
        own = o["own"].asBool() == true,
    )
}

/** A photo that is missing what the overview needs (id, time, kind) is left out rather than failing the whole page. */
internal fun parsePhoto(e: JsonElement): Photo? {
    val o = e as? JsonObject ?: return null
    val id = o["id"].asText() ?: return null
    val takenAt = o["taken_at"].asText()?.let(::parseRfc3339Millis) ?: return null
    val kind = when (o["media"].asText()) {
        "photo" -> MediaKind.Photo
        "live" -> MediaKind.Live
        "video" -> MediaKind.Video
        else -> return null
    }
    val turn = o["turn"].asInt() ?: 0
    val width = o["width"].asInt() ?: 0
    val height = o["height"].asInt() ?: 0
    val onItsSide = turn == 90 || turn == 270
    return Photo(
        id = id,
        takenAtEpochMillis = takenAt,
        kind = kind,
        // The size is that of the picture as it is shown, turned.
        width = if (onItsSide) height else width,
        height = if (onItsSide) width else height,
        turn = turn,
        isScreenshot = o["screenshot"].asBool() == true,
        folderId = o["folder_id"].asText().orEmpty(),
        addedAtEpochMillis = o["added_at"].asText()?.let(::parseRfc3339Millis) ?: takenAt,
        favorite = o["favorite"].asBool() == true,
        edited = o["edited"].asBool() == true,
        mine = o["mine"].asBool() == true,
        inAlbum = o["in_album"].asBool() == true,
        sharedWithMe = o["shared_with_me"].asBool() == true,
        sharedByMe = o["shared_by_me"].asBool() == true,
        sharedIn = (o["shared_in"] as? JsonArray)?.mapNotNull { it.asText() }.orEmpty(),
        place = o["place"].asText()?.takeIf { it.isNotBlank() },
        latitude = (o["latitude"] as? JsonPrimitive)?.doubleOrNull,
        longitude = (o["longitude"] as? JsonPrimitive)?.doubleOrNull,
        heic = o["name"].asText().orEmpty().lowercase().let { it.endsWith(".heic") || it.endsWith(".heif") },
        name = o["name"].asText().orEmpty(),
    )
}

data class MyFolderQuestion(val ask: Boolean, val canChoose: Boolean)

/** A folder on the server that the PhotoPack folder can be made in. */
data class Place(val path: String, val name: String)
