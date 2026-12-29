package io.github.vandmollevej.photopack.domain

import kotlin.math.floor

/** The most functions, and the most albums, the left column holds; the burger button and the plus not counted. */
const val MAX_TOOLS = 5
const val MAX_ALBUMS = 5

/** What can be a button in the left column. */
enum class FooterTool(val route: Route?) {
    Photos(null),
    Albums(null),
    Shared(null),
    Sharing(Route.Sharing),
    SharedItems(Route.SharedItems),
    Geotags(Route.Geotags),
    People(Route.People),
    FaceTraining(Route.FaceTraining),
}

/** What a shortcut that is not an album leads to. */
enum class FoundKind { Person, Place, Tag }

/** One button of the left column: a function of the app, an album, or something that was found. */
sealed interface FooterItem {
    val key: String

    data class Tool(val tool: FooterTool) : FooterItem {
        override val key: String get() = "tool:${tool.name}"
    }

    /** [cover] is the id of the first photo of the album, shown in the album icon. */
    data class Pinned(val folderId: String, val path: String, val name: String, val cover: String?) : FooterItem {
        override val key: String get() = "album:$folderId/$path"

        /** A month goes by its name, also when it was pinned as "01" or in another language. */
        val title: String get() = monthOf(path)?.let { MonthNames[it - 1] } ?: name
    }

    /**
     * A person, a place or a tag that was found. It stands among the albums. [id] is the person, the country or the tag;
     * [extra] is the face of the person, or the place in the country.
     */
    data class Found(val kind: FoundKind, val id: String, val name: String, val extra: String = "") : FooterItem {
        override val key: String get() = "found:${kind.name}:$id" + if (kind == FoundKind.Place) ":$extra" else ""
    }
}

/** Where a dragged button would land among the buttons of its own kind. */
sealed interface Spot {
    /** Between two buttons (or before the first, or after the last): the others make room. */
    data class Between(val index: Int) : Spot

    /** On top of a button: it takes that button's place. */
    data class Onto(val index: Int) : Spot
}

/**
 * The buttons of the left column, from top to bottom: the functions, and always below them the albums. An album never takes
 * the place of a function. There is always at least one function, and no button twice.
 */
data class Footer(val items: List<FooterItem> = Default) {
    val tools: List<FooterItem.Tool> get() = items.filterIsInstance<FooterItem.Tool>()
    /** Everything below the functions: the albums, and the people, places and tags. */
    val albums: List<FooterItem> get() = items.filter { it !is FooterItem.Tool }

    /** The buttons of the same kind as [item]: the functions, or the albums. */
    fun group(item: FooterItem): List<FooterItem> = if (item is FooterItem.Tool) tools else albums

    private fun most(item: FooterItem): Int = if (item is FooterItem.Tool) MAX_TOOLS else MAX_ALBUMS

    private fun with(item: FooterItem, group: List<FooterItem>): Footer =
        Footer(if (item is FooterItem.Tool) group + albums else tools + group)

    /**
     * Where [item] would land with the finger at [row], counted in places from the top of the first button of its kind.
     * The middle half of a button means on top of it, the rest means between.
     */
    fun spot(item: FooterItem, row: Float): Spot {
        val group = group(item)
        val own = group.indexOfFirst { it.key == item.key }
        val at = floor(row).toInt()
        // A full group has no room between its buttons for one more.
        if (own < 0 && group.size >= most(item)) return Spot.Onto(at.coerceIn(0, group.lastIndex))
        if (at < 0) return Spot.Between(0)
        if (at >= group.size) return Spot.Between(group.size)
        if (at == own) return Spot.Between(own)
        val part = row - at
        return when {
            part in 0.25f..0.75f -> Spot.Onto(at)
            part < 0.5f -> Spot.Between(at)
            else -> Spot.Between(at + 1)
        }
    }

    /** [item] is let go at [spot]. A button that is in the column already moves there. */
    fun drop(item: FooterItem, spot: Spot): Footer {
        val list = group(item).toMutableList()
        val own = list.indexOfFirst { it.key == item.key }
        when (spot) {
            is Spot.Onto -> {
                val target = list.getOrNull(spot.index) ?: return this
                if (target.key == item.key) return this
                list[spot.index] = item
                if (own >= 0) list.removeAt(own)
            }
            is Spot.Between -> {
                var index = spot.index.coerceIn(0, list.size)
                if (own >= 0) {
                    list.removeAt(own)
                    if (index > own) index--
                } else if (list.size >= most(item)) {
                    return drop(item, Spot.Onto(index.coerceAtMost(list.lastIndex)))
                }
                list.add(index, item)
            }
        }
        return with(item, list)
    }

    /** A tap on a button that is not in the column: it takes the first free place of its kind, if there is one. */
    fun add(item: FooterItem): Footer =
        if (items.any { it.key == item.key } || group(item).size >= most(item)) this else with(item, group(item) + item)

    /** The last function stays, so that there is always a way back. */
    fun canRemove(key: String): Boolean = tools.size > 1 || tools.none { it.key == key }

    fun remove(key: String): Footer = if (canRemove(key)) Footer(items.filterNot { it.key == key }) else this

    /** As one text, for keeping it on the phone. */
    fun encode(): String = items.joinToString("\n") { item ->
        when (item) {
            is FooterItem.Tool -> item.key
            is FooterItem.Pinned -> listOf("album", item.folderId, item.path, item.name, item.cover.orEmpty()).joinToString("\t")
            is FooterItem.Found -> listOf("found", item.kind.name, item.id, item.name, item.extra).joinToString("\t")
        }
    }

    companion object {
        val Default: List<FooterItem> = listOf(FooterTool.Photos, FooterTool.Albums, FooterTool.Shared).map { FooterItem.Tool(it) }

        /** What [encode] made. A line that cannot be read is left out; with no function left the default ones come back. */
        fun decode(text: String?): Footer {
            val items = text.orEmpty().split('\n').mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size == 5 && parts[0] == "album") {
                    FooterItem.Pinned(parts[1], parts[2], parts[3], parts[4].takeIf { it.isNotEmpty() })
                } else if (parts.size == 5 && parts[0] == "found") {
                    FoundKind.entries.firstOrNull { it.name == parts[1] }?.let { FooterItem.Found(it, parts[2], parts[3], parts[4]) }
                } else {
                    FooterTool.entries.firstOrNull { "tool:${it.name}" == line }?.let { FooterItem.Tool(it) }
                }
            }.distinctBy { it.key }
            val read = Footer(items)
            val tools: List<FooterItem> = read.tools.take(MAX_TOOLS).ifEmpty { Default }
            return Footer(tools + read.albums.take(MAX_ALBUMS))
        }
    }
}
