package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.vector.ImageVector

// The Material Symbols of the search bar (see [Symbols] for where they come from).
internal object SearchSymbols {
    val FilterList: ImageVector by lazy { materialSymbol("filter_list", "M400-240v-80h160v80H400ZM240-440v-80h480v80H240ZM120-640v-80h720v80H120Z") }
    val ChevronRight: ImageVector by lazy {
        materialSymbol("chevron_right", "M504-480 320-664l56-56 240 240-240 240-56-56 184-184Z")
    }
    val Search: ImageVector by lazy {
        materialSymbol("search", "M784-120 532-372q-30 24-69 38t-83 14q-109 0-184.5-75.5T120-580q0-109 75.5-184.5T380-840q109 0 184.5 75.5T640-580q0 44-14 83t-38 69l252 252-56 56ZM380-400q75 0 127.5-52.5T560-580q0-75-52.5-127.5T380-760q-75 0-127.5 52.5T200-580q0 75 52.5 127.5T380-400Z")
    }
    val Tag: ImageVector by lazy {
        materialSymbol("sell", "M856-390 570-104q-12 12-27 18t-30 6q-15 0-30-6t-27-18L103-457q-11-11-17-25.5T80-513v-287q0-33 23.5-56.5T160-880h287q16 0 31 6.5t26 17.5l352 353q12 12 17.5 27t5.5 30q0 15-5.5 29.5T856-390ZM513-160l286-286-353-354H160v286l353 354ZM260-640q25 0 42.5-17.5T320-700q0-25-17.5-42.5T260-760q-25 0-42.5 17.5T200-700q0 25 17.5 42.5T260-640Zm220 160Z")
    }
}
