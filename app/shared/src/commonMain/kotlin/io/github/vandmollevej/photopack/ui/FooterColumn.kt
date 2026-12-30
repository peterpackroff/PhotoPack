package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.net.Person
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Dp
import io.github.vandmollevej.photopack.domain.AlbumOrder
import io.github.vandmollevej.photopack.domain.AlbumSort
import io.github.vandmollevej.photopack.domain.FoundKind
import io.github.vandmollevej.photopack.domain.sortedFor
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.domain.MAX_ALBUMS
import io.github.vandmollevej.photopack.domain.MAX_TOOLS
import io.github.vandmollevej.photopack.domain.Spot
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.Footer
import io.github.vandmollevej.photopack.domain.FooterItem
import io.github.vandmollevej.photopack.domain.FooterTool
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal fun FooterTool.icon(): ImageVector = when (this) {
    FooterTool.Photos -> Symbols.PhotoLibrary
    FooterTool.Albums -> Symbols.Folder
    FooterTool.Shared -> Symbols.Group
    FooterTool.Sharing -> Symbols.Share
    FooterTool.SharedItems -> Symbols.FolderShared
    FooterTool.Geotags -> Symbols.LocationOn
    FooterTool.People -> Symbols.Person
    FooterTool.FaceTraining -> Symbols.Face
}

internal fun FooterTool.title(): StringResource = when (this) {
    FooterTool.Photos -> Res.string.tab_photos
    FooterTool.Albums -> Res.string.tab_albums
    FooterTool.Shared -> Res.string.tab_shared
    FooterTool.Sharing -> Res.string.menu_sharing
    FooterTool.SharedItems -> Res.string.menu_shared_items
    FooterTool.Geotags -> Res.string.menu_geotags
    FooterTool.People -> Res.string.menu_people
    FooterTool.FaceTraining -> Res.string.menu_face_training
}

/** The button that is being dragged while the left column is edited, and where the buttons of the column are. */
internal class FooterDrag {
    var item by mutableStateOf<FooterItem?>(null)
    var at by mutableStateOf(Offset.Zero)

    /** The places of the buttons on the screen, the room between two places, and the height of one place. */
    var column = Rect.Zero
    var gap = 0f
    var pitch = 1f

    /** Where the button under the finger would land, or null when the finger is away from the column. */
    fun spot(footer: Footer, reach: Float): Spot? {
        val dragged = item ?: return null
        val inColumn = at.x <= column.right + reach && at.y >= column.top - reach && at.y <= column.bottom + reach
        if (!inColumn) return null
        // The functions stand at the top and the albums right below them; the free places are under them all.
        val first = if (dragged is FooterItem.Tool) 0 else footer.tools.size
        return footer.spot(dragged, (at.y - column.top + gap / 2) / pitch - first)
    }

    /** The column after the finger is lifted: the button is placed, moved or, away from the column, taken away. */
    fun dropped(footer: Footer, reach: Float): Footer {
        val dragged = item ?: return footer
        val spot = spot(footer, reach)
        item = null
        if (spot != null) return footer.drop(dragged, spot)
        return if (footer.items.any { it.key == dragged.key }) footer.remove(dragged.key) else footer
    }
}

/** The row of [item] in [column]: the functions from the top, then the albums with no room between. */
private fun rowOf(item: FooterItem, column: Footer): Int = if (item is FooterItem.Tool) {
    column.tools.indexOfFirst { it.key == item.key }
} else {
    column.tools.size + column.albums.indexOfFirst { it.key == item.key }
}

/** The places for functions while the column is edited: those in use and, while there is room, a free one. */
internal fun toolRows(footer: Footer): Int = (footer.tools.size + 1).coerceAtMost(MAX_TOOLS)

/**
 * Moving a finger on the element drags [item]; with [afterHold] the finger must be held still first, so that a list under it
 * can still be scrolled.
 */
