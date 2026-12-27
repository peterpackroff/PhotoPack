package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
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
import io.github.vandmollevej.photopack.domain.MAX_FOOTER_ITEMS
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun FooterTool.icon(): ImageVector = when (this) {
    FooterTool.Photos -> Symbols.PhotoLibrary
    FooterTool.Albums -> Symbols.PhotoAlbum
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
    var column = Rect.Zero
    val slots = mutableStateMapOf<String, Rect>()

    /** The column after the finger is lifted: the button is placed, moved or, outside the column, taken away. */
    fun dropped(footer: Footer, reach: Float): Footer {
        val dragged = item ?: return footer
        item = null
        val inColumn = at.x <= column.right + reach && at.y >= column.top - reach && at.y <= column.bottom + reach
        val there = footer.items.any { it.key == dragged.key }
        if (!inColumn) return if (there) footer.remove(dragged.key) else footer
        val centers = footer.items.map { slots[it.key]?.center?.y ?: 0f }
        // A new button goes between the others; a moved one, or one into a full column, takes the nearest place.
        val index = if (!there && footer.items.size < MAX_FOOTER_ITEMS) {
            centers.count { it < at.y }
        } else {
            centers.indices.minByOrNull { abs(centers[it] - at.y) } ?: 0
        }
        return footer.drop(dragged, index)
    }
}

/** Holding a finger on the element and moving it drags [item]. */
@Composable
private fun Modifier.draggedAs(item: FooterItem, drag: FooterDrag, onDrop: () -> Unit): Modifier {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val current by rememberUpdatedState(item)
    val drop by rememberUpdatedState(onDrop)
    return onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(item.key, drag) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    drag.item = current
                    drag.at = origin + it
                },
                onDrag = { change, amount ->
                    change.consume()
                    drag.at += amount
                },
                onDragEnd = { drop() },
                onDragCancel = { drag.item = null },
            )
        }
}

/**
 * The face of a button of the left column: round, 64 dp. A function shows its symbol; an album shows the album symbol with
 * its first photo in it.
 */
@Composable
internal fun FooterFace(item: FooterItem, selected: Boolean, thumbnails: ThumbnailLoader<ImageBitmap>, modifier: Modifier = Modifier) {
    val look = if (selected) {
        Modifier.background(PhotoPackColors.RoyalBlue)
    } else {
        Modifier.background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, CircleShape)
    }
    val tint = if (selected) PhotoPackColors.Cream else PhotoPackColors.Brown
    Box(modifier.size(CircleSize).clip(CircleShape).then(look), contentAlignment = Alignment.Center) {
        when (item) {
            is FooterItem.Tool -> Icon(item.tool.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(IconSize))
            is FooterItem.Pinned -> Box(Modifier.size(37.dp), contentAlignment = Alignment.Center) {
                Icon(Symbols.PhotoAlbum, contentDescription = null, tint = tint, modifier = Modifier.size(37.dp))
                // The photo covers the inside of the album symbol (240..720 across and 160..800 down, of 960).
                if (item.cover != null) Thumb(item.cover, thumbnails, Modifier.size(width = 19.dp, height = 25.dp))
            }
        }
    }
}

@Composable
internal fun footerLabel(item: FooterItem): String = when (item) {
    is FooterItem.Tool -> stringResource(item.tool.title())
    is FooterItem.Pinned -> item.name
}

/** One button of the column: a tap chooses it, holding it starts editing the column; while editing it can be dragged. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FooterButton(
    item: FooterItem,
    selected: Boolean,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    editing: Boolean,
    drag: FooterDrag,
    onClick: () -> Unit,
    onHold: () -> Unit,
    onDrop: () -> Unit,
) {
    val label = footerLabel(item)
    val act = if (editing) {
        Modifier.draggedAs(item, drag, onDrop)
    } else {
        Modifier.combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold)
    }
    FooterFace(
        item,
        selected,
        thumbnails,
        Modifier
            .onGloballyPositioned { drag.slots[item.key] = it.boundsInRoot() }
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .then(act),
    )
}

/**
 * Editing the left column (requirement R46): the functions at the top, then the albums under a line with its heading in the
 * middle. Holding a finger on one drags it into the column. The column stays where it is, to the left of this.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FooterEditor(
    albums: List<Album>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    drag: FooterDrag,
    onDrop: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .safeDrawingPadding()
            .padding(start = EdgePadding * 2 + CircleSize, end = EdgePadding, top = EdgePadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PillButton(Res.string.footer_done, onDone, Modifier.fillMaxWidth())
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FooterTool.entries.forEach { tool ->
                        val item = FooterItem.Tool(tool)
                        val title = stringResource(tool.title())
                        Column(
                            Modifier.width(72.dp).semantics { contentDescription = title }.draggedAs(item, drag, onDrop),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FooterFace(item, false, thumbnails)
                            Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
                    Text(stringResource(Res.string.tab_albums), color = PhotoPackColors.Brown)
                    HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
                }
            }
            items(albums, key = { it.key }) { album ->
                val item = FooterItem.Pinned(album.folderId, album.path, album.name, album.covers.firstOrNull())
                AlbumTile(album, thumbnails, Modifier.draggedAs(item, drag, onDrop))
            }
        }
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
