package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PhotoFilter
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.AlbumOrder
import io.github.vandmollevej.photopack.domain.AlbumSort
import io.github.vandmollevej.photopack.domain.MapCamera
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.domain.Zoom
import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.byTime
import io.github.vandmollevej.photopack.domain.favouritesFirst
import io.github.vandmollevej.photopack.library.GeotagsController
import io.github.vandmollevej.photopack.library.GeotagsPhase
import io.github.vandmollevej.photopack.library.GeotagsState
import io.github.vandmollevej.photopack.library.OpenPlace
import io.github.vandmollevej.photopack.library.Period
import io.github.vandmollevej.photopack.library.pickerStart
import io.github.vandmollevej.photopack.net.MapArea
import io.github.vandmollevej.photopack.net.CityMatch
import io.github.vandmollevej.photopack.net.PlaceAction
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.geotags_all_places
import io.github.vandmollevej.photopack.resources.geotags_cancel
import io.github.vandmollevej.photopack.resources.geotags_changed_many
import io.github.vandmollevej.photopack.resources.geotags_changed_one
import io.github.vandmollevej.photopack.resources.geotags_choose_country
import io.github.vandmollevej.photopack.resources.geotags_file_place
import io.github.vandmollevej.photopack.resources.geotags_loading
import io.github.vandmollevej.photopack.resources.geotags_list
import io.github.vandmollevej.photopack.resources.geotags_map
import io.github.vandmollevej.photopack.resources.geotags_no_match
import io.github.vandmollevej.photopack.resources.geotags_search
import io.github.vandmollevej.photopack.resources.geotags_sort_date
import io.github.vandmollevej.photopack.resources.geotags_sort_name
import io.github.vandmollevej.photopack.resources.geotags_marked
import io.github.vandmollevej.photopack.resources.geotags_no_place
import io.github.vandmollevej.photopack.resources.geotags_not_changed
import io.github.vandmollevej.photopack.resources.geotags_not_written
import io.github.vandmollevej.photopack.resources.geotags_no_city
import io.github.vandmollevej.photopack.resources.geotags_nothing
import io.github.vandmollevej.photopack.resources.geotags_ok
import io.github.vandmollevej.photopack.resources.geotags_place_name
import io.github.vandmollevej.photopack.resources.geotags_remove_place
import io.github.vandmollevej.photopack.resources.geotags_save
import io.github.vandmollevej.photopack.resources.geotags_search_city
import io.github.vandmollevej.photopack.resources.sort
import io.github.vandmollevej.photopack.resources.geotags_set_place
import io.github.vandmollevej.photopack.resources.geotags_undo
import io.github.vandmollevej.photopack.resources.geotags_write_files
import io.github.vandmollevej.photopack.resources.geotags_write_hint
import io.github.vandmollevej.photopack.resources.geotags_written_many
import io.github.vandmollevej.photopack.resources.geotags_written_one
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu_geotags
import io.github.vandmollevej.photopack.resources.places_fold
import io.github.vandmollevej.photopack.resources.places_new
import io.github.vandmollevej.photopack.resources.places_unfold
import io.github.vandmollevej.photopack.resources.search_filter
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val SORT_KEY = "settings.geotags.sort"

/** What the person chose to give the marked photos: a city (with where it is) or a country alone. */
private class PlaceChoice(val country: String, val place: String, val position: PlacePosition?, val writeFiles: Boolean)

/**
 * Geotags (requirements R61 and R66), opened from the burger menu: the countries that the photos are in, with how many
 * photos are in each, then the photos of one country (or of a place in it, or the ones that have no place) in a period of
 * days or in every period, which can be marked and given a place (a city, which has a position, or a country), have it taken
 * away, or be given back the place of their file. A city's position can be written into the photo files too. A change can be
 * undone. The places are made on the NAS from the position in each picture. All the looks are placeholders made of what the
 * app has (see docs/DESIGN.md). [services] holds the server, the library and the thumbnails.
 */
