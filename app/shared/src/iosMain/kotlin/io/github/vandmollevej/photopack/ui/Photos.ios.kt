package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.sync.PhotoLibrary
import io.github.vandmollevej.photopack.sync.iosDataFolder
import io.github.vandmollevej.photopack.sync.iosPhotoLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.Photos.PHAccessLevelReadWrite
import platform.Photos.PHPhotoLibrary

@Composable
actual fun rememberPhotoLibrary(): PhotoLibrary = iosPhotoLibrary

@Composable
actual fun rememberDataFolder(): String = remember { iosDataFolder() }

@Composable
actual fun rememberPhotoAccess(library: PhotoLibrary): PhotoAccessRequest {
    var answered by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    // Read again after every answer.
    val access = remember(answered) { library.access() }
    return PhotoAccessRequest(access) {
        PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelReadWrite) { _ ->
            // The answer comes on another thread.
            scope.launch(Dispatchers.Main) { answered++ }
        }
    }
}
