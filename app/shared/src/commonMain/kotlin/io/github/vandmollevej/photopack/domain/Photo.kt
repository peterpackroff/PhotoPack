package io.github.vandmollevej.photopack.domain

/** What kind of media an item is. A Live Photo is one item with a still image and a short video. */
enum class MediaKind { Photo, Live, Video }

/** One photo in the library as the app sees it. */
data class Photo(
    val id: String,
    val takenAtEpochMillis: Long,
    val kind: MediaKind = MediaKind.Photo,
    val width: Int = 0,
    val height: Int = 0,
    val isScreenshot: Boolean = false,
    /** The attached folder the photo is in. */
    val folderId: String = "",
    /** The degrees clockwise that the server turns the pictures of it, so that faces stand upright; 0 for none. */
    val turn: Int = 0,
    /** When PhotoPack first saw it. */
    val addedAtEpochMillis: Long = 0,
    val favorite: Boolean = false,
    /** Its date, place or tags have been changed in PhotoPack. */
    val edited: Boolean = false,
    /** This user's own: uploaded by them, or in their home folder. */
    val mine: Boolean = false,
    /** It lies in a folder below the attached folder. */
    val inAlbum: Boolean = false,
    val sharedWithMe: Boolean = false,
    /** In a share this user has made that still works. */
    val sharedByMe: Boolean = false,
    /** Where this user has shared it to: "group" or "group/folder" of a shared album. */
    val sharedIn: List<String> = emptyList(),
    /** The city or place where it was taken, when the server knows it. */
    val place: String? = null,
    /** Where on the earth it was taken, in degrees; both or neither. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Apple's HEIC format, which the server cannot read: a sharp picture of it is made on the phone. */
    val heic: Boolean = false,
    /** The name of the file. */
    val name: String = "",
)

/** Width divided by height of the picture as it was taken; 1 when the size is not known. */
fun Photo.aspect(): Float = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else 1f
