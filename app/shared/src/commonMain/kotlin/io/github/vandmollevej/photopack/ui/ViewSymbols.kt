package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.ViewMode

/** The owner's own icons of the views (2026-12-29), 28 by 28. */
internal object ViewSymbols {
    val Matrix: ImageVector by lazy { viewSymbol("view_matrix", "M0 0h8v8h-8zM10 0h8v8h-8zM20 0h8v8h-8zM0 10h8v8h-8zM10 10h8v8h-8zM20 10h8v8h-8zM0 20h8v8h-8zM10 20h8v8h-8zM20 20h8v8h-8z") }
    val Portrait: ImageVector by lazy { viewSymbol("view_portrait", "M0 0h8v13h-8zM10 0h8v13h-8zM20 0h8v13h-8zM0 15h8v13h-8zM10 15h8v13h-8zM20 15h8v13h-8z") }
    val Mosaic: ImageVector by lazy { viewSymbol("view_mosaic", "M0 1.5h8v5h-8zM11.5 0h5v8h-5zM20 1.5h8v5h-8zM1.5 10h5v8h-5zM10 11.5h8v5h-8zM20 11.5h8v5h-8zM1.5 20h5v8h-5zM10 21.5h8v5h-8zM21.5 20h5v8h-5z") }
    val Date: ImageVector by lazy { viewSymbol("view_date", "M20 0h8v8h-8zM0 10h8v8h-8zM10 10h8v8h-8zM20 10h8v8h-8zM10 20h8v8h-8zM20 20h8v8h-8z") }
    val Detail: ImageVector by lazy { viewSymbol("view_detail", "M0 0h8v8h-8zM10 1h18v2h-18zM10 5h12v2h-12zM0 10h8v8h-8zM10 11h18v2h-18zM10 15h12v2h-12zM0 20h8v8h-8zM10 21h18v2h-18zM10 25h12v2h-12z") }
}

/** The icon of a view, in the filter and under Settings. */
internal fun ViewMode.icon(): ImageVector = when (this) {
    ViewMode.Filled -> ViewSymbols.Matrix
    ViewMode.Adapted -> ViewSymbols.Portrait
    ViewMode.ActualSize -> ViewSymbols.Mosaic
    ViewMode.Squares -> ViewSymbols.Date
    ViewMode.Detail -> ViewSymbols.Detail
}

private fun viewSymbol(name: String, path: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 28f, 28f)
    .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black))
    .build()
