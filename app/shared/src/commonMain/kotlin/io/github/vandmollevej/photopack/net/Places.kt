package io.github.vandmollevej.photopack.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

// What PhotoPack says about where the photos are (requirements R61 and R66). The server makes the places on the NAS from the
// position in each picture, so the app only shows them.

/** One place in a country (a city) and how many photos are in it. */
data class PlaceCount(val name: String, val count: Int)

/**
 * A country with photos in it. [first] and [last] are when the oldest and the newest photo of it were taken, as the server
 * writes a time ("2025-01-01T12:00:00Z"). A photo that is in no city is in [count] and in no place of [places].
 */
data class CountryPlaces(
    val code: String,
    val name: String,
    val count: Int,
    val first: String,
    val last: String,
    val places: List<PlaceCount>,
)

/** The photos that have no place: no position in the file, or a position at sea. */
data class NoPlace(val count: Int, val first: String, val last: String)

data class PlacesSummary(val countries: List<CountryPlaces>, val noPlace: NoPlace?)

/** A box on the earth, in degrees, with its edges included. */
data class MapArea(val south: Double, val west: Double, val north: Double, val east: Double) {
    internal val wire: String get() = "$south,$west,$north,$east"
}

/** Photos taken close together: how many, where (their mean), and the box around them. */
data class MapPoint(val count: Int, val position: PlacePosition, val area: MapArea)

/** A country that a place can be given in. */
data class CountryName(val code: String, val name: String)

/** What can be done to the place of photos. */
enum class PlaceAction(val wire: String) {
    /** Give the photos a country, and a place in it if wanted. */
    Set("set"),

    /** Say that the photos have no place, whatever their files say. */
    Clear("clear"),

    /** Give the photos back the place that their files say. */
    Reset("reset"),
}

/** A photo whose place was not changed, and why (the server's word: "not found" or "not allowed"). */
data class FailedPhoto(val photoId: String, val reason: String)

/**
 * The answer to a change of places. [batchId] names the change, so that it can be undone; it is null when nothing changed.
 * [written] is how many photo files got the position (when it was asked for), and [notWritten] lists the photos whose files did
 * not, with the server's word for why ("not supported", "no write access", "too big", "file changed", "switched off"): their
 * place is changed all the same.
 */
data class PlaceChange(
    val batchId: String?,
    val changed: Int,
    val failed: List<FailedPhoto>,
    val written: Int = 0,
    val notWritten: List<FailedPhoto> = emptyList(),
)

/** What an undo did: [restored] photos got their place back, and [filesRestored] files were given back what they had. */
data class UndoResult(val restored: Int, val skipped: Int, val filesRestored: Int = 0, val filesSkipped: Int = 0)

/** A place on the earth, in degrees: north and east are positive. */
data class PlacePosition(val latitude: Double, val longitude: Double)

/** A city that was found by its name, with where it is. */
data class CityMatch(
    val name: String,
    val country: String,
    val countryName: String,
    val position: PlacePosition,
    val population: Long,
)

/**
 * Which photos a list is asked for: the ones in a country (and a place in it), or the ones with no place, in a period. The
 * period is two times as the server reads them ("2025-01-01T00:00:00Z"): [from] is in it and [to] is not.
 */
data class PhotoFilter(
    val country: String? = null,
    val place: String? = null,
    val noPlace: Boolean = false,
    val from: String? = null,
    val to: String? = null,
    val area: MapArea? = null,
    val tag: String? = null,
    val ownPlace: String? = null,
    /** Only the photos that this person is in. */
    val person: String? = null,
    /** Only the user's favorites. */
    val favorite: Boolean = false,
    /** Only the photos taken on this day of a year, "MM-DD". */
    val day: String? = null,
    /** An attached folder, and with [album] the photos right in that folder below it. */
    val folderId: String? = null,
    val album: String? = null,
) {
    internal fun query(): List<Pair<String, String>> = listOfNotNull(
        country?.let { "country" to it },
        place?.let { "place" to it },
        if (noPlace) "no_place" to "true" else null,
        from?.let { "from" to it },
        to?.let { "to" to it },
        area?.let { "bbox" to it.wire },
        tag?.let { "tag" to it },
        ownPlace?.let { "own_place" to it },
        person?.let { "person" to it },
        if (favorite) "favorite" to "true" else null,
        day?.let { "day" to it },
        folderId?.let { "folder_id" to it },
        album?.let { "album" to it },
    )
}

