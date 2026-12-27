package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * What the user has chosen for the upload from the phone. The defaults are the owner's: nothing is removed from the phone,
 * files keep their names, mobile data may be used, and the video of a Live Photo is kept.
 */
data class SyncSettings(
    /** The attached folder that new photos go to. */
    val folderId: String = "",
    val enabled: Boolean = false,
    /** Only photos that came after the upload was set up; false sends the ones that were there already too. */
    val onlyNew: Boolean = false,
    /** Deleting a photo on the phone asks about the server: only for new photos when this is true. */
    val deleteOnlyNew: Boolean = false,
    val mobileData: Boolean = true,
    val dateInName: Boolean = false,
    val keepLive: Boolean = true,
    /** Uploaded photos are removed from the phone. */
    val remove: Boolean = false,
    /** With [remove]: only new photos. */
    val removeOnlyNew: Boolean = false,
    /** Limits for what stays on the phone; 0 is no limit. A photo goes when one of them is passed. */
    val maxDays: Int = 0,
    val maxCount: Int = 0,
    val maxGigabytes: Int = 0,
    /** The setup is done, or was put off with "Set up later". */
    val setupSeen: Boolean = false,
    /** The step the setup was left at, so that it goes on from there. */
    val setupStep: Int = 0,
) {
    val hasLimit: Boolean get() = maxDays > 0 || maxCount > 0 || maxGigabytes > 0

    fun save(store: SecureStore) {
        val json = buildJsonObject {
            put("folder", folderId)
            put("enabled", enabled)
            put("onlyNew", onlyNew)
            put("deleteOnlyNew", deleteOnlyNew)
            put("mobileData", mobileData)
            put("dateInName", dateInName)
            put("keepLive", keepLive)
            put("remove", remove)
            put("removeOnlyNew", removeOnlyNew)
            put("maxDays", maxDays)
            put("maxCount", maxCount)
            put("maxGigabytes", maxGigabytes)
            put("setupSeen", setupSeen)
            put("setupStep", setupStep)
        }
        store.write(KEY, json.toString())
    }

    companion object {
        private const val KEY = "settings.sync"

        fun load(store: SecureStore): SyncSettings {
            val o = try {
                store.read(KEY)?.let { Json.parseToJsonElement(it) as? JsonObject }
            } catch (e: IllegalArgumentException) {
                null
            } ?: return SyncSettings()
            val d = SyncSettings()
            fun flag(name: String, fallback: Boolean) = (o[name] as? JsonPrimitive)?.booleanOrNull ?: fallback
            fun number(name: String) = (o[name] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            return SyncSettings(
                folderId = (o["folder"] as? JsonPrimitive)?.content.orEmpty(),
                enabled = flag("enabled", d.enabled),
                onlyNew = flag("onlyNew", d.onlyNew),
                deleteOnlyNew = flag("deleteOnlyNew", d.deleteOnlyNew),
                mobileData = flag("mobileData", d.mobileData),
                dateInName = flag("dateInName", d.dateInName),
                keepLive = flag("keepLive", d.keepLive),
                remove = flag("remove", d.remove),
                removeOnlyNew = flag("removeOnlyNew", d.removeOnlyNew),
                maxDays = number("maxDays"),
                maxCount = number("maxCount"),
                maxGigabytes = number("maxGigabytes"),
                setupSeen = flag("setupSeen", d.setupSeen),
                setupStep = number("setupStep"),
            )
        }
    }
}
