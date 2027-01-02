package io.github.vandmollevej.photopack.ui

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import io.github.vandmollevej.photopack.domain.folderTitle
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.net.personPhotos
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.text.input.VisualTransformation
import io.github.vandmollevej.photopack.domain.AlbumOrder
import io.github.vandmollevej.photopack.domain.AlbumSort
import io.github.vandmollevej.photopack.resources.sort_name
import io.github.vandmollevej.photopack.resources.sort_date
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import io.github.vandmollevej.photopack.net.OwnPlace
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import io.github.vandmollevej.photopack.net.TeamAlbum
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
internal data class FoundPlace(val title: String, val country: String, val place: String?, val count: Int, val ownPlace: String? = null)

/** Everything that can be found, as far as it has come from the server. */
internal data class Searchable(
    val people: List<Person> = emptyList(),
    val places: PlacesSummary? = null,
    val tags: List<TagCount> = emptyList(),
    /** The places that people made. */
    val own: List<OwnPlace> = emptyList(),
    val loading: Boolean = true,
)

/** Reads what can be searched, once each time the search is begun. */
@Composable
internal fun rememberSearchable(services: AppServices, active: Boolean): Searchable {
    // What was read the last time is there at once; it is read again behind it, all the lists at the same time.
    var found by remember(services) { mutableStateOf(services.searchable) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        fun keep(next: Searchable) {
            found = next
            services.searchable = next
        }
        services.albums.refresh()
        coroutineScope {
            launch {
                val places = services.api.places()
                if (places is ApiResult.Ok) keep(found.copy(places = places.value))
            }
            launch {
                val own = services.api.ownPlaces()
                if (own is ApiResult.Ok) keep(found.copy(own = own.value.places))
            }
            launch {
                val tags = services.api.tags()
                if (tags is ApiResult.Ok) keep(found.copy(tags = tags.value))
            }
            launch {
                val people = mutableListOf<Person>()
                var cursor: String? = null
                var pages = 0
                do {
                    val page = services.api.people(cursor, minPhotos = 1) as? PeopleResult.Ok ?: break
                    people += page.value.people
                    cursor = page.value.nextCursor
                } while (cursor != null && ++pages < 100)
                keep(found.copy(people = people, loading = false))
            }
        }
    }
    return found
}

/**
 * The free row at the top of Photos (the owner's choice, 2026-12-28): at the right the magnifying glass that opens
 * [SearchPage], and furthest right the sorting icon that opens [SortMenu]; blue while that is open.
 */
@Composable
internal fun LibraryBar(
    onSort: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    sorting: Boolean = false,
    filtered: Boolean = false,
    /** The search is open: its icon is blue, as the sorting icon is while its box is open. */
    searching: Boolean = false,
    /** The room under the icons; less when a box hangs from them. */
    bottom: Dp = EdgePadding,
) {
    Row(
        // Right under the status bar, as the iPhone's own buttons stand (the owner, 2026-12-29).
        modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = bottom),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
        CircleButton(SearchSymbols.Search, stringResource(Res.string.search_all), onSearch, selected = searching, size = CircleSize, iconSize = IconSize)
        CircleButton(SearchSymbols.FilterList, stringResource(Res.string.search_filter), onSort, selected = sorting || filtered, size = CircleSize, iconSize = IconSize)
    }
}

/** Which of the photos are shown. */
internal enum class ItemFilter(val title: StringResource) {
    All(Res.string.items_all),
    Favourites(Res.string.items_favourites),
    Edited(Res.string.items_edited),
    SharedWithYou(Res.string.items_shared),
    SharedByMe(Res.string.items_shared_by_me),
    SharedToAlbum(Res.string.team_filter),
    NotInAlbum(Res.string.items_no_album),
    Photos(Res.string.items_photos),
    Live(Res.string.items_live),
    Videos(Res.string.items_videos),
    Screenshots(Res.string.items_screenshots);

    /** Whether it is one of the lines under Media Types. */
    val isMedia: Boolean get() = this == Photos || this == Live || this == Videos || this == Screenshots || this == Edited

    /** Whether it is one of the lines under Sharing. */
    val isSharing: Boolean get() = this == SharedWithYou || this == SharedByMe || this == SharedToAlbum

    fun shows(photo: Photo): Boolean = when (this) {
        All -> true
        Favourites -> photo.favorite
        Edited -> photo.edited
        SharedWithYou -> photo.sharedWithMe
        SharedByMe -> photo.sharedByMe
        SharedToAlbum -> photo.sharedIn.isNotEmpty()
        NotInAlbum -> !photo.inAlbum
        Photos -> photo.kind == MediaKind.Photo && !photo.isScreenshot
        Live -> photo.kind == MediaKind.Live
        Videos -> photo.kind == MediaKind.Video
        Screenshots -> photo.isScreenshot
    }
}

