package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** The folder for the kept thumbnails, in the cache of the app: the phone may empty it when it runs short of room. */
@Composable
expect fun rememberCacheFolder(): String
