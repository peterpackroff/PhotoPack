package io.github.vandmollevej.photopack.domain

/**
 * An album: a folder below one of the attached folders (requirement R68). [path] is where it is in that folder, [name] the
 * last part of it, and [covers] the ids of its newest four photos. [writable] says that the user may put photos in it.
 */
data class Album(
    val folderId: String,
    val path: String,
    val name: String,
    val count: Int = 0,
    val covers: List<String> = emptyList(),
    val writable: Boolean = false,
    /** When the album was made, as RFC 3339 in UTC, so the text sorts by time. */
    val created: String = "",
    /** "2026-12-25" when all its photos were taken on that day, else empty. */
    val day: String = "",
) {
    val key: String get() = "$folderId/$path"

    /**
     * What the app calls it: the folder of a month, such as "04" in "2026", goes by the month's name. Another folder named
     * only by a number goes by its day when it has just one.
     */
    val title: String get() = month?.let { MonthNames[it - 1] } ?: if (day.isNotEmpty() && name.all { it.isDigit() }) day else name

    /** The month of a folder "01" to "12" that lies in a year or right in the attached folder, else null. */
    private val month: Int?
        get() {
            if (name.length != 2 || !name.all { it.isDigit() }) return null
            val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
            if (parent.isNotEmpty() && !(parent.length == 4 && parent.all { it.isDigit() })) return null
            return name.toInt().takeIf { it in 1..12 }
        }

    /** Where it is, with [title] as its last part. */
    val titlePath: String get() = if ('/' in path) "${path.substringBeforeLast('/')}/$title" else title

    /** Months keep the order of the year, not of their names. */
    val sortName: String get() = if (month != null) name else title.lowercase()
}

/** In the language of the app, see AppLanguage.use. */
var MonthNames = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

enum class AlbumSort {
    Name, Date, NameReversed, DateReversed;

    val byName: Boolean get() = this == Name || this == NameReversed
    val reversed: Boolean get() = this == NameReversed || this == DateReversed

    /** A tap on the line of the chosen order turns it round; a tap on the other one takes that one. */
    fun tapped(name: Boolean): AlbumSort = when {
        name != byName -> if (name) Name else Date
        name -> if (reversed) Name else NameReversed
        else -> if (reversed) Date else DateReversed
    }
}

/** By name from A, or by when they were made with the newest first. */
fun List<Album>.sortedFor(sort: AlbumSort): List<Album> = when (sort) {
    AlbumSort.Name -> sortedBy { it.sortName }
    AlbumSort.Date -> sortedByDescending { it.created }
    AlbumSort.NameReversed -> sortedBy { it.sortName }.asReversed()
    AlbumSort.DateReversed -> sortedByDescending { it.created }.asReversed()
}

/** The albums that are not inside another album of the list. */
fun List<Album>.topLevel(): List<Album> {
    val keys = mapTo(HashSet()) { it.key }
    return filter { '/' !in it.path || "${it.folderId}/${it.path.substringBeforeLast('/')}" !in keys }
}

/** The albums directly inside the album at [path]. */
fun List<Album>.inside(folderId: String, path: String): List<Album> =
    filter { it.folderId == folderId && it.path.substringBeforeLast('/', "") == path }