/** What the sorting box sets: the order, what is shown, and how. */
internal data class LibraryView(
    val byAdded: Boolean = false,
    /** The oldest first, instead of the newest. */
    val oldestFirst: Boolean = false,
    val filter: ItemFilter = ItemFilter.All,
    val mode: ViewMode = ViewMode.Filled,
    val screenshots: Boolean = true,
    /** With [ItemFilter.SharedToAlbum]: a group or "group/folder"; "" is every shared album. */
    val team: String = "",
    /** The person that is chosen in the filter, and the ids of the photos that they are in. */
    val person: String? = null,
    val personPhotos: Set<String> = emptySet(),
    /** The favorites stand first, each part by the time the photos were taken. */
    val favouritesFirst: Boolean = false,
) {
    /** The photos it shows, in the order they were taken or added. */
    fun apply(photos: List<Photo>): List<Photo> {
        val kept = photos.filter {
            filter.shows(it) &&
                (filter != ItemFilter.SharedToAlbum || team.isEmpty() || it.sharedIn.any { where -> where == team || where.startsWith("$team/") }) &&
                (person == null || it.id in personPhotos) &&
                (screenshots || !it.isScreenshot || filter == ItemFilter.Screenshots)
        }
        // The overview sorts by the time of a photo, so by date added it gets that time. It is only for showing.
        return if (byAdded) kept.map { it.copy(takenAtEpochMillis = it.addedAtEpochMillis) } else kept
    }
}

/** A tap on the chosen order turns it round; the other one starts with the newest first. */
private fun LibraryView.ordered(added: Boolean) =
    copy(byAdded = added, favouritesFirst = false, oldestFirst = added == byAdded && !favouritesFirst && !oldestFirst)

private fun LibraryView.favouritesOrdered() = copy(byAdded = false, favouritesFirst = true, oldestFirst = favouritesFirst && !oldestFirst)

/** What the box of [SortMenu] has in it. On the search page the order and the filter each have their own button. */
internal enum class SortPart { All, Order, Filter }

/**
 * The box of the sorting icon, after the one of the iPhone's own Library: Added or Captured, the filter and the media types. On the search page it also has what to search among, when [onKind] is given.
 */
@Composable
internal fun SortMenu(
    view: LibraryView,
    onView: (LibraryView) -> Unit,
    onDismiss: () -> Unit,
    kind: SearchKind? = null,
    onKind: ((SearchKind?) -> Unit)? = null,
    /** What stands over the box, at the top of the screen; without it the box is in the middle. */
    header: (@Composable () -> Unit)? = null,
    /** Years, Months or All, at the top of the box and one with it. */
    periods: (@Composable () -> Unit)? = null,
    /** The views as icons, under Years, Months and All. */
    views: (@Composable () -> Unit)? = null,
    part: SortPart = SortPart.All,
    teamAlbums: List<TeamAlbum> = emptyList(),
    /** The "Persons" of the filter. */
    persons: (@Composable () -> Unit)? = null,
    /** How the folders of an open album are ordered, at the bottom of its box; null where there is nothing to order. */
    order: AlbumOrder? = null,
    onOrder: (AlbumSort) -> Unit = {},
    /** The line with the days that the photos are of, in the box of a place. */
    dates: (@Composable () -> Unit)? = null,
    /** False on the page of the favorites, where neither the line nor the order of them has a meaning. */
    favourites: Boolean = true,
) {
    // Opened from the sorting icon at the top, the box is as wide as the large ones and hangs right under the icon (the
    // owner, 2026-12-29).
    BoxOverlay(onDismiss, header = header, cross = false, narrow = header == null, attached = header != null) {
        Stack(Modifier.rowPart().fillMaxWidth()) {
            if (periods != null) {
                periods()
            }
            if (views != null) {
                views()
            }
            if (part != SortPart.Filter) {
                // Added and Captured stand on one line; a tap on the chosen one turns the order round.
                PillChoice(
                    listOfNotNull(
                        stringResource(Res.string.sort_added),
                        stringResource(Res.string.sort_captured),
                        if (favourites) stringResource(Res.string.items_favourites) else null,
                    ),
                    if (view.favouritesFirst) 2 else if (view.byAdded) 0 else 1,
                    { onView(if (it == 2) view.favouritesOrdered() else view.ordered(added = it == 0)) },
                    Modifier.fillMaxWidth(),
                    arrow = if (view.oldestFirst) SearchSymbols.North else SearchSymbols.South,
                )
            }
            if (part == SortPart.All) BoxDivider()
            if (dates != null) {
                dates()
                BoxDivider()
            }
            if (part != SortPart.Order) {
                if (onKind != null) {
                    SearchKind.entries.forEach { MenuRow(stringResource(it.title), filter = it == kind) { onKind(it.takeIf { k -> k != kind }) } }
                    BoxDivider()
                }
                MenuHeading(stringResource(Res.string.items_filter))
                FilterLines(view, onView, teamAlbums, favourites, onDone = onDismiss)
                persons?.invoke()
            }
            if (order != null) {
                BoxDivider()
                Column(Modifier.fillMaxWidth()) {
                    ArrowRow(stringResource(Res.string.sort_date), order.ascending.takeIf { order.by == AlbumSort.Date }) { onOrder(AlbumSort.Date) }
                    ArrowRow(stringResource(Res.string.sort_name), order.ascending.takeIf { order.by == AlbumSort.Name }) { onOrder(AlbumSort.Name) }
                }
            }
        }
    }
}

