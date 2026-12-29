package io.github.vandmollevej.photopack.domain

/**
 * How the photo overview shows the photos. An icon at the top steps through them (requirement R71), in this order:
 * filled (squares one after the other with no gaps, the view the app opens with), adapted (all portrait; landscape
 * photos turned upright), actual size (the original format), squares (in one section per day, and the only view with
 * dates), and detail (a list with name, date and place).
 */
enum class ViewMode {
    Filled,
    Adapted,
    ActualSize,
    Squares,
    Detail;

    /** Whether the photos stand in one section per day. In the other views they follow each other. */
    val byDay: Boolean get() = this == Squares

    /** Whether the photos are cut square. */
    val square: Boolean get() = this == Filled || this == Squares

    /** The next view, starting over after the last one. */
    fun next(): ViewMode = entries[(ordinal + 1) % entries.size]
}
