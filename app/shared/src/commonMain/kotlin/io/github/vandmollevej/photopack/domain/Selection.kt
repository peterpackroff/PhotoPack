package io.github.vandmollevej.photopack.domain

import kotlin.math.roundToInt

/** The photos the user has marked. Holding a finger on a photo starts a selection (requirement R43). */
data class Selection(val ids: Set<String> = emptySet()) {
    val isSelecting: Boolean get() = ids.isNotEmpty()

    fun toggle(id: String): Selection = copy(ids = if (id in ids) ids - id else ids + id)

    /**
     * Marks every photo from [fromIndex] to [toIndex] (both included, in either order) of the ordered list.
     * It is what dragging a finger across thumbnails does, also across dates and folders (requirement R34).
     */
    fun selectRange(ordered: List<String>, fromIndex: Int, toIndex: Int): Selection {
        if (ordered.isEmpty()) return this
        val low = minOf(fromIndex, toIndex).coerceIn(0, ordered.lastIndex)
        val high = maxOf(fromIndex, toIndex).coerceIn(0, ordered.lastIndex)
        return copy(ids = ids + ordered.subList(low, high + 1))
    }

    fun clear(): Selection = Selection()
}

/**
 * What is marked while a finger is dragged from the item at [from] to the item at [to] of the ordered list (requirement R34):
 * everything between them is marked, or unmarked when [add] is false. It is counted from [marked] as it was when the drag
 * began, so that dragging back gives up what the finger left again.
 */
fun <T> markedByDrag(marked: Set<T>, ordered: List<T>, from: Int, to: Int, add: Boolean): Set<T> {
    val range = ordered.subList(minOf(from, to), maxOf(from, to) + 1)
    return if (add) marked + range else marked - range.toSet()
}

/**
 * How fast a list scrolls under a dragging finger at [y], as a share of the full speed: nothing while the finger is farther
 * than [edge] from both ends of what is seen ([top] to [bottom]), and gently faster the closer to an end it comes. Below
 * zero is towards the top.
 */
fun dragScrollShare(y: Float, top: Float, bottom: Float, edge: Float): Float {
    val up = ((top + edge - y) / edge).coerceIn(0f, 1f)
    val down = ((y - (bottom - edge)) / edge).coerceIn(0f, 1f)
    return down * down - up * up
}

/** How many pictures stand side by side in a grid: to begin with, and at the most. */
const val StandardColumns = 3
const val MostColumns = 6

/** How many pictures stand side by side when two fingers that began at [from] of them are [spread] times as far apart. */
fun pinchedColumns(from: Int, spread: Float): Int =
    if (spread > 0f) (from / spread).roundToInt().coerceIn(1, maxOf(from, MostColumns)) else from
