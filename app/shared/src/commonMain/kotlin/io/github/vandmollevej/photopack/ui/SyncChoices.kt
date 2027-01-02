package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.settings_cache_photos
import io.github.vandmollevej.photopack.net.ViewChoices
import io.github.vandmollevej.photopack.net.ViewFolder
import io.github.vandmollevej.photopack.net.view
import io.github.vandmollevej.photopack.net.saveView
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import io.github.vandmollevej.photopack.resources.recycle_rules_photos
import io.github.vandmollevej.photopack.resources.sync_delete_from_server
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import io.github.vandmollevej.photopack.library.CacheController
import io.github.vandmollevej.photopack.library.CacheSettings
import io.github.vandmollevej.photopack.sync.SyncController
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_megabytes
import io.github.vandmollevej.photopack.resources.setup_done
import io.github.vandmollevej.photopack.resources.sync_clear_uploaded
import io.github.vandmollevej.photopack.resources.sync_days
import io.github.vandmollevej.photopack.resources.sync_limit_days
import io.github.vandmollevej.photopack.resources.sync_limit_images
import io.github.vandmollevej.photopack.resources.sync_limit_storage
import io.github.vandmollevej.photopack.resources.sync_limit_videos
import io.github.vandmollevej.photopack.resources.sync_not_set
import io.github.vandmollevej.photopack.resources.sync_one_day
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import io.github.vandmollevej.photopack.resources.sync_delete_silently_granted
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import io.github.vandmollevej.photopack.sync.ConflictPolicy
import io.github.vandmollevej.photopack.sync.DateStyle
import io.github.vandmollevej.photopack.sync.NameFormat
import io.github.vandmollevej.photopack.resources.conflict_ignore
import io.github.vandmollevej.photopack.resources.conflict_keep_both
import io.github.vandmollevej.photopack.resources.conflict_keep_newest
import io.github.vandmollevej.photopack.resources.sync_after
import io.github.vandmollevej.photopack.resources.sync_before
import io.github.vandmollevej.photopack.resources.sync_conflicts
import io.github.vandmollevej.photopack.resources.sync_conflicts_ask
import io.github.vandmollevej.photopack.resources.sync_rename_uploaded
import io.github.vandmollevej.photopack.resources.sync_rename_screenshots
import io.github.vandmollevej.photopack.resources.sync_screenshot_prefix
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.LibraryFolder
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.people_rename
import io.github.vandmollevej.photopack.resources.sync_access
import io.github.vandmollevej.photopack.resources.sync_access_ask
import io.github.vandmollevej.photopack.resources.sync_access_denied
import io.github.vandmollevej.photopack.resources.sync_access_granted
import io.github.vandmollevej.photopack.resources.sync_access_limited
import io.github.vandmollevej.photopack.resources.sync_all
import io.github.vandmollevej.photopack.resources.sync_date_in_name
import io.github.vandmollevej.photopack.resources.sync_delete_silently
import io.github.vandmollevej.photopack.resources.sync_folder
import io.github.vandmollevej.photopack.resources.sync_convert_heic
import io.github.vandmollevej.photopack.resources.sync_keep_live
import io.github.vandmollevej.photopack.resources.sync_move_screenshots
import io.github.vandmollevej.photopack.resources.sync_no_folder
import io.github.vandmollevej.photopack.resources.sync_only_new
import io.github.vandmollevej.photopack.resources.sync_remove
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.inside
import io.github.vandmollevej.photopack.resources.sync_delete_on_server
import io.github.vandmollevej.photopack.resources.sync_no
import io.github.vandmollevej.photopack.resources.sync_yes
import io.github.vandmollevej.photopack.resources.conflict_auto
import io.github.vandmollevej.photopack.resources.conflict_keep_best
import io.github.vandmollevej.photopack.resources.conflict_overwrite
import io.github.vandmollevej.photopack.resources.settings_cache_newest
import io.github.vandmollevej.photopack.resources.settings_cache_size
import io.github.vandmollevej.photopack.resources.sync_screenshot_text
import io.github.vandmollevej.photopack.resources.upload_on_mobile
import io.github.vandmollevej.photopack.resources.upload_on_wifi
import io.github.vandmollevej.photopack.resources.upload_photos_auto
import io.github.vandmollevej.photopack.resources.upload_videos_auto

// The choices of the upload, each used both by the setup at the first login and by Settings, so that the two say the same.
// Nothing new in look: brown text, the fields of the login and the mark of the app.