internal fun parsePlaces(element: JsonElement): PlacesSummary? {
    val o = element as? JsonObject ?: return null
    val list = o["countries"] as? JsonArray ?: return null
    val countries = list.mapNotNull { c ->
        val co = c as? JsonObject ?: return@mapNotNull null
        val code = co["code"].asText() ?: return@mapNotNull null
        CountryPlaces(
            code = code,
            name = co["name"].asText() ?: code,
            count = co["count"].asInt() ?: 0,
            first = co["first"].asText().orEmpty(),
            last = co["last"].asText().orEmpty(),
            places = (co["places"] as? JsonArray).orEmpty().mapNotNull { p ->
                val po = p as? JsonObject ?: return@mapNotNull null
                val name = po["name"].asText() ?: return@mapNotNull null
                PlaceCount(name, po["count"].asInt() ?: 0)
            },
        )
    }
    val none = (o["no_place"] as? JsonObject)?.let {
        NoPlace(it["count"].asInt() ?: 0, it["first"].asText().orEmpty(), it["last"].asText().orEmpty())
    }
    return PlacesSummary(countries, none)
}

internal fun parseMapPoint(element: JsonElement): MapPoint? {
    val o = element as? JsonObject ?: return null
    fun number(name: String) = (o[name] as? JsonPrimitive)?.doubleOrNull
    return MapPoint(
        count = o["count"].asInt() ?: return null,
        position = PlacePosition(number("latitude") ?: return null, number("longitude") ?: return null),
        area = MapArea(
            number("south") ?: return null,
            number("west") ?: return null,
            number("north") ?: return null,
            number("east") ?: return null,
        ),
    )
}

internal fun parseCountryName(element: JsonElement): CountryName? {
    val o = element as? JsonObject ?: return null
    val code = o["code"].asText() ?: return null
    return CountryName(code, o["name"].asText() ?: code)
}

internal fun parseFailed(element: JsonElement?): List<FailedPhoto> = (element as? JsonArray).orEmpty().mapNotNull { f ->
    val fo = f as? JsonObject ?: return@mapNotNull null
    FailedPhoto(fo["photo_id"].asText() ?: return@mapNotNull null, fo["error"].asText().orEmpty())
}

internal fun parsePlaceChange(element: JsonElement): PlaceChange? {
    val o = element as? JsonObject ?: return null
    val changed = o["changed"].asInt() ?: return null
    return PlaceChange(
        batchId = o["batch_id"].asText()?.takeIf { it.isNotEmpty() },
        changed = changed,
        failed = parseFailed(o["failed"]),
        written = o["written"].asInt() ?: 0,
        notWritten = parseFailed(o["not_written"]),
    )
}

internal fun parseCity(element: JsonElement): CityMatch? {
    val o = element as? JsonObject ?: return null
    val name = o["name"].asText() ?: return null
    val country = o["country"].asText() ?: return null
    val lat = (o["latitude"] as? JsonPrimitive)?.doubleOrNull ?: return null
    val lon = (o["longitude"] as? JsonPrimitive)?.doubleOrNull ?: return null
    return CityMatch(
        name = name,
        country = country,
        countryName = o["country_name"].asText() ?: country,
        position = PlacePosition(lat, lon),
        population = (o["population"] as? JsonPrimitive)?.longOrNull ?: 0L,
    )
}

internal fun parseUndoResult(element: JsonElement): UndoResult? {
    val o = element as? JsonObject ?: return null
    return UndoResult(
        o["restored"].asInt() ?: return null,
        o["skipped"].asInt() ?: 0,
        o["files_restored"].asInt() ?: 0,
        o["files_skipped"].asInt() ?: 0,
    )
}