@Composable
fun GeotagsScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    // A login that DSM has ended is found by the library, which logs in again and so makes a new session and a new screen.
    val controller = remember(services) { GeotagsController(services.api, scope, onSessionEnded = services.library::retry, cache = services.places) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }
    val state by controller.state.collectAsState()
    var selection by remember { mutableStateOf(Selection()) }
    var picking by remember { mutableStateOf(false) }
    var pickingPeriod by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    // What the filter of a place leaves; the next place begins with everything.
    var look by remember(state.open == null) { mutableStateOf(PlaceLook) }
    var onMap by remember { mutableStateOf(false) }
    var making by remember { mutableStateOf(false) }
    var choosingIcon by remember { mutableStateOf(false) }
    val draft = remember { PlaceDraft() }
    val icons = rememberIconSet()
    var camera by remember { mutableStateOf<MapCamera?>(null) }
    var query by remember { mutableStateOf("") }
    // Older builds kept "date" and "name".
    // Null until an order is chosen in the sort box: the country with the most photos is then first.
    var order by remember { mutableStateOf(services.store.read(SORT_KEY)?.let { stored -> AlbumOrder.of(stored.replaceFirstChar { it.uppercase() }) }) }
    var sortOpen by remember { mutableStateOf(false) }
    var sortAt by remember { mutableStateOf(Rect.Zero) }
    val atTop = state.open == null && !picking && !pickingPeriod

    if (choosingIcon) {
        IconPicker(icons, draft.icon, onDone = { draft.icon = it; draft.picture = ""; choosingIcon = false }, onClose = { choosingIcon = false })
        return
    }
    if (making) {
        NewPlaceBox(
            services = services,
            state = state,
            draft = draft,
            icons = icons,
            loadTile = services.api::tile,
            onSearch = controller::searchAddresses,
            onClearSearch = controller::clearAddresses,
            onChooseIcon = { choosingIcon = true },
            onSave = {
                controller.createPlace(draft.name.trim(), draft.icon.ifEmpty { "image" }, draft.view.center, draft.radius, draft.address, draft.picture) { making = false }
            },
            onClose = { making = false },
        )
        return
    }

    val newPlace = stringResource(Res.string.places_new)
    // A place is headed by its name, with the years of its photos at the right (the owner, 2026-12-29).
    val shown = state.open?.takeIf { !picking && !pickingPeriod }
    // A place tapped on the map is named by the city most of its photos were taken in.
    val placeName = shown?.let { open ->
        when {
            open.country == null && open.area == null && open.ownPlace == null -> stringResource(Res.string.geotags_no_place)
            open.name.isNotEmpty() -> open.name
            else -> state.photos.mapNotNull { it.place }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        }
    }
    Box(Modifier.fillMaxSize().veiled(sortOpen || filtering)) {
        BigBox(
            title = placeName ?: stringResource(Res.string.menu_geotags),
            // One step back at a time (the list of places last), as the cross and the arrow of the phone do.
            onClose = {
                when {
                    picking -> picking = false
                    pickingPeriod -> pickingPeriod = false
                    controller.back() -> selection = Selection()
                    onMap -> onMap = false
                    else -> onBack()
                }
            },
            header = if (atTop) {
                {
                    TextPill(
                        stringResource(if (onMap) Res.string.geotags_list else Res.string.geotags_map),
                        onClick = { onMap = !onMap },
                        icon = if (onMap) SearchSymbols.ListBulleted else Symbols.LocationOn,
                    )
                }
            } else if (shown != null) {
                // What is shown of a place, its days too, is chosen with the filter at the top.
                {
                    if (state.photos.isNotEmpty()) Text(shownYears(state.photos), color = PhotoPackColors.Brown)
                    PlaceFilterButton(filtering, look, state.period) { filtering = true }
                }
            } else {
                null
            },
            action = if (atTop && !onMap && state.own?.canCreate == true) {
                {
                    ActionPill(newPlace, onClick = {
                        draft.reset(state)
                        controller.clearAddresses()
                        making = true
                    }, icon = { Icon(Symbols.Add, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(TopIconSize)) })
                }
            } else {
                null
            },
        ) {
            when {
                picking -> PlaceChooser(
                    state = state,
                    onLoadCountries = controller::loadCountries,
                    onSearch = controller::searchCities,
                    onSave = { choice ->
                        controller.change(selection.ids.toList(), PlaceAction.Set, choice.country, choice.place, choice.position, choice.writeFiles)
                        selection = Selection()
                        picking = false
                    },
                    onCancel = { picking = false },
                )
                pickingPeriod -> PeriodPicker(
                    current = state.period,
                    startAt = pickerStart(state.period, state.open?.first.orEmpty()),
                    onDone = { period ->
                        controller.choosePeriod(period)
                        selection = Selection() // what was marked may not be in the new list, and a change must only reach what is shown
                        pickingPeriod = false
                    },
                    onCancel = { pickingPeriod = false },
                )
                state.open == null && onMap -> PlacesMap(
                    state = state,
                    icons = icons,
                    camera = camera,
                    onCameraChange = { camera = it },
                    onOpen = controller::open,
                    onRetry = controller::retry,
                )
                state.open == null -> PlacesList(
                    state = state,
                    icons = icons,
                    query = query,
                    onQueryChange = { query = it },
                    order = order,
                    sorting = sortOpen,
                    onSort = {
                        sortAt = it
                        sortOpen = true
                    },
                    onOpen = controller::open,
                    onRetry = controller::retry,
                )
                else -> PlaceOfPhotos(
                    state = state,
                    look = look,
                    services = services,
                    selection = selection,
                    onSelectionChange = { selection = it },
                    onChoosePlace = { place ->
                        controller.choosePlace(place)
                        selection = Selection() // as with the period: only what is shown can be marked
                    },
                    onSetPlace = { picking = true },
                    onClear = {
                        controller.change(selection.ids.toList(), PlaceAction.Clear)
                        selection = Selection()
                    },
                    onReset = {
                        controller.change(selection.ids.toList(), PlaceAction.Reset)
                        selection = Selection()
                    },
                    onUndo = controller::undo,
                    onRetry = controller::retry,
                )
            }
        }
    }
    if (filtering) {
        PlaceFilter(
            services = services,
            scope = scope,
            look = look,
            onLook = {
                look = it
                selection = Selection() // as with the period: only what is shown can be marked
            },
            period = state.period,
            onDates = {
                filtering = false
                pickingPeriod = true
            },
            onClearDates = {
                filtering = false
                controller.choosePeriod(null)
                selection = Selection()
            },
            onDismiss = { filtering = false },
        )
    }
    if (sortOpen) {
        SystemBack { sortOpen = false }
        ArrowSortBox(
            sortAt,
            listOf(stringResource(Res.string.geotags_sort_date), stringResource(Res.string.geotags_sort_name)),
            chosen = order?.let { if (it.by == AlbumSort.Date) 0 else 1 } ?: -1,
            ascending = order?.ascending == true,
            onChoose = {
                val by = if (it == 0) AlbumSort.Date else AlbumSort.Name
                val chosen = order?.chose(by) ?: AlbumOrder(by)
                order = chosen
                services.store.write(SORT_KEY, chosen.stored)
                sortOpen = false
            },
            onDismiss = { sortOpen = false },
        )
    }
}