@Composable
private fun Line(text: StringResource) = Text(stringResource(text), color = PhotoPackColors.Brown, modifier = TextSides)

/** The words over a field or a set of choices: a little heavier than body text, and close to what is under them. */
@Composable
private fun FieldLabel(text: String) = Text(text, color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = Modifier.labelPart().then(TextSides))

/**
 * Words with the field or the choices under them, as one: the only way to set words over a field. The words stand close to
 * their own field, and there is clearly more room to what is before and after (see [Room]). A mark in [modifier] counts
 * instead of that of a group.
 */
@Composable
internal fun FieldGroup(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Stack(modifier.groupPart()) {
    FieldLabel(title)
    content()
}

@Composable
internal fun FieldGroup(title: StringResource, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    FieldGroup(stringResource(title), modifier, content)

@Composable
internal fun TwoChoices(title: StringResource, first: StringResource, second: StringResource, secondChosen: Boolean, onChoose: (Boolean) -> Unit) {
    FieldGroup(title) {
        // Where there are two to choose between, they share one pill (the owner, 2026-12-30).
        PillChoice(listOf(stringResource(first), stringResource(second)), if (secondChosen) 1 else 0, { onChoose(it == 1) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun AllOrNew(title: StringResource, onlyNew: Boolean, onChoose: (Boolean) -> Unit) =
    TwoChoices(title, Res.string.sync_all, Res.string.sync_only_new, onlyNew, onChoose)

@Composable
internal fun FolderChoice(
    folders: List<LibraryFolder>,
    albums: List<Album>,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) = FieldGroup(Res.string.sync_folder) {
    // The folders follow each other as the lines of a list. With the 4 under it the last one
    // has the same air below its words as a line with a tick box.
    Column(Modifier.rowPart().padding(bottom = 4.dp)) { FolderTree(folders, albums, settings, choose) }
}

/**
 * The folder of the server that new photos go to (requirement R62), however deep. Closed it shows the chosen one; a tap
 * unfolds the folders below, and the arrow of a folder unfolds what is in it.
 */
@Composable
private fun FolderTree(
    folders: List<LibraryFolder>,
    albums: List<Album>,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) {
    val writable = folders.filter { it.rights.upload }
    if (writable.isEmpty()) {
        Line(Res.string.sync_no_folder)
        return
    }
    var unfolded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    if (!unfolded) {
        val chosen = writable.firstOrNull { it.id == settings.folderId } ?: writable.first()
        val name = settings.folderPath.substringAfterLast('/').ifEmpty { chosen.name }
        FolderRow(name, depth = 0, chosen = true, more = true, open = false, onChoose = null) {
            unfolded = true
            // Every folder above the chosen one is unfolded, so that it is in sight.
            val parts = settings.folderPath.split('/').dropLast(1)
            open = if (settings.folderPath.isEmpty()) emptySet() else
                (0..parts.size).mapTo(HashSet()) { "${chosen.id}/${parts.take(it).joinToString("/")}" }
        }
        return
    }

    @Composable
    fun folder(folderId: String, path: String, name: String, depth: Int, mayChoose: Boolean) {
        val key = "$folderId/$path"
        val inside = albums.inside(folderId, path).sortedBy { it.name.lowercase() }
        val isOpen = key in open
        FolderRow(
            name,
            depth,
            chosen = settings.folderId == folderId && settings.folderPath == path,
            more = inside.isNotEmpty(),
            open = isOpen,
            onChoose = if (mayChoose) ({ choose(settings.copy(folderId = folderId, folderPath = path)) }) else null,
        ) { open = if (isOpen) open - key else open + key }
        if (isOpen) inside.forEach { folder(folderId, it.path, it.name, depth + 1, it.writable) }
    }
    writable.forEach { folder(it.id, "", it.name, 0, true) }
}

/**
 * One folder: the mark, the folder, its name and the arrow. A tap anywhere on the line chooses the folder, and only the
 * arrow unfolds it (the owner, 2026-12-30). A line that cannot be chosen ([onChoose] is null) unfolds.
 */
@Composable
internal fun FolderRow(
    name: String,
    depth: Int,
    chosen: Boolean,
    more: Boolean,
    open: Boolean,
    onChoose: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(FolderRowHeight)
            .clickable(role = Role.Button, onClick = onChoose ?: onOpen)
            .semantics { selected = chosen }
            .padding(start = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (depth > 0) Spacer(Modifier.width(TopIconSize * depth))
        TickMark(chosen)
        Icon(Symbols.Folder, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
        Text(name, color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        // The thin arrow of the places, right after the name (the owner, 2026-12-29).
        if (more) FoldArrow(open, onOpen)
    }
}

/** The permission of the phone, and which of its photos are uploaded. */
@Composable
internal fun UploadChoice(
    access: PhotoAccess,
    denied: Boolean,
    onAskAccess: () -> Unit,
    onReviewAccess: () -> Unit,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) {
    // One sentence: what is needed, after a no where it is changed, or what PhotoPack has been given.
    when {
        access == PhotoAccess.None && denied -> Line(Res.string.sync_access_denied)
        access == PhotoAccess.None -> Line(Res.string.sync_access)
        access == PhotoAccess.Limited -> Line(Res.string.sync_access_limited)
        else -> AccessGranted(onReviewAccess)
    }
    // After a no the phone does not ask again, so the same button opens the settings of the phone.
    if (access == PhotoAccess.None) {
        PillButton(Res.string.sync_access_ask, if (denied) onReviewAccess else onAskAccess, Modifier.fillMaxWidth())
    }
    AllOrNew(Res.string.sync_scope, settings.onlyNew) { choose(settings.copy(onlyNew = it)) }
}

/** Whether what is deleted on the phone, outside PhotoPack and in it, is deleted on the server too. */
@Composable
internal fun ServerDeletionChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    YesOrNo(Res.string.sync_delete_on_server, settings.deleteOnServer) { choose(settings.copy(deleteOnServer = it)) }
    YesOrNo(Res.string.sync_delete_from_server, settings.deleteFromServer) { choose(settings.copy(deleteFromServer = it)) }
}

@Composable
private fun YesOrNo(question: StringResource, yes: Boolean, onChoose: (Boolean) -> Unit) =
    TwoChoices(question, Res.string.sync_yes, Res.string.sync_no, !yes) { onChoose(!it) }

/**
 * That PhotoPack has all the photos: a square box in dark brown with a white tick in a brown circle at its side. A tap
 * opens the page of PhotoPack in the settings of the phone, the only place where the access can be changed or taken back.
 */
@Composable
private fun AccessGranted(onReview: () -> Unit) = Row(
    Modifier.blockPart().fillMaxWidth().background(PhotoPackColors.Brown).clickable(role = Role.Button, onClick = onReview).padding(horizontal = TextInset, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(stringResource(Res.string.sync_access_granted), color = PhotoPackColors.Cream, modifier = Modifier.weight(1f))
    Box(Modifier.size(20.dp).background(PhotoPackColors.Brown, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Symbols.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
    }
}

/** Whether screenshots have a folder of their own, its name, and whether those on the NAS are moved there (requirement R60). */
@Composable
internal fun ScreenshotChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_screenshots, settings.screenshotsApart) { choose(settings.copy(screenshotsApart = it)) }
    if (!settings.screenshotsApart) return
    var name by remember { mutableStateOf(settings.screenshotFolder) }
    FieldGroup(Res.string.sync_screenshot_folder) {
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
    }
    CheckRow(Res.string.sync_move_screenshots, settings.moveScreenshots) { choose(settings.copy(moveScreenshots = it)) }
}

/** Where photos, or with [video] the videos, are uploaded by themselves. With neither ticked they never are. */
@Composable
internal fun NetworkChoice(settings: SyncSettings, video: Boolean, choose: (SyncSettings) -> Unit) = FieldGroup(if (video) Res.string.upload_videos_auto else Res.string.upload_photos_auto) {
    CheckRow(Res.string.upload_on_wifi, if (video) settings.videosWifi else settings.photosWifi) {
        choose(if (video) settings.copy(videosWifi = it) else settings.copy(photosWifi = it))
    }
    CheckRow(Res.string.upload_on_mobile, if (video) settings.videosMobile else settings.photosMobile) {
        choose(if (video) settings.copy(videosMobile = it) else settings.copy(photosMobile = it))
    }
}

@Composable
internal fun NameChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_convert_heic, settings.convertHeic) { choose(settings.copy(convertHeic = it)) }
    CheckRow(Res.string.sync_date_in_name, settings.dateInName) { choose(settings.copy(dateInName = it)) }
    if (!settings.dateInName) return
    ExampleChoice(DateStyle.entries, settings.dateStyle, { it.apply(EXAMPLE_STAMP) }) { choose(settings.copy(dateStyle = it)) }
    ExampleChoice(NameFormat.entries, settings.nameFormat, { it.apply(EXAMPLE_STAMP, EXAMPLE_NAME, settings.dateStyle) }) {
        choose(settings.copy(nameFormat = it))
    }
    BeforeAfter(settings.nameFormat.apply(EXAMPLE_STAMP, EXAMPLE_NAME, settings.dateStyle))
    CheckRow(Res.string.sync_rename_uploaded, settings.renameUploaded) { choose(settings.copy(renameUploaded = it)) }
}

/** The user's own text first in the name of screenshots: it stands with the other choices about them. */
@Composable
internal fun ScreenshotNameChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_screenshot_prefix, settings.screenshotPrefix) { choose(settings.copy(screenshotPrefix = it)) }
    if (!settings.screenshotPrefix) return
    var text by remember { mutableStateOf(settings.screenshotText) }
    FieldGroup(Res.string.sync_screenshot_text) {
        LoginField(
            value = text,
            onValueChange = {
                text = it
                choose(settings.copy(screenshotText = it))
            },
            label = Res.string.sync_screenshot_text,
            enabled = true,
            keyboardType = KeyboardType.Text,
        )
    }
    BeforeAfter(settings.screenshotStart + EXAMPLE_NAME)
    CheckRow(Res.string.sync_rename_screenshots, settings.renameScreenshots) { choose(settings.copy(renameScreenshots = it)) }
}

/** How a name is before and after the change. */
@Composable
private fun BeforeAfter(after: String) = Text(
    "${stringResource(Res.string.sync_before)} $EXAMPLE_NAME\n${stringResource(Res.string.sync_after)} $after",
    color = PhotoPackColors.Brown,
    modifier = TextSides,
)

@Composable
internal fun LiveChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_keep_live, settings.keepLive) { choose(settings.copy(keepLive = it)) }
}

private const val EXAMPLE_NAME = "IMG_0042.jpg"
private const val EXAMPLE_STAMP = "2026-12-28_14.30.05"

/** The date or the form of a name with the date: closed it shows the chosen one, and a tap unfolds them all. Long names break. */
@Composable
private fun <T> ExampleChoice(options: List<T>, chosen: T, example: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Column(verticalArrangement = Arrangement.spacedBy(Room.List)) {
        DropdownField(example(chosen), open) { open = !open }
        if (open) {
            DropList(options, chosen, example, {
                onChoose(it)
                open = false
            })
        }
    }
}

/** What happens to a photo whose name is taken on the server by another file. */
@Composable
internal fun ConflictRows(settings: SyncSettings, choose: (SyncSettings) -> Unit) = FieldGroup(Res.string.sync_conflicts) {
    listOf(
        ConflictPolicy.Ask to Res.string.sync_conflicts_ask,
        ConflictPolicy.Auto to Res.string.conflict_auto,
        ConflictPolicy.KeepBoth to Res.string.conflict_keep_both,
        ConflictPolicy.KeepNewest to Res.string.conflict_keep_newest,
        ConflictPolicy.KeepBest to Res.string.conflict_keep_best,
        ConflictPolicy.Overwrite to Res.string.conflict_overwrite,
        ConflictPolicy.Ignore to Res.string.conflict_ignore,
    ).forEach { (policy, label) ->
        CheckRow(label, settings.onConflict == policy) { choose(settings.copy(onConflict = policy)) }
    }
}

/** Whether uploaded photos are removed from the phone at once (requirement R20). */
@Composable
internal fun RemoveChoice(library: PhotoLibrary, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    YesOrNo(Res.string.sync_remove, settings.remove) { choose(settings.copy(remove = it)) }
    if (settings.remove) RemoveDetails(library, settings, choose)
}

/** How much of what is uploaded stays on the phone (requirement R20). */
@Composable
internal fun RemoveLimits(library: PhotoLibrary, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_remove_limits, settings.useLimits) { choose(settings.copy(useLimits = it)) }
    if (!settings.useLimits) return
    // The maximums come when the square is ticked.
    val notSet = stringResource(Res.string.sync_not_set)
    val days = stringResource(Res.string.sync_days, 0)
    val oneDay = stringResource(Res.string.sync_one_day)
    LimitChoice(Res.string.sync_limit_days, DAYS, settings.maxDays, { if (it == 0) notSet else if (it == 1) oneDay else days.replace("0", it.toString()) }) {
        choose(settings.copy(maxDays = it, useLimits = true))
    }
    LimitChoice(Res.string.sync_limit_images, IMAGES, settings.maxCount, { if (it == 0) notSet else it.toString() }) {
        choose(settings.copy(maxCount = it, useLimits = true))
    }
    LimitChoice(Res.string.sync_limit_videos, VIDEOS, settings.maxVideos, { if (it == 0) notSet else it.toString() }) {
        choose(settings.copy(maxVideos = it, useLimits = true))
    }
    LimitChoice(Res.string.sync_limit_storage, GIGABYTES, settings.maxGigabytes, { if (it == 0) notSet else "$it GB" }) {
        choose(settings.copy(maxGigabytes = it, useLimits = true))
    }
    // The setup has both on one page: it is asked once.
    if (!settings.remove) RemoveDetails(library, settings, choose)
}