/**
 * The lines of a filter, the same in every box that has one (the owner, 2026-12-31): the shared ones together under
 * Sharing, and Edited under Media Types. A chosen line closes the box through [onDone]; the screenshots are a switch and
 * keep it open.
 */
@Composable
internal fun FilterLines(
    view: LibraryView,
    onView: (LibraryView) -> Unit,
    teamAlbums: List<TeamAlbum>,
    favourites: Boolean,
    onDone: () -> Unit,
) {
    var sharing by remember { mutableStateOf(view.filter.isSharing) }
    var team by remember { mutableStateOf(view.filter == ItemFilter.SharedToAlbum) }
    var media by remember { mutableStateOf(view.filter.isMedia) }
    fun show(filter: ItemFilter) {
        onView(view.copy(filter = filter))
        onDone()
    }

    @Composable
    fun line(filter: ItemFilter, icon: ImageVector?, depth: Int = 0) {
        // "All Items" has no icon: its words stand where the icons of the others do, a little heavier, so that it stands out.
        val all = filter == ItemFilter.All
        Box(Modifier.rowPart().padding(start = TopIconSize * depth)) {
            MenuRow(stringResource(filter.title), filter = view.filter == filter, icon = icon, iconSlot = !all, weight = FontWeight.SemiBold.takeIf { all }) {
                show(filter)
            }
        }
    }
    line(ItemFilter.All, null)
    if (favourites) line(ItemFilter.Favourites, SearchSymbols.Favorite)
    MenuRow(stringResource(Res.string.items_sharing), icon = Symbols.Share, more = true, open = sharing) { sharing = !sharing }
    if (sharing) {
        line(ItemFilter.SharedWithYou, Symbols.Group, 1)
        line(ItemFilter.SharedByMe, Symbols.Share, 1)
        // The shared albums open a list of their own under their line.
        val added = ItemFilter.SharedToAlbum
        Box(Modifier.rowPart().padding(start = TopIconSize)) {
            MenuRow(stringResource(added.title), filter = view.filter == added, icon = Symbols.Group, more = true, open = team) { team = !team }
        }
        if (team) {
            @Composable
            fun pick(value: String, label: String, depth: Int) {
                Box(Modifier.rowPart().padding(start = TopIconSize * depth)) {
                    MenuRow(label, filter = view.filter == added && view.team == value) {
                        onView(view.copy(filter = added, team = value))
                        onDone()
                    }
                }
            }
            pick("", stringResource(added.title), 1)
            teamAlbums.forEach { album ->
                pick(album.group, album.name, 2)
                album.folders.forEach { pick("${album.group}/${it.path}", folderTitle(it.path), 2 + it.path.split('/').size) }
            }
        }
    }
    line(ItemFilter.NotInAlbum, SearchSymbols.NotInAlbum)
    MenuRow(stringResource(Res.string.items_media), icon = Symbols.PhotoLibrary, more = true, open = media) { media = !media }
    if (media) {
        ItemFilter.entries.filter { it.isMedia && it != ItemFilter.Edited }.forEach { line(it, null, 1) }
        line(ItemFilter.Edited, SearchSymbols.Tune, 1)
        // Whether the screenshots stand among the other photos (the owner, 2026-12-30).
        MenuHeading(stringResource(Res.string.view_show))
        MenuRow(stringResource(Res.string.items_screenshots), filter = view.screenshots, icon = SearchSymbols.Screenshot) {
            onView(view.copy(screenshots = !view.screenshots))
        }
    }
}