/** A place opens with its photos under their months, the newest first, and nothing left out. */
private val PlaceLook = LibraryView(mode = ViewMode.Squares)

/** The filter button of a place, blue while its box is open or something is left out. */
@Composable
private fun PlaceFilterButton(open: Boolean, look: LibraryView, period: Period?, onClick: () -> Unit) {
    CircleButton(
        SearchSymbols.FilterList,
        stringResource(Res.string.search_filter),
        onClick,
        selected = open || period != null || look.filter != ItemFilter.All || look.person != null,
    )
}

/** The filter of a place: the box of an open album, with the days in it (the owner, 2026-12-30). */
@Composable
private fun PlaceFilter(
    services: AppServices,
    scope: CoroutineScope,
    look: LibraryView,
    onLook: (LibraryView) -> Unit,
    period: Period?,
    onDates: () -> Unit,
    onClearDates: () -> Unit,
    onDismiss: () -> Unit,
) {
    SystemBack(onDismiss)
    val albums by services.albums.state.collectAsState()
    SortMenu(
        view = look,
        onView = onLook,
        onDismiss = onDismiss,
        teamAlbums = albums.team.albums,
        persons = {
            PersonChoices(services, look.person) { person ->
                onDismiss()
                if (person == null) {
                    onLook(look.copy(person = null, personPhotos = emptySet()))
                } else {
                    scope.launch { onLook(look.copy(person = person.id, personPhotos = photosOf(services, person).map { it.id }.toSet())) }
                }
            }
        },
        // The button stands where the one that opened the box stands: inside the large box, so twice the edge in.
        header = {
            Row(
                Modifier.fillMaxWidth().padding(start = EdgePadding * 2, end = EdgePadding * 2, top = EdgePadding * 2, bottom = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                PlaceFilterButton(true, look, period, onDismiss)
            }
        },
        views = { ViewIcons(look.mode) { onLook(look.copy(mode = it)) } },
        dates = { DatesRow(period?.text, onClearDates, onDates) },
    )
}

/** The photos of a place as its filter leaves them: under their months, or in the view that was chosen. */
@Composable
private fun PlacePhotos(
    photos: List<Photo>,
    look: LibraryView,
    services: AppServices,
    selection: Selection,
    onSelectionChange: (Selection) -> Unit,
    /** More may come from the server. */
    loading: Boolean,
    onOpen: ((Photo) -> Unit)? = null,
) {
    val shown = remember(photos, look) { look.apply(photos) }
    if (shown.isEmpty()) {
        if (loading) SkeletonGrid(3) else Message(Res.string.geotags_nothing)
        return
    }
    PhotoOverview(
        photos = shown,
        mode = look.mode,
        oldestFirst = look.oldestFirst,
        favouritesFirst = look.favouritesFirst,
        order = listOf(look.byAdded, look.filter, look.team, look.person, look.screenshots),
        selection = selection,
        onSelectionChange = onSelectionChange,
        thumbnails = services.thumbnails,
        modifier = Modifier.fillMaxSize(),
        // By date added the list has other times than the photos: the photo itself is opened.
        onOpen = onOpen?.let { open -> { tapped -> open(photos.firstOrNull { it.id == tapped.id } ?: tapped) } },
        period = Zoom.Month.takeIf { look.mode.byDay },
        ruledTitles = look.mode.byDay,
    )
}

/** A plain line or two in the middle, with a way to try again when something went wrong. */
@Composable
private fun Message(text: StringResource, onRetry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(EdgePadding), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(text), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
            if (onRetry != null) {
                PillButton(Res.string.library_retry, onRetry, Modifier.widthIn(min = 192.dp))
            }
        }
    }
}