/** Which photos may be removed, and the leave to do it without asking. */
@Composable
private fun RemoveDetails(library: PhotoLibrary, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    AllOrNew(Res.string.sync_remove_scope, settings.removeOnlyNew) { choose(settings.copy(removeOnlyNew = it)) }
    // The permission is given in the Settings of the phone, so it is read again while this is open.
    var granted by remember { mutableStateOf(library.mayDeleteWithoutAsking()) }
    LaunchedEffect(library) {
        while (true) {
            delay(1000)
            granted = library.mayDeleteWithoutAsking()
        }
    }
    if (granted) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(SearchSymbols.CheckCircle, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(IconSize))
            Box(Modifier.weight(1f)) { Line(Res.string.sync_delete_silently_granted) }
        }
    } else if (library.canDeleteWithoutAsking()) {
        PillButton(Res.string.sync_delete_silently, library::askToDeleteWithoutAsking, Modifier.fillMaxWidth())
    }
    if (library.hasLivePhotos && !settings.keepLive) Line(Res.string.sync_remove_live)
}

// 0 is "Not set", which is no limit.
private val DAYS = (0..360).toList()
private val IMAGES = listOf(0) + (100..10_000 step 100)
private val VIDEOS = listOf(0) + (10..1000 step 10)
private val GIGABYTES = (0..500).toList()