@Composable
private fun Modifier.draggedAs(item: FooterItem, drag: FooterDrag, afterHold: Boolean, onDrop: () -> Unit): Modifier {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val current by rememberUpdatedState(item)
    val drop by rememberUpdatedState(onDrop)
    return onGloballyPositioned { coordinates = it }
        .pointerInput(item.key, drag, afterHold) {
            val start: (Offset) -> Unit = { position ->
                coordinates?.let {
                    drag.at = it.localToRoot(position)
                    drag.item = current
                }
            }
            // The place on the screen, not the sum of the moves: the element itself may move while it is dragged.
            val move: (PointerInputChange, Offset) -> Unit = { change, _ ->
                change.consume()
                coordinates?.let { drag.at = it.localToRoot(change.position) }
            }
            if (afterHold) {
                detectDragGesturesAfterLongPress(onDragStart = start, onDrag = move, onDragEnd = { drop() }, onDragCancel = { drag.item = null })
            } else {
                detectDragGestures(onDragStart = start, onDrag = move, onDragEnd = { drop() }, onDragCancel = { drag.item = null })
            }
        }
}

/**
 * The face of a button of the left column: round. A function shows its symbol; an album shows the album symbol with
 * its first photo in it.
 */
@Composable
internal fun FooterFace(
    item: FooterItem,
    selected: Boolean,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    modifier: Modifier = Modifier,
    size: Dp = CircleSize,
) {
    val shrunk = size / CircleSize
    val look = if (selected) {
        Modifier.glass(PhotoPackColors.RoyalBlue)
    } else {
        Modifier.glass(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, CircleShape)
    }
    val tint = if (selected) PhotoPackColors.Cream else PhotoPackColors.Brown
    Box(modifier.size(size).clip(CircleShape).then(look), contentAlignment = Alignment.Center) {
        when (item) {
            is FooterItem.Tool -> Icon(item.tool.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(IconSize * shrunk))
            is FooterItem.Found -> Icon(item.kind.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(IconSize * shrunk))
            is FooterItem.Pinned -> Box(Modifier.size(28.dp * shrunk), contentAlignment = Alignment.Center) {
                Icon(Symbols.Folder, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp * shrunk))
                // The photo covers the inside of the album symbol (240..720 across and 160..800 down, of 960).
                if (item.cover != null) Thumb(item.cover, thumbnails, Modifier.size(width = 14.dp * shrunk, height = 19.dp * shrunk))
            }
        }
    }
}

@Composable
internal fun footerLabel(item: FooterItem): String = when (item) {
    is FooterItem.Tool -> stringResource(item.tool.title())
    is FooterItem.Pinned -> item.title
    is FooterItem.Found -> item.name
}

private fun FoundKind.icon() = when (this) {
    FoundKind.Person -> Symbols.Person
    FoundKind.Place -> Symbols.LocationOn
    FoundKind.Tag -> SearchSymbols.Tag
}

/** The width of a function in the editor, with its name under it. */
private val ToolWidth = 72.dp

// The jiggle, the cross and the dashed outline are those of the button editor of See You Cal.
private val CrossSize = 20.dp
private val CrossIconSize = 13.dp
private const val JiggleDegrees = 1.4f
private const val JiggleMillis = 80

/** The scale of a button that the one under the finger is about to replace. */
private const val ReplacedScale = 0.6f

private fun Modifier.dashedCircle(color: Color): Modifier = drawBehind {
    val width = 1.dp.toPx()
    drawCircle(
        color,
        radius = (size.minDimension - width) / 2,
        style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * width, 3 * width))),
    )
}

