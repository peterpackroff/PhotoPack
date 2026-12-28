package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.library.FileStore
import io.github.vandmollevej.photopack.library.FolderFileStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What happened to one photo of the phone. */
data class LedgerEntry(
    /** The photo on the server, or "" when it was skipped or the server has not listed it yet. */
    val photoId: String,
    /** The user chose "Skip" for a photo whose name was taken. */
    val skipped: Boolean = false,
    /** It is gone from the phone and the user chose to keep it on the server, or the app removed it after the upload. */
    val gone: Boolean = false,
    /** A screenshot that is in the folder for screenshots, or that the move there is done with. */
    val apart: Boolean = false,
    /** The form of the name with the date that it has on the server, or "". */
    val named: String = "",
) {
    /** The server has said that it holds this very file. */
    val confirmed: Boolean get() = !skipped
}

/**
 * Which photos of the phone are on the server. Only a photo in here with a [LedgerEntry.photoId] was confirmed by the
 * server (the same size and SHA-256), and only those may be removed from the phone (requirement R20).
 */
class Ledger(private val files: FileStore) {
    private val entries = LinkedHashMap<String, LedgerEntry>()

    /** The photos that were on the phone when the upload was set up: all others are "new". Null until then. */
    var old: Set<String>? = null

    init {
        val text = files.read(NAME)?.decodeToString()
        val o = try {
            text?.let { Json.parseToJsonElement(it) as? JsonObject }
        } catch (e: IllegalArgumentException) {
            null
        }
        (o?.get(OLD) as? JsonArray)?.let { list -> old = list.mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.content } }
        o?.forEach { (id, value) ->
            val e = value as? JsonObject ?: return@forEach
            entries[id] = LedgerEntry(
                photoId = (e["photo"] as? JsonPrimitive)?.content.orEmpty(),
                skipped = (e["skipped"] as? JsonPrimitive)?.booleanOrNull == true,
                gone = (e["gone"] as? JsonPrimitive)?.booleanOrNull == true,
                apart = (e["apart"] as? JsonPrimitive)?.booleanOrNull == true,
                named = (e["named"] as? JsonPrimitive)?.content.orEmpty(),
            )
        }
    }

    operator fun get(id: String): LedgerEntry? = entries[id]

    fun all(): Map<String, LedgerEntry> = entries

    operator fun set(id: String, entry: LedgerEntry) {
        entries[id] = entry
    }

    fun remove(id: String) {
        entries.remove(id)
    }

    fun clear() {
        entries.clear()
        old = null
        files.delete(NAME)
    }

    val uploaded: Int get() = entries.values.count { it.confirmed }

    fun save() {
        val json = buildJsonObject {
            old?.let { ids -> put(OLD, JsonArray(ids.map { JsonPrimitive(it) })) }
            entries.forEach { (id, e) ->
                put(
                    id,
                    buildJsonObject {
                        put("photo", e.photoId)
                        if (e.skipped) put("skipped", true)
                        if (e.gone) put("gone", true)
                        if (e.apart) put("apart", true)
                        if (e.named.isNotEmpty()) put("named", e.named)
                    },
                )
            }
        }
        files.write(NAME, json.toString().encodeToByteArray())
    }

    private companion object {
        const val NAME = "uploads.json"

        /** No photo of a phone has this id. */
        const val OLD = "#old"
    }
}

private val ledgers = HashMap<String, Ledger>()

/** The one [Ledger] of a folder: the app and the sync in the background must not write over each other. */
fun ledgerIn(folder: String): Ledger = ledgers.getOrPut(folder) { Ledger(FolderFileStore(folder)) }