// The folders of a tree stand close (the owner, 2026-12-29).
private val FolderRowHeight = 36.dp

/** A closed dropdown: a pill with what is chosen and an arrow down. */
@Composable
private fun DropdownField(text: String, open: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.heightIn(min = PillHeight).border(1.dp, PhotoPackColors.Edge, shape).clip(shape)
            .clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = TextInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        DropArrow(open)
    }
}

/** A limit, chosen with the number picker of the phone in a sheet at the bottom. */
@Composable
internal fun LimitChoice(title: StringResource, values: List<Int>, value: Int, label: (Int) -> String, onChoose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // A number from before there was a picker takes the nearest one in the list.
    val at = values.indexOfFirst { it >= value }.let { if (it < 0) values.lastIndex else it }
    FieldGroup(title) {
        DropdownField(label(values[at]), modifier = Modifier.fillMaxWidth(0.5f)) { open = true }
    }
    if (!open) return
    var chosen by remember { mutableStateOf(at) }
    // A popup and not a dialog: a dialog also darkens what is behind it, which no other box does.
    Popup(alignment = Alignment.Center, onDismissRequest = { open = false }, properties = PopupProperties(focusable = true)) {
        WindowVeil.Register()
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.padding(horizontal = EdgePadding).fillMaxWidth().background(PhotoPackColors.Cream, shape).border(1.dp, PhotoPackColors.Edge, shape).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NumberWheel(values.map(label), at) { chosen = it }
            PillButton(Res.string.setup_done, {
                onChoose(values[chosen])
                open = false
            }, Modifier.fillMaxWidth())
        }
    }
}

