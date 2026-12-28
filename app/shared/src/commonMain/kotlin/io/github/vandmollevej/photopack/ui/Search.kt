package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.semantics.selected
import io.github.vandmollevej.photopack.domain.Zoom
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.PhotoFilter
import io.github.vandmollevej.photopack.net.PlacesSummary
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.people
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the search looks among. With none chosen it looks among all of them. */
internal enum class SearchKind(val title: StringResource, val hint: StringResource) {
    People(Res.string.menu_people, Res.string.search_people),
    Places(Res.string.search_group_places, Res.string.search_places),
    Albums(Res.string.search_group_albums, Res.string.search_albums),
    Tags(Res.string.search_group_tags, Res.string.search_tags),
}

/** A place that was found: a country, or a place in it. */
internal data class FoundPlace(val title: String, val country: String, val place: String?, val count: Int)

/** Everything that can be found, as far as it has come from the server. */
internal data class Searchable(
    val people: List<Person> = emptyList(),
    val places: PlacesSummary? = null,
    val tags: List<TagCount> = emptyList(),
    val loading: Boolean = true,
)

/** Reads what can be searched, once each time the search is begun. */
@Composable
internal fun rememberSearchable(services: AppServices, active: Boolean): Searchable {
    var found by remember { mutableStateOf(Searchable()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        services.albums.refresh()
        val places = services.api.places()
        if (places is ApiResult.Ok) found = found.copy(places = places.value)
        val tags = services.api.tags()
        if (tags is ApiResult.Ok) found = found.copy(tags = tags.value)
        val people = mutableListOf<Person>()
        var cursor: String? = null
        var pages = 0
        do {
            val page = services.api.people(cursor, minPhotos = 1) as? PeopleResult.Ok ?: break
            people += page.value.people
            cursor = page.value.nextCursor
        } while (cursor != null && ++pages < 100)
        found = found.copy(people = people, loading = false)
    }
    return found
}

/**
 * The free row at the top of Photos, laid out as the bar of the iPhone's own Library (the owner's choice, 2026-12-28): the
 * icon that changes the view (requirement R71), the choice of period, and the magnifying glass. The glass turns the row into
 * the search field, with a button that closes the search again.
 */
@Composable
internal fun SearchBar(
    searching: Boolean,
    onSearching: (Boolean) -> Unit,
    text: String,
    onText: (String) -> Unit,
    kind: SearchKind?,
    onFilter: () -> Unit,
    period: Zoom?,
    onPeriod: (Zoom?) -> Unit,
    mode: ViewMode,
    onMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = EdgePadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (searching) {
            SearchField(text, onText, kind?.hint ?: Res.string.search_all, filtered = kind != null, onFilter = onFilter, modifier = Modifier.weight(1f))
            CircleButton(PeopleSymbols.Close, stringResource(Res.string.back), { onSearching(false) }, size = CircleSize, iconSize = IconSize)
        } else {
            CircleButton(SearchSymbols.FilterList, stringResource(viewLabel(mode)), onMode, size = CircleSize, iconSize = IconSize)
            PeriodPicker(period, onPeriod, Modifier.weight(1f))
            CircleButton(SearchSymbols.Search, stringResource(Res.string.search_all), { onSearching(true) }, size = CircleSize, iconSize = IconSize)
        }
    }
}

/** Years, Months or All in one pill, as high as the round buttons beside it; the chosen one is blue. */
@Composable
private fun PeriodPicker(period: Zoom?, onPeriod: (Zoom?) -> Unit, modifier: Modifier) {
    Row(
        modifier
            .height(CircleSize)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .background(PhotoPackColors.Cream, CircleShape)
            .padding(4.dp),
    ) {
        listOf(Zoom.Year to Res.string.period_years, Zoom.Month to Res.string.period_months, null to Res.string.period_all).forEach { (value, title) ->
            val chosen = value == period
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .then(if (chosen) Modifier.background(PhotoPackColors.RoyalBlue) else Modifier)
                    .semantics { selected = chosen }
                    .clickable(role = Role.Tab) { onPeriod(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(title), color = if (chosen) PhotoPackColors.Cream else PhotoPackColors.Brown, maxLines = 1)
            }
        }
    }
}

/**
 * The search field: a pill 44 dp high, as the iPhone's own, on both platforms. With [onFilter] the filter icon is inside
 * it, blue when [filtered].
 */
@Composable
internal fun SearchField(
    text: String,
    onText: (String) -> Unit,
    hint: StringResource,
    filtered: Boolean,
    onFilter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val brown = PhotoPackColors.Brown
    Row(
        modifier
            .height(PillHeight)
            .border(1.dp, if (focused) PhotoPackColors.RoyalBlue else PhotoPackColors.Edge, CircleShape)
            .background(PhotoPackColors.Cream, CircleShape)
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(stringResource(hint), color = brown, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = text,
                onValueChange = onText,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = brown),
                cursorBrush = SolidColor(PhotoPackColors.RoyalBlue),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
        val label = stringResource(Res.string.search_filter)
        Box(
            Modifier
                .size(PillHeight)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    focus.clearFocus()
                    onFilter()
                }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(SearchSymbols.FilterList, contentDescription = null, tint = if (filtered) PhotoPackColors.RoyalBlue else brown)
        }
    }
}

/** What a screen reader calls a view. */
internal fun viewLabel(mode: ViewMode): StringResource = when (mode) {
    ViewMode.Filled -> Res.string.view_filled
    ViewMode.Squares -> Res.string.view_squares
    ViewMode.ActualSize -> Res.string.view_actual_size
    ViewMode.Adapted -> Res.string.view_adapted
    ViewMode.Detail -> Res.string.view_detail
}

