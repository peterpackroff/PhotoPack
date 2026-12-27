package io.github.vandmollevej.photopack.domain

/** The most buttons the left column holds, the burger button and the plus not counted (the owner's answer, requirement R46). */
const val MAX_FOOTER_ITEMS = 5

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

/** One button of the left column: a function of the app, or an album. */
sealed interface FooterItem {
    val key: String

    data class Tool(val tool: FooterTool) : FooterItem {
        override val key: String get() = "tool:${tool.name}"
    }

    /** [cover] is the id of the first photo of the album, shown in the album icon. */
    data class Pinned(val folderId: String, val path: String, val name: String, val cover: String?) : FooterItem {
        override val key: String get() = "album:$folderId/$path"
    }
}

/** The buttons of the left column, from top to bottom. The column is never empty and holds no button twice. */
data class Footer(val items: List<FooterItem> = Default) {
    /**
     * [item] is dropped at place [index] of the column. A button that is there already moves there. A full column makes
     * room by giving up the button that was at that place.
     */
    fun drop(item: FooterItem, index: Int): Footer {
        val at = items.indexOfFirst { it.key == item.key }
        val list = items.toMutableList()
        if (at >= 0) {
            list.removeAt(at)
            list.add(index.coerceIn(0, list.size), item)
        } else if (list.size >= MAX_FOOTER_ITEMS) {
            list[index.coerceIn(0, list.lastIndex)] = item
        } else {
            list.add(index.coerceIn(0, list.size), item)
        }
        return Footer(list)
    }

    /** Takes a button away. The last one stays, so that there is always a way back. */
    fun remove(key: String): Footer = if (items.size <= 1) this else Footer(items.filterNot { it.key == key })

    /** As one text, for keeping it on the phone. */
    fun encode(): String = items.joinToString("\n") { item ->
        when (item) {
            is FooterItem.Tool -> item.key
            is FooterItem.Pinned -> listOf("album", item.folderId, item.path, item.name, item.cover.orEmpty()).joinToString("\t")
        }
    }

    companion object {
        val Default: List<FooterItem> = listOf(FooterTool.Photos, FooterTool.Albums, FooterTool.Shared).map { FooterItem.Tool(it) }

        /** What [encode] made. A line that cannot be read is left out; with nothing left the column is the default one. */
        fun decode(text: String?): Footer {
            val items = text.orEmpty().split('\n').mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size == 5 && parts[0] == "album") {
                    FooterItem.Pinned(parts[1], parts[2], parts[3], parts[4].takeIf { it.isNotEmpty() })
                } else {
                    FooterTool.entries.firstOrNull { "tool:${it.name}" == line }?.let { FooterItem.Tool(it) }
                }
            }.distinctBy { it.key }.take(MAX_FOOTER_ITEMS)
            return if (items.isEmpty()) Footer() else Footer(items)
        }
    }
}