/** The days that are shown, as a line of a box: a tap opens the date picker, and the cross at a chosen period takes it away. */
@Composable
internal fun DatesRow(period: String?, onClear: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.rowPart().fillMaxWidth().height(PillHeight).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(period ?: stringResource(Res.string.geotags_dates), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        if (period != null) {
            ClearDates(onClear)
        } else {
            Icon(SearchSymbols.ChevronRight, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(IconSize))
        }
    }
}

/** The cross that takes the chosen days away, so that the photos of every day are shown (the owner, 2026-12-30). */
@Composable
internal fun ClearDates(onClear: () -> Unit) {
    Box(Modifier.size(PillHeight).clip(CircleShape).clickable(role = Role.Button, onClick = onClear), contentAlignment = Alignment.Center) {
        Icon(PeopleSymbols.Close, contentDescription = stringResource(Res.string.geotags_clear_dates), tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
    }
}

/** The name of a part of a box, as high and as large as the lines under it. */
@Composable
internal fun MenuHeading(title: String) {
    // The same heading in every box (the owner, 2026-12-30). Its room is given by [Stack].
    Text(title, color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = Modifier.headingPart().fillMaxWidth())
}

/** The mark of a choice, everywhere in the app: a square with a thin line, and a thick tick when chosen; never filled. */
@Composable
internal fun TickBox(chosen: Boolean) {
    Box(Modifier.size(18.dp).border(1.dp, PhotoPackColors.Edge, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
        if (chosen) {
            Canvas(Modifier.size(16.dp)) {
                val u = size.width / 24f
                val tick = Path().apply {
                    moveTo(4 * u, 12.5f * u)
                    lineTo(9 * u, 17.5f * u)
                    lineTo(20 * u, 6.5f * u)
                }
                drawPath(tick, PhotoPackColors.Brown, style = Stroke(4 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** The mark of a filter: an empty square with a thin line, and in the chosen one a brown tick as heavy as the icons. */
@Composable
internal fun FilterTick(chosen: Boolean) {
    Box(Modifier.size(TopIconSize), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(18.dp).border(1.dp, PhotoPackColors.Edge, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
            if (chosen) Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.requiredSize(IconSize))
        }
    }
}

/** The room of the mark in a line of a box, with [TickBox] at its left; empty for a line that is not a choice (null). */
@Composable
internal fun TickMark(chosen: Boolean?) {
    Box(Modifier.size(TopIconSize), contentAlignment = Alignment.CenterStart) { if (chosen != null) TickBox(chosen) }
}

/**
 * One line of a box: the tick of the chosen one, the icon, the name, and an arrow where more lines open under it. */
@Composable
internal fun MenuRow(
    title: String,
    chosen: Boolean? = null,
    icon: ImageVector? = null,
    more: Boolean = false,
    open: Boolean = false,
    /** Whether this filter is chosen: an empty square at the left, with a brown tick in it when so. Null: not a filter. */
    filter: Boolean? = null,
    /** False in a list where no row has an icon: the text then stands right after the tick. */
    iconSlot: Boolean = true,
    weight: FontWeight? = null,
    onClick: () -> Unit,
) {
    val ink = PhotoPackColors.Brown
    Row(
        // Cut with the corners of the tick box: a round pill would cut off the box at the left end.
        Modifier.rowPart().fillMaxWidth().height(PillHeight).clip(RoundedCornerShape(2.dp))
            .clickable(role = Role.Button, onClick = onClick).semantics { selected = chosen == true || filter == true },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (filter != null) FilterTick(filter) else TickMark(chosen)
        if (iconSlot) Box(Modifier.size(TopIconSize)) { if (icon != null) Icon(icon, contentDescription = null, tint = ink) }
        Text(title, color = ink, fontWeight = weight, modifier = Modifier.weight(1f))
        if (more) {
            Icon(SearchSymbols.ChevronRight, contentDescription = null, tint = ink, modifier = Modifier.size(IconSize).rotate(if (open) 90f else 0f))
        }
    }
}

/**
 * Choices side by side in one pill, as high as a text field: the chosen one is filled with the edge colour, its words
 * brown like the others (the owner, 2026-12-30). Every such row of the app is this one.
 */
@Composable
internal fun PillChoice(
    choices: List<String>,
    chosen: Int,
    onChoose: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The arrow of the chosen one, where the choice is an order. */
    arrow: ImageVector? = null,
) {
    Row(
        modifier
            .height(PillHeight)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .background(PhotoPackColors.Cream, CircleShape)
            .padding(3.dp),
    ) {
        choices.forEachIndexed { index, title ->
            val on = index == chosen
            Row(
                Modifier
                    .weight(if (choices.size > 2) title.length + 4f else 1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .then(if (on) Modifier.background(PhotoPackColors.Edge) else Modifier)
                    .semantics { selected = on }
                    .clickable(role = Role.Tab) { onChoose(index) },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, color = PhotoPackColors.Brown, maxLines = 1)
                if (on && arrow != null) Icon(arrow, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Years, Months or All in one pill on a line of its own. */
@Composable
internal fun PeriodPill(period: Zoom?, onPeriod: (Zoom?) -> Unit, modifier: Modifier) {
    val periods = listOf(Zoom.Year, Zoom.Month, null)
    PillChoice(
        listOf(stringResource(Res.string.period_years), stringResource(Res.string.period_months), stringResource(Res.string.period_all)),
        periods.indexOf(period),
        { onPeriod(periods[it]) },
        modifier,
    )
}

/**
 * The text field of the app: a pill 44 dp high, blue frame while it is in use and the edge colour otherwise, with [hint]
 * in it while it is empty. Every field of the app is this one (the owner, 2026-12-28). With [onOpen] nothing is typed
 * here: a touch opens the box that the typing is done in.
 */
@Composable
internal fun PillField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val brown = PhotoPackColors.Brown
    Row(
        modifier
            .fillMaxWidth()
            .height(PillHeight)
            .border(1.dp, if (focused) PhotoPackColors.RoyalBlue else PhotoPackColors.Edge, CircleShape)
            .background(PhotoPackColors.Cream, CircleShape)
            .then(if (onOpen == null) Modifier else Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onOpen))
            .padding(start = TextInset, end = if (trailing == null) TextInset else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, color = brown, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (onOpen == null) BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = brown),
                cursorBrush = SolidColor(PhotoPackColors.RoyalBlue),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = hint },
            )
        }
        trailing?.invoke()
    }
}

/**
 * The search field: the glass first, a cross that empties it while something is written, and the filter inside it at the
 * right, blue when [filtered]. With [menu] the filter is a box that drops down under its button; with [onFilter] the
 * caller opens its own.
 */
@Composable
internal fun SearchField(
    text: String,
    onText: (String) -> Unit,
    hint: StringResource,
    filtered: Boolean = false,
    onFilter: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    menu: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    val brown = PhotoPackColors.Brown
    val label = stringResource(Res.string.search_filter)
    val clear = stringResource(Res.string.menu_close)
    var dropped by remember { mutableStateOf(false) }
    val filters = onFilter != null || menu != null
    PillField(
        value = text,
        onValueChange = onText,
        hint = stringResource(hint),
        modifier = modifier,
        onOpen = onOpen,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        leading = {
            Icon(SearchSymbols.Search, contentDescription = null, tint = brown, modifier = Modifier.padding(end = 8.dp))
        },
        trailing = if (!filters && text.isEmpty()) null else {
            {
                if (text.isNotEmpty()) {
                    FieldButton(PeopleSymbols.Close, clear, brown) { onText("") }
                }
                if (filters) {
                    Box {
                        FieldButton(SearchSymbols.FilterList, label, if (filtered) PhotoPackColors.RoyalBlue else brown) {
                            focus.clearFocus()
                            if (menu != null) dropped = !dropped else onFilter?.invoke()
                        }
                        if (dropped && menu != null) FilterDrop({ dropped = false }) { menu { dropped = false } }
                    }
                }
            }
        },
    )
}

@Composable
internal fun FieldButton(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(PillHeight).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
    }
}

private val DropHeight = 420.dp

/** The box under a filter button: no cross, a blue line round the choices; the button or a touch outside closes it. */
@Composable
internal fun FilterDrop(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val below = with(LocalDensity.current) { (PillHeight + 4.dp).roundToPx() }
    Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, below), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        WindowVeil.Register()
        Column(
            Modifier
                .width(IntrinsicSize.Max)
                .heightIn(max = DropHeight)
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.RoyalBlue, BoxShape)
                .verticalScroll(rememberScrollState())
                .padding(EdgePadding),
            content = content,
        )
    }
}

/** "Persons", which opens to everybody with a name, A to Z. A tap on a name narrows to that person; on the chosen one, back. */
@Composable
internal fun PersonChoices(services: AppServices, chosen: String?, onChoose: (Person?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    MenuRow(stringResource(Res.string.filter_persons), icon = Symbols.Person, more = true, open = open) { open = !open }
    if (!open) return
    val source = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(source) { FaceImageLoader<ImageBitmap>(source, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    val people by produceState(emptyList<Person>(), services) {
        val found = mutableListOf<Person>()
        var cursor: String? = null
        var pages = 0
        do {
            val page = services.api.people(cursor, minPhotos = 1) as? PeopleResult.Ok ?: break
            found += page.value.people
            cursor = page.value.nextCursor
        } while (cursor != null && ++pages < 100)
        value = found.filter { !it.name.isNullOrBlank() }.sortedBy { it.name.orEmpty().lowercase() }
    }
    people.forEach { person ->
        val filled = person.id == chosen
        Row(
            Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape)
                .clickable(role = Role.Button) { onChoose(person.takeIf { !filled }) }
                .semantics { selected = filled }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterTick(filled)
            FaceCircle(person.coverFaceId, faces, Modifier.size(32.dp))
            Text(person.name.orEmpty(), color = PhotoPackColors.Brown, maxLines = 1)
        }
    }
}

/** The photos that a person is in, every page. */
internal suspend fun photosOf(services: AppServices, person: Person): List<Photo> {
    val photos = mutableListOf<Photo>()
    var cursor: String? = null
    var pages = 0
    do {
        val page = services.api.personPhotos(person.id, cursor, limit = 500) as? PeopleResult.Ok ?: break
        photos += page.value.photos
        cursor = page.value.nextCursor?.takeIf { it != cursor }
    } while (cursor != null && ++pages < 2_000)
    return photos
}

/** What a screen reader calls a view. */
internal fun viewLabel(mode: ViewMode): StringResource = when (mode) {
    ViewMode.Filled -> Res.string.view_filled
    ViewMode.Squares -> Res.string.view_squares
    ViewMode.ActualSize -> Res.string.view_actual_size
    ViewMode.Adapted -> Res.string.view_adapted
    ViewMode.Detail -> Res.string.view_detail
}

/**
 * The box of the filter: what to search among, and at the bottom, on its own, how the albums are ordered (the owner,
 * 2026-12-28). A tap on the chosen kind takes the choice away.
 */
@Composable
internal fun FilterBox(
    chosen: SearchKind?,
    sort: AlbumOrder,
    onSort: (AlbumSort) -> Unit,
    onDismiss: () -> Unit,
    services: AppServices,
    onPerson: (Person) -> Unit,
    onChoose: (SearchKind?) -> Unit,
) {
    BoxOverlay(onDismiss, cross = false, narrow = true) {
        Column(Modifier.fillMaxWidth()) {
            PersonChoices(services, null) { if (it != null) onPerson(it) }
            SearchKind.entries.filter { it != SearchKind.People }.forEach { kind ->
                val icon = when (kind) {
                    SearchKind.People -> Symbols.Person
                    SearchKind.Places -> Symbols.LocationOn
                    SearchKind.Albums -> Symbols.Folder
                    SearchKind.Tags -> SearchSymbols.Tag
                }
                val tint = PhotoPackColors.Brown
                Row(
                    Modifier.fillMaxWidth().height(PillHeight)
                        .clickable(role = Role.Button) { onChoose(kind.takeIf { it != chosen }) }
                        .semantics { selected = kind == chosen },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FilterTick(kind == chosen)
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(TopIconSize))
                    Text(stringResource(kind.title), color = tint)
                }
            }
        }
        BoxDivider()
        Column(Modifier.fillMaxWidth()) {
            ArrowRow(stringResource(Res.string.sort_date), sort.ascending.takeIf { sort.by == AlbumSort.Date }) { onSort(AlbumSort.Date) }
            ArrowRow(stringResource(Res.string.sort_name), sort.ascending.takeIf { sort.by == AlbumSort.Name }) { onSort(AlbumSort.Name) }
        }
    }
}

/**
 * The box of the sort icon, only as wide as its words and under the button, with no cross and no ticks: an arrow stands
 * at the chosen order, up for A–Z and down for newest first (the owner, 2026-12-29).
 */
@Composable
internal fun ArrowSortBox(anchor: Rect, orders: List<String>, chosen: Int, ascending: Boolean, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    var area by remember { mutableStateOf<Rect?>(null) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { area = it.boundsInWindow() }) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
        val own = area ?: return@Box
        val (top, end) = with(LocalDensity.current) {
            (anchor.bottom - own.top).toDp().coerceAtLeast(0.dp) to (own.right - anchor.right).toDp().coerceAtLeast(0.dp)
        }
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = top + 8.dp, end = end)
                .width(IntrinsicSize.Max)
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, BoxShape)
                .padding(EdgePadding),
        ) {
            orders.forEachIndexed { index, name -> ArrowRow(name, ascending.takeIf { index == chosen }) { onChoose(index) } }
        }
    }
}

