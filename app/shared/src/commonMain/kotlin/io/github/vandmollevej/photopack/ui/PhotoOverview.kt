package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import io.github.vandmollevej.photopack.domain.dragScrollShare
import io.github.vandmollevej.photopack.domain.markedByDrag
import io.github.vandmollevej.photopack.domain.pinchedColumns
import io.github.vandmollevej.photopack.domain.StandardColumns
import kotlin.math.abs
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.kind_live
import io.github.vandmollevej.photopack.resources.viewer_live
import io.github.vandmollevej.photopack.resources.kind_photo
import io.github.vandmollevej.photopack.resources.kind_video
import io.github.vandmollevej.photopack.resources.team_filter
import io.github.vandmollevej.photopack.resources.viewer_favorite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.MonthNames
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Section
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.domain.Zoom
import io.github.vandmollevej.photopack.domain.aspect
import io.github.vandmollevej.photopack.domain.byTime
import io.github.vandmollevej.photopack.domain.favouritesFirst
import io.github.vandmollevej.photopack.domain.groupTimeline
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.theme.PhotoPackColors

/**
 * The overview of all photos, newest at the top, in one section per [period] when one is chosen, else per day when [mode] says so (requirements R7, R39, R40, R43 and R71).
 * Nothing is marked to begin with, and a tap opens the photo through [onOpen]. Holding a finger on a photo starts marking: every
 * photo then shows a circle at its top left, a tap marks or unmarks, and unmarking the last one ends the marking. With
 * [tapSelects] the circles are always there and a tap always marks (for screens that pick photos).
 * Each photo keeps its real shape but draws nothing until its thumbnail has come from the server, and stays blank when the
 * server has none (a video, a format it cannot read).
 */
