package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.library.ThumbnailLoader
import io.github.vandmollevej.photopack.net.LibraryFolder
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/** Which box of the plus is open (requirement R44). */
internal enum class PlusBox { Actions, PickAlbum, NewAlbum, Tags }

/** What the plus offers for the marked photos: share them, put them in an album, make a new album of them, or tag them. */
@Composable
internal fun PlusActions(onDismiss: () -> Unit, onShare: () -> Unit, onAdd: () -> Unit, onNew: () -> Unit, onTags: () -> Unit) {
    BoxOverlay(onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconCell(Symbols.Share, stringResource(Res.string.share_create), onClick = onShare)
            IconCell(Symbols.PhotoAlbum, stringResource(Res.string.album_add_to), onClick = onAdd)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconCell(Symbols.Add, stringResource(Res.string.album_new), onClick = onNew)
            IconCell(SearchSymbols.Tag, stringResource(Res.string.search_group_tags), onClick = onTags)
        }
    }
}

/** The albums to choose from, to scroll through. */
@Composable
internal fun PickAlbum(
    albums: List<Album>,
    loading: Boolean,
    thumbnails: ThumbnailLoader<ImageBitmap>,
    onDismiss: () -> Unit,
    onPick: (Album) -> Unit,
) {
    BoxOverlay(onDismiss, scrolls = false) {
        Text(stringResource(Res.string.album_add_to), color = PhotoPackColors.Brown)
        val writable = albums.filter { it.writable }
        if (writable.isEmpty()) {
            Text(stringResource(if (loading) Res.string.album_loading else Res.string.album_none), color = PhotoPackColors.Brown)
        } else {
            // Every folder can be chosen here, so each is named with the folders it lies in.
            AlbumGrid(writable.sortedBy { it.path.lowercase() }, thumbnails, onPick, Modifier.weight(1f, fill = false), label = { it.path })
        }
    }
}

/** The name of a new album, and, when the user may write in more than one folder, which folder it is made in. */
@Composable
internal fun NewAlbum(
    folders: List<LibraryFolder>,
    preferred: String?,
    onDismiss: () -> Unit,
    onCreate: (folderId: String, name: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(preferred) }
    val folder = folders.firstOrNull { it.id == chosen } ?: folders.firstOrNull()
    BoxOverlay(onDismiss) {
        Text(stringResource(Res.string.album_new), color = PhotoPackColors.Brown)
        if (folder == null) {
            Text(stringResource(Res.string.album_no_folder), color = PhotoPackColors.Brown)
        } else {
            ShareField(name, { name = it }, Res.string.album_name)
            if (folders.size > 1) {
                Choices { folders.forEach { f -> Choice(f.name, f.id == folder.id) { chosen = f.id } } }
            }
            PillButton(
                Res.string.album_create,
                { if (name.isNotBlank()) onCreate(folder.id, name.trim()) },
                Modifier.fillMaxWidth(),
            )
        }
    }
}
