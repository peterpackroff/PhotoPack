package io.github.vandmollevej.photopack.ui

/** How the answered faces lie at the bottom of Swipe faces: four in a row, at most seven rows. */
internal const val PileColumns = 4
internal const val PileRows = 7

/** A place in the pile: the row from the bottom, and the column from the side of the screen. */
internal data class PilePlace(val row: Int, val column: Int)

/**
 * The places in the order that they are filled: the faces pile up like balls against the side of the screen, so no
 * column is ever more than one higher than the next one (the owner, 2026-12-30).
 */
internal fun pile(rows: Int): List<PilePlace> =
    (0 until rows).flatMap { row -> (0 until PileColumns).map { PilePlace(row, it) } }
        .sortedWith(compareBy<PilePlace> { it.row + it.column }.thenByDescending { it.column })