/**
 * The buttons of the left column below the burger button. A tap chooses one, holding it starts editing the column. While it
 * is edited the buttons shake and have a cross that takes them away, the free places are dashed circles below the
 * buttons (so the column moves up by the free places), and a dragged button shows where it lands: between two buttons they move apart
 * round a blue dashed circle; on top of one, that one shrinks inside a blue dashed circle.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FooterStack(
    footer: Footer,
    size: Dp,
    gap: Dp,
    editing: Boolean,
    drag: FooterDrag,
    reach: Float,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    selected: (FooterItem) -> Boolean,
    onClick: (FooterItem) -> Unit,
    onHold: () -> Unit,
    onRemove: (String) -> Unit,
    onDrop: () -> Unit,
) {
    val rows = if (editing) toolRows(footer) + MAX_ALBUMS else footer.items.size

    val dragged = if (editing) drag.item else null
    val spot = if (dragged == null) null else drag.spot(footer, reach)
    // The column as it will be, while the finger is between two buttons; on top of one nothing moves.
    val next = if (dragged != null && spot is Spot.Between) footer.drop(dragged, spot) else footer
    val replaced = if (dragged != null && spot is Spot.Onto) {
        footer.group(dragged).getOrNull(spot.index)?.key?.takeIf { it != dragged.key }
    } else {
        null
    }
    // The row of the blue circle: the room made for the dragged button, or the button it replaces.
    val target = when {
        replaced != null -> footer.items.firstOrNull { it.key == replaced }?.let { rowOf(it, footer) }
        dragged != null && spot is Spot.Between && next.items.any { it.key == dragged.key } -> rowOf(next.items.first { it.key == dragged.key }, next)
        else -> null
    }

    val pitch = with(LocalDensity.current) { (size + gap).toPx() }
    drag.pitch = pitch
    drag.gap = with(LocalDensity.current) { gap.toPx() }
    val jiggle = if (editing) {
        rememberInfiniteTransition().animateFloat(
            initialValue = -JiggleDegrees,
            targetValue = JiggleDegrees,
            animationSpec = infiniteRepeatable(tween(JiggleMillis, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)), RepeatMode.Reverse),
        )
    } else {
        null
    }

    Box(
        Modifier
            .size(width = size, height = (size + gap) * rows - gap)
            .onGloballyPositioned { drag.column = it.boundsInRoot() },
    ) {
        if (editing) {
            val taken = next.items.filter { it.key != dragged?.key }.map { rowOf(it, next) }.toSet()
            for (row in 0 until rows) {
                if (row !in taken && row != target) {
                    Box(Modifier.offset { IntOffset(0, (row * pitch).roundToInt()) }.size(size).dashedCircle(PhotoPackColors.Edge))
                }
            }
        }
        footer.items.forEach { item ->
            key(item.key) {
                val label = footerLabel(item)
                val shown = next.items.any { it.key == item.key }
                val row = if (shown) rowOf(item, next) else rowOf(item, footer)
                val y by animateIntAsState((row * pitch).roundToInt())
                val scale by animateFloatAsState(if (item.key == replaced) ReplacedScale else 1f)
                // A box that the shortcut opens shows it again, over its blur, as the chosen one.
                val opening = triggering({ onClick(item) }) { place, close ->
                    FooterFace(item, true, thumbnails, place.clip(CircleShape).clickable(role = Role.Button, onClick = close))
                }
                val act = if (editing) {
                    Modifier.draggedAs(item, drag, afterHold = false, onDrop)
                } else {
                    Modifier.combinedClickable(role = Role.Button, onClick = opening.click, onLongClick = onHold)
                }
                // The dragged button keeps its place in the layout, unseen, so that the finger is not lost.
                val hidden = item.key == dragged?.key || !shown
                Box(
                    Modifier
                        .offset { IntOffset(0, y) }
                        .then(opening.place)
                        .size(size)
                        .graphicsLayer {
                            alpha = if (hidden) 0f else 1f
                            rotationZ = jiggle?.value ?: 0f
                        },
                ) {
                    FooterFace(
                        item,
                        selected(item),
                        thumbnails,
                        Modifier
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .semantics {
                                contentDescription = label
                                this.selected = selected(item)
                            }
                            .then(act),
                        size,
                    )
                    if (editing && dragged == null && footer.canRemove(item.key)) {
                        val remove = stringResource(Res.string.footer_remove, label)
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .size(CrossSize)
                                .clip(CircleShape)
                                .background(PhotoPackColors.Brown)
                                .semantics { contentDescription = remove }
                                .clickable(role = Role.Button) { onRemove(item.key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(CrossIconSize))
                        }
                    }
                }
            }
        }
        if (target != null) {
            Box(Modifier.offset { IntOffset(0, (target * pitch).roundToInt()) }.size(size).dashedCircle(PhotoPackColors.RoyalBlue))
        }
    }
}

/**
 * Editing the left column (requirement R46): the functions at the top, then a line with "Albums" in the middle, a search
 * field and the albums, which alone scroll, with "Done" at the bottom. A tap on one puts it in the first free
 * place; holding it drags it to a place of its own choosing. The column is to the left of this.
 */
