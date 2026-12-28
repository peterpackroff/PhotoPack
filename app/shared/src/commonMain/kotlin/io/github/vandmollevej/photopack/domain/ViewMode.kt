package io.github.vandmollevej.photopack.domain

/**
 * How the photo overview shows the photos. An icon at the top steps through them (requirement R71):
 * filled (squares one after the other with no gaps, the view the app opens with), squares (in one section per
 * day, and the only view with dates), actual size (the original format), adapted (landscape photos turned upright
 * so they can be shown alike), and detail.
 */
enum class ViewMode {
    Filled,
    Squares,
    ActualSize,
    Adapted,
    Detail;

    /** Whether the photos stand in one section per day. In the other views they follow each other. */
    val byDay: Boolean get() = this == Squares

    /** Whether the photos are cut square. */
    val square: Boolean get() = this == Filled || this == Squares

    /** The next view, starting over after the last one. */
    fun next(): ViewMode = entries[(ordinal + 1) % entries.size]
}
