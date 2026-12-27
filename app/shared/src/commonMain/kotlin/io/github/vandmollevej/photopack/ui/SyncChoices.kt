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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.LibraryFolder
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.sync_access
import io.github.vandmollevej.photopack.resources.sync_access_ask
import io.github.vandmollevej.photopack.resources.sync_access_denied
import io.github.vandmollevej.photopack.resources.sync_access_limited
import io.github.vandmollevej.photopack.resources.sync_all
import io.github.vandmollevej.photopack.resources.sync_date_in_name
import io.github.vandmollevej.photopack.resources.sync_delete_scope
import io.github.vandmollevej.photopack.resources.sync_delete_silently
import io.github.vandmollevej.photopack.resources.sync_enabled
import io.github.vandmollevej.photopack.resources.sync_folder
import io.github.vandmollevej.photopack.resources.sync_keep_live
import io.github.vandmollevej.photopack.resources.sync_max_count
import io.github.vandmollevej.photopack.resources.sync_max_days
import io.github.vandmollevej.photopack.resources.sync_max_gigabytes
import io.github.vandmollevej.photopack.resources.sync_mobile_data
import io.github.vandmollevej.photopack.resources.sync_move_screenshots
import io.github.vandmollevej.photopack.resources.sync_no_folder
import io.github.vandmollevej.photopack.resources.sync_only_new
import io.github.vandmollevej.photopack.resources.sync_remove
import io.github.vandmollevej.photopack.resources.sync_remove_all
import io.github.vandmollevej.photopack.resources.sync_remove_limits
import io.github.vandmollevej.photopack.resources.sync_remove_live
import io.github.vandmollevej.photopack.resources.sync_remove_scope
import io.github.vandmollevej.photopack.resources.sync_scope
import io.github.vandmollevej.photopack.resources.sync_screenshot_folder
import io.github.vandmollevej.photopack.resources.sync_screenshots
import io.github.vandmollevej.photopack.sync.PhotoAccess
import io.github.vandmollevej.photopack.sync.PhotoLibrary
import io.github.vandmollevej.photopack.sync.SyncSettings
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// The choices of the upload, each used both by the setup at the first login and by Settings, so that the two say the same.
// Nothing new in look: brown text, the checkbox and the fields of the login, and the two pills of the footer buttons.

@Composable
private fun Line(text: StringResource) = Text(stringResource(text), color = PhotoPackColors.Brown)

/** One of two or more: the chosen one is the blue pill, the others the framed one, as the footer buttons are. */
@Composable
private fun Choice(text: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier) {
    if (chosen) TextPill(text, onClick, modifier) else QuietTextPill(text, onClick, modifier)
}

@Composable
private fun AllOrNew(title: StringResource, onlyNew: Boolean, onChoose: (Boolean) -> Unit) {
    Line(title)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice(stringResource(Res.string.sync_all), !onlyNew, { onChoose(false) }, Modifier.weight(1f))
        Choice(stringResource(Res.string.sync_only_new), onlyNew, { onChoose(true) }, Modifier.weight(1f))
    }
}

/** The folder of the server that new photos go to (requirement R62). */
@Composable
internal fun FolderChoice(folders: List<LibraryFolder>, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    Line(Res.string.sync_folder)
    val writable = folders.filter { it.rights.upload }
    if (writable.isEmpty()) Line(Res.string.sync_no_folder)
    writable.forEach { folder ->
        Choice(folder.name, folder.id == settings.folderId, { choose(settings.copy(folderId = folder.id)) }, Modifier.fillMaxWidth())
    }
}

/** Upload on or off, with the permission of the phone, and whether the photos that are there already are sent too. */
@Composable
internal fun UploadChoice(access: PhotoAccess, onAskAccess: () -> Unit, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    Line(Res.string.sync_access)
    if (access == PhotoAccess.None) {
        Line(Res.string.sync_access_denied)
        PillButton(Res.string.sync_access_ask, onAskAccess, Modifier.fillMaxWidth())
    } else if (access == PhotoAccess.Limited) {
        Line(Res.string.sync_access_limited)
    }
    CheckRow(Res.string.sync_enabled, settings.enabled, enabled = access != PhotoAccess.None) { choose(settings.copy(enabled = it)) }
    AllOrNew(Res.string.sync_scope, settings.onlyNew) { choose(settings.copy(onlyNew = it)) }
    AllOrNew(Res.string.sync_delete_scope, settings.deleteOnlyNew) { choose(settings.copy(deleteOnlyNew = it)) }
}

/** Whether screenshots have a folder of their own, its name, and whether those on the NAS are moved there (requirement R60). */
@Composable
internal fun ScreenshotChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_screenshots, settings.screenshotsApart) { choose(settings.copy(screenshotsApart = it)) }
    if (!settings.screenshotsApart) return
    var name by remember { mutableStateOf(settings.screenshotFolder) }
    LoginField(
        value = name,
        onValueChange = {
            name = it
            choose(settings.copy(screenshotFolder = it))
        },
        label = Res.string.sync_screenshot_folder,
        enabled = true,
        keyboardType = KeyboardType.Text,
    )
    CheckRow(Res.string.sync_move_screenshots, settings.moveScreenshots) { choose(settings.copy(moveScreenshots = it)) }
}

@Composable
internal fun NetworkChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_mobile_data, settings.mobileData) { choose(settings.copy(mobileData = it)) }
}

@Composable
internal fun NameChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_date_in_name, settings.dateInName) { choose(settings.copy(dateInName = it)) }
}

@Composable
internal fun LiveChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_keep_live, settings.keepLive) { choose(settings.copy(keepLive = it)) }
}

/** Whether uploaded photos are removed from the phone, which ones, and how much stays (requirement R20). */
@Composable
internal fun RemoveChoice(library: PhotoLibrary, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    val hasLivePhotos = library.hasLivePhotos
    CheckRow(Res.string.sync_remove, settings.remove) { choose(settings.copy(remove = it)) }
    if (!settings.remove) return
    AllOrNew(Res.string.sync_remove_scope, settings.removeOnlyNew) { choose(settings.copy(removeOnlyNew = it)) }
    Line(Res.string.sync_remove_limits)
    if (library.canDeleteWithoutAsking()) {
        PillButton(Res.string.sync_delete_silently, library::askToDeleteWithoutAsking, Modifier.fillMaxWidth())
    }
    NumberField(Res.string.sync_max_days, settings.maxDays) { choose(settings.copy(maxDays = it)) }
    NumberField(Res.string.sync_max_count, settings.maxCount) { choose(settings.copy(maxCount = it)) }
    NumberField(Res.string.sync_max_gigabytes, settings.maxGigabytes) { choose(settings.copy(maxGigabytes = it)) }
    if (!settings.hasLimit) Line(Res.string.sync_remove_all)
    if (hasLivePhotos && !settings.keepLive) Line(Res.string.sync_remove_live)
}

/** A field for a whole number; empty is 0, which is no limit. */
@Composable
private fun NumberField(label: StringResource, value: Int, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf(if (value == 0) "" else value.toString()) }
    LoginField(
        value = text,
        onValueChange = { typed ->
            text = typed.filter { it in '0'..'9' }.take(6)
            onChange(text.toIntOrNull() ?: 0)
        },
        label = label,
        enabled = true,
        keyboardType = KeyboardType.Number,
    )
}
