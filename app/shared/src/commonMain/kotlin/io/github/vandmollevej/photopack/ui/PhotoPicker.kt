package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** A photo or video chosen on the phone, copied into the app so that it can be sent. */
data class PickedPhoto(val path: String, val name: String, val size: Long, val takenAtEpochMillis: Long)

/**
 * Returns what opens the phone's own picker, where several photos and videos can be chosen. [onPicked] is called with the
 * copies, and not at all when nothing was chosen. Each platform does it in its own file.
 */
@Composable
expect fun rememberPhotoPicker(onPicked: (List<PickedPhoto>) -> Unit): () -> Unit

/** The same picker for one still picture, handed over as a file for the caller to use and remove. */
@Composable
expect fun rememberImagePicker(onPicked: (path: String) -> Unit): () -> Unit
