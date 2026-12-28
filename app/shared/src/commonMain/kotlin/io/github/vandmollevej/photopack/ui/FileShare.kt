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
