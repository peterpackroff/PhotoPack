package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import io.github.vandmollevej.photopack.domain.ViewMode
import kotlinx.serialization.json.JsonArray

/**
 * What the user has chosen for the upload from the phone. The defaults are the owner's: nothing is removed from the phone,
 * files keep their names, mobile data may be used, and the video of a Live Photo is kept.
 */
data class SyncSettings(
    /** The attached folder that new photos go to. */
    val folderId: String = "",
    /** The folder below that one that new photos go to, such as "2026/Summer"; "" is the folder itself. */
    val folderPath: String = "",
    /** Photos are uploaded on Wi-Fi, and over mobile data. With neither they are never uploaded by themselves. */
    val photosWifi: Boolean = true,
    val photosMobile: Boolean = true,
    /** The same for videos. */
    val videosWifi: Boolean = true,
    val videosMobile: Boolean = true,
    /** Only photos that came after the upload was set up; false sends the ones that were there already too. */
    val onlyNew: Boolean = false,
    /** A photo deleted on the phone outside PhotoPack is deleted on the server too, without asking. */
    val deleteOnServer: Boolean = false,
    val dateInName: Boolean = false,
    val keepLive: Boolean = true,
    /** How a name with the date looks, with [dateInName]. */
    val nameFormat: NameFormat = NameFormat.DateFirst,
    /** With [dateInName]: how the date itself is written. */
    val dateStyle: DateStyle = DateStyle.Comma,
    /** HEIC photos are uploaded as JPG, with their date and place kept. */
    val convertHeic: Boolean = false,
    /** With [dateInName]: the photos that are on the server already get such a name too. */
    val renameUploaded: Boolean = false,
    /** What happens when the name of a photo is taken on the server by another file. */
    val onConflict: ConflictPolicy = ConflictPolicy.Ask,
    /** Uploaded photos are removed from the phone as soon as the server has them. */
    val remove: Boolean = false,
    /** With [remove] or [useLimits]: only new photos. */
    val removeOnlyNew: Boolean = false,
    /** Limits for what stays on the phone; 0 is no limit. A photo goes when one of them is passed. */
    val maxDays: Int = 0,
    val maxCount: Int = 0,
    val maxGigabytes: Int = 0,
    /** Uploaded photos past a limit are removed from the phone, also without [remove]. */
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
    /** [screenshotText] stands first in the names of screenshots. */
    val screenshotPrefix: Boolean = false,
    val screenshotText: String = SCREENSHOT_PREFIX,
    /** The texts that have stood there before, so that a new one takes their place and there are never two. */
    val usedTexts: List<String> = emptyList(),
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
    /** What the gallery opens with: how the photos are shown, and how many stand in a row. */
    val galleryMode: ViewMode = ViewMode.Filled,
    val galleryColumns: Int = 3,
    /** What stands above an opened photo about where it was taken. */
    val placeShown: PlaceShown = PlaceShown.Town,
    /** How every map with streets is drawn. */
    val mapStyle: MapStyle = MapStyle.Simple,
    /** On the map of a photo the photos near it lie in a strip at the bottom; without this in squares under the map. */
    val mapStrip: Boolean = false,
) {
    /** Whether any photo or video is uploaded by itself. */
    val uploads: Boolean get() = sends(video = false) || sends(video = true)

    /** Whether anything may go over mobile data. */
    val usesMobile: Boolean get() = photosMobile || videosMobile

    /** Whether photos, or with [video] the videos, are uploaded by themselves at all. */
    fun sends(video: Boolean): Boolean = if (video) videosWifi || videosMobile else photosWifi || photosMobile

    /** Whether they may be sent now, on Wi-Fi or not. */
    fun maySend(video: Boolean, onWifi: Boolean): Boolean = when {
        video -> if (onWifi) videosWifi else videosMobile
        else -> if (onWifi) photosWifi else photosMobile
    }

    /** Nothing is uploaded until the user chooses it. */
    fun withoutUpload(): SyncSettings = copy(photosWifi = false, photosMobile = false, videosWifi = false, videosMobile = false)

    val hasLimit: Boolean get() = maxDays > 0 || maxCount > 0 || maxVideos > 0 || maxGigabytes > 0

    /** The folder that screenshots go to, below the chosen one, or "" for none. */
    val screenshotAlbum: String
        get() = if (!screenshotsApart) {
            ""
        } else {
            safe(screenshotFolder).trim().take(100).trim().ifEmpty { SCREENSHOTS }
                .let { if (folderPath.isEmpty()) it else "$folderPath/$it" }
        }

    /** What stands first in the names of screenshots, such as "Screenshot - ", or "" for nothing. */
    val screenshotStart: String
        get() = if (screenshotPrefix) safe(screenshotText).trimStart().take(100).takeIf { it.isNotBlank() }.orEmpty() else ""

    /** These settings when [text] was the one in use until now. */
    fun afterText(text: String): SyncSettings {
        val used = safe(text).trimStart().take(100)
        return if (used.isBlank() || used == SCREENSHOT_PREFIX || used in usedTexts) this else copy(usedTexts = (usedTexts + used).takeLast(20))
    }

    fun save(store: SecureStore) {
        val json = buildJsonObject {
            put("folder", folderId)
            put("folderPath", folderPath)
            put("photosWifi", photosWifi)
            put("photosMobile", photosMobile)
            put("videosWifi", videosWifi)
            put("videosMobile", videosMobile)
            put("onlyNew", onlyNew)
            put("deleteOnServer", deleteOnServer)
            put("dateInName", dateInName)
            put("keepLive", keepLive)
            put("nameFormat", nameFormat.name)
            put("dateStyle", dateStyle.name)
            put("convertHeic", convertHeic)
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
            put("screenshotText", screenshotText)
            put("usedTexts", JsonArray(usedTexts.map { JsonPrimitive(it) }))
            put("renameScreenshots", renameScreenshots)
            put("faceEvery", faceEvery)
            put("setupSeen", setupSeen)
            put("setupStep", setupStep)
            put("stripCropped", stripCropped)
            put("galleryMode", galleryMode.name)
            put("galleryColumns", galleryColumns)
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

        /** The numbers of photos in a row that can be chosen. */
        val COLUMNS = listOf(1, 3, 5, 7)

        /** [name] without what a file or a folder on the server may not have in its name. */
        internal fun safe(name: String): String =
            name.map { if (it in "/\\:*?\"<>|" || it.code < 32) '_' else it }.joinToString("").trimStart('.', '@', '#')

        fun load(store: SecureStore): SyncSettings {
            val o = try {
                store.read(KEY)?.let { Json.parseToJsonElement(it) as? JsonObject }
            } catch (e: IllegalArgumentException) {
                null
            } ?: return SyncSettings()
            val d = SyncSettings()
            fun flag(name: String, fallback: Boolean) = (o[name] as? JsonPrimitive)?.booleanOrNull ?: fallback
            fun number(name: String) = (o[name] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            // Until 2026-12-30 there was one choice for the upload, one for mobile data and two for the videos, and a limit
            // only counted when the removal was on. What was chosen then goes on as it did.
            val before = "photosWifi" !in o
            val on = flag("enabled", true)
            val mobile = on && flag("mobileData", true)
            val videos = flag("videos", true)
            val limited = flag("useLimits", number("maxDays") + number("maxCount") + number("maxGigabytes") > 0)
            val hasLimit = number("maxDays") + number("maxCount") + number("maxGigabytes") + number("maxVideos") > 0
            val removes = flag("remove", d.remove)
            return SyncSettings(
                folderId = (o["folder"] as? JsonPrimitive)?.content.orEmpty(),
                folderPath = (o["folderPath"] as? JsonPrimitive)?.content.orEmpty(),
                photosWifi = if (before) on else flag("photosWifi", d.photosWifi),
                photosMobile = if (before) mobile else flag("photosMobile", d.photosMobile),
                videosWifi = if (before) on && videos else flag("videosWifi", d.videosWifi),
                videosMobile = if (before) mobile && videos && !flag("videosOnlyWifi", false) else flag("videosMobile", d.videosMobile),
                onlyNew = flag("onlyNew", d.onlyNew),
                deleteOnServer = flag("deleteOnServer", d.deleteOnServer),
                dateInName = flag("dateInName", d.dateInName),
                keepLive = flag("keepLive", d.keepLive),
                nameFormat = NameFormat.entries.firstOrNull { it.name == (o["nameFormat"] as? JsonPrimitive)?.content } ?: d.nameFormat,
                // Names with the date had the form 2026-12-27 before there was a choice: they go on like that.
                dateStyle = DateStyle.entries.firstOrNull { it.name == (o["dateStyle"] as? JsonPrimitive)?.content }
                    ?: if (flag("dateInName", false)) DateStyle.Iso else d.dateStyle,
                convertHeic = flag("convertHeic", d.convertHeic),
                renameUploaded = flag("renameUploaded", d.renameUploaded),
                onConflict = ConflictPolicy.entries.firstOrNull { it.name == (o["onConflict"] as? JsonPrimitive)?.content } ?: d.onConflict,
                remove = if (before) removes && !(limited && hasLimit) else removes,
                removeOnlyNew = flag("removeOnlyNew", d.removeOnlyNew),
                maxDays = number("maxDays"),
                maxCount = number("maxCount"),
                maxGigabytes = number("maxGigabytes"),
                maxVideos = number("maxVideos"),
                deleteFromServer = flag("deleteFromServer", true),
                warnOnDelete = flag("warnOnDelete", true),
                useLimits = if (before) removes && limited && hasLimit else limited,
                // Somebody who set the upload up before this choice was there has not been asked: nothing moves.
                screenshotsApart = flag("screenshotsApart", !flag("setupSeen", false)),
                screenshotFolder = (o["screenshotFolder"] as? JsonPrimitive)?.content ?: d.screenshotFolder,
                moveScreenshots = flag("moveScreenshots", d.moveScreenshots),
                screenshotPrefix = flag("screenshotPrefix", d.screenshotPrefix),
                screenshotText = (o["screenshotText"] as? JsonPrimitive)?.content ?: d.screenshotText,
                usedTexts = (o["usedTexts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                renameScreenshots = flag("renameScreenshots", d.renameScreenshots),
                // As with the folder for screenshots: nothing changes for somebody who was never asked.
                faceEvery = flag("faceEvery", !flag("setupSeen", false)),
                setupSeen = flag("setupSeen", d.setupSeen),
                setupStep = number("setupStep"),
                stripCropped = flag("stripCropped", d.stripCropped),
                galleryMode = ViewMode.entries.firstOrNull { it.name == (o["galleryMode"] as? JsonPrimitive)?.content } ?: d.galleryMode,
                galleryColumns = number("galleryColumns").takeIf { it in COLUMNS } ?: d.galleryColumns,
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
    fun apply(stamp: String, name: String, style: DateStyle = DateStyle.Iso): String {
        val date = style.apply(stamp)
        return when (this) {
            DateFirst -> "$date $name"
            DateTimeFirst -> "$date${stamp.drop(10).take(6)} $name"
            DateLast -> {
                val dot = name.lastIndexOf('.')
                if (dot <= 0) "$name $date" else "${name.take(dot)} $date${name.drop(dot)}"
            }
        }
    }
}

/** The date in a name: 2026,12,27, 2026-12-27, the Danish 27-12-2026 or the American 12-27-2026. */
enum class DateStyle {
    Comma, Iso, Danish, American;

    /** [stamp] begins with the date as 2026-12-27. */
    fun apply(stamp: String): String {
        val year = stamp.take(4)
        val month = stamp.drop(5).take(2)
        val day = stamp.drop(8).take(2)
        return when (this) {
            Comma -> "$year,$month,$day"
            Iso -> "$year-$month-$day"
            Danish -> "$day-$month-$year"
            American -> "$month-$day-$year"
        }
    }
}

/**
 * What happens to a photo whose name another file on the server has. The same file twice is never a conflict: it is skipped
 * before any of these are looked at. [Auto] keeps both, and [Ignore] keeps the one on the server.
 */
enum class ConflictPolicy { Ask, Auto, KeepBoth, KeepNewest, KeepBest, Overwrite, Ignore }