@Composable
fun PhotoOverview(
    photos: List<Photo>,
    mode: ViewMode,
    selection: Selection,
    onSelectionChange: (Selection) -> Unit,
    thumbnails: ThumbnailLoader<ImageBitmap>? = null,
    onOpen: ((Photo) -> Unit)? = null,
    tapSelects: Boolean = false,
    bottomPadding: Dp = 0.dp,
    modifier: Modifier = Modifier,
    period: Zoom? = null,
    /** Which page this is, such as an album. Another page, view or period begins with the pictures in the standard size again. */
    page: Any? = null,
    /** A year or a month ("2026" or "2026-12") to stand at when the sections are ready; [onJumped] is then called. */
    jumpTo: String? = null,
    onJumped: () -> Unit = {},
    /** Full lines that stand above the photos and scroll with them, such as the albums inside an album. */
    top: List<@Composable () -> Unit> = emptyList(),
    /** Each title stands in a dividing line, as in the photos of a place. */
    ruledTitles: Boolean = false,
    /** Room above the first photo, for a list that goes on under the status bar and the top buttons. */
    topPadding: Dp = 0.dp,
    oldestFirst: Boolean = false,
    /** What else orders or filters the list; when it or [oldestFirst] changes, the list starts at the top again. */
    order: Any? = null,
    /** Photos under names of their own, in this order, in place of the sections by date. */
    groups: List<Pair<String, List<Photo>>>? = null,
    /** The favorites stand first: in one run of their own order where the days have no names, else first in each section. */
    favouritesFirst: Boolean = false,
) {
    // The photos change page by page while they are read, and grouping many thousands takes long enough to make scrolling
    // jerk, so it is done away from the main thread. What was there stays until the new grouping is ready.
    // The order goes with the sections, so that the list moves to the top when the newly ordered ones are there.
    val asked = listOf(order, favouritesFirst) to oldestFirst
    val grouped by produceState(Grouped(asked, emptyList()), photos, mode.byDay, period, oldestFirst, order, groups, favouritesFirst) {
        value = withContext(Dispatchers.Default) {
            val made = when {
                photos.isEmpty() -> emptyList()
                groups != null -> groups.mapIndexed { index, (name, list) -> Section("$GroupKey$index$GroupKey$name", list.byTime(oldestFirst)) }
                period != null -> groupTimeline(photos, period, oldestFirst = oldestFirst)
                favouritesFirst -> listOf(Section(OneRun, photos.byTime(oldestFirst).favouritesFirst()))
                mode.byDay -> groupTimeline(photos, Zoom.Day, oldestFirst = oldestFirst)
                else -> listOf(Section(OneRun, photos.byTime(oldestFirst)))
            }
            Grouped(asked, if (favouritesFirst) made.map { Section(it.key, it.photos.favouritesFirst()) } else made)
        }
    }
    val shownOrder = grouped.order
    val sections = grouped.sections
    // Two fingers change the size of the pictures (the owner, 2026-12-30). It is not kept: every view begins with what is chosen under Settings.
    val standard = LocalStandardColumns.current
    var columns by remember(mode, period, page, standard) { mutableIntStateOf(standard) }
    val across = if (mode == ViewMode.Detail) 1 else columns
    val padding = PaddingValues(start = 8.dp, top = topPadding, end = 8.dp, bottom = bottomPadding)
    val drag = remember { DragMarking<String>() }
    val ordered = grouped.ids
    val cell: @Composable (Photo) -> Unit = { photo ->
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            PhotoCell(
                photo = photo,
                mode = mode,
                selected = photo.id in selection.ids,
                selecting = tapSelects || selection.isSelecting,
                thumbnails = thumbnails,
                onTap = {
                    if (tapSelects || selection.isSelecting) onSelectionChange(selection.toggle(photo.id)) else onOpen?.invoke(photo)
                },
                modifier = Modifier.dragMarkingCell(drag, photo.id),
            )
        }
    }
    // The newest photo is at the top (the owner's choice, 2026-12-28), and the rows fill from the right, away from the buttons
    // at the left; each cell is still left to right. A new period, order or filter starts at the top again.
    val gridState = remember(period, shownOrder) { LazyGridState() }
    val staggeredState = remember(period, shownOrder) { LazyStaggeredGridState() }
    // Pages that are still coming can put photos above the first one (by date added, or oldest first). The grid would
    // follow the photo it showed, away into the middle of the library, so a list that is at the top stays there.
    remember(sections) {
        if (jumpTo == null) {
            Snapshot.withoutReadObservation {
                if (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) gridState.requestScrollToItem(0)
                if (staggeredState.firstVisibleItemIndex == 0 && staggeredState.firstVisibleItemScrollOffset == 0) staggeredState.requestScrollToItem(0)
            }
        }
    }
    // The pictures just above and below the screen are read into memory, so that they are there when they scroll into view.
    if (thumbnails != null) {
        LaunchedEffect(thumbnails, grouped, mode, across, top.size, gridState, staggeredState) {
            val line = grouped.line
            coroutineScope {
                val coming = HashMap<String, Job>()
                snapshotFlow {
                    val first = if (mode == ViewMode.ActualSize) staggeredState.firstVisibleItemIndex else gridState.firstVisibleItemIndex
                    (first - top.size).coerceAtLeast(0) / across
                }.collect { row ->
                    val from = (row * across - minOf(RowsBehind * across, MostAhead / 2)).coerceIn(0, line.size)
                    val to = (row * across + minOf(RowsAhead * across, MostAhead)).coerceIn(from, line.size)
                    val near = line.subList(from, to).filterNotNull()
                    val ids = near.mapTo(HashSet()) { it.id }
                    val gone = coming.filter { (id, job) -> id !in ids || job.isCompleted }
                    gone.forEach { (id, job) ->
                        job.cancel()
                        coming.remove(id)
                    }
                    for (photo in near) {
                        if (photo.id in coming) continue
                        val thumb = thumbOf(photo, mode)
                        if (thumbnails.ready(photo.id, thumb.size, thumb.fit, thumb.turn) != null) continue
                        coming[photo.id] = launch { thumbnails.load(photo.id, thumb.size, thumb.fit, thumb.turn) }
                    }
                }
            }
        }
    }
    LaunchedEffect(jumpTo, sections) {
        val wanted = jumpTo ?: return@LaunchedEffect
        val index = indexOf(sections, wanted, period) ?: return@LaunchedEffect
        if (mode == ViewMode.ActualSize) staggeredState.scrollToItem(index) else gridState.scrollToItem(index)
        onJumped()
    }
    val homeArea = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val marking = Modifier.dragMarking(
        drag = drag,
        ordered = ordered,
        marked = selection.ids,
        selecting = tapSelects || selection.isSelecting,
        list = if (mode == ViewMode.ActualSize) staggeredState else gridState,
        topCovered = topPadding,
        bottomCovered = homeArea,
        onMarked = { onSelectionChange(Selection(it)) },
    )
    val sizing = if (mode == ViewMode.Detail) Modifier else Modifier.pinchColumns(columns, busy = { drag.active }) { columns = it }
    Box(modifier.fillMaxSize().then(sizing)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            // Only the views with pictures of different heights need the staggered grid, which is much heavier to scroll.
            if (mode == ViewMode.ActualSize) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(across),
                    state = staggeredState,
                    contentPadding = padding,
                    modifier = Modifier.fillMaxSize().then(marking),
                    verticalItemSpacing = 4.dp,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    top.forEachIndexed { index, line ->
                        item(key = "top-$index", span = StaggeredGridItemSpan.FullLine) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { line() }
                        }
                    }
                    sections.forEach { section ->
                        if (section.key != OneRun) {
                            item(key = "header-${section.key}", span = StaggeredGridItemSpan.FullLine) { DayTitle(section.key, ruledTitles) }
                        }
                        items(section.photos, key = { it.id }) { cell(it) }
                    }
                    if (sections.isNotEmpty()) item(key = "end", span = StaggeredGridItemSpan.FullLine) { EndLine() }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(across),
                    state = gridState,
                    contentPadding = padding,
                    modifier = Modifier.fillMaxSize().then(marking),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    top.forEachIndexed { index, line ->
                        item(key = "top-$index", span = { GridItemSpan(maxLineSpan) }) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { line() }
                        }
                    }
                    sections.forEach { section ->
                        if (section.key != OneRun) {
                            item(key = "header-${section.key}", span = { GridItemSpan(maxLineSpan) }) { DayTitle(section.key, ruledTitles) }
                        }
                        gridItems(section.photos, key = { it.id }) { cell(it) }
                    }
                    if (sections.isNotEmpty()) item(key = "end", span = { GridItemSpan(maxLineSpan) }) { EndLine() }
                }
            }
        }
        // A list that begins with albums has their scroll bar.
        if (top.isNotEmpty() && mode != ViewMode.ActualSize) {
            ScrollBar(gridState, Modifier.matchParentSize().padding(top = topPadding, bottom = bottomPadding))
        }
    }
}

