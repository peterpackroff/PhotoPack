package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import io.github.vandmollevej.photopack.sync.PhotoAccess
import io.github.vandmollevej.photopack.sync.PhotoLibrary

/** How much of the photos the app may see now, and how to ask the phone for it. */
class PhotoAccessRequest(val access: PhotoAccess, val ask: () -> Unit)

@Composable
expect fun rememberPhotoAccess(library: PhotoLibrary): PhotoAccessRequest

/** The phone's own side of the photos, and the folder for what the app must not lose. */
@Composable
expect fun rememberPhotoLibrary(): PhotoLibrary

@Composable
expect fun rememberDataFolder(): String

/** The number picker of the phone itself, showing [labels] with the one at [selected] in the middle. */
@Composable
expect fun NumberWheel(labels: List<String>, selected: Int, onSelect: (Int) -> Unit)

/** The version of the app as the phone knows it. */
@Composable
expect fun appVersion(): String
