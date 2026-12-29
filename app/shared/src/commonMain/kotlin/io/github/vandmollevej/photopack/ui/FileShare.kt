package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** Puts files aside on the phone and opens the phone's own share dialog (AirDrop, messages, mail, other apps) with them. */
interface FileSharer {
    /** Removes what an earlier share left behind. */
    fun clear()

    /** Keeps one file under its name; says whether it could. */
    fun add(name: String, bytes: ByteArray): Boolean

    /** Opens the dialog with the kept files; says whether it could. */
    fun open(): Boolean
}

@Composable
expect fun rememberFileSharer(): FileSharer

/** Saves downloaded pictures and videos into the phone's own gallery. */
interface MediaSaver {
    /** Whether the app may add to the gallery; asks the user when the phone wants that. */
    suspend fun allowed(): Boolean

    /**
     * Saves one picture or video under its name, with [live] the video that belongs to a Live Photo. Gives the ids the files
     * got in the gallery, as the sync knows them, or null when it could not.
     */
    suspend fun save(name: String, bytes: ByteArray, isVideo: Boolean, live: Pair<String, ByteArray>? = null): List<String>?
}

@Composable
expect fun rememberMediaSaver(): MediaSaver
