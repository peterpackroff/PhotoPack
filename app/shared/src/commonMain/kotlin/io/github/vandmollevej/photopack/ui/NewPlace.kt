package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.library.GeotagsState
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.places_address
import io.github.vandmollevej.photopack.resources.places_all
import io.github.vandmollevej.photopack.resources.places_icon
import io.github.vandmollevej.photopack.resources.places_name
import io.github.vandmollevej.photopack.resources.places_new
import io.github.vandmollevej.photopack.resources.places_ok
import io.github.vandmollevej.photopack.resources.places_save
import io.github.vandmollevej.photopack.resources.places_search_icon
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/** The place that is being made. */
internal class PlaceDraft {
    var name by mutableStateOf("")
    var icon by mutableStateOf("")
    var query by mutableStateOf("")
    var address by mutableStateOf<String?>(null)
    var view by mutableStateOf(StreetView(PlacePosition(56.0, 10.5), 6.0))
    var radius by mutableStateOf(150.0)

    /** Starts over, with the map where the most photos are. */
    fun reset(state: GeotagsState) {
        name = ""
        icon = ""
        query = ""
        address = null
        radius = 150.0
        val most = state.points?.maxByOrNull { it.count }?.position
        view = if (most == null) StreetView(PlacePosition(56.0, 10.5), 6.0) else StreetView(most, 16.0)
    }
}

/** A pill field as the search field is, without its icon. */
@Composable
private fun PillField(text: String, hint: String, onText: (String) -> Unit, modifier: Modifier, onSearch: (() -> Unit)? = null) {
    val focus = LocalFocusManager.current
    val brown = PhotoPackColors.Brown
    Box(
        modifier
            .height(PillHeight)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .background(PhotoPackColors.Cream, CircleShape)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (text.isEmpty()) Text(hint, color = brown, maxLines = 1)
        BasicTextField(
            value = text,
            onValueChange = onText,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = brown),
            cursorBrush = SolidColor(PhotoPackColors.RoyalBlue),
            keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Done),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focus.clearFocus()
                    onSearch?.invoke()
                },
                onDone = { focus.clearFocus() },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The box where a place is made: its name, its icon, and the circle on the street map. */
@Composable
internal fun NewPlaceBox(
    state: GeotagsState,
    draft: PlaceDraft,
    icons: IconSet?,
    loadTile: suspend (Int, Int, Int) -> ByteArray?,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onChooseIcon: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    val ready = draft.name.isNotBlank() && draft.icon.isNotEmpty() && !state.working
    BigBox(
        title = stringResource(Res.string.places_new),
        onClose = onClose,
        action = { ActionPill(stringResource(Res.string.places_save), onSave, enabled = ready) },
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.padding(start = EdgePadding, end = EdgePadding, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PillField(draft.name, stringResource(Res.string.places_name), { draft.name = it }, Modifier.weight(1f))
                val chosen = icons?.icon(draft.icon.ifEmpty { "image" })
                val label = stringResource(Res.string.places_icon)
                Box(
                    Modifier
                        .size(PillHeight)
                        .clip(CircleShape)
                        .border(1.dp, PhotoPackColors.Edge, CircleShape)
                        .clickable(role = Role.Button, onClick = onChooseIcon)
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (chosen != null) Icon(chosen, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
                }
            }
            state.ownProblem?.let {
                Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding))
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                StreetMap(
                    loadTile = loadTile,
                    view = draft.view,
                    onView = { draft.view = it },
                    radius = draft.radius,
                    onRadius = { draft.radius = it },
                    modifier = Modifier.fillMaxSize(),
                )
                // The search lies over the map, and so do its answers.
                Column(Modifier.padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillField(
                        draft.query,
                        stringResource(Res.string.places_address),
                        { draft.query = it },
                        Modifier.fillMaxWidth(),
                        onSearch = { onSearch(draft.query) },
                    )
                    if (state.addresses.isNotEmpty()) {
                        LazyColumn(Modifier.background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge)) {
                            items(state.addresses) { found ->
                                Text(
                                    found.text,
                                    color = PhotoPackColors.Brown,
                                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                        draft.address = found.text
                                        draft.query = found.text
                                        draft.view = StreetView(found.position, 17.0)
                                        onClearSearch()
                                    }.padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The box where the icon of a place is chosen: a search field with the filter by Google's subjects in it, every icon
 * below, and OK at the bottom when one is marked. A tap on the marked one takes the mark away.
 */
@Composable
internal fun IconPicker(icons: IconSet?, current: String, onDone: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf<String?>(null) }
    var marked by remember { mutableStateOf(current) }
    var filtering by remember { mutableStateOf(false) }
    val all = stringResource(Res.string.places_all)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (filtering) Modifier.blur(BackgroundBlur) else Modifier)) {
            BigBox(
                title = stringResource(Res.string.places_icon),
                onClose = onClose,
                action = if (marked.isEmpty()) {
                    null
                } else {
                    { ActionPill(stringResource(Res.string.places_ok), onClick = { onDone(marked) }) }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    SearchField(
                        text = text,
                        onText = { text = it },
                        hint = Res.string.places_search_icon,
                        filtered = subject != null,
                        onFilter = { filtering = true },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = EdgePadding),
                    )
                    if (icons == null) {
                        ShowLoading()
                    } else {
                        val wanted = text.trim().lowercase().replace(' ', '_')
                        val shown = remember(icons, wanted, subject) {
                            icons.names.filter { it.contains(wanted) && (subject == null || icons.subject(it) == subject) }
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = EdgePadding, vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(shown, key = { it }) { name ->
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    icons.icon(name)?.let { icon ->
                                        CircleButton(
                                            icon,
                                            name.replace('_', ' '),
                                            onClick = { marked = if (marked == name) "" else name },
                                            selected = marked == name,
                                            size = CircleSize,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (filtering && icons != null) {
            // The box of the sorting icon of the photos, with the subjects in it.
            BoxOverlay(onDismiss = { filtering = false }) {
                Column(Modifier.fillMaxWidth()) {
                    MenuRow(all, chosen = subject == null) {
                        subject = null
                        filtering = false
                    }
                    icons.subjects.forEach { name ->
                        MenuRow(name, chosen = subject == name) {
                            subject = name
                            filtering = false
                        }
                    }
                }
            }
        }
    }
}
