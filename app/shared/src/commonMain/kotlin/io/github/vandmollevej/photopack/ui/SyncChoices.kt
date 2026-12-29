package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.settings_newest
import io.github.vandmollevej.photopack.resources.settings_off
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.widthIn
import io.github.vandmollevej.photopack.resources.sync_delete_from_server
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import io.github.vandmollevej.photopack.library.CacheController
import io.github.vandmollevej.photopack.library.CacheSettings
import io.github.vandmollevej.photopack.sync.SyncController
import io.github.vandmollevej.photopack.resources.settings_cache_size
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.LibraryFolder
import io.github.vandmollevej.photopack.resources.Res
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
internal fun FieldLabel(text: StringResource) = Text(stringResource(text), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TwoChoices(title: StringResource, first: StringResource, second: StringResource, secondChosen: Boolean, onChoose: (Boolean) -> Unit) {
    // One block, so that a question stands by its own answers and apart from those of the question before it.
    Column {
        FieldLabel(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Choice(stringResource(first), !secondChosen) { onChoose(false) }
            Choice(stringResource(second), secondChosen) { onChoose(true) }
        }
    }
}

@Composable
private fun AllOrNew(title: StringResource, onlyNew: Boolean, onChoose: (Boolean) -> Unit) =
    TwoChoices(title, Res.string.sync_all, Res.string.sync_only_new, onlyNew, onChoose)

// One block, so that the heading stands right above its folder, as above every other choice.
@Composable
internal fun FolderChoice(
    folders: List<LibraryFolder>,
    albums: List<Album>,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) = Column { FolderTree(folders, albums, settings, choose) }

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
 * One folder: the mark, the folder, its name and the arrow. A tap anywhere on the line unfolds a folder with folders in it,
 * and then the mark chooses it. A folder without any is chosen by a tap on the line.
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
        Modifier.fillMaxWidth().height(PillHeight)
            .clickable(role = Role.Button, onClick = if (more) onOpen else onChoose ?: onOpen)
            .semantics { selected = chosen }
            .padding(start = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (depth > 0) Spacer(Modifier.width(TopIconSize * depth))
        val mark = if (more && onChoose != null) Modifier.clickable(role = Role.Checkbox, onClick = onChoose) else Modifier
        Box(mark.height(PillHeight), contentAlignment = Alignment.Center) { TickMark(chosen) }
        Icon(Symbols.Folder, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
        Text(name, color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (more) {
            Box(Modifier.size(PillHeight).clickable(role = Role.Button, onClick = onOpen), contentAlignment = Alignment.CenterEnd) {
                Icon(
                    SearchSymbols.ChevronRight,
                    contentDescription = name,
                    tint = PhotoPackColors.Brown,
                    modifier = Modifier.size(IconSize).rotate(if (open) 90f else 0f),
                )
            }
        }
    }
}

/** Upload on or off, with the permission of the phone, and what happens to photos deleted on the phone. */
@Composable
internal fun UploadChoice(
    access: PhotoAccess,
    denied: Boolean,
    onAskAccess: () -> Unit,
    settings: SyncSettings,
    choose: (SyncSettings) -> Unit,
) {
    // One sentence: what is needed, after a no where it is changed, or what PhotoPack has been given.
    Line(
        when {
            access == PhotoAccess.None && denied -> Res.string.sync_access_denied
            access == PhotoAccess.None -> Res.string.sync_access
            access == PhotoAccess.Limited -> Res.string.sync_access_limited
            else -> Res.string.sync_access_granted
        },
    )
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

/** Whether screenshots have a folder of their own, its name, and whether those on the NAS are moved there (requirement R60). */
@Composable
internal fun ScreenshotChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    CheckRow(Res.string.sync_screenshots, settings.screenshotsApart) { choose(settings.copy(screenshotsApart = it)) }
    if (!settings.screenshotsApart) return
    var name by remember { mutableStateOf(settings.screenshotFolder) }
    // The name of a field stands right above it.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    CheckRow(Res.string.sync_date_in_name, settings.dateInName) { choose(settings.copy(dateInName = it)) }
    if (settings.dateInName) DateInName(settings, choose)
    CheckRow(Res.string.sync_screenshot_prefix, settings.screenshotPrefix) { choose(settings.copy(screenshotPrefix = it)) }
    if (!settings.screenshotPrefix) return
    CheckRow(Res.string.sync_rename_screenshots, settings.renameScreenshots) { choose(settings.copy(renameScreenshots = it)) }
    Example(Res.string.sync_before, EXAMPLE_NAME)
    Example(Res.string.sync_after, SyncSettings.SCREENSHOT_PREFIX + EXAMPLE_NAME)
}

@Composable
private fun DateInName(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    NameFormatChoice(settings.nameFormat) { choose(settings.copy(nameFormat = it)) }
    Example(Res.string.sync_before, EXAMPLE_NAME)
    Example(Res.string.sync_after, settings.nameFormat.apply(EXAMPLE_STAMP, EXAMPLE_NAME))
    CheckRow(Res.string.sync_rename_uploaded, settings.renameUploaded) { choose(settings.copy(renameUploaded = it)) }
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
            Column(Modifier.fillMaxWidth().border(1.dp, PhotoPackColors.Edge, shape).clip(shape).padding(horizontal = TextInset, vertical = 8.dp)) {
                NameFormat.entries.forEach { form ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = PillHeight)
                            .selectable(selected = form == chosen, role = Role.RadioButton) {
                                onChoose(form)
                                open = false
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TickBox(form == chosen)
                        Text(form.apply(EXAMPLE_STAMP, EXAMPLE_NAME), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Example(label: StringResource, name: String) = Column {
    Text(stringResource(label), color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold, modifier = TextSides)
    Text(name, color = PhotoPackColors.Brown, modifier = TextSides)
}

/** What happens to a photo whose name is taken on the server by another file. */
@Composable
internal fun ConflictRows(settings: SyncSettings, choose: (SyncSettings) -> Unit) = Column {
    Text(stringResource(Res.string.sync_conflicts), color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold, modifier = TextSides)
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
    Row(
        Modifier.fillMaxWidth().heightIn(min = PillHeight)
            .toggleable(value = settings.useLimits, role = Role.Checkbox) { choose(settings.copy(useLimits = it)) }
            .padding(horizontal = TextInset),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TickBox(settings.useLimits)
        Text(stringResource(Res.string.sync_remove_limits), color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold)
    }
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

/** A closed dropdown: a pill with what is chosen and an arrow down. */
@Composable
private fun DropdownField(text: String, open: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = PillHeight).border(1.dp, PhotoPackColors.Edge, shape).clip(shape)
            .clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = TextInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        Icon(
            SearchSymbols.ChevronRight,
            contentDescription = null,
            tint = PhotoPackColors.Brown,
            modifier = Modifier.size(IconSize).rotate(if (open) 270f else 90f),
        )
    }
}

/** A limit, chosen with the number picker of the phone in a sheet at the bottom. */
@Composable
internal fun LimitChoice(title: StringResource, values: List<Int>, value: Int, label: (Int) -> String, onChoose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // A number from before there was a picker takes the nearest one in the list.
    val at = values.indexOfFirst { it >= value }.let { if (it < 0) values.lastIndex else it }
    // More air above than between the words and their field.
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(title)
        DropdownField(label(values[at])) { open = true }
    }
    if (!open) return
    var chosen by remember { mutableStateOf(at) }
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.padding(horizontal = BoxSides).widthIn(max = 420.dp).fillMaxWidth().background(PhotoPackColors.Cream, shape).border(1.dp, PhotoPackColors.Edge, shape).padding(24.dp),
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
    val settings by cache.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val off = stringResource(Res.string.settings_off)
    LimitChoice(Res.string.settings_newest, CacheSettings.NEWEST_CHOICES, settings.newest, { if (it == 0) off else it.toString() }) {
        scope.launch { cache.choose(settings.copy(newest = it)) }
    }
}

/** How much room the pictures kept on the phone may take. */
@Composable
internal fun CacheSizeChoice(cache: CacheController) {
    val settings by cache.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }

    @Composable
    fun size(megabytes: Int) = if (megabytes < 1024) {
        stringResource(Res.string.settings_megabytes, megabytes)
    } else {
        stringResource(Res.string.settings_gigabytes, megabytes / 1024)
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(Res.string.settings_cache_size)
        DropdownField(size(settings.maxMegabytes), open) { open = !open }
        if (open) {
            CacheSettings.MAX_CHOICES.forEach { choice ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = PillHeight)
                        .selectable(selected = choice == settings.maxMegabytes, role = Role.RadioButton) {
                            scope.launch { cache.choose(settings.copy(maxMegabytes = choice)) }
                            open = false
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TickBox(choice == settings.maxMegabytes)
                    Text(size(choice), color = PhotoPackColors.Brown)
                }
            }
        }
    }
}

/** Removes what is uploaded from the phone, now. */
@Composable
internal fun ClearUploaded(sync: SyncController) {
    val scope = rememberCoroutineScope()
    // Asked here only when the phone itself will not ask.
    var asking by remember { mutableStateOf(emptyList<String>()) }
    QuietPill(
        Res.string.sync_clear_uploaded,
        onClick = {
            scope.launch {
                val ids = sync.engine.uploadedOnPhone()
                if (ids.isEmpty()) return@launch
                if (sync.library.mayDeleteWithoutAsking()) {
                    asking = ids
                } else {
                    sync.engine.clear(ids)
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    if (asking.isEmpty()) return
    Dialog(onDismissRequest = { asking = emptyList() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DeleteBox(asking.size, onDismiss = { asking = emptyList() }) { _ ->
            val ids = asking
            asking = emptyList()
            scope.launch { sync.engine.clear(ids) }
        }
    }
}
