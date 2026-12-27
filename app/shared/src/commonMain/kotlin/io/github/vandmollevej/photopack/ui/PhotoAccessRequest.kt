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
