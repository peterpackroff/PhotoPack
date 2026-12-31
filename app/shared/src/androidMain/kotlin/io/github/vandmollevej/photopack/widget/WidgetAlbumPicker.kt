package io.github.vandmollevej.photopack.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.net.SecureStore
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import io.github.vandmollevej.photopack.theme.PhotoPackTheme
import io.github.vandmollevej.photopack.ui.MenuRow

/**
 * What the album widget of Android shows: the favorites, chosen from the start, or an album. A tap chooses through
 * [onChosen]; null is the favorites.
 */
@Composable
fun WidgetAlbumPicker(
    store: SecureStore,
    title: String,
    favourites: String,
    chosen: WidgetAlbum?,
    onChosen: (WidgetAlbum?) -> Unit,
) {
    var albums by remember { mutableStateOf(emptyList<WidgetAlbum>()) }
    LaunchedEffect(Unit) { albums = widgetAlbums(store) }
    PhotoPackTheme {
        Column(
            Modifier.fillMaxSize().background(PhotoPackColors.Cream).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp))
            MenuRow(favourites, chosen = chosen == null, iconSlot = false) { onChosen(null) }
            albums.forEach { album ->
                MenuRow(album.title, chosen = chosen?.folderId == album.folderId && chosen.path == album.path, iconSlot = false) { onChosen(album) }
            }
        }
    }
}