/** A line of an order: the name, and right after the chosen one a thin arrow for the way it goes (the owner, 2026-12-29). */
@Composable
private fun ArrowRow(name: String, ascending: Boolean?, onClick: () -> Unit) {
    Row(
        Modifier.rowPart().fillMaxWidth().height(PillHeight).clickable(role = Role.Button, onClick = onClick).semantics { selected = ascending != null },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(name, color = PhotoPackColors.Brown, maxLines = 1)
        if (ascending != null) {
            val arrow = if (ascending) SearchSymbols.North else SearchSymbols.South
            Icon(arrow, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(18.dp))
        }
    }
}

/** The sort icon, blue while its box is open; it says where it stands, so that the box can hang under it. */
@Composable
internal fun SortButton(open: Boolean, onOpen: (Rect) -> Unit) {
    var at by remember { mutableStateOf(Rect.Zero) }
    CircleButton(
        SearchSymbols.SwapVert,
        stringResource(Res.string.sort),
        { onOpen(at) },
        Modifier.onGloballyPositioned { at = it.boundsInWindow() },
        selected = open,
    )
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
        all.own.filter { matches(it.name) }.map { FoundPlace(it.name, "", null, it.count, it.id) } + all.places?.countries.orEmpty().flatMap { c ->
            listOf(FoundPlace(c.name, c.code, null, c.count)) + c.places.map { FoundPlace("${it.name}, ${c.name}", c.code, it.name, it.count) }
        }.filter { matches(it.title) }
    } else {
        emptyList()
    }
    val foundAlbums = if (shows(SearchKind.Albums)) albums.filter { matches(it.title) }.sortedBy { it.sortName } else emptyList()
    val tags = if (shows(SearchKind.Tags)) all.tags.filter { matches(it.name) } else emptyList()

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = EdgePadding, end = EdgePadding, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(LineSpace),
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
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick), verticalArrangement = Arrangement.spacedBy(LineSpace)) {
        Text("$title · $count", color = PhotoPackColors.Brown, modifier = TextSides)
        BoxDivider()
    }
}