/**
 * The item of the grid that holds the newest photo of the year or month [wanted]: each section is its title and then its
 * photos. Null while [sections] are still those of another period.
 */
private fun indexOf(sections: List<Section>, wanted: String, period: Zoom?): Int? {
    var index = 0
    for (section in sections) {
        if (period == null) {
            if (section.key != OneRun) return null
            val at = section.photos.indexOfFirst { groupTimeline(listOf(it), Zoom.Month).first().key.startsWith(wanted) }
            return if (at < 0) null else index + at
        }
        if (section.key.length != if (period == Zoom.Year) 4 else 7) return null
        if (section.key.startsWith(wanted)) return index
        index += section.photos.size + 1
    }
    return null
}

/** The sections in the [order] they were asked for, with what is made of them away from the main thread. */
private class Grouped(val order: Any?, val sections: List<Section>) {
    val ids: List<String> = sections.flatMap { section -> section.photos.map { it.id } }

    /** What stands at each place of the list after the lines at its top; null is a title. */
    val line: List<Photo?> = sections.flatMap { if (it.key == OneRun) it.photos else listOf<Photo?>(null) + it.photos }
}

/** How many rows of pictures are kept ready above the first row on the screen, and from it on downwards. */
private const val RowsBehind = 6
private const val RowsAhead = 16

