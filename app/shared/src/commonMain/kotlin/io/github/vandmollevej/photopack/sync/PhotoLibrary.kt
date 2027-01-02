package io.github.vandmollevej.photopack.sync

/** A photo or video on the phone. */
data class LocalAsset(
    val id: String,
    /** The file name it has on the phone, such as IMG_0001.HEIC. */
    val name: String,
    val takenAtEpochMillis: Long,
    val size: Long,
    /** When it was taken, by the clock of the phone, as 2026-12-27_14.05.09: what a name with the date begins with. */
    val stamp: String,
    val isLive: Boolean = false,
    val isScreenshot: Boolean = false,
    val isVideo: Boolean = false,
    /** The size of the picture, or 0 when the phone does not say. */
    val width: Int = 0,
    val height: Int = 0,
)

/** A file of an asset, copied to the app so that it can be sent. [release] removes the copy. */
data class ExportedFile(val path: String, val size: Long, val extension: String)

/** How much of the photos of the phone the app may see. */
enum class PhotoAccess { None, Limited, Full }

/**
 * The photos of the phone: PhotoKit on iPhone, MediaStore on Android. It is an interface so that the sync can be tested
 * without a phone. Nothing here may throw for a photo that has gone: it gives null or false.
 */
interface PhotoLibrary {
    fun access(): PhotoAccess

    /** True when the user has said no, as far as the phone can tell. */
    fun accessDenied(): Boolean = false

    /** Opens the page of the app in the settings of the phone, where the access is changed or taken back. */
    fun openSettings() {}

    /** Only iPhone has Live Photos with a video of their own. */
    val hasLivePhotos: Boolean get() = false

    /** Every photo and video that the app may see. */
    suspend fun assets(): List<LocalAsset>

    /** The still picture or video, or with [livePart] the video of a Live Photo, as the original file with all its metadata. */
    suspend fun export(id: String, livePart: Boolean = false): ExportedFile?

    fun release(file: ExportedFile)

    /** A JPG copy of an exported HEIC picture, with its date and place, or null when the phone cannot make one. */
    suspend fun toJpeg(file: ExportedFile): ExportedFile? = null

    /** Where the photo was taken (latitude, longitude), or null. */
    suspend fun location(id: String): Pair<Double, Double>?

    /** A small picture of the asset for comparing, as an encoded image, or null. */
    suspend fun thumbnail(id: String): ByteArray?

    /**
     * Asks the phone to delete the photos. The phone may ask the user first. True when all are deleted; false when the user
     * or the phone said no, where some may be deleted all the same; null when nobody knows, as the question of the phone may
     * still be open or its answer was lost.
     */
    suspend fun delete(ids: List<String>): Boolean?

    /** True when the phone is on Wi-Fi or a cable, false on mobile data. */
    fun onWifi(): Boolean

    /** Where PhotoPack's own camera keeps what it takes until the server has it, or null. */
    fun cameraFolder(): String? = null

    /** The time by the clock of the phone, in the form of [LocalAsset.stamp]. */
    fun stampOf(millis: Long): String = ""

    /**
     * Turns the sync that runs while the app is closed on or off. It runs by the hour, and also as soon as the phone comes on
     * Wi-Fi where the phone can tell the app so (Android). With [mobileData] something may be sent without Wi-Fi.
     */
    fun schedule(enabled: Boolean, mobileData: Boolean)

    /** True when the phone lets the app delete without asking each time (Android's media management). */
    fun canDeleteWithoutAsking(): Boolean = false

    /** Android: the user has let the app delete without asking. */
    fun mayDeleteWithoutAsking(): Boolean = false

    /** Android: opens the page of the phone where the user lets the app delete without asking. */
    fun askToDeleteWithoutAsking() {}
}
