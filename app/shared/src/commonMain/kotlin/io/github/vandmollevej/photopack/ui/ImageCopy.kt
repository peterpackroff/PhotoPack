package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** Returns what puts a picture (the bytes of a JPEG) on the phone's clipboard; it says whether it could. */
@Composable
expect fun rememberImageCopier(): (ByteArray) -> Boolean