/** A place that a person made: a circle with a name and the name of an icon, and how many photos lie in it. */
data class OwnPlace(
    val id: String,
    val name: String,
    val icon: String,
    val position: PlacePosition,
    val radius: Double,
    val count: Int,
    val first: String,
    val last: String,
    /** A square JPEG in base64 that is shown instead of the icon; empty when there is none. */
    val picture: String = "",
)

/**
 * An address with where it is. [place] is the town of the position, as the photos taken there say it, and [street] the road
 * without a number; both are empty when the server does not know them, and for the last used ones.
 */
data class Address(
    val text: String,
    val country: String,
    val position: PlacePosition,
    val place: String = "",
    val street: String = "",
    val countryName: String = "",
) {
    /** "Torvet, Gråsten", or only the town where there is no street. */
    val streetAndTown: String get() = listOf(street, place).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { text }

    /** "Torvet 1, 6300 Gråsten, Denmark". */
    val full: String get() = if (countryName.isEmpty() || street.isEmpty()) text else "$text, $countryName"

    /** What is kept as the place of a photo: its town, or the address where no town is near. At most 100 characters. */
    val kept: String get() = place.ifEmpty { text }.take(100).trim()
}

private const val METRES_PER_DEGREE = 111_195.0

/** How far apart two places are, in metres. Near enough for the kilometres round a photo. */
internal fun metresBetween(a: PlacePosition, b: PlacePosition): Double {
    val north = (a.latitude - b.latitude) * METRES_PER_DEGREE
    val east = (a.longitude - b.longitude) * METRES_PER_DEGREE * cos(a.latitude * PI / 180)
    return sqrt(north * north + east * east)
}

/** The box that holds the circle of [metres] round a place. */
internal fun areaAround(at: PlacePosition, metres: Double): MapArea {
    val north = metres / METRES_PER_DEGREE
    val east = north / cos(at.latitude * PI / 180).coerceAtLeast(0.01)
    return MapArea(at.latitude - north, at.longitude - east, at.latitude + north, at.longitude + east)
}

/** The places people made, the addresses used last (by anyone), and whether this user may make places. */
data class OwnPlaces(val places: List<OwnPlace>, val addresses: List<Address>, val canCreate: Boolean)

private fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.doubleOrNull

internal fun parseAddress(element: JsonElement): Address? {
    val o = element as? JsonObject ?: return null
    return Address(
        o["address"].asText() ?: return null,
        o["country"].asText().orEmpty(),
        PlacePosition(o.number("latitude") ?: return null, o.number("longitude") ?: return null),
        place = o["place"].asText().orEmpty(),
        street = o["street"].asText().orEmpty(),
        countryName = o["country_name"].asText().orEmpty(),
    )
}

internal fun parseOwnPlace(element: JsonElement): OwnPlace? {
    val o = element as? JsonObject ?: return null
    return OwnPlace(
        id = o["id"].asText() ?: return null,
        name = o["name"].asText() ?: return null,
        icon = o["icon"].asText().orEmpty(),
        position = PlacePosition(o.number("latitude") ?: return null, o.number("longitude") ?: return null),
        radius = o.number("radius") ?: return null,
        count = o["count"].asInt() ?: 0,
        first = o["first"].asText().orEmpty(),
        last = o["last"].asText().orEmpty(),
        picture = o["picture"].asText().orEmpty(),
    )
}

internal fun parseOwnPlaces(element: JsonElement): OwnPlaces? {
    val o = element as? JsonObject ?: return null
    val places = o["places"] as? JsonArray ?: return null
    return OwnPlaces(
        places.mapNotNull(::parseOwnPlace),
        (o["addresses"] as? JsonArray).orEmpty().mapNotNull(::parseAddress),
        (o["can_create"] as? JsonPrimitive)?.content == "true",
    )
}
