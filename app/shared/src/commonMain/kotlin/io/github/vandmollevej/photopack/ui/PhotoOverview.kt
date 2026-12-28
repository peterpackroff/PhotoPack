package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Section
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.domain.Zoom
import io.github.vandmollevej.photopack.domain.aspect
import io.github.vandmollevej.photopack.domain.groupTimeline
import io.github.vandmollevej.photopack.domain.uprightAspect
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.theme.PhotoPackColors

/**
 * The overview of all photos, newest first, in one section per day when [mode] says so (requirements R7, R39, R40, R43 and R71).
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
) {
    // The photos change page by page while they are read, and marking a photo does not change them: group them only then.
    val sections = remember(photos) { groupTimeline(photos, Zoom.Day) }
    val columns = if (mode == ViewMode.Detail) 1 else 3
    // The rows fill from the right, away from the buttons at the left (the owner's choice); each cell is still left to right.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columns),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottomPadding),
            modifier = modifier.fillMaxSize(),
            verticalItemSpacing = 4.dp,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Without days it is all one run, so that no row is left half empty where a day ends.
            val runs = if (mode.byDay || sections.isEmpty()) sections else listOf(Section("all", sections.flatMap { it.photos }))
            runs.forEach { section ->
                if (mode.byDay) item(key = "header-${section.key}", span = StaggeredGridItemSpan.FullLine) {
                    Text(
                        section.key,
                        color = PhotoPackColors.Brown,
                        textAlign = TextAlign.Right,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
                    )
                }
                items(section.photos, key = { it.id }) { photo ->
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
                            onLongPress = { onSelectionChange(selection.toggle(photo.id)) },
                        )
                    }
                }
            }
            // A short line under the last photo shows that this is the bottom.
            if (sections.isNotEmpty()) {
                item(key = "end", span = StaggeredGridItemSpan.FullLine) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = 44.dp, height = 2.dp).background(PhotoPackColors.Brown))
                    }
                }
            }
        }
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
    onLongPress: () -> Unit,
) {
    val ratio = when (mode) {
        ViewMode.Filled, ViewMode.Squares -> 1f
        ViewMode.ActualSize, ViewMode.Detail -> photo.aspect()
        ViewMode.Adapted -> photo.uprightAspect()
    }
    // Squares are cut square by the server; the other views keep the shape. One column is wide, so it gets the large size.
    val fit = if (mode.square) ThumbFit.Square else ThumbFit.Original
    val size = if (mode == ViewMode.Detail) ThumbSize.Large else ThumbSize.Medium
    // The request starts when the cell comes on the screen and is cancelled when it leaves, so scrolling fast does not queue
    // up pictures that nobody sees.
    val image by produceState<ImageBitmap?>(initialValue = null, photo.id, photo.turn, fit, size, thumbnails) {
        value = thumbnails?.load(photo.id, size, fit, photo.turn)
    }
    // The gesture block below lives as long as the photo does, so it must read the latest handlers, not the first ones.
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
    val frame = Modifier
        .fillMaxWidth()
        .aspectRatio(ratio)
        // Nothing is drawn where a picture is missing. While marking, the frame shows, so that the mark circle can be seen.
        .then(if (selecting) Modifier.background(PhotoPackColors.Edge) else Modifier)
        .pointerInput(photo.id) {
            detectTapGestures(onTap = { tap() }, onLongPress = { longPress() })
        }
        // A finger swiping sideways over a photo is not a tap on it: taking the movement cancels the tap above.
        .pointerInput(photo.id) {
            detectHorizontalDragGestures { change, _ -> change.consume() }
        }
    Column {
        Box(frame) {
            image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            // While marking, each photo has a round circle at the top left: a cream ring, or blue with a cream tick when marked.
            if (selecting) MarkCircle(selected, Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        if (mode == ViewMode.Detail) {
            val kind = when (photo.kind) {
                MediaKind.Photo -> "Photo"
                MediaKind.Live -> "Live"
                MediaKind.Video -> "Video"
            }
            Text("$kind, ${photo.width} x ${photo.height}", color = PhotoPackColors.Brown, modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}

/** The marking circle of a photo (see [PhotoOverview]): a cream ring, or blue with a cream Material Symbols tick when marked. */
@Composable
private fun MarkCircle(marked: Boolean, modifier: Modifier) {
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