/** With many columns fewer rows: more would push the pictures on the screen out of memory. */
private const val MostAhead = 120

/** Which thumbnail of a photo a view shows. */
private class ThumbOf(val size: ThumbSize, val fit: ThumbFit, val turn: Int)

private fun thumbOf(photo: Photo, mode: ViewMode) = ThumbOf(
    size = ThumbSize.Medium,
    // Squares are cut square by the server; the other views keep the shape.
    fit = if (mode.square || mode == ViewMode.Detail) ThumbFit.Square else ThumbFit.Original,
    // In the all portrait view a landscape photo is turned a quarter, so that it stands upright (requirement R40).
    turn = if (mode == ViewMode.Adapted && photo.aspect() > 1f) (photo.turn + 90) % 360 else photo.turn,
)

/** The shape of every photo of the all portrait view, and the side of the pictures of the detail list. */
private const val PortraitAspect = 3f / 4f
private val DetailPictureSize = 72.dp

/** The key of the one section of a view without dates. */
private const val OneRun = "all"

/** Stands first in the key of a section with a name of its own, and before the name; no date has it. */
private const val GroupKey = '\u0000'

/** A month is written by its name, "December 2026"; a year and a day as their keys. */
private fun sectionTitle(key: String): String =
    if (key.length == 7) "${MonthNames[key.substring(5).toInt() - 1]} ${key.take(4)}" else key

@Composable
private fun DayTitle(day: String, ruled: Boolean = false) {
    if (day.startsWith(GroupKey)) return RuledTitle(day.substringAfterLast(GroupKey), FontWeight.SemiBold)
    if (ruled) return RuledTitle(sectionTitle(day))
    // The title of a year or a month (keys of 4 and 7 characters) stands at the left, with air above it and close to its
    // own pictures. The 4 dp between the items of the grid is part of both distances.
    if (day.length < 10) {
        Text(
            sectionTitle(day),
            color = PhotoPackColors.Brown,
            textAlign = TextAlign.Left,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp),
            modifier = Modifier.fillMaxWidth().absolutePadding(left = 8.dp, top = 20.dp),
        )
        return
    }
    Text(
        sectionTitle(day),
        color = PhotoPackColors.Brown,
        textAlign = TextAlign.Right,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
    )
}

/** A title in a dividing line. */
@Composable
private fun RuledTitle(title: String, weight: FontWeight? = null) {
    // The grid runs from the right; the line is drawn from the left, with the title near its right end.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.weight(1f).height(1.dp).background(PhotoPackColors.Edge))
            Text(title, color = PhotoPackColors.Brown, fontWeight = weight, style = MaterialTheme.typography.bodyLarge)
            Box(Modifier.size(width = 16.dp, height = 1.dp).background(PhotoPackColors.Edge))
        }
    }
}

/** A short line under the last photo shows that this is the bottom. */
@Composable
private fun EndLine() {
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 44.dp, height = 2.dp).background(PhotoPackColors.Brown))
    }
}

