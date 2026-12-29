package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable

/** Asks the phone for permission to show messages; the phone only puts the question the first time. */
@Composable
internal expect fun rememberAskNotices(): () -> Unit
