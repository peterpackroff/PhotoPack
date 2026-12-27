package io.github.vandmollevej.photopack.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

@Composable
internal actual fun SystemBack(onBack: () -> Unit) = BackHandler(onBack = onBack)
