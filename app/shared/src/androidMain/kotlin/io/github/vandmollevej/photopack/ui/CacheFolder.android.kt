package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.File

@Composable
actual fun rememberCacheFolder(): String {
    val context = LocalContext.current
    return remember(context) { File(context.cacheDir, "thumbnails").absolutePath }
}
