package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.CityMatch
import io.github.vandmollevej.photopack.net.PhotoPackApi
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
internal enum class PlusBox { Actions, PickAlbum, NewAlbum, Tags, Delete, Date, Location, Info }

/** What can be done with the marked photos, or with the one that is open. */
internal class PhotoActionList(
    /** Null when more than one photo is marked: only one picture fits the clipboard. */
    val onCopy: (() -> Unit)?,
    val onDuplicate: () -> Unit,
    val hidden: Boolean,
    val onHide: () -> Unit,
    val onShare: () -> Unit,
    val favorite: Boolean,
    val onFavorite: () -> Unit,
    val onAlbum: () -> Unit,
    val onNewAlbum: () -> Unit,
    val onTags: () -> Unit,
    val onDate: () -> Unit,
    val onLocation: () -> Unit,
    val onDelete: () -> Unit,
)

/**
 * The box of the plus, after the one the iPhone shows when a photo is held (the owner's choice, 2026-12-28): Copy, Duplicate
 * and Hide at the top, then Share and Favourite, Add To and Adjust Info, and Delete.
 */
@Composable
internal fun PlusActions(onDismiss: () -> Unit, actions: PhotoActionList) {
    var add by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(false) }
    BoxOverlay(onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            // The owner's choice: what is added to a photo is at the top, and the iPhone's three icons come under it.
            Row(Modifier.fillMaxWidth()) {
                TopAction(Symbols.LocationOn, stringResource(Res.string.action_location), Modifier.weight(1f), actions.onLocation)
                TopAction(SearchSymbols.Tag, stringResource(Res.string.search_group_tags), Modifier.weight(1f), actions.onTags)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PhotoPackColors.Edge)
            Row(Modifier.fillMaxWidth()) {
                actions.onCopy?.let { TopAction(SearchSymbols.Copy, stringResource(Res.string.action_copy), Modifier.weight(1f), it) }
                TopAction(SearchSymbols.Duplicate, stringResource(Res.string.action_duplicate), Modifier.weight(1f), actions.onDuplicate)
                TopAction(
                    SearchSymbols.Hide,
                    stringResource(if (actions.hidden) Res.string.action_unhide else Res.string.action_hide),
                    Modifier.weight(1f),
                    actions.onHide,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PhotoPackColors.Edge)
            MenuRow(stringResource(Res.string.action_share), icon = Symbols.Share, onClick = actions.onShare)
            MenuRow(
                stringResource(if (actions.favorite) Res.string.action_unfavourite else Res.string.action_favourite),
                icon = SearchSymbols.Favorite,
                onClick = actions.onFavorite,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PhotoPackColors.Edge)
            MenuRow(stringResource(Res.string.action_add_to), icon = Symbols.PhotoAlbum, more = true) { add = !add }
            if (add) {
                MenuRow(stringResource(Res.string.album_add_to), onClick = actions.onAlbum)
                MenuRow(stringResource(Res.string.album_new), onClick = actions.onNewAlbum)
            }
            MenuRow(stringResource(Res.string.action_adjust), icon = SearchSymbols.Info, more = true) { adjust = !adjust }
            if (adjust) {
                MenuRow(stringResource(Res.string.action_date), onClick = actions.onDate)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PhotoPackColors.Edge)
            MenuRow(stringResource(Res.string.action_delete), icon = SearchSymbols.Delete, onClick = actions.onDelete)
        }
    }
}

@Composable
private fun TopAction(icon: ImageVector, title: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Brown)
        Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
    }
}

/** Asks before anything is deleted. */
@Composable
internal fun DeleteBox(count: Int, onDismiss: () -> Unit, onDelete: () -> Unit) {
    BoxOverlay(onDismiss) {
        Text(stringResource(Res.string.action_delete_question, count), color = PhotoPackColors.Brown)
        PillButton(Res.string.action_delete, onDelete, Modifier.fillMaxWidth())
        PillButton(Res.string.action_cancel, onDismiss, Modifier.fillMaxWidth())
    }
}

/** A new date for the photos. The time of day of [current] is kept. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateBox(current: Long, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    val day = 86_400_000L
    val picker = rememberDatePickerState(initialSelectedDateMillis = current)
    val brown = PhotoPackColors.Brown
    BoxOverlay(onDismiss) {
        DatePicker(
            state = picker,
            showModeToggle = false,
            colors = DatePickerDefaults.colors(
                containerColor = PhotoPackColors.Cream,
                titleContentColor = brown,
                headlineContentColor = brown,
                weekdayContentColor = brown,
                subheadContentColor = brown,
                navigationContentColor = brown,
                yearContentColor = brown,
                currentYearContentColor = PhotoPackColors.RoyalBlue,
                selectedYearContentColor = PhotoPackColors.Cream,
                selectedYearContainerColor = PhotoPackColors.RoyalBlue,
                dayContentColor = brown,
                selectedDayContentColor = PhotoPackColors.Cream,
                selectedDayContainerColor = PhotoPackColors.RoyalBlue,
                todayContentColor = PhotoPackColors.RoyalBlue,
                todayDateBorderColor = PhotoPackColors.RoyalBlue,
                dividerColor = PhotoPackColors.Edge,
            ),
        )
        PillButton(Res.string.tag_save, { picker.selectedDateMillis?.let { onSave(it + current.mod(day)) } }, Modifier.fillMaxWidth())
    }
}

/** A new place for the photos: a city, searched by its name. */
@Composable
internal fun LocationBox(api: PhotoPackApi, onDismiss: () -> Unit, onChoose: (CityMatch) -> Unit) {
    var typed by remember { mutableStateOf("") }
    var cities by remember { mutableStateOf<List<CityMatch>>(emptyList()) }
    LaunchedEffect(typed) {
        cities = if (typed.isBlank()) emptyList() else (api.cities(typed.trim()) as? ApiResult.Ok)?.value.orEmpty()
    }
    BoxOverlay(onDismiss) {
        ShareField(typed, { typed = it }, Res.string.geotags_search_city)
        cities.forEach { city -> MenuRow("${city.name}, ${city.countryName}") { onChoose(city) } }
    }
}

/** What is known of a photo: when, where and how large. */
@Composable
internal fun InfoBox(lines: List<String>, onDismiss: () -> Unit) {
    BoxOverlay(onDismiss) {
        lines.forEach { Text(it, color = PhotoPackColors.Brown) }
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