/** "2026 – 2011", the newest first, or one year when both dates are in it. */
private fun years(first: String, last: String): String {
    val from = first.take(4)
    val to = last.take(4)
    return if (from == to || to.isEmpty()) from else "$to – $from"
}

@Composable
private fun PlacesList(
    state: GeotagsState,
    icons: IconSet?,
    query: String,
    onQueryChange: (String) -> Unit,
    order: AlbumOrder?,
    sorting: Boolean,
    onSort: (Rect) -> Unit,
    onOpen: (OpenPlace) -> Unit,
    onRetry: () -> Unit,
) {
    val summary = state.summary
    when {
        summary == null && state.phase == GeotagsPhase.Failed -> {
            RetryWhenBack(state.problem, onRetry)
            Message((state.problem ?: Problem.Unexpected).sentence(), onRetry)
        }
        summary == null -> SkeletonLines()
        summary.countries.isEmpty() && summary.noPlace == null && state.own?.places.isNullOrEmpty() -> Message(Res.string.geotags_nothing)
        else -> Column(Modifier.fillMaxSize()) {
            // A reading that fails after the list has come is said above it, and the list stays.
            if (state.phase == GeotagsPhase.Failed) {
                Text(
                    stringResource((state.problem ?: Problem.Unexpected).sentence()),
                    color = PhotoPackColors.Brown,
                    modifier = Modifier.padding(horizontal = TextInset).padding(horizontal = EdgePadding, vertical = 8.dp),
                )
            }
            Column(Modifier.padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        SearchField(query, onQueryChange, Res.string.geotags_search)
                    }
                    SortButton(sorting, onSort)
                }
            }
            val wanted = query.trim()
            // A country is found by its name and by the name of a city in it. The one with the most photos is first; by
            // date, the one with the newest photo.
            val countries = summary.countries
                .filter { c -> c.name.contains(wanted, ignoreCase = true) || c.places.any { it.name.contains(wanted, ignoreCase = true) } }
                .let { found ->
                    when (order?.by) {
                        null -> found.sortedByDescending { it.count }
                        AlbumSort.Date -> found.sortedByDescending { it.last }
                        AlbumSort.Name -> found.sortedBy { it.name.lowercase() }
                    }
                }
                .let { found -> if (order?.reversed == true) found.reversed() else found }
            val noPlace = summary.noPlace?.takeIf { stringResource(Res.string.geotags_no_place).contains(wanted, ignoreCase = true) }
            val own = state.own?.places.orEmpty().filter { it.name.contains(wanted, ignoreCase = true) }
            // The top country is open to begin with; a tap on the arrow folds or unfolds.
            var folded by remember { mutableStateOf(emptyMap<String, Boolean>()) }
            if (countries.isEmpty() && noPlace == null && own.isEmpty()) {
                Text(
                    stringResource(Res.string.geotags_no_match),
                    color = PhotoPackColors.Brown,
                    modifier = Modifier.padding(horizontal = TextInset).padding(EdgePadding),
                )
            }
            // A new order starts at the top; the list would otherwise follow the row that stood first.
            val list = remember(order) { LazyListState() }
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(horizontal = EdgePadding)) {
                items(own, key = { "own-" + it.id }) { place ->
                    PlaceRow(
                        title = place.name,
                        count = place.count,
                        first = place.first,
                        last = place.last,
                        onClick = { onOpen(OpenPlace(null, place.name, null, place.first, place.last, ownPlace = place.id)) },
                        leading = icons?.icon(place.icon),
                        picture = place.picture,
                    )
                }
                countries.forEachIndexed { index, country ->
                    val addresses = state.own?.addresses.orEmpty().filter { it.country.equals(country.code, ignoreCase = true) }
                    val open = !(folded[country.code] ?: (index != 0))
                    item(key = country.code) {
                        PlaceRow(
                            title = country.name,
                            count = country.count,
                            first = country.first,
                            last = country.last,
                            onClick = { onOpen(OpenPlace(country.code, country.name, null, country.first, country.last)) },
                            unfolded = if (addresses.isEmpty()) null else open,
                            onFold = { folded = folded + (country.code to open) },
                        )
                    }
                    if (open) {
                        items(addresses, key = { country.code + it.text }) { address ->
                            AddressRow(address.text) {
                                // The photos taken within about 150 m of the address.
                                val at = address.position
                                val area = MapArea(at.latitude - 0.0015, at.longitude - 0.0025, at.latitude + 0.0015, at.longitude + 0.0025)
                                onOpen(OpenPlace(null, address.text, null, "", "", area))
                            }
                        }
                    }
                }
                noPlace?.let { none ->
                    item(key = "no-place") {
                        PlaceRow(
                            title = stringResource(Res.string.geotags_no_place),
                            count = none.count,
                            first = none.first,
                            last = none.last,
                            onClick = { onOpen(OpenPlace(null, "", null, none.first, none.last)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(
    title: String,
    count: Int,
    first: String,
    last: String,
    onClick: () -> Unit,
    leading: ImageVector? = null,
    picture: String = "",
    unfolded: Boolean? = null,
    onFold: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (picture.isNotEmpty()) {
                PlacePicture(picture, Modifier.size(24.dp).clip(CircleShape))
            } else if (leading != null) {
                Icon(leading, contentDescription = null, tint = PhotoPackColors.Brown)
            }
            // The name in bold, the number after it; only the years at the right (the owner, 2026-12-29).
            val named = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(title) }
                append(" ($count)")
            }
            Text(named, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
            Text(years(first, last), color = PhotoPackColors.Brown)
            if (unfolded != null) FoldArrow(unfolded, onFold)
        }
        BoxDivider()
    }
}

/** A thin arrow (thinner than the symbols of the app, as the owner asked): down when folded, up when open. */
@Composable
internal fun FoldArrow(unfolded: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (unfolded) Res.string.places_fold else Res.string.places_unfold)
    val brown = PhotoPackColors.Brown
    Box(
        Modifier.size(PillHeight).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(width = 14.dp, height = 8.dp)) {
            val from = if (unfolded) size.height else 0f
            val to = if (unfolded) 0f else size.height
            val line = 1.5.dp.toPx()
            drawLine(brown, Offset(0f, from), Offset(size.width / 2, to), line, StrokeCap.Round)
            drawLine(brown, Offset(size.width / 2, to), Offset(size.width, from), line, StrokeCap.Round)
        }
    }
}

@Composable
private fun AddressRow(text: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Text(text, color = PhotoPackColors.Brown, modifier = Modifier.padding(start = 40.dp, top = 12.dp, bottom = 12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(PhotoPackColors.Edge))
    }
}

/** The map of the world with a pin where photos were taken; the kept pins show at once. */
@Composable
private fun PlacesMap(
    state: GeotagsState,
    icons: IconSet?,
    camera: MapCamera?,
    onCameraChange: (MapCamera) -> Unit,
    onOpen: (OpenPlace) -> Unit,
    onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        state.pointsProblem?.let {
            RetryWhenBack(it, onRetry)
            Column(Modifier.padding(horizontal = EdgePadding, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
                PillButton(Res.string.library_retry, onRetry, Modifier.widthIn(min = 192.dp))
            }
        }
        WorldMap(
            points = state.points.orEmpty(),
            places = state.own?.places.orEmpty(),
            icons = icons,
            onPlace = { onOpen(OpenPlace(null, it.name, null, it.first, it.last, ownPlace = it.id)) },
            camera = camera,
            onCameraChange = onCameraChange,
            onOpen = { area, _ -> onOpen(OpenPlace(null, "", null, "", "", area)) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

/** A pill with a frame in the edge colour and brown text, as the button that changes the view of the photos is. */
@Composable
private fun TextPill(text: String, onClick: () -> Unit, icon: ImageVector? = null) {
    Row(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
        Text(text, color = PhotoPackColors.Brown)
    }
}

/** The one after [current] in [all], and null (every one) after the last; the first when [current] is null. */
private fun <T> next(all: List<T>, current: T?): T? {
    if (current == null) return all.firstOrNull()
    val at = all.indexOf(current)
    return if (at < 0) all.firstOrNull() else all.getOrNull(at + 1)
}

/** "2026 – 2024", the newest first, or one year when all the photos are from it. */
private fun shownYears(photos: List<Photo>): String {
    val from = civilFromEpochMillis(photos.minOf { it.takenAtEpochMillis }, 0).year
    val to = civilFromEpochMillis(photos.maxOf { it.takenAtEpochMillis }, 0).year
    return if (from == to) "$from" else "$to – $from"
}

/**
 * Everything under a place that was tapped above a picture: the photos taken in a city of that name, in whatever country,
 * and the photos with a tag of that name, the newest first (the owner, 2026-12-29).
 */
@Composable
internal fun NamedPlaceBox(services: AppServices, name: String, onOpen: (Photo) -> Unit, onClose: () -> Unit) {
    var period by remember(name) { mutableStateOf<Period?>(null) }
    var picking by remember(name) { mutableStateOf(false) }
    var filtering by remember(name) { mutableStateOf(false) }
    var look by remember(name) { mutableStateOf(PlaceLook) }
    val scope = rememberCoroutineScope()
    var photos by remember(name, period) { mutableStateOf(emptyList<Photo>()) }
    var loading by remember(name, period) { mutableStateOf(true) }
    var problem by remember(name, period) { mutableStateOf<Problem?>(null) }
    var attempt by remember(name) { mutableStateOf(0) }
    var selection by remember(name) { mutableStateOf(Selection()) }
    LaunchedEffect(name, period, attempt) {
        loading = true
        problem = null
        val found = LinkedHashMap<String, Photo>()
        val countries = when (val places = services.api.places()) {
            is ApiResult.Ok -> places.value.countries.filter { country -> country.places.any { it.name == name } }.map { it.code }
            is ApiResult.Failed -> {
                problem = places.problem
                emptyList()
            }
        }
        val filters = countries.map { PhotoFilter(country = it, place = name) } + PhotoFilter(tag = name)
        for (filter in filters) {
            var cursor: String? = null
            var pages = 0
            do {
                val page = services.api.photos(cursor, filter = filter.copy(from = period?.from, to = period?.to))
                if (page !is ApiResult.Ok) {
                    problem = (page as ApiResult.Failed).problem
                    break
                }
                page.value.photos.forEach { found[it.id] = it }
                photos = found.values.sortedByDescending { it.takenAtEpochMillis }
                cursor = page.value.nextCursor?.takeIf { it != cursor }
            } while (cursor != null && ++pages < 2_000)
        }
        loading = false
    }
    Box(Modifier.fillMaxSize().veiled(filtering)) {
        BigBox(
            title = name,
            onClose = { if (picking) picking = false else onClose() },
            header = if (picking) {
                null
            } else {
                {
                    if (photos.isNotEmpty()) Text(shownYears(photos), color = PhotoPackColors.Brown)
                    PlaceFilterButton(filtering, look, period) { filtering = true }
                }
            },
        ) {
            when {
                picking -> PeriodPicker(
                    current = period,
                    startAt = photos.lastOrNull()?.takenAtEpochMillis,
                    onDone = {
                        period = it
                        selection = Selection()
                        picking = false
                    },
                    onCancel = { picking = false },
                )
                photos.isNotEmpty() -> PlacePhotos(
                    photos = photos,
                    look = look,
                    services = services,
                    selection = selection,
                    onSelectionChange = { selection = it },
                    loading = loading,
                    onOpen = onOpen,
                )
                loading -> SkeletonGrid(3)
                problem != null -> Message(problem!!.sentence()) { attempt++ }
                else -> Message(Res.string.geotags_nothing)
            }
        }
    }
    if (filtering) {
        PlaceFilter(
            services = services,
            scope = scope,
            look = look,
            onLook = {
                look = it
                selection = Selection()
            },
            period = period,
            onDates = {
                filtering = false
                picking = true
            },
            onClearDates = {
                filtering = false
                period = null
                selection = Selection()
            },
            onDismiss = { filtering = false },
        )
    }
}

@Composable
private fun PlaceOfPhotos(
    state: GeotagsState,
    look: LibraryView,
    services: AppServices,
    selection: Selection,
    onSelectionChange: (Selection) -> Unit,
    onChoosePlace: (String?) -> Unit,
    onSetPlace: () -> Unit,
    onClear: () -> Unit,
    onReset: () -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
) {
    val open = state.open ?: return
    val show = LocalPageButtons.current?.open
    val cities = state.summary?.countries?.firstOrNull { it.code == open.country }?.places?.map { it.name }.orEmpty()
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(start = EdgePadding, end = EdgePadding, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (cities.isNotEmpty()) {
                TextPill(
                    open.place ?: stringResource(Res.string.geotags_all_places),
                    onClick = { onChoosePlace(next(cities, open.place)) },
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.photos.isNotEmpty() -> PlacePhotos(
                    photos = state.photos,
                    look = look,
                    services = services,
                    selection = selection,
                    onSelectionChange = onSelectionChange,
                    loading = !state.photosComplete && state.photosPhase != GeotagsPhase.Failed,
                    onOpen = show?.let { large ->
                        { photo -> val byId = state.photos.associateBy { it.id }
                            val inOrder = look.apply(state.photos).mapNotNull { byId[it.id] }.byTime(oldestFirst = look.oldestFirst)
                            large(photo, if (look.favouritesFirst) inOrder.favouritesFirst() else inOrder) }
                    },
                )
                state.photosPhase == GeotagsPhase.Failed -> {
                    RetryWhenBack(state.photosProblem, onRetry)
                    Message((state.photosProblem ?: Problem.Unexpected).sentence(), onRetry)
                }
                state.photosPhase == GeotagsPhase.Loading || !state.photosComplete -> SkeletonGrid(3)
                else -> Message(Res.string.geotags_nothing)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // What went wrong is said, also when photos are listed above it.
            state.photosProblem?.takeIf { state.photos.isNotEmpty() }?.let {
                Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
            }
            state.change?.let { note ->
                if (note.changed > 0) {
                    Text(
                        if (note.changed == 1) {
                            stringResource(Res.string.geotags_changed_one)
                        } else {
                            stringResource(Res.string.geotags_changed_many, note.changed.toString())
                        },
                        color = PhotoPackColors.Brown,
                        modifier = TextSides,
                    )
                }
                if (note.failed > 0) {
                    Text(stringResource(Res.string.geotags_not_changed, note.failed.toString()), color = PhotoPackColors.Brown, modifier = TextSides)
                }
                if (note.written > 0) {
                    Text(
                        if (note.written == 1) {
                            stringResource(Res.string.geotags_written_one)
                        } else {
                            stringResource(Res.string.geotags_written_many, note.written.toString())
                        },
                        color = PhotoPackColors.Brown,
                        modifier = TextSides,
                    )
                }
                if (note.notWritten > 0) {
                    Text(stringResource(Res.string.geotags_not_written, note.notWritten.toString()), color = PhotoPackColors.Brown, modifier = TextSides)
                }
                if (note.batchIds.isNotEmpty()) {
                    PillButton(Res.string.geotags_undo, onUndo, Modifier.fillMaxWidth(), enabled = !state.working)
                }
            }
            // The buttons come with the marking: a finger held on a photo starts it.
            if (selection.isSelecting) {
                Text(stringResource(Res.string.geotags_marked, selection.ids.size.toString()), color = PhotoPackColors.Brown, modifier = TextSides)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(Res.string.geotags_set_place, onSetPlace, Modifier.weight(1f), enabled = !state.working)
                    PillButton(Res.string.geotags_remove_place, onClear, Modifier.weight(1f), enabled = !state.working)
                    PillButton(Res.string.geotags_file_place, onReset, Modifier.weight(1f), enabled = !state.working)
                }
            }
        }
    }
}

/**
 * The platform's date range picker, in the four colours: the person taps the first and the last day. The cross at the days takes
 * them away and shows every day (null), and "OK" takes the days that are chosen (one tap is one day).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodPicker(current: Period?, startAt: Long?, onDone: (Period?) -> Unit, onCancel: () -> Unit) {
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = current?.firstDay,
        initialSelectedEndDateMillis = current?.lastDay,
        initialDisplayedMonthMillis = startAt,
    )
    val brown = PhotoPackColors.Brown
    val formatter = remember { DatePickerDefaults.dateFormatter() }
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize()) {
        // The picker writes the names of the months in the small title style: bold here, and only here (the owner, 2026-12-30).
        MaterialTheme(typography = type.copy(titleSmall = type.titleSmall.copy(fontWeight = FontWeight.Bold))) {
            DateRangePicker(
                state = picker,
                modifier = Modifier.weight(1f),
                showModeToggle = false,
                dateFormatter = formatter,
                title = {
                    CompositionLocalProvider(LocalTextStyle provides type.titleSmall) {
                        DateRangePickerDefaults.DateRangePickerTitle(picker.displayMode, Modifier.padding(horizontal = TextInset))
                    }
                },
                headline = {
                    Row(Modifier.fillMaxWidth().height(PillHeight).padding(start = TextInset, end = EdgePadding), verticalAlignment = Alignment.CenterVertically) {
                        DateRangePickerDefaults.DateRangePickerHeadline(
                            picker.selectedStartDateMillis,
                            picker.selectedEndDateMillis,
                            picker.displayMode,
                            formatter,
                            Modifier.weight(1f),
                        )
                        if (picker.selectedStartDateMillis != null) ClearDates { onDone(null) }
                    }
                },
                colors = DatePickerDefaults.colors(
                    containerColor = PhotoPackColors.Cream,
                    titleContentColor = brown,
                    headlineContentColor = brown,
                    weekdayContentColor = brown,
                    subheadContentColor = brown,
                    navigationContentColor = brown,
                    yearContentColor = brown,
                    currentYearContentColor = PhotoPackColors.RoyalBlue,
                    selectedYearContentColor = PhotoPackColors.Cream,
                    selectedYearContainerColor = PhotoPackColors.RoyalBlue,
                    dayContentColor = brown,
                    selectedDayContentColor = PhotoPackColors.Cream,
                    selectedDayContainerColor = PhotoPackColors.RoyalBlue,
                    todayContentColor = PhotoPackColors.RoyalBlue,
                    todayDateBorderColor = PhotoPackColors.RoyalBlue,
                    dayInSelectionRangeContentColor = brown,
                    dayInSelectionRangeContainerColor = PhotoPackColors.Edge,
                    dividerColor = PhotoPackColors.Edge,
                ),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(EdgePadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(Res.string.geotags_cancel, onCancel, Modifier.weight(1f))
            PillButton(
                Res.string.geotags_ok,
                {
                    val start = picker.selectedStartDateMillis
                    val end = picker.selectedEndDateMillis ?: start
                    if (start != null && end != null) onDone(Period(minOf(start, end), maxOf(start, end)))
                },
                Modifier.weight(1f),
                enabled = picker.selectedStartDateMillis != null,
            )
        }
    }
}

/**
 * Where to give the marked photos a place: a city found by its name (it has a position, which can be written into the photo
 * files too), or a country alone from the list, with a name for the place if wanted.
 */
@Composable
private fun PlaceChooser(
    state: GeotagsState,
    onLoadCountries: () -> Unit,
    onSearch: (String) -> Unit,
    onSave: (PlaceChoice) -> Unit,
    onCancel: () -> Unit,
) {
    LaunchedEffect(Unit) { onLoadCountries() }
    var query by remember { mutableStateOf("") }
    var city by remember { mutableStateOf<CityMatch?>(null) }
    var country by remember { mutableStateOf<String?>(null) }
    var place by remember { mutableStateOf("") }
    var writeFiles by remember { mutableStateOf(true) }
    // The search starts when the person has stopped typing for a moment.
    LaunchedEffect(query) {
        delay(300)
        onLoadCountries() // asks again if the countries could not be read
        onSearch(query)
    }
    val searching = query.trim().length >= 2
    Column(
        Modifier.fillMaxSize().padding(horizontal = EdgePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GeotagsField(query, Res.string.geotags_search_city) { query = it }
        when {
            // What could not be read is said, and typing again asks again.
            state.lookupProblem != null -> Box(Modifier.weight(1f)) {
                Text(stringResource(state.lookupProblem.sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
            }
            // The search has answered for the text that is typed, and no city has such a name.
            searching && state.cities.isEmpty() && state.citiesFor == query.trim() ->
                Box(Modifier.weight(1f)) { Text(stringResource(Res.string.geotags_no_city), color = PhotoPackColors.Brown, modifier = TextSides) }
            searching && state.cities.isNotEmpty() -> LazyColumn(Modifier.weight(1f)) {
                items(state.cities) { found ->
                    Text(
                        found.name + " · " + found.countryName,
                        color = if (found == city) PhotoPackColors.RoyalBlue else PhotoPackColors.Brown,
                        modifier = Modifier.padding(horizontal = TextInset)
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                city = found
                                country = null
                            }
                            .padding(vertical = 10.dp),
                    )
                }
            }
            searching -> Box(Modifier.weight(1f)) { Text(stringResource(Res.string.geotags_loading), color = PhotoPackColors.Brown, modifier = TextSides) }
            state.countries.isNotEmpty() -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.geotags_choose_country), color = PhotoPackColors.Brown, modifier = TextSides)
                LazyColumn(Modifier.weight(1f)) {
                    items(state.countries, key = { it.code }) { entry ->
                        Text(
                            entry.name,
                            color = if (entry.code == country) PhotoPackColors.RoyalBlue else PhotoPackColors.Brown,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    country = entry.code
                                    city = null
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            }
            else -> Box(Modifier.weight(1f)) { Text(stringResource(Res.string.geotags_loading), color = PhotoPackColors.Brown, modifier = TextSides) }
        }
        // What is chosen stays in view when the list above changes with the text.
        val chosen = city?.let { it.name + " · " + it.countryName } ?: state.countries.firstOrNull { it.code == country }?.name
        if (chosen != null) {
            Text(chosen, color = PhotoPackColors.RoyalBlue, modifier = TextSides)
        }
        if (country != null) {
            GeotagsField(place, Res.string.geotags_place_name) { place = it }
        }
        if (city != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = writeFiles, role = Role.Checkbox, onValueChange = { writeFiles = it }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TickBox(writeFiles)
                Text(stringResource(Res.string.geotags_write_files), color = PhotoPackColors.Brown)
            }
            Text(stringResource(Res.string.geotags_write_hint), color = PhotoPackColors.Brown, modifier = TextSides)
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = EdgePadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(Res.string.geotags_cancel, onCancel, Modifier.weight(1f))
            PillButton(
                Res.string.geotags_save,
                {
                    val chosenCity = city
                    val chosenCountry = country
                    when {
                        chosenCity != null -> onSave(PlaceChoice(chosenCity.country, chosenCity.name, chosenCity.position, writeFiles))
                        chosenCountry != null -> onSave(PlaceChoice(chosenCountry, place, null, false))
                    }
                },
                Modifier.weight(1f),
                enabled = city != null || country != null,
            )
        }
    }
}

/** The text field of the app. */
@Composable
private fun GeotagsField(value: String, label: StringResource, onValueChange: (String) -> Unit) {
    if (label == Res.string.geotags_place_name) PillField(value, onValueChange, stringResource(label)) else SearchField(value, onValueChange, label)
}