/** How much room the pictures that are kept for showing may take, and how many of the newest are kept ready. */
@Composable
internal fun CacheChoice(cache: CacheController) {
    CacheSizeChoice(cache)
    CacheNewestChoice(cache)
}

/** How many of the newest photos are kept ready. */
@Composable
internal fun CacheNewestChoice(cache: CacheController) {
    val settings by cache.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val photos = CacheSettings.NEWEST_CHOICES.associateWith { stringResource(Res.string.recycle_rules_photos, it) }
    FieldGroup(Res.string.settings_cache_newest) {
        Dropdown(settings.newest, CacheSettings.NEWEST_CHOICES, { photos[it] ?: it.toString() }, {
            scope.launch { cache.choose(settings.copy(newest = it)) }
        }, Modifier.fillMaxWidth(0.5f))
    }
}

/** How much room the pictures kept on the phone may take. */
@Composable
internal fun CacheSizeChoice(cache: CacheController) {
    val settings by cache.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val used by cache.cache.used.collectAsState()
    var photos by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(settings.maxBytes, used) { photos = cache.photosIn(settings.maxBytes) }

    @Composable
    fun size(megabytes: Int) = if (megabytes < 1024) {
        stringResource(Res.string.settings_megabytes, megabytes)
    } else {
        stringResource(Res.string.settings_gigabytes, megabytes / 1024)
    }
    FieldGroup(Res.string.settings_cache_size) {
        Column(verticalArrangement = Arrangement.spacedBy(Room.List)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownField(size(settings.maxMegabytes), open, Modifier.weight(1f)) { open = !open }
                // How many photos that is, by the size of those already kept.
                Text(photos?.let { stringResource(Res.string.settings_cache_photos, it.toString()) }.orEmpty(), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
            }
            if (open) {
                val sizes = CacheSettings.MAX_CHOICES.associateWith { size(it) }
                DropList(CacheSettings.MAX_CHOICES, settings.maxMegabytes, { sizes[it].orEmpty() }, {
                    scope.launch { cache.choose(settings.copy(maxMegabytes = it)) }
                    open = false
                })
            }
        }
    }
}

