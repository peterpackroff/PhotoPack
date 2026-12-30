package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.settings_cache_photos
import androidx.compose.runtime.CompositionLocalProvider
import io.github.vandmollevej.photopack.net.ViewChoices
import io.github.vandmollevej.photopack.net.ViewFolder
import io.github.vandmollevej.photopack.net.view
import io.github.vandmollevej.photopack.net.saveView
import io.github.vandmollevej.photopack.net.notifications
import io.github.vandmollevej.photopack.resources.view_notify
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import io.github.vandmollevej.photopack.resources.recycle_rules_photos
import io.github.vandmollevej.photopack.resources.settings_off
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import io.github.vandmollevej.photopack.sync.ConflictPolicy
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
import io.github.vandmollevej.photopack.resources.sync_videos
import io.github.vandmollevej.photopack.resources.sync_videos_wifi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import io.github.vandmollevej.photopack.resources.sync_enabled
import io.github.vandmollevej.photopack.resources.sync_folder
import io.github.vandmollevej.photopack.resources.sync_keep_live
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.domain.inside
import io.github.vandmollevej.photopack.resources.sync_delete_on_server
import io.github.vandmollevej.photopack.resources.sync_no
import io.github.vandmollevej.photopack.resources.sync_yes

// The choices of the upload, each used both by the setup at the first login and by Settings, so that the two say the same.
// Nothing new in look: brown text, the fields of the login and the mark of the app.

@Composable
private fun Line(text: StringResource) = Text(stringResource(text), color = PhotoPackColors.Brown, modifier = TextSides)

/** The words over a field or a set of choices: a little heavier than body text, and close to what is under them. */
@Composable
internal fun FieldLabel(text: StringResource) = Text(stringResource(text), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = Modifier.labelPart().then(TextSides))

