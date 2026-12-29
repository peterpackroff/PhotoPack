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

    private val month: Int? get() = monthOf(path)

    /** Where it is, with [title] as its last part. */
    val titlePath: String get() = if ('/' in path) "${path.substringBeforeLast('/')}/$title" else title

    /** Months keep the order of the year, not of their names. */
    val sortName: String get() = if (month != null) name else title.lowercase()
}

/** The month of a folder "01" to "12" that lies in a year or right in the attached folder, else null. */
fun monthOf(path: String): Int? {
    val name = path.substringAfterLast('/')
    if (name.length != 2 || !name.all { it.isDigit() }) return null
    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
    if (parent.isNotEmpty() && !(parent.length == 4 && parent.all { it.isDigit() })) return null
    return name.toInt().takeIf { it in 1..12 }
}

/** What a folder is called where only its path is known: the month's name, else the last part. */
fun folderTitle(path: String): String = monthOf(path)?.let { MonthNames[it - 1] } ?: path.substringAfterLast('/')

/** The path with [folderTitle] as its last part. */
fun folderTitlePath(path: String): String =
    if ('/' in path) "${path.substringBeforeLast('/')}/${folderTitle(path)}" else folderTitle(path)

/** In the language of the app, see AppLanguage.use. */
var MonthNames = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

enum class AlbumSort { Name, Date }

/** An order of albums: by name from A or newest first, or the other way round when [reversed]. */
data class AlbumOrder(val by: AlbumSort, val reversed: Boolean = false) {
    /** Up for A–Z and oldest first, down for Z–A and newest first. */
    val ascending: Boolean get() = (by == AlbumSort.Name) != reversed

    /** A tap on the chosen order turns it round; another one starts the usual way. */
    fun chose(next: AlbumSort) = if (next == by) copy(reversed = !reversed) else AlbumOrder(next)

    val stored: String get() = by.name + if (reversed) Reversed else ""

    companion object {
        private const val Reversed = " reversed"

        fun of(stored: String?) = AlbumOrder(
            AlbumSort.entries.firstOrNull { it.name == stored?.removeSuffix(Reversed) } ?: AlbumSort.Date,
            stored?.endsWith(Reversed) == true,
        )
    }
}

fun List<Album>.sortedFor(order: AlbumOrder): List<Album> {
    val usual = when (order.by) {
        AlbumSort.Name -> sortedBy { it.sortName }
        AlbumSort.Date -> sortedByDescending { it.created }
    }
    return if (order.reversed) usual.reversed() else usual
}

/** The albums that are not inside another album of the list. */
fun List<Album>.topLevel(): List<Album> {
    val keys = mapTo(HashSet()) { it.key }
    return filter { '/' !in it.path || "${it.folderId}/${it.path.substringBeforeLast('/')}" !in keys }
}

/** The albums directly inside the album at [path]. */
fun List<Album>.inside(folderId: String, path: String): List<Album> =
    filter { it.folderId == folderId && it.path.substringBeforeLast('/', "") == path }