/** The photos of a place or a tag that was found, newest first. */
@Composable
internal fun FoundPhotos(
    services: AppServices,
    title: String,
    filters: List<PhotoFilter>,
    mode: ViewMode,
    onOpen: (Photo) -> Unit,
    onBack: () -> Unit,
    fixed: List<Photo> = emptyList(),
) {
    var photos by remember(filters, fixed) { mutableStateOf(fixed) }
    var loading by remember(filters, fixed) { mutableStateOf(filters.isNotEmpty()) }
    var failed by remember(filters, fixed) { mutableStateOf(false) }
    LaunchedEffect(filters) {
        for (filter in filters) {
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
        }
        loading = false
    }
    ScreenFrame(title = Res.string.search_results, onBack = onBack, name = title) {
        if (loading && photos.isEmpty()) {
            SkeletonGrid(3)
        } else if (failed && photos.isEmpty()) {
            Text(stringResource(Res.string.search_failed), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = TextInset).padding(EdgePadding))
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

/** Something the search page offers to open with one tap: its name and the photos it asks the NAS for. */
internal data class Suggestion(val title: String, val filters: List<PhotoFilter>)

/** The season of a month, as in the names of the suggestions. */
private fun season(month: Int): Int = (month % 12) / 3

private val SeasonNames = listOf(Res.string.season_winter, Res.string.season_spring, Res.string.season_summer, Res.string.season_autumn)

/** The season of the newest photo, the city with the most photos, and the trips of the newest year: what there is of them. */
@Composable
private fun suggestions(photos: List<Photo>, places: PlacesSummary?): List<Suggestion> {
    val newest = photos.maxByOrNull { it.takenAtEpochMillis }?.let { civilFromEpochMillis(it.takenAtEpochMillis, 0) } ?: return emptyList()
    val found = mutableListOf<Suggestion>()
    val countries = places?.countries.orEmpty()
    countries.flatMap { c -> c.places.map { c to it } }.maxByOrNull { it.second.count }?.let { (country, city) ->
        found += Suggestion(city.name, listOf(PhotoFilter(country = country.code, place = city.name)))
    }
    // Winter runs over the new year: December belongs to the winter that begins in it.
    val which = season(newest.month)
    val first = if (which == 0) 12 else which * 3
    val year = if (which == 0 && newest.month < 3) newest.year - 1 else newest.year
    val endYear = if (which == 0) year + 1 else year
    val endMonth = if (which == 0) 3 else first + 3
    fun start(y: Int, m: Int) = "$y-${m.toString().padStart(2, '0')}-01T00:00:00Z"
    found += Suggestion(
        stringResource(Res.string.suggest_season, stringResource(SeasonNames[which]), year),
        listOf(PhotoFilter(from = start(year, first), to = start(endYear, endMonth))),
    )
    // A trip is a photo taken in another country than the one with the most photos.
    val home = countries.maxByOrNull { it.count }?.code
    val abroad = countries.filter { it.code != home && it.first.take(4) <= "${newest.year}" && it.last.take(4) >= "${newest.year}" }
    if (abroad.isNotEmpty()) {
        found += Suggestion(
            stringResource(Res.string.suggest_trips, newest.year),
            abroad.map { PhotoFilter(country = it.code, from = start(newest.year, 1), to = start(newest.year + 1, 1)) },
        )
    }
    return found
}

/**
 * The search, in a box over the photos with the same shape and start height as the sorting box (the owner, 2026-12-28: no new
 * window). The close cross at the top left, "Recents", the search field with the filter in it and the sorting icon beside
 * it, and under them what was found or the suggestions. The box reaches to the bottom.
 */
@Composable
internal fun SearchPage(
    text: String,
    onText: (String) -> Unit,
    kind: SearchKind?,
    photos: List<Photo>,
    places: PlacesSummary?,
    viewed: List<Photo>,
    shared: List<Photo>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    onRecent: (String, List<Photo>) -> Unit,
    onSuggestion: (Suggestion) -> Unit,
    onSort: () -> Unit,
    filterMenu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
    filtered: Boolean,
    sorting: Boolean,
    onClose: () -> Unit,
    header: @Composable () -> Unit,
    results: @Composable (Modifier) -> Unit,
) {
    val brown = PhotoPackColors.Brown
    BoxOverlay(onClose, scrolls = false, header = header, attached = true, tall = true) {
        Text(
            stringResource(Res.string.search_recents),
            color = brown,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SearchField(text, onText, kind?.hint ?: Res.string.search_library, filtered = filtered || kind != null, menu = filterMenu, modifier = Modifier.weight(1f))
            CircleButton(SearchSymbols.SwapVert, stringResource(Res.string.sort), onSort, selected = sorting)
        }
        if (text.isNotBlank() || kind != null) {
            results(Modifier.weight(1f, fill = false))
        } else {
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Res.string.search_viewed to viewed, Res.string.search_shared to shared).forEach { (title, list) ->
                        val name = stringResource(title)
                        if (list.isNotEmpty()) RecentCard(name, list.first(), thumbnails) { onRecent(name, list) }
                    }
                }
                Column(Modifier.padding(top = if (viewed.isEmpty() && shared.isEmpty()) 0.dp else 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions(photos, places).forEach { suggestion ->
                        val shape = RoundedCornerShape(16.dp)
                        Box(
                            Modifier
                                .height(PillHeight)
                                .clip(shape)
                                .border(1.dp, PhotoPackColors.Edge, shape)
                                .clickable(role = Role.Button) { onSuggestion(suggestion) }
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(suggestion.title, color = brown, maxLines = 1)
                        }
                    }
                }
                // The keyboard lies over the box; this room lets the last lines be scrolled up from under it.
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime))
            }
        }
    }
}

/** A square card with a photo and its name over the lower part of it. */
@Composable
private fun RecentCard(title: String, cover: Photo, thumbnails: ThumbnailLoader<ImageBitmap>, onClick: () -> Unit) {
    val picture by rememberThumbnail(cover.id, thumbnails, ready = { thumbnails.ready(cover.id, ThumbSize.Medium, ThumbFit.Square, cover.turn) }, none = { thumbnails.hasNone(cover.id, ThumbSize.Medium, ThumbFit.Square, cover.turn) }) { thumbnails.load(cover.id, ThumbSize.Medium, ThumbFit.Square, cover.turn) }
    Box(
        Modifier.size(116.dp).clip(RoundedCornerShape(16.dp)).background(PhotoPackColors.Edge).loadingGradient(picture.loading).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        picture.image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to PhotoPackColors.Brown)))
        Text(title, color = PhotoPackColors.Cream, modifier = Modifier.padding(12.dp))
    }
}