@Composable
private fun TwoChoices(title: StringResource, first: StringResource, second: StringResource, secondChosen: Boolean, onChoose: (Boolean) -> Unit) {
    // One block, so that a question stands by its own answers and apart from those of the question before it.
    Stack(Modifier.headingPart()) {
        FieldLabel(title)
        // Where there are two to choose between, they share one pill (the owner, 2026-12-30).
        PillChoice(listOf(stringResource(first), stringResource(second)), if (secondChosen) 1 else 0, { onChoose(it == 1) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun AllOrNew(title: StringResource, onlyNew: Boolean, onChoose: (Boolean) -> Unit) =
    TwoChoices(title, Res.string.sync_all, Res.string.sync_only_new, onlyNew, onChoose)

// One block, so that the heading stands right above its folder, as above every other choice. With the 4 under it the last
// folder has the same air below its words as a line with a tick box.
@Composable
internal fun FolderChoice(
    folders: List<LibraryFolder>,
    albums: List<Album>,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) = Column(Modifier.padding(bottom = 4.dp)) { FolderTree(folders, albums, settings, choose) }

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
    FieldLabel(Res.string.sync_folder)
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

/** Upload on or off, with the permission of the phone, and what happens to photos deleted on the phone. */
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
    if (access == PhotoAccess.None && !denied) {
        PillButton(Res.string.sync_access_ask, onAskAccess, Modifier.fillMaxWidth())
    }
    CheckRow(Res.string.sync_enabled, settings.enabled, enabled = access != PhotoAccess.None) { choose(settings.copy(enabled = it)) }
    AllOrNew(Res.string.sync_scope, settings.onlyNew) { choose(settings.copy(onlyNew = it)) }
    TwoChoices(Res.string.sync_delete_on_server, Res.string.sync_yes, Res.string.sync_no, !settings.deleteOnServer) {
        choose(settings.copy(deleteOnServer = !it))
    }
    CheckRow(Res.string.sync_delete_from_server, settings.deleteFromServer) { choose(settings.copy(deleteFromServer = it)) }
}

/**
 * That PhotoPack has all the photos: a square box in the light colour with a white tick in a brown circle at its side. A tap
 * opens the page of PhotoPack in the settings of the phone, the only place where the access can be changed or taken back.
 */
@Composable
private fun AccessGranted(onReview: () -> Unit) = Row(
    Modifier.blockPart().fillMaxWidth().background(PhotoPackColors.Edge).clickable(role = Role.Button, onClick = onReview).padding(horizontal = TextInset, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(stringResource(Res.string.sync_access_granted), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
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
    // The name of a field stands right above it.
    Stack(Modifier.headingPart()) {
        FieldLabel(Res.string.sync_screenshot_folder)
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

@Composable
internal fun NetworkChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_mobile_data, settings.mobileData) { choose(settings.copy(mobileData = it)) }
}

@Composable
internal fun NameChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    NameGroup(
        settings.dateInName,
        head = { CheckRow(Res.string.sync_date_in_name, settings.dateInName, framed = settings.dateInName) { choose(settings.copy(dateInName = it)) } },
    ) {
        NameFormatChoice(settings.nameFormat) { choose(settings.copy(nameFormat = it)) }
        Example(Res.string.sync_before, EXAMPLE_NAME)
        Example(Res.string.sync_after, settings.nameFormat.apply(EXAMPLE_STAMP, EXAMPLE_NAME))
        CheckRow(Res.string.sync_rename_uploaded, settings.renameUploaded) { choose(settings.copy(renameUploaded = it)) }
    }
}

/** The word first in the name of screenshots: in Settings it stands with the other choices about them. */
@Composable
internal fun ScreenshotNameChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    NameGroup(
        settings.screenshotPrefix,
        head = { CheckRow(Res.string.sync_screenshot_prefix, settings.screenshotPrefix, framed = settings.screenshotPrefix) { choose(settings.copy(screenshotPrefix = it)) } },
    ) {
        Example(Res.string.sync_before, EXAMPLE_NAME)
        Example(Res.string.sync_after, SyncSettings.SCREENSHOT_PREFIX + EXAMPLE_NAME)
        CheckRow(Res.string.sync_rename_screenshots, settings.renameScreenshots) { choose(settings.copy(renameScreenshots = it)) }
    }
}

/** A choice about names and, when it is on, what it does: all in one brown frame, so that they are seen to belong together. */
@Composable
private fun NameGroup(on: Boolean, head: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().then(if (on) Modifier.border(1.dp, PhotoPackColors.Brown, RoundedCornerShape(22.dp)).padding(bottom = 12.dp) else if (LocalEvenRoom.current) Modifier.rowPart() else Modifier),
) {
    head()
    if (on) {
        CompositionLocalProvider(LocalTickInset provides 0.dp) {
            Column(Modifier.fillMaxWidth().padding(start = 31.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
internal fun LiveChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_keep_live, settings.keepLive) { choose(settings.copy(keepLive = it)) }
}

/** Whether videos are uploaded, and whether they wait for Wi-Fi. */
@Composable
internal fun VideoChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_videos, settings.videos) { choose(settings.copy(videos = it)) }
    CheckRow(Res.string.sync_videos_wifi, settings.videosOnlyWifi, enabled = settings.videos) { choose(settings.copy(videosOnlyWifi = it)) }
}

private const val EXAMPLE_NAME = "IMG_0042.jpg"
private const val EXAMPLE_STAMP = "2026-12-28_14.30.05"

/** The form of a name with the date: closed it shows the chosen one, and a tap unfolds them all. Long names break. */
@Composable
private fun NameFormatChoice(chosen: NameFormat, onChoose: (NameFormat) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DropdownField(chosen.apply(EXAMPLE_STAMP, EXAMPLE_NAME), open) { open = !open }
        if (open) {
            DropList(NameFormat.entries, chosen, { it.apply(EXAMPLE_STAMP, EXAMPLE_NAME) }, {
                onChoose(it)
                open = false
            })
        }
    }
}

@Composable
private fun Example(label: StringResource, name: String) = Stack(Modifier.headingPart()) {
    Text(stringResource(label), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = Modifier.headingPart().then(TextSides))
    Text(name, color = PhotoPackColors.Brown, modifier = TextSides)
}

/** What happens to a photo whose name is taken on the server by another file. */
@Composable
internal fun ConflictRows(settings: SyncSettings, choose: (SyncSettings) -> Unit) = Stack(Modifier.headingPart()) {
    Text(stringResource(Res.string.sync_conflicts), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = Modifier.headingPart().then(TextSides))
    listOf(
        ConflictPolicy.Ask to Res.string.sync_conflicts_ask,
        ConflictPolicy.KeepBoth to Res.string.conflict_keep_both,
        ConflictPolicy.KeepNewest to Res.string.conflict_keep_newest,
        ConflictPolicy.Ignore to Res.string.conflict_ignore,
    ).forEach { (policy, label) ->
        CheckRow(label, settings.onConflict == policy) { choose(settings.copy(onConflict = policy)) }
    }
}

/** Whether uploaded photos are removed from the phone, which ones, and how much stays (requirement R20). */
@Composable
internal fun RemoveChoice(library: PhotoLibrary, settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    val hasLivePhotos = library.hasLivePhotos
    CheckRow(Res.string.sync_remove, settings.remove) { choose(settings.copy(remove = it)) }
    if (settings.remove) {
        AllOrNew(Res.string.sync_remove_scope, settings.removeOnlyNew) { choose(settings.copy(removeOnlyNew = it)) }
    }
    CheckRow(Res.string.sync_remove_limits, settings.useLimits) { choose(settings.copy(useLimits = it)) }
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
    } else if (settings.remove && library.canDeleteWithoutAsking()) {
        PillButton(Res.string.sync_delete_silently, library::askToDeleteWithoutAsking, Modifier.fillMaxWidth())
    }
    // The maximums come when the square is ticked.
    if (settings.useLimits) {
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
    }
    if (!settings.remove) return
    if (!(settings.useLimits && settings.hasLimit)) Line(Res.string.sync_remove_all)
    if (hasLivePhotos && !settings.keepLive) Line(Res.string.sync_remove_live)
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
    // More air above than between the words and their field.
    Stack(Modifier.headingPart()) {
        FieldLabel(title)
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

/** How many of the newest photos are kept ready. No heading: the value says what it is (the owner, 2026-12-29). */
@Composable
internal fun CacheNewestChoice(cache: CacheController) {
    val settings by cache.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val photos = CacheSettings.NEWEST_CHOICES.associateWith { stringResource(Res.string.recycle_rules_photos, it) }
    Dropdown(settings.newest, CacheSettings.NEWEST_CHOICES, { photos[it] ?: it.toString() }, {
        scope.launch { cache.choose(settings.copy(newest = it)) }
    }, Modifier.fillMaxWidth(0.5f))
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
    Stack(Modifier.headingPart()) {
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

/** Removes what is uploaded from the phone, now. A row across the page under Settings, a pill as the others on Storage. */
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

/** Set when the user has wanted to be told of new shared things on this phone. */
internal const val VIEW_PUSH_KEY = "view.push"

/**
 * What is shown in the app: a tick for every folder the user may read, and whether to be told of new shared things. The
 * same in Settings and in the setup, under the words of each (the owner, 2026-12-30). Every tick is kept at once.
 */
@Composable
internal fun ViewChoice(services: AppServices, intro: StringResource, askNow: Boolean = false, renames: Boolean = false) {
    var view by remember { mutableStateOf<ViewChoices?>(null) }
    var renaming by remember { mutableStateOf<ViewFolder?>(null) }
    val scope = rememberCoroutineScope()
    val ask = rememberAskNotices()
    val tell = rememberTellPhone(services)
    // The phone is told of its address at the next start of the app, once the user has wanted the messages.
    fun wantMessages() {
        services.store.write(VIEW_PUSH_KEY, "1")
        ask()
    }
    LaunchedEffect(services) {
        view = services.api.view()
        // In the setup the square is ticked from the start, so the phone is asked for leave here.
        if (askNow && view?.notify == true) wantMessages()
    }

    fun keep(wanted: ViewChoices, reload: Boolean) {
        val before = view
        view = wanted
        scope.launch {
            if (!services.api.saveView(wanted)) view = before else if (reload) services.library.reload()
        }
    }

    Text(stringResource(intro), color = PhotoPackColors.Brown, modifier = TextSides)
    val kept = view ?: return
    Column(verticalArrangement = Arrangement.spacedBy(if (renames) 12.dp else 0.dp)) {
        kept.folders.forEach { folder ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.rowPart().weight(1f).heightIn(min = PillHeight)
                        .toggleable(folder.shown, role = Role.Checkbox) { on ->
                            keep(kept.copy(folders = kept.folders.map { if (it.id == folder.id) it.copy(shown = on) else it }), reload = true)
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
    CheckRow(Res.string.view_notify, kept.notify, framed = true) { on ->
        keep(kept.copy(notify = on), reload = false)
        if (on) {
            wantMessages()
            scope.launch { services.api.notifications()?.let { tell(it.android) {} } }
        }
    }
}
