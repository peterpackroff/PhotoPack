package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.menu_close
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.layout.BoxWithConstraints
import io.github.vandmollevej.photopack.net.Address
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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

/** The answers of the address search, over the map. */
@Composable
internal fun AddressList(addresses: List<Address>, onPick: (Address) -> Unit) {
    LazyColumn(Modifier.background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge)) {
        items(addresses) { found ->
            Text(
                found.text,
                color = PhotoPackColors.Brown,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(found) }.padding(12.dp),
            )
        }
    }
}

/** A field that is sent with the search key of the keyboard. */
@Composable
internal fun SubmitField(
    text: String,
    hint: String,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    val clear = stringResource(Res.string.menu_close)
    PillField(
        text,
        onText,
        hint,
        modifier,
        leading = if (onSearch == null) null else {
            { Icon(SearchSymbols.Search, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.padding(end = 8.dp)) }
        },
        keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Done),
        keyboardActions = KeyboardActions(
            onSearch = {
                focus.clearFocus()
                onSearch?.invoke()
            },
            onDone = { focus.clearFocus() },
        ),
        // A search has a cross that empties it while something is written.
        trailing = if (onSearch == null || text.isEmpty()) trailing else {
            {
                Box(
                    Modifier.size(PillHeight).clip(CircleShape).clickable(role = Role.Button) { onText("") }.semantics { contentDescription = clear },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown)
                }
                trailing?.invoke()
                Unit
            }
        },
    )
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
        action = { ActionPill(stringResource(Res.string.places_save), onSave, enabled = ready, saving = state.working) },
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.padding(start = EdgePadding, end = EdgePadding, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SubmitField(draft.name, stringResource(Res.string.places_name), { draft.name = it }, Modifier.weight(1f))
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
                    SubmitField(
                        draft.query,
                        stringResource(Res.string.places_address),
                        { draft.query = it },
                        Modifier.fillMaxWidth(),
                        onSearch = { onSearch(draft.query) },
                    )
                    if (state.addresses.isNotEmpty()) {
                        AddressList(state.addresses) { found ->
                            draft.address = found.text
                            draft.query = found.text
                            draft.view = StreetView(found.position, 17.0)
                            onClearSearch()
                        }
                    }
                }
            }
        }
    }
}

private const val IconsInRow = 4
private val IconGap = 12.dp

/**
 * The box where the icon of a place is chosen: a search field with the filter by Google's subjects in it, the icons
 * below, a screen at a time to the side, and OK at the bottom when one is marked. A tap on the marked one takes the mark away.
 */
@Composable
internal fun IconPicker(icons: IconSet?, current: String, onDone: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf<String?>(null) }
    var marked by remember { mutableStateOf(current) }
    val all = stringResource(Res.string.places_all)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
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
                        menu = { close ->
                            MenuRow(all, filled = subject == null) {
                                subject = null
                                close()
                            }
                            icons?.subjects.orEmpty().forEach { name ->
                                MenuRow(name, filled = subject == name) {
                                    subject = name
                                    close()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = EdgePadding),
                    )
                    if (icons == null) {
                        SkeletonGrid(IconsInRow, Modifier.weight(1f), round = true, gap = IconGap, padding = PaddingValues(EdgePadding))
                    } else {
                        val wanted = text.trim().lowercase().replace(' ', '_')
                        val shown = remember(icons, wanted, subject) {
                            icons.names.filter { it.contains(wanted) && (subject == null || icons.subject(it) == subject) }
                        }
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = EdgePadding, vertical = 12.dp)) {
                            // As many whole rows as the height holds; the rest is on the pages to the side.
                            val rows = ((maxHeight + IconGap) / (CircleSize + IconGap)).toInt().coerceAtLeast(1)
                            val pages = remember(shown, rows) { shown.chunked(rows * IconsInRow) }
                            val pager = rememberPagerState { pages.size }
                            LaunchedEffect(shown) { pager.scrollToPage(0) }
                            HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = EdgePadding, verticalAlignment = Alignment.Top) { page ->
                                Column(verticalArrangement = Arrangement.spacedBy(IconGap)) {
                                    pages.getOrNull(page).orEmpty().chunked(IconsInRow).forEach { row ->
                                        Row(Modifier.fillMaxWidth()) {
                                            row.forEach { name ->
                                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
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
                                            repeat(IconsInRow - row.size) { Box(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
