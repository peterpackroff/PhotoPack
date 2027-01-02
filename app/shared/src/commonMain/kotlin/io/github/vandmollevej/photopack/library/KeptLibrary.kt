package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.MonthHash
import io.github.vandmollevej.photopack.net.asText
import io.github.vandmollevej.photopack.net.parsePhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One month of the list as it is kept: its photos as the server wrote them, and as the app shows them. */
class KeptMonth(val month: String, val hash: String, val raw: List<JsonElement>, val photos: List<Photo> = raw.mapNotNull(::parsePhoto))

/**
 * The list of photos, kept on the phone month by month, so that it is shown at once and only the months that have changed
 * are read again. [owner] names the server and the account: what one has seen is never shown to another.
 */
class KeptLibrary(private val files: FileStore, private val owner: String) {
    /** The months, newest first, or null when nothing whole is kept for this account. */
    suspend fun read(): List<KeptMonth>? = withContext(Dispatchers.Default) {
        val index = text(INDEX)?.split('\n') ?: return@withContext null
        if (index.firstOrNull() != owner) return@withContext null
        index.drop(1).filter { it.isNotEmpty() }.map { line ->
            val month = line.substringBefore(' ')
            val items = text(name(month))?.let { runCatching { Json.parseToJsonElement(it) as JsonArray }.getOrNull() }
                ?: return@withContext null
            KeptMonth(month, line.substringAfter(' '), items)
        }
    }

    /** Keeps [months]; of those in [unchanged] the file is there already. */
    suspend fun write(months: List<KeptMonth>, unchanged: Set<String> = emptySet()) = withContext(Dispatchers.Default) {
        // Without the index nothing counts as kept, should the app be closed half way.
        files.delete(INDEX)
        val wanted = months.map { name(it.month) }.toSet()
        files.list().map { it.first }.filter { it.startsWith(PREFIX) && it !in wanted }.forEach(files::delete)
        for (month in months) {
            if (month.month !in unchanged && !files.write(name(month.month), JsonArray(month.raw).toString().encodeToByteArray())) return@withContext
        }
        files.write(INDEX, (listOf(owner) + months.map { "${it.month} ${it.hash}" }).joinToString("\n").encodeToByteArray())
        Unit
    }

    fun clear() {
        files.list().map { it.first }.filter { it.startsWith(PREFIX) }.forEach(files::delete)
    }

    private fun text(name: String) = files.read(name)?.decodeToString()

    private fun name(month: String) = "$PREFIX$month.json"

    companion object {
        private const val PREFIX = "library-"
        private const val INDEX = "library-index"

        /** The raw items of a whole list, by the months that the server named. */
        fun group(months: List<MonthHash>, items: List<JsonElement>): List<KeptMonth> {
            val byMonth = items.groupBy { (it as? JsonObject)?.get("taken_at").asText().orEmpty().take(7) }
            return months.map { KeptMonth(it.month, it.hash, byMonth[it.month].orEmpty()) }
        }

        /** The moment a month begins, and the one the next begins, as the server takes them. */
        fun span(month: String): Pair<String, String> {
            val year = month.take(4).toInt()
            val number = month.substring(5, 7).toInt()
            val next = if (number == 12) "${year + 1}-01" else "$year-${(number + 1).toString().padStart(2, '0')}"
            return "$month-01T00:00:00Z" to "$next-01T00:00:00Z"
        }
    }
}