/** Removes what is uploaded from the phone, now. The dark button last under Settings, and a pill as the others on Storage. */
@Composable
internal fun ClearUploaded(sync: SyncController, pill: Boolean = false) {
    val scope = rememberCoroutineScope()
    // Asked here only when the phone itself will not ask.
    var asking by remember { mutableStateOf(emptyList<String>()) }
    val clear: () -> Unit = {
        scope.launch {
            val ids = sync.engine.uploadedOnPhone()
            if (ids.isEmpty()) return@launch
            if (sync.library.mayDeleteWithoutAsking()) {
                asking = ids
            } else {
                sync.engine.clear(ids)
            }
        }
    }
    if (pill) IconWordPill(SearchSymbols.Delete, Res.string.sync_clear_uploaded, clear) else IconRowButton(SearchSymbols.Delete, Res.string.sync_clear_uploaded, clear)
    if (asking.isEmpty()) return
    Popup(onDismissRequest = { asking = emptyList() }, properties = PopupProperties(focusable = true)) {
        WindowVeil.Register()
        DeleteBox(asking.size, onDismiss = { asking = emptyList() }) { _ ->
            val ids = asking
            asking = emptyList()
            scope.launch { sync.engine.clear(ids) }
        }
    }
}

/**
 * What is shown in the app: a tick for every folder the user may read. The same in Settings and in the setup, under the
 * words of each (the owner, 2026-12-30). Every tick is kept at once.
 */
@Composable
internal fun ViewChoice(services: AppServices, intro: StringResource, renames: Boolean = false) {
    var view by remember { mutableStateOf<ViewChoices?>(null) }
    var renaming by remember { mutableStateOf<ViewFolder?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(services) { view = services.api.view() }

    fun keep(wanted: ViewChoices) {
        val before = view
        view = wanted
        scope.launch {
            if (!services.api.saveView(wanted)) view = before else services.library.reload()
        }
    }

    Text(stringResource(intro), color = PhotoPackColors.Brown, modifier = TextSides)
    val kept = view ?: return
    // The pills of Rename fill their lines, so these are boxes and not the lines of a list.
    Column(if (renames) Modifier else Modifier.rowPart(), verticalArrangement = Arrangement.spacedBy(if (renames) Room.Part else 0.dp)) {
        kept.folders.forEach { folder ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).heightIn(min = PillHeight)
                        .toggleable(folder.shown, role = Role.Checkbox) { on ->
                            keep(kept.copy(folders = kept.folders.map { if (it.id == folder.id) it.copy(shown = on) else it }))
                        }
                        .padding(start = TextInset, end = if (renames) 12.dp else TextInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.width(26.dp)) { TickBox(folder.shown) }
                    Icon(Symbols.Folder, contentDescription = null, tint = PhotoPackColors.Brown)
                    Text(folder.name, color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (renames) QuietPill(Res.string.people_rename, { renaming = folder }, Modifier.padding(end = 12.dp))
            }
        }
    }
    renaming?.let { folder ->
        Popup(onDismissRequest = { renaming = null }, properties = PopupProperties(focusable = true)) {
            WindowVeil.Register()
            RenameFolderBox(services, folder.id, folder.name, folder.own, onDismiss = {
                renaming = null
                scope.launch { services.api.view()?.let { view = it } }
            })
        }
    }
}
