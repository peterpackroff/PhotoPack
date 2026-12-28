package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import io.github.vandmollevej.photopack.resources.library_loading
import io.github.vandmollevej.photopack.resources.photo_not_shown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.back
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for the full screen view yet. The photo in its own shape on cream, and the back button of
// the other screens (see docs/DESIGN.md). The button to fetch the full size (requirement R21) is not built yet.

/** A photo opened by a tap in the overview: the large picture over the whole app, with a way back. */
@Composable
internal fun PhotoViewer(photo: Photo, thumbnails: ThumbnailLoader<ImageBitmap>, onBack: () -> Unit) {
    // Loading until the server has answered; after that a missing picture is said, so the screen is never just empty.
    var loading by remember(photo.id) { mutableStateOf(true) }
    val image by produceState<ImageBitmap?>(initialValue = null, photo.id) {
        value = thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn)
        loading = false
    }
    SystemBack(onBack)
    Box(
        Modifier
            .swipeBack(onBack)
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding(),
    ) {
        if (image == null) {
            Text(
                stringResource(if (loading) Res.string.library_loading else Res.string.photo_not_shown),
                color = PhotoPackColors.Brown,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(EdgePadding),
            )
        }
        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(top = TopButtonSize + EdgePadding * 2),
            )
        }
        CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onBack, Modifier.align(Alignment.TopStart).padding(EdgePadding))
    }
}
