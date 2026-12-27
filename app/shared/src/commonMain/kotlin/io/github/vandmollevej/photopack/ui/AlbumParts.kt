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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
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
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.theme.PhotoPackColors

/** The square thumbnail of a photo, on the edge colour until it has come (or for good, when there is none). */
@Composable
internal fun Thumb(photoId: String?, thumbnails: ThumbnailLoader<ImageBitmap>, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(initialValue = null, photoId, thumbnails) {
        value = photoId?.let { thumbnails.load(it, ThumbSize.Medium, ThumbFit.Square) }
    }
    Box(modifier.background(PhotoPackColors.Edge)) {
        image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** An album as a folder: four of its photos in a square, and its name below in small text. */
@Composable
internal fun AlbumTile(album: Album, thumbnails: ThumbnailLoader<ImageBitmap>, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.fillMaxWidth().aspectRatio(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in 0..1) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (column in 0..1) {
                        Thumb(album.covers.getOrNull(row * 2 + column), thumbnails, Modifier.weight(1f).aspectRatio(1f))
                    }
                }
            }
        }
        Text(
            album.name,
            color = PhotoPackColors.Brown,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Albums, two side by side. */
@Composable
internal fun AlbumGrid(
    albums: List<Album>,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    onOpen: (Album) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(albums, key = { it.key }) { album ->
            AlbumTile(album, thumbnails, Modifier.clickable(role = Role.Button) { onOpen(album) })
        }
    }
}