@Composable
private fun PhotoCell(
    photo: Photo,
    mode: ViewMode,
    selected: Boolean,
    selecting: Boolean,
    thumbnails: ThumbnailLoader<ImageBitmap>?,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ratio = when (mode) {
        ViewMode.Filled, ViewMode.Squares, ViewMode.Detail -> 1f
        ViewMode.ActualSize -> photo.aspect()
        ViewMode.Adapted -> PortraitAspect
    }
    val thumb = thumbOf(photo, mode)
    // The request starts when the cell comes on the screen and is cancelled when it leaves, so scrolling fast does not queue
    // up pictures that nobody sees.
    val picture by rememberThumbnail(
        photo.id, thumb.turn, thumb.fit, thumb.size, thumbnails,
        ready = { thumbnails?.ready(photo.id, thumb.size, thumb.fit, thumb.turn) },
        none = { thumbnails?.hasNone(photo.id, thumb.size, thumb.fit, thumb.turn) ?: true },
    ) { thumbnails?.load(photo.id, thumb.size, thumb.fit, thumb.turn) }
    // The gesture block below lives as long as the photo does, so it must read the latest handlers, not the first ones.
    val tap by rememberUpdatedState(onTap)
    val frame = (if (mode == ViewMode.Detail) Modifier.size(DetailPictureSize) else Modifier.fillMaxWidth().aspectRatio(ratio))
        // Nothing is drawn where a picture is missing. While marking, the frame shows, so that the mark circle can be seen.
        .then(if (selecting) Modifier.background(PhotoPackColors.Edge) else Modifier)
        .pointerInput(photo.id) {
            // A held finger is taken by dragMarking; the empty long press only keeps it from being a tap here.
            detectTapGestures(onTap = { tap() }, onLongPress = {})
        }
        // A finger swiping sideways over a photo is not a tap on it: taking the movement cancels the tap above.
        .pointerInput(photo.id) {
            detectHorizontalDragGestures { change, _ -> change.consume() }
        }
    val image: @Composable () -> Unit = {
        Box(frame.loadingGradient(picture.loading && thumbnails != null)) {
            picture.image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (photo.sharedIn.isNotEmpty()) SharedMark(Modifier.align(Alignment.BottomStart).padding(8.dp))
            // While marking, each photo has a round circle at the top left: a cream ring, or blue with a cream tick when marked.
            // Else a favorite has its heart there (the owner, 2026-12-31).
            if (selecting) {
                MarkCircle(selected, Modifier.align(Alignment.TopStart).padding(8.dp))
            } else if (photo.favorite) {
                FavouriteMark(Modifier.align(Alignment.TopStart).padding(8.dp))
            }
            // A Live Photo has its mark at the bottom right.
            if (photo.kind == MediaKind.Live) LiveMark(Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
    }
    if (mode != ViewMode.Detail) {
        Box(modifier) { image() }
        return
    }
    // A row of the list: the picture, and beside it the name, the date and the place.
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        image()
        Column(Modifier.weight(1f).clickable(onClick = onTap)) {
            val date = civilFromEpochMillis(photo.takenAtEpochMillis, 0)
            Text(photo.name, color = PhotoPackColors.Brown, maxLines = 1)
            Text("${date.day}. ${monthsInDate()[date.month - 1]} ${date.year}", color = PhotoPackColors.Brown, maxLines = 1)
            photo.place?.let { Text(it, color = PhotoPackColors.Brown, maxLines = 1) }
        }
    }
}

/** The mark of a Live Photo: the LIVE field of the large picture, 80 % covering (the owner, 2026-12-29). */
@Composable
private fun LiveMark(modifier: Modifier) {
    Row(
        modifier
            .background(PhotoPackColors.Cream.copy(alpha = 0.8f), CircleShape)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .padding(horizontal = EdgePadding / 2, vertical = EdgePadding / 4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4),
    ) {
        Icon(ViewerSymbols.Live, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(18.dp))
        Text(stringResource(Res.string.viewer_live), color = PhotoPackColors.Brown, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** The mark of a favorite: a brown heart on cream, 80 % covering as the LIVE field. */
@Composable
private fun FavouriteMark(modifier: Modifier) {
    val said = stringResource(Res.string.viewer_favorite)
    Box(
        modifier.size(28.dp)
            .background(PhotoPackColors.Cream.copy(alpha = 0.8f), CircleShape)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Icon(ViewerSymbols.HeartFilled, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(18.dp))
    }
}

/** The small mark of a photo that is shared to a shared album: a blue circle with a white tick. */
@Composable
private fun SharedMark(modifier: Modifier) {
    val said = stringResource(Res.string.team_filter)
    Box(
        modifier.size(20.dp).background(PhotoPackColors.RoyalBlue, CircleShape).semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Symbols.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
    }
}

/** The marking circle of a photo (see [PhotoOverview]): a cream ring, or blue with a cream Material Symbols tick when marked. */
@Composable
internal fun MarkCircle(marked: Boolean, modifier: Modifier) {
    val look = if (marked) {
        Modifier.background(PhotoPackColors.RoyalBlue, CircleShape)
    } else {
        Modifier.border(2.dp, PhotoPackColors.Cream, CircleShape)
    }
    Box(modifier.size(24.dp).then(look), contentAlignment = Alignment.Center) {
        if (marked) {
            Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(16.dp))
        }
    }
}

/** How close to the top or the bottom a dragging finger makes the list scroll, and the most it scrolls in a second. */
private val DragScrollEdge = 72.dp
private val DragScrollSpeed = 600.dp

/** The longest a frame counts for, so that a late frame does not make the list jump. */
private const val DragFrameSeconds = 1f / 30

/** How much more up or down than sideways a finger may start and still be marking, not scrolling: about 60 degrees. */
private const val DragSteepness = 1.7f

/** How many pictures stand side by side to begin with, as chosen under Settings. */
internal val LocalStandardColumns = staticCompositionLocalOf { StandardColumns }

/**
 * Two fingers change how many pictures stand side by side: apart gives larger pictures, together smaller ones. One finger
 * is left alone, so scrolling, tapping and marking are as without it, and nothing happens while [busy] with another drag.
 */
internal fun Modifier.pinchColumns(columns: Int, busy: () -> Boolean = { false }, onColumns: (Int) -> Unit): Modifier = composed {
    val now by rememberUpdatedState(columns)
    val report by rememberUpdatedState(onColumns)
    val taken by rememberUpdatedState(busy)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var from = 0
            var apart = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val fingers = event.changes.filter { it.pressed }
                if (fingers.isEmpty()) {
                    // The lifting of the last finger is not a tap on a picture.
                    if (from > 0) event.changes.forEach { it.consume() }
                    break
                }
                if (fingers.size >= 2 && !taken()) {
                    val distance = (fingers[0].position - fingers[1].position).getDistance()
                    if (apart == 0f) {
                        from = now
                        apart = distance
                    } else {
                        val wanted = pinchedColumns(from, distance / apart)
                        if (wanted != now) report(wanted)
                    }
                } else {
                    // A finger that is put down again begins from the size that is there now.
                    apart = 0f
                }
                if (from > 0) event.changes.forEach { it.consume() }
            }
        }
    }
}

