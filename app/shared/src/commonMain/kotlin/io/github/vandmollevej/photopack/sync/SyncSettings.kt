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
    /** The folder below that one that new photos go to, such as "2026/Summer"; "" is the folder itself. */
    val folderPath: String = "",
    val enabled: Boolean = true,
    /** Only photos that came after the upload was set up; false sends the ones that were there already too. */
    val onlyNew: Boolean = false,
    /** A photo deleted on the phone outside PhotoPack is deleted on the server too, without asking. */
    val deleteOnServer: Boolean = false,
    val mobileData: Boolean = true,
    val dateInName: Boolean = false,
    val keepLive: Boolean = true,
    val videos: Boolean = true,
    val videosOnlyWifi: Boolean = false,
    /** How a name with the date looks, with [dateInName]. */
    val nameFormat: NameFormat = NameFormat.DateFirst,
    /** With [dateInName]: the photos that are on the server already get such a name too. */
    val renameUploaded: Boolean = false,
    /** What happens when the name of a photo is taken on the server by another file. */
    val onConflict: ConflictPolicy = ConflictPolicy.Ask,
    /** Uploaded photos are removed from the phone. */
    val remove: Boolean = false,
    /** With [remove]: only new photos. */
    val removeOnlyNew: Boolean = false,
    /** Limits for what stays on the phone; 0 is no limit. A photo goes when one of them is passed. */
    val maxDays: Int = 0,
    val maxCount: Int = 0,
    val maxGigabytes: Int = 0,
    /** The limits count: without this every uploaded photo goes, when [remove] is on. */
    val useLimits: Boolean = false,
    /** A photo deleted in PhotoPack is deleted on the server too; without this only from the phone. */
    val deleteFromServer: Boolean = true,
    /** Says what that means before each delete in PhotoPack, until the user has had enough. */
    val warnOnDelete: Boolean = true,
    /** With [maxCount] for the pictures: the same for the videos. */
    val maxVideos: Int = 0,
    /** Screenshots go to a folder of their own below the chosen folder (requirement R60). */
    val screenshotsApart: Boolean = true,
    val screenshotFolder: String = SCREENSHOTS,
    /** With [screenshotsApart]: the screenshots that are on the server already are moved there too. */
    val moveScreenshots: Boolean = true,
    /** "Screenshot - " stands first in the names of screenshots. */
    val screenshotPrefix: Boolean = false,
    /** With [screenshotPrefix]: the screenshots that are on the server already get it too. */
    val renameScreenshots: Boolean = false,
    /** Face ID is asked for every time the app is opened; without this only the login is. */
    val faceEvery: Boolean = true,
    /** The setup is done, or was put off with "Set up later". */
    val setupSeen: Boolean = false,
    /** The step the setup was left at, so that it goes on from there. */
    val setupStep: Int = 0,
    /** The thumbnails under an opened photo are all alike and cut; without this each has the shape of its picture. */
    val stripCropped: Boolean = false,
    /** What stands above an opened photo about where it was taken. */
    val placeShown: PlaceShown = PlaceShown.Town,
    /** How every map with streets is drawn. */
    val mapStyle: MapStyle = MapStyle.Simple,
    /** On the map of a photo the photos near it lie in a strip at the bottom; without this in squares under the map. */
    val mapStrip: Boolean = false,
) {
    val hasLimit: Boolean get() = maxDays > 0 || maxCount > 0 || maxVideos > 0 || maxGigabytes > 0

    /** The folder that screenshots go to, below the chosen one, or "" for none. */
    val screenshotAlbum: String
        get() = if (!screenshotsApart) {
            ""
        } else {
            screenshotFolder.map { if (it in "/\\:*?\"<>|" || it.code < 32) '_' else it }.joinToString("")
                .trimStart('.', '@', '#').trim().take(100).trim().ifEmpty { SCREENSHOTS }
                .let { if (folderPath.isEmpty()) it else "$folderPath/$it" }
        }

    fun save(store: SecureStore) {
        val json = buildJsonObject {
            put("folder", folderId)
            put("folderPath", folderPath)
            put("enabled", enabled)
            put("onlyNew", onlyNew)
            put("deleteOnServer", deleteOnServer)
            put("mobileData", mobileData)
            put("dateInName", dateInName)
            put("keepLive", keepLive)
            put("videos", videos)
            put("videosOnlyWifi", videosOnlyWifi)
            put("nameFormat", nameFormat.name)
            put("renameUploaded", renameUploaded)
            put("onConflict", onConflict.name)
            put("remove", remove)
            put("removeOnlyNew", removeOnlyNew)
            put("maxDays", maxDays)
            put("maxCount", maxCount)
            put("maxGigabytes", maxGigabytes)
            put("maxVideos", maxVideos)
            put("useLimits", useLimits)
            put("deleteFromServer", deleteFromServer)
            put("warnOnDelete", warnOnDelete)
            put("screenshotsApart", screenshotsApart)
            put("screenshotFolder", screenshotFolder)
            put("moveScreenshots", moveScreenshots)
            put("screenshotPrefix", screenshotPrefix)
            put("renameScreenshots", renameScreenshots)
            put("faceEvery", faceEvery)
            put("setupSeen", setupSeen)
            put("setupStep", setupStep)
            put("stripCropped", stripCropped)
            put("placeShown", placeShown.name)
            put("mapStyle", mapStyle.name)
            put("mapStrip", mapStrip)
        }
        store.write(KEY, json.toString())
    }

    companion object {
        const val SCREENSHOTS = "Screenshots"
        const val SCREENSHOT_PREFIX = "Screenshot - "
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
                folderPath = (o["folderPath"] as? JsonPrimitive)?.content.orEmpty(),
                enabled = flag("enabled", d.enabled),
                onlyNew = flag("onlyNew", d.onlyNew),
                deleteOnServer = flag("deleteOnServer", d.deleteOnServer),
                mobileData = flag("mobileData", d.mobileData),
                dateInName = flag("dateInName", d.dateInName),
                keepLive = flag("keepLive", d.keepLive),
                videos = flag("videos", d.videos),
                videosOnlyWifi = flag("videosOnlyWifi", d.videosOnlyWifi),
                nameFormat = NameFormat.entries.firstOrNull { it.name == (o["nameFormat"] as? JsonPrimitive)?.content } ?: d.nameFormat,
                renameUploaded = flag("renameUploaded", d.renameUploaded),
                onConflict = ConflictPolicy.entries.firstOrNull { it.name == (o["onConflict"] as? JsonPrimitive)?.content } ?: d.onConflict,
                remove = flag("remove", d.remove),
                removeOnlyNew = flag("removeOnlyNew", d.removeOnlyNew),
                maxDays = number("maxDays"),
                maxCount = number("maxCount"),
                maxGigabytes = number("maxGigabytes"),
                maxVideos = number("maxVideos"),
                deleteFromServer = flag("deleteFromServer", true),
                warnOnDelete = flag("warnOnDelete", true),
                // Limits typed before there was a square for them count as before.
                useLimits = flag("useLimits", number("maxDays") + number("maxCount") + number("maxGigabytes") > 0),
                // Somebody who set the upload up before this choice was there has not been asked: nothing moves.
                screenshotsApart = flag("screenshotsApart", !flag("setupSeen", false)),
                screenshotFolder = (o["screenshotFolder"] as? JsonPrimitive)?.content ?: d.screenshotFolder,
                moveScreenshots = flag("moveScreenshots", d.moveScreenshots),
                screenshotPrefix = flag("screenshotPrefix", d.screenshotPrefix),
                renameScreenshots = flag("renameScreenshots", d.renameScreenshots),
                // As with the folder for screenshots: nothing changes for somebody who was never asked.
                faceEvery = flag("faceEvery", !flag("setupSeen", false)),
                setupSeen = flag("setupSeen", d.setupSeen),
                setupStep = number("setupStep"),
                stripCropped = flag("stripCropped", d.stripCropped),
                placeShown = PlaceShown.entries.firstOrNull { it.name == (o["placeShown"] as? JsonPrimitive)?.content } ?: d.placeShown,
                mapStyle = MapStyle.entries.firstOrNull { it.name == (o["mapStyle"] as? JsonPrimitive)?.content } ?: d.mapStyle,
                mapStrip = flag("mapStrip", d.mapStrip),
            )
        }
    }
}

/** The town a photo was taken in, its street and town, or the whole address. Only the town is known without asking for the address. */
enum class PlaceShown { Town, Street, Full }

/** Water and roads only; with the names of the streets and the houses; or with a line round every house too. */
enum class MapStyle { Simple, Streets, Houses }

/** A name with the date: the date before the name, the date and the time before it, or the date after it. */
enum class NameFormat {
    DateFirst, DateTimeFirst, DateLast;

    /** [stamp] is when the photo was taken, as 2026-12-27_14.05.09, and [name] the name on the phone. */
    fun apply(stamp: String, name: String): String = when (this) {
        DateFirst -> "${stamp.take(10)} $name"
        DateTimeFirst -> "${stamp.take(16)} $name"
        DateLast -> {
            val dot = name.lastIndexOf('.')
            if (dot <= 0) "$name ${stamp.take(10)}" else "${name.take(dot)} ${stamp.take(10)}${name.drop(dot)}"
        }
    }
}

enum class ConflictPolicy { Ask, KeepBoth, KeepNewest, Ignore }
