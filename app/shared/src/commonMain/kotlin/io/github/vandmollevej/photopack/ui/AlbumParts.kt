package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import io.github.vandmollevej.photopack.resources.album_delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.TeamAlbum
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.resources.album_none
import io.github.vandmollevej.photopack.resources.team_albums
import io.github.vandmollevej.photopack.resources.team_albums_other
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import io.github.vandmollevej.photopack.domain.AlbumSort
import io.github.vandmollevej.photopack.resources.Res
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The longest wait between two tries of a picture that has not come. */
private const val ThumbRetryMillis = 30_000L

/** The square thumbnail of a photo, on the edge colour until it has come (or for good, when there is none). */
@Composable
internal fun Thumb(photoId: String?, thumbnails: ThumbnailLoader<ImageBitmap>, modifier: Modifier) {
    var answered by remember(photoId) { mutableStateOf(false) }
    val inMemory = remember(photoId, thumbnails) { photoId?.let { thumbnails.ready(it, ThumbSize.Medium, ThumbFit.Square) } }
    val image by produceState(inMemory, photoId, thumbnails) {
        value = inMemory ?: photoId?.let { thumbnails.load(it, ThumbSize.Medium, ThumbFit.Square) }
        // A request can fail while the server is busy, as when the phone is sending new photos to it, so it is asked
        // again for as long as the tile is on the screen: a tile that gave up stayed empty. A picture that does not
        // exist is remembered by the loader, and asking for it again costs nothing.
        var wait = 2_000L
        answered = true
        while (value == null && photoId != null) {
            delay(wait)
            wait = minOf(wait * 2, ThumbRetryMillis)
            value = thumbnails.load(photoId, ThumbSize.Medium, ThumbFit.Square)
        }
    }
    Box(modifier.background(PhotoPackColors.Edge).loadingGradient(photoId != null && !answered && image == null)) {
        image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** An album as a folder: its title above, as the date titles in Photos, and four of its photos in a square. */
@Composable
internal fun AlbumTile(album: Album, thumbnails: ThumbnailLoader<ImageBitmap>, modifier: Modifier = Modifier, name: String = album.title) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            name,
            color = PhotoPackColors.Brown,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(Modifier.fillMaxWidth().aspectRatio(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in 0..1) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (column in 0..1) {
                        Thumb(album.covers.getOrNull(row * 2 + column), thumbnails, Modifier.weight(1f).aspectRatio(1f))
                    }
                }
            }
        }
    }
}

/** Albums, two side by side, with a scroll bar. [label] is the name shown under one. */
@Composable
internal fun AlbumGrid(
    albums: List<Album>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    onOpen: (Album) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    label: (Album) -> String = { it.title },
    /** The shared albums, which stand on top under their own heading; empty when the user has none. */
    shared: List<TeamAlbum> = emptyList(),
    onOpenShared: (TeamAlbum) -> Unit = {},
    /** What the albums are ordered by; a new order starts at the top. */
    order: Any? = null,
    /** The recycle bin of the user, which always stands last. */
    last: (@Composable () -> Unit)? = null,
) {
    val state = remember(order) { LazyGridState() }
    Box(modifier) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = state,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (shared.isNotEmpty()) {
                item(key = "shared-heading", span = { GridItemSpan(maxLineSpan) }) { SectionHeading(Res.string.team_albums) }
                items(shared, key = { "shared-${it.folderId}" }) { team ->
                    val tile = Album(team.folderId, "", team.name, team.count, team.covers, writable = false)
                    AlbumTile(tile, thumbnails, Modifier.clickable(role = Role.Button) { onOpenShared(team) }, team.name)
                }
                item(key = "albums-heading", span = { GridItemSpan(maxLineSpan) }) { SectionHeading(Res.string.team_albums_other) }
                if (albums.isEmpty()) {
                    item(key = "no-albums", span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(Res.string.album_none), color = PhotoPackColors.Brown, modifier = TextSides) }
                }
            }
            items(albums, key = { it.key }) { album ->
                AlbumTile(album, thumbnails, Modifier.clickable(role = Role.Button) { onOpen(album) }, label(album))
            }
            if (last != null) item(key = "recycle-bin") { last() }
        }
        ScrollBar(state, Modifier.align(Alignment.TopEnd).matchParentSize().padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()))
    }
}

/** The albums of [AlbumGrid] as rows of two, for a list that goes on with photos under them. */
internal fun albumRows(albums: List<Album>, thumbnails: ThumbnailLoader<ImageBitmap>, onOpen: (Album) -> Unit): List<@Composable () -> Unit> =
    albums.chunked(2).map { pair ->
        @Composable {
            // The grid of photos keeps 8 dp to each side and 4 dp between rows; the albums keep what [AlbumGrid] has.
            Row(
                Modifier.fillMaxWidth().padding(start = EdgePadding - 8.dp, end = EdgePadding - 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                pair.forEach { album ->
                    AlbumTile(album, thumbnails, Modifier.weight(1f).clickable(role = Role.Button) { onOpen(album) })
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }

/** A thumb at the right edge that shows how far down the list is, and can be dragged to move fast through it. */
@Composable
internal fun ScrollBar(state: LazyGridState, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopEnd) {
        val total = state.layoutInfo.totalItemsCount
        val visible = state.layoutInfo.visibleItemsInfo.size
        if (total <= visible || visible == 0) return@BoxWithConstraints
        val height = maxHeight * (visible.toFloat() / total).coerceAtLeast(0.1f)
        val travel = maxHeight - height
        val at = (state.firstVisibleItemIndex.toFloat() / (total - visible)).coerceIn(0f, 1f)
        val travelPx = with(LocalDensity.current) { travel.toPx() }
        var dragged by remember { mutableStateOf(0f) }
        Box(
            Modifier.offset(y = travel * at).width(24.dp).height(height)
                .draggable(
                    rememberDraggableState { delta ->
                        dragged = (dragged + delta).coerceIn(0f, travelPx)
                        scope.launch { state.scrollToItem((dragged / travelPx * (total - visible)).roundToInt()) }
                    },
                    Orientation.Vertical,
                    onDragStarted = { dragged = travelPx * at },
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.width(4.dp).fillMaxHeight().clip(CircleShape).background(PhotoPackColors.Brown))
        }
    }
}

/** At the bottom of an empty album: the words, and the filled bin to the right of them. */
@Composable
internal fun DeleteAlbumButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.clickable(role = Role.Button, onClick = onClick).padding(EdgePadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.album_delete), color = PhotoPackColors.Brown)
        Icon(SearchSymbols.DeleteFilled, contentDescription = null, tint = PhotoPackColors.Brown)
    }
}