@Composable
internal fun FooterEditor(
    services: AppServices,
    albums: List<Album>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    found: Searchable,
    faces: FaceImageLoader<ImageBitmap>,
    sort: AlbumOrder,
    onSort: (AlbumSort) -> Unit,
    drag: FooterDrag,
    onAdd: (FooterItem) -> Unit,
    onDrop: () -> Unit,
    onDone: () -> Unit,
    /** What stands where the albums would, while there are none to show. */
    noAlbums: (@Composable (Modifier) -> Unit)? = null,
) {
    var search by remember { mutableStateOf("") }
    // What the filter has chosen to list: the albums to begin with.
    var kind by remember { mutableStateOf<SearchKind?>(null) }
    var filterOpen by remember { mutableStateOf(false) }
    // The search is made in a box over the editor.
    var searchOpen by remember { mutableStateOf(false) }
    val closeSearch = {
        searchOpen = false
        search = ""
    }
    if (searchOpen || filterOpen) {
        SystemBack { if (filterOpen) filterOpen = false else closeSearch() }
    }
    Box {
        Column(
            Modifier
                .fillMaxSize()
                .then(if (searchOpen || filterOpen) Modifier.blur(BackgroundBlur) else Modifier)
                .background(PhotoPackColors.Cream)
                .safeDrawingPadding()
                // As much room to the left column as the column has to the edge of the screen.
                .padding(start = BottomPadding * 2 + CircleSize, end = EdgePadding, top = EdgePadding, bottom = EdgePadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Three to a row, the third at the right edge; a short row keeps the same columns.
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FooterTool.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { tool ->
                            val item = FooterItem.Tool(tool)
                            val title = stringResource(tool.title())
                            Column(
                                Modifier.width(ToolWidth)
                                    .semantics { contentDescription = title }
                                    .draggedAs(item, drag, afterHold = true, onDrop)
                                    .clickable(role = Role.Button) { onAdd(item) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FooterFace(item, false, thumbnails)
                                Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.width(ToolWidth)) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
                Text(stringResource(Res.string.tab_albums), color = PhotoPackColors.Brown)
                HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
            }
            val listed = kind ?: SearchKind.Albums
            SearchField(
                "",
                {},
                kind?.hint ?: Res.string.footer_search_albums,
                filtered = kind != null,
                onFilter = { filterOpen = true },
                modifier = Modifier.fillMaxWidth(),
                onOpen = { searchOpen = true },
            )
            // A shortcut that can be tapped into the column, or held and dragged to a place in it.
            @Composable
            fun Modifier.shortcut(item: FooterItem) = draggedAs(item, drag, afterHold = true, onDrop).clickable(role = Role.Button) { onAdd(item) }
            if (listed == SearchKind.Albums && noAlbums != null) {
                noAlbums(Modifier.weight(1f).fillMaxWidth())
            } else {
                ShortcutGrid(listed, "", albums, found, thumbnails, faces, sort, Modifier.weight(1f)) { Modifier.shortcut(it) }
            }
            PillButton(Res.string.footer_done, onDone, Modifier.fillMaxWidth())
        }
        if (searchOpen && !filterOpen) {
            // Beside the left column, which stays in use: what is found can be dragged into it.
            Box(Modifier.padding(start = EdgePadding + CircleSize)) {
                AlbumSearchBox(
                    search,
                    { search = it },
                    kind,
                    onClose = closeSearch,
                    menu = { close ->
                        AlbumFilterRows(services, kind, { kind = it; search = ""; close() }) {
                            kind = SearchKind.People
                            search = it.name.orEmpty()
                            close()
                        }
                    },
                ) { modifier ->
                    if ((kind ?: SearchKind.Albums) == SearchKind.Albums && noAlbums != null) {
                        noAlbums(modifier)
                    } else {
                        ShortcutGrid(kind ?: SearchKind.Albums, search, albums, found, thumbnails, faces, sort, modifier) { item ->
                            Modifier.draggedAs(item, drag, afterHold = true, onDrop).clickable(role = Role.Button) { onAdd(item) }
                        }
                    }
                }
            }
        }
        if (filterOpen) {
            FilterBox(
                kind,
                sort,
                onSort = {
                    onSort(it)
                    filterOpen = false
                },
                onDismiss = { filterOpen = false },
                services = services,
                onPerson = {
                    kind = SearchKind.People
                    search = it.name.orEmpty()
                    filterOpen = false
                    searchOpen = true
                },
                onChoose = {
                    kind = it
                    search = ""
                    filterOpen = false
                },
            )
        }
    }
}

/** The box that albums, and what else the filter chooses, are searched in: the close cross at the top left, the field, the found. */
@Composable
internal fun AlbumSearchBox(
    text: String,
    onText: (String) -> Unit,
    kind: SearchKind?,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
    onClose: () -> Unit,
    results: @Composable (Modifier) -> Unit,
) {
    BoxOverlay(onClose, scrolls = false) {
        SearchField(text, onText, kind?.hint ?: Res.string.footer_search_albums, filtered = kind != null, menu = menu, modifier = Modifier.fillMaxWidth())
        results(Modifier.weight(1f, fill = false))
    }
}

/** The filter of the albums' search: what to search among, and the persons. */
@Composable
internal fun AlbumFilterRows(services: AppServices, kind: SearchKind?, onKind: (SearchKind?) -> Unit, onPerson: (Person) -> Unit) {
    PersonChoices(services, null) { if (it != null) onPerson(it) }
    SearchKind.entries.filter { it != SearchKind.People }.forEach {
        MenuRow(stringResource(it.title), filter = it == kind) { onKind(it.takeIf { k -> k != kind }) }
    }
}

/** What there is of the [listed] kind with [search] in its name, each one as a shortcut. */
@Composable
internal fun ShortcutGrid(
    listed: SearchKind,
    search: String,
    albums: List<Album>,
    found: Searchable,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    faces: FaceImageLoader<ImageBitmap>,
    sort: AlbumOrder,
    modifier: Modifier,
    shortcut: @Composable (FooterItem) -> Modifier,
) {
    fun matches(name: String) = name.contains(search.trim(), ignoreCase = true)
    // A new order starts at the top.
    val state = remember(listed, sort) { LazyGridState() }
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(if (listed == SearchKind.People) 3 else if (listed == SearchKind.Albums) 2 else 1),
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (listed == SearchKind.Places || listed == SearchKind.Tags) LineSpace else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (listed) {
            SearchKind.Albums -> items(albums.filter { matches(it.title) }.sortedFor(sort), key = { it.key }) { album ->
                val item = FooterItem.Pinned(album.folderId, album.path, album.title, album.covers.firstOrNull())
                AlbumTile(album, thumbnails, shortcut(item))
            }
            SearchKind.People -> items(found.people.filter { p -> p.name?.let(::matches) == true }, key = { it.id }) { person ->
                val item = FooterItem.Found(FoundKind.Person, person.id, person.name.orEmpty(), person.coverFaceId.orEmpty())
                Column(shortcut(item), horizontalAlignment = Alignment.CenterHorizontally) {
                    FaceCircle(person.coverFaceId, faces, Modifier.fillMaxWidth())
                    Text(item.name, color = PhotoPackColors.Brown, maxLines = 1)
                }
            }
            SearchKind.Places -> {
                val places = found.places?.countries.orEmpty().flatMap { country ->
                    listOf(FooterItem.Found(FoundKind.Place, country.code, country.name)) +
                        country.places.map { FooterItem.Found(FoundKind.Place, country.code, it.name, it.name) }
                }.filter { matches(it.name) }
                items(places, key = { it.key }) { item -> ShortcutRow(item.name, shortcut(item)) }
            }
            SearchKind.Tags -> items(found.tags.filter { matches(it.name) }, key = { it.name }) { tag ->
                val item = FooterItem.Found(FoundKind.Tag, tag.name, tag.name)
                ShortcutRow(item.name, shortcut(item))
            }
        }
    }
}

/** A place or a tag in the editor: its name with a line under it, as in the search. */
@Composable
private fun ShortcutRow(name: String, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LineSpace)) {
        Text(name, color = PhotoPackColors.Brown)
        BoxDivider(0.dp)
    }
}

/** The button under the finger while it is dragged. */
@Composable
internal fun DraggedButton(drag: FooterDrag, thumbnails: ThumbnailLoader<ImageBitmap>) {
    val item = drag.item ?: return
    val half = with(LocalDensity.current) { (CircleSize / 2).toPx() }
    FooterFace(
        item,
        true,
        thumbnails,
        Modifier.offset { IntOffset((drag.at.x - half).roundToInt(), (drag.at.y - half).roundToInt()) },
    )
}