/** The box of the filter: what to search among. A tap on the chosen one takes the choice away. */
@Composable
internal fun FilterBox(chosen: SearchKind?, onDismiss: () -> Unit, onChoose: (SearchKind?) -> Unit) {
    BoxOverlay(onDismiss) {
        SearchKind.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { kind ->
                    val icon = when (kind) {
                        SearchKind.People -> Symbols.Person
                        SearchKind.Places -> Symbols.LocationOn
                        SearchKind.Albums -> Symbols.PhotoAlbum
                        SearchKind.Tags -> SearchSymbols.Tag
                    }
                    IconCell(icon, stringResource(kind.title), selected = kind == chosen) { onChoose(kind.takeIf { it != chosen }) }
                }
            }
        }
    }
}

/** What was found, in one group for each kind, each under its heading with a line out to each side. */
@Composable
internal fun SearchResults(
    text: String,
    kind: SearchKind?,
    all: Searchable,
    albums: List<Album>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    faces: FaceImageLoader<ImageBitmap>,
    bottomPadding: Dp,
    onPerson: (Person) -> Unit,
    onPlace: (FoundPlace) -> Unit,
    onAlbum: (Album) -> Unit,
    onTag: (TagCount) -> Unit,
    modifier: Modifier = Modifier,
) {
    val wanted = text.trim()
    fun matches(name: String) = name.contains(wanted, ignoreCase = true)
    fun shows(k: SearchKind) = kind == null || kind == k
    val people = if (shows(SearchKind.People)) all.people.filter { p -> p.name?.let(::matches) == true } else emptyList()
    val places = if (shows(SearchKind.Places)) {
        all.places?.countries.orEmpty().flatMap { c ->
            listOf(FoundPlace(c.name, c.code, null, c.count)) + c.places.map { FoundPlace("${it.name}, ${c.name}", c.code, it.name, it.count) }
        }.filter { matches(it.title) }
    } else {
        emptyList()
    }
    val foundAlbums = if (shows(SearchKind.Albums)) albums.filter { matches(it.title) }.sortedBy { it.title.lowercase() } else emptyList()
    val tags = if (shows(SearchKind.Tags)) all.tags.filter { matches(it.name) } else emptyList()

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = EdgePadding, end = EdgePadding, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (people.isNotEmpty()) {
            item { SectionHeading(SearchKind.People.title) }
            items(people.chunked(3)) { row ->
                Cells(row, 3) { person ->
                    Column(
                        Modifier.clickable(role = Role.Button) { onPerson(person) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FaceCircle(person.coverFaceId, faces, Modifier.fillMaxWidth())
                        Text(person.name.orEmpty(), color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        if (places.isNotEmpty()) {
            item { SectionHeading(SearchKind.Places.title) }
            items(places) { place -> FoundRow(place.title, place.count) { onPlace(place) } }
        }
        if (foundAlbums.isNotEmpty()) {
            item { SectionHeading(SearchKind.Albums.title) }
            items(foundAlbums.chunked(2)) { row ->
                Cells(row, 2) { album -> AlbumTile(album, thumbnails, Modifier.clickable(role = Role.Button) { onAlbum(album) }) }
            }
        }
        if (tags.isNotEmpty()) {
            item { SectionHeading(SearchKind.Tags.title) }
            items(tags) { tag -> FoundRow(tag.name, tag.count) { onTag(tag) } }
        }
        if (people.isEmpty() && places.isEmpty() && foundAlbums.isEmpty() && tags.isEmpty()) {
            item {
                Text(
                    stringResource(if (all.loading) Res.string.album_loading else Res.string.search_nothing),
                    color = PhotoPackColors.Brown,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        }
    }
}

/** A row of [columns] cells of the same width. */
@Composable
private fun <T> Cells(row: List<T>, columns: Int, cell: @Composable (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { item -> Column(Modifier.weight(1f)) { cell(item) } }
        repeat(columns - row.size) { Column(Modifier.weight(1f)) {} }
    }
}

@Composable
private fun FoundRow(title: String, count: Int, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$title · $count", color = PhotoPackColors.Brown)
        HorizontalDivider(color = PhotoPackColors.Edge)
    }
}

/** The photos of a place or a tag that was found, newest first. */
@Composable
internal fun FoundPhotos(
    services: AppServices,
    title: String,
    filter: PhotoFilter,
    mode: ViewMode,
    onOpen: (Photo) -> Unit,
    onBack: () -> Unit,
) {
    var photos by remember(filter) { mutableStateOf<List<Photo>>(emptyList()) }
    var loading by remember(filter) { mutableStateOf(true) }
    var failed by remember(filter) { mutableStateOf(false) }
    LaunchedEffect(filter) {
        var cursor: String? = null
        var pages = 0
        do {
            val page = services.api.photos(cursor, filter = filter)
            if (page !is ApiResult.Ok) {
                failed = true
                break
            }
            photos = photos + page.value.photos
            cursor = page.value.nextCursor?.takeIf { it != cursor }
        } while (cursor != null && ++pages < 2_000)
        loading = false
    }
    ScreenFrame(title = Res.string.search_results, onBack = onBack, name = title) {
        if (loading && photos.isEmpty()) {
            ShowLoading()
        } else if (failed && photos.isEmpty()) {
            Text(stringResource(Res.string.search_failed), color = PhotoPackColors.Brown, modifier = Modifier.padding(EdgePadding))
        } else {
            PhotoOverview(
                photos = photos,
                mode = mode,
                selection = Selection(),
                onSelectionChange = {},
                thumbnails = services.thumbnails,
                onOpen = onOpen,
            )
        }
    }
}