/** Where the pictures of one list are on the screen, so that a dragged finger can be told which one it is on. */
internal class DragMarking<T : Any> {
    /** Where they lie is asked for only when a finger marks, not for every picture in every frame of a scroll. */
    val cells = HashMap<T, LayoutCoordinates>()
    var origin = Offset.Zero

    /** While a finger is marking. */
    var active = false

    /** The picture right under [at], a point of the list. */
    fun under(at: Offset): T? = places().firstOrNull { it.second.contains(at + origin) }?.first

    private fun places(): List<Pair<T, Rect>> =
        cells.entries.filter { it.value.isAttached }.map { it.key to it.value.boundsInWindow() }

    /** The picture of the row at [at] that is nearest sideways, so that a finger beside the last row still counts. */
    fun inRow(at: Offset): T? {
        val point = at + origin
        return places()
            .filter { (_, place) -> !place.isEmpty && point.y >= place.top && point.y < place.bottom }
            .minByOrNull { (_, place) -> abs(place.center.x - point.x) }?.first
    }
}

/** A picture that [dragMarking] can find. */
internal fun <T : Any> Modifier.dragMarkingCell(drag: DragMarking<T>, key: T): Modifier = composed {
    DisposableEffect(drag, key) { onDispose { drag.cells.remove(key) } }
    onPlaced { drag.cells[key] = it }
}

