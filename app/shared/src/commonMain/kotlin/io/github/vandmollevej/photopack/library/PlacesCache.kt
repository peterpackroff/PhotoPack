package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.net.MapPoint
import io.github.vandmollevej.photopack.net.PlacesSummary
import io.github.vandmollevej.photopack.net.parseAlbums
import io.github.vandmollevej.photopack.net.parseMapPoint
import io.github.vandmollevej.photopack.net.parsePlaces
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * The last list of places and pins, kept on the phone so that Geotags shows them at once; they are then read again
 * behind them. [owner] names the server and the account: what one has seen is never shown to another.
 */
class PlacesCache(private val files: FileStore, private val owner: String) {
    fun summary(): PlacesSummary? = read(SUMMARY)?.let { text ->
        runCatching { parsePlaces(Json.parseToJsonElement(text)) }.getOrNull()
    }

    fun points(): List<MapPoint>? = read(POINTS)?.let { text ->
        runCatching { (Json.parseToJsonElement(text) as JsonArray).mapNotNull(::parseMapPoint) }.getOrNull()
    }

    /** The list of albums is kept the same way, for the Albums tab and the editor of the left column. */
    fun albums(): List<Album>? = read(ALBUMS)?.let { text ->
        runCatching { parseAlbums(Json.parseToJsonElement(text)) }.getOrNull()
    }

    fun keepAlbums(text: String) = write(ALBUMS, text)

    fun keepSummary(text: String) = write(SUMMARY, text)

    fun keepPoints(text: String) = write(POINTS, text)

    fun clear() {
        files.delete(SUMMARY)
        files.delete(POINTS)
        files.delete(ALBUMS)
    }

    private fun read(name: String): String? {
        val text = files.read(name)?.decodeToString() ?: return null
        return text.substringAfter('\n', "").takeIf { text.substringBefore('\n') == owner }
    }

    private fun write(name: String, text: String) {
        files.write(name, "$owner\n$text".encodeToByteArray())
    }

    private companion object {
        const val SUMMARY = "places.json"
        const val POINTS = "places-map.json"
        const val ALBUMS = "albums.json"
    }
}