/** One drag of a finger: where it began, what was marked then, and whether it marks or unmarks. */
private class Stroke<T>(val from: Int, val before: Set<T>, val add: Boolean, var on: T)

/**
 * Marking by dragging, as in the iPhone's Photos (requirement R34). A finger held on a picture marks it, and dragged on it
 * marks everything from that picture to the one under it, in the order of [ordered]; so up or down takes whole rows. While
 * [selecting], a finger that sets off sideways or aslant on a picture does the same without being held; one that goes up or
 * down scrolls. Starting on a marked picture unmarks instead. Near the top or the bottom the [list] scrolls by itself.
 * [topCovered] and [bottomCovered] are what lies over the list at its two ends, such as the header: the edges are inside
 * them. The list's content padding is not that, as it can be nearly as high as the screen.
 */
internal fun <T : Any> Modifier.dragMarking(
    drag: DragMarking<T>,
    ordered: List<T>,
    marked: Set<T>,
    selecting: Boolean,
    list: ScrollableState,
    topCovered: Dp,
    bottomCovered: Dp,
    onMarked: (Set<T>) -> Unit,
): Modifier = composed {
    val items by rememberUpdatedState(ordered)
    val now by rememberUpdatedState(marked)
    val marking by rememberUpdatedState(selecting)
    val report by rememberUpdatedState(onMarked)
    val scrolls by rememberUpdatedState(list)
    val above by rememberUpdatedState(topCovered)
    val below by rememberUpdatedState(bottomCovered)
    var finger by remember { mutableStateOf<Offset?>(null) }
    var stroke by remember { mutableStateOf<Stroke<T>?>(null) }
    var height by remember { mutableStateOf(0) }
    fun follow(at: Offset) {
        val one = stroke ?: return
        val key = drag.inRow(at) ?: return
        if (key == one.on) return
        val to = items.indexOf(key)
        if (to < 0 || one.from > items.lastIndex) return
        one.on = key
        report(markedByDrag(one.before, items, one.from, to, one.add))
    }
    val density = LocalDensity.current
    LaunchedEffect(finger != null) {
        val edge = with(density) { DragScrollEdge.toPx() }
        val speed = with(density) { DragScrollSpeed.toPx() }
        var last = 0L
        while (finger != null) {
            val time = withFrameNanos { it }
            val seconds = if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(DragFrameSeconds)
            last = time
            val at = finger ?: break
            val top = with(density) { above.toPx() }
            val bottom = height - with(density) { below.toPx() }
            val move = speed * seconds * dragScrollShare(at.y, top, bottom, edge)
            if (move != 0f) scrolls.scrollBy(move)
            // Also when the list stands still: the rows may have moved since the finger last did.
            follow(at)
        }
    }
    onGloballyPositioned {
        drag.origin = it.positionInWindow()
        height = it.size.height
    }.pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed) return@awaitEachGesture
            val start = drag.under(down.position) ?: return@awaitEachGesture
            // True: it set off as a mark. False: it is a tap or a scroll. Null: the finger was held.
            val sideways = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var answer: Boolean? = null
                while (answer == null) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || change.isConsumed || event.changes.size > 1) {
                        answer = false
                    } else {
                        val moved = change.position - down.position
                        if (moved.getDistance() > viewConfiguration.touchSlop) {
                            answer = marking && abs(moved.y) < abs(moved.x) * DragSteepness
                            if (answer == true) change.consume()
                        }
                    }
                }
                answer
            }
            if (sideways == false) return@awaitEachGesture
            val from = items.indexOf(start)
            if (from < 0) return@awaitEachGesture
            val one = Stroke(from, now, start !in now, start)
            stroke = one
            drag.active = true
            report(markedByDrag(one.before, items, from, from, one.add))
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Also the lifting is taken, so that it is not a tap on the picture.
                    event.changes.forEach { it.consume() }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    finger = change.position
                    follow(change.position)
                }
            } finally {
                finger = null
                stroke = null
                drag.active = false
            }
        }
    }
}
