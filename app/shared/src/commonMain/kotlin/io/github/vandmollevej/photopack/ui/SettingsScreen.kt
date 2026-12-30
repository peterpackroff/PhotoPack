package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.problem_unexpected
import io.github.vandmollevej.photopack.resources.recycle_not_deleted
import io.github.vandmollevej.photopack.resources.recycle_empty
import io.github.vandmollevej.photopack.net.emptyRecycleBin
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import io.github.vandmollevej.photopack.resources.view_near_strip
import io.github.vandmollevej.photopack.resources.view_near_below
import io.github.vandmollevej.photopack.resources.view_near
import io.github.vandmollevej.photopack.resources.view_map_houses
import io.github.vandmollevej.photopack.resources.view_map_streets
import io.github.vandmollevej.photopack.resources.view_map_simple
import io.github.vandmollevej.photopack.resources.view_map
import io.github.vandmollevej.photopack.resources.view_place_full
import io.github.vandmollevej.photopack.resources.view_place_street
import io.github.vandmollevej.photopack.resources.view_place_town
import io.github.vandmollevej.photopack.resources.view_place
import io.github.vandmollevej.photopack.sync.PlaceShown
import io.github.vandmollevej.photopack.sync.MapStyle
import io.github.vandmollevej.photopack.net.PlacePosition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import io.github.vandmollevej.photopack.net.Storage
import io.github.vandmollevej.photopack.net.storage
import io.github.vandmollevej.photopack.resources.storage_title
import io.github.vandmollevej.photopack.resources.view_intro_settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Icon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.TagRun
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.tag_category_places
import io.github.vandmollevej.photopack.resources.tag_category_holidays
import io.github.vandmollevej.photopack.resources.tag_make
import io.github.vandmollevej.photopack.resources.tag_make_place
import io.github.vandmollevej.photopack.resources.tag_make_holiday
import io.github.vandmollevej.photopack.resources.tag_make_event
import io.github.vandmollevej.photopack.resources.tag_make_person
import io.github.vandmollevej.photopack.resources.tag_new_holiday
import io.github.vandmollevej.photopack.resources.tag_new_event
import io.github.vandmollevej.photopack.resources.tag_new_person
import io.github.vandmollevej.photopack.resources.tag_new
import io.github.vandmollevej.photopack.resources.tag_category_events
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import io.github.vandmollevej.photopack.resources.settings_section_view
import io.github.vandmollevej.photopack.resources.settings_photo_strip
import io.github.vandmollevej.photopack.resources.strip_original
import io.github.vandmollevej.photopack.resources.strip_cropped
import io.github.vandmollevej.photopack.resources.settings_converted_local
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.RecycleRules
import io.github.vandmollevej.photopack.net.recycleRules
import io.github.vandmollevej.photopack.net.saveRecycleRules
import io.github.vandmollevej.photopack.resources.menu_recycle_bin
import io.github.vandmollevej.photopack.resources.places_new
import io.github.vandmollevej.photopack.resources.places_save
import io.github.vandmollevej.photopack.resources.recycle_rules_note
import io.github.vandmollevej.photopack.resources.recycle_rules_older
import io.github.vandmollevej.photopack.resources.recycle_rules_size
import io.github.vandmollevej.photopack.resources.recycle_rules_count
import io.github.vandmollevej.photopack.resources.recycle_rules_days
import io.github.vandmollevej.photopack.resources.recycle_rules_photos
import io.github.vandmollevej.photopack.resources.recycle_rules_warning
import io.github.vandmollevej.photopack.resources.recycle_rules_not_saved
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import io.github.vandmollevej.photopack.resources.face_heading
import androidx.compose.foundation.layout.fillMaxSize
import kotlinx.coroutines.delay
import io.github.vandmollevej.photopack.net.TagAdmin
import io.github.vandmollevej.photopack.net.tagAdmin
import io.github.vandmollevej.photopack.net.changeAllTags
import io.github.vandmollevej.photopack.net.undoTagRun
import io.github.vandmollevej.photopack.resources.settings_section_tags
import io.github.vandmollevej.photopack.resources.tag_admin_off
import io.github.vandmollevej.photopack.resources.tag_admin_none
import io.github.vandmollevej.photopack.resources.tag_admin_new_name
import io.github.vandmollevej.photopack.resources.tag_admin_delete_question
import io.github.vandmollevej.photopack.resources.tag_admin_merge
import io.github.vandmollevej.photopack.resources.people_rename
import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.resources.tag_admin_log
import io.github.vandmollevej.photopack.resources.tag_admin_deleted
import io.github.vandmollevej.photopack.resources.tag_admin_running
import io.github.vandmollevej.photopack.resources.tag_admin_undoing
import io.github.vandmollevej.photopack.resources.tag_admin_undone
import io.github.vandmollevej.photopack.resources.tag_admin_stopped
import io.github.vandmollevej.photopack.resources.tag_admin_done
import io.github.vandmollevej.photopack.resources.tag_admin_changed
import io.github.vandmollevej.photopack.resources.tag_admin_failed
import io.github.vandmollevej.photopack.resources.tag_admin_undo_question
import io.github.vandmollevej.photopack.resources.geotags_undo
import io.github.vandmollevej.photopack.resources.tag_admin_yes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.frontOnly
import io.github.vandmollevej.photopack.net.setFrontOnly
import io.github.vandmollevej.photopack.resources.people_cancel
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.mail_server
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.settings_clear
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_megabytes
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.resources.settings_section_cache
import io.github.vandmollevej.photopack.resources.settings_section_files
import io.github.vandmollevej.photopack.resources.settings_section_notifications
import io.github.vandmollevej.photopack.resources.settings_section_remove
import io.github.vandmollevej.photopack.resources.settings_section_screenshots
import io.github.vandmollevej.photopack.resources.settings_section_storage
import io.github.vandmollevej.photopack.resources.settings_section_upload
import io.github.vandmollevej.photopack.resources.settings_used
import io.github.vandmollevej.photopack.resources.sync_status
import io.github.vandmollevej.photopack.resources.tags_search
import io.github.vandmollevej.photopack.net.minPhotos
import io.github.vandmollevej.photopack.net.setMinPhotos
import io.github.vandmollevej.photopack.resources.settings_min_photos
import io.github.vandmollevej.photopack.resources.settings_not_read
import io.github.vandmollevej.photopack.resources.settings_front_only
import io.github.vandmollevej.photopack.resources.settings_section_language
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// The layout is the owner's: each group is a framed dropdown that unfolds its choices under it on the same page; several
// can be open, and an open one is filled with the edge colour (see docs/DESIGN.md).

/** Settings: the upload from the phone, how much room the pictures kept on the phone may take, and how many of the newest photos are kept ready. */
@Composable
internal fun SettingsScreen(services: AppServices, onBack: () -> Unit) {
    val sync = services.sync
    val chosen by sync.settings.collectAsState()
    val library by services.library.state.collectAsState()
    val albums by services.albums.state.collectAsState()
    LaunchedEffect(services.albums) { services.albums.refresh() }
    DisposableEffect(sync) {
        sync.editing = true
        onDispose { sync.editing = false }
    }
    // The page of all tags, opened from its row.
    var tagsOpen by remember { mutableStateOf(false) }
    var viewOpen by remember { mutableStateOf(false) }
    var storageOpen by remember { mutableStateOf(false) }
    val faceLock = rememberFaceLock(onLeave = {})
    if (viewOpen) {
        ScreenFrame(Res.string.settings_section_view, { viewOpen = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ViewChoice(services, Res.string.view_intro_settings, renames = true)
                StripChoice(chosen.stripCropped) { sync.choose(chosen.copy(stripCropped = it)) }
                PlaceChoice(chosen.placeShown) { sync.choose(chosen.copy(placeShown = it)) }
                MapChoice(services, chosen.mapStyle) { sync.choose(chosen.copy(mapStyle = it)) }
                NearChoice(services, chosen.mapStrip) { sync.choose(chosen.copy(mapStrip = it)) }
            }
        }
        return
    }
    if (storageOpen) {
        StoragePage(services) { storageOpen = false }
        return
    }
    if (tagsOpen) {
        TagsPage(services) { tagsOpen = false }
        return
    }
    ScreenFrame(Res.string.menu_settings, onBack) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (albums.team.albums.isNotEmpty()) FoldRow(Res.string.menu_sharing) { TeamAutoChoice(services) }
            PageRow(Res.string.settings_section_view) { viewOpen = true }
            PageRow(Res.string.settings_section_storage) { storageOpen = true }
            FoldRow(Res.string.settings_section_files) {
                if (sync.library.hasLivePhotos) LiveChoice(chosen, sync::choose)
                VideoChoice(chosen, sync::choose)
                NameChoice(chosen, sync::choose)
                ConflictRows(chosen, sync::choose)
            }
            FoldRow(Res.string.settings_section_notifications) { PushChoice(services) }
            if (faceLock.available) FoldRow(Res.string.face_heading) { FaceChoice(chosen, sync::choose) }
            FoldRow(Res.string.settings_section_language) { LanguagePicker() }
            FoldRow(Res.string.menu_people) {
                MinPhotos(services)
                FrontOnly(services)
            }
            // Only for those the administrator has given "Manage tags" (and the administrators themselves).
            if (library.me?.manageTags == true) PageRow(Res.string.settings_section_tags) { tagsOpen = true }
            if (library.me?.isAdmin == true) FoldRow(Res.string.mail_server) { MailServerSettings(services) }
            // It does something at once, so it is no dropdown: last of all, under a line (the owner, 2026-12-30).
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = PhotoPackColors.Edge)
            ClearUploaded(sync)
        }
    }
}

/**
 * The page of everything that takes up room, opened from its row: nothing to unfold, each part under its heading between
 * two lines (the owner, 2026-12-30).
 */
@Composable
private fun StoragePage(services: AppServices, onBack: () -> Unit) {
    val cache = services.cache
    val used by cache.cache.used.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(cache) { cache.cache.open() }
    val sync = services.sync
    val chosen by sync.settings.collectAsState()
    val syncState by sync.engine.state.collectAsState()
    val library by services.library.state.collectAsState()
    val albums by services.albums.state.collectAsState()
    val photos = rememberPhotoAccess(sync.library)
    var storage by remember { mutableStateOf<Storage?>(null) }
    LaunchedEffect(services) { storage = services.api.storage() }
    var emptying by remember { mutableStateOf(false) }
    // How many of the deleted photos could not be deleted for good; zero or less: the server could not be asked.
    var notDeleted by remember { mutableStateOf<Int?>(null) }
    ScreenFrame(Res.string.settings_section_storage, onBack) {
        // Squares stand where the words do, as there is no frame round them.
        CompositionLocalProvider(LocalTickInset provides TextInset, LocalEvenRoom provides true) {
            Stack(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(EdgePadding)) {
                // Only when the administrator has set a limit.
                storage?.takeIf { it.limit > 0 }?.let { room ->
                    PageTitleLine(Res.string.storage_title)
                    StorageChoice(services, room) { storage = it }
                }
                PageTitleLine(Res.string.settings_section_upload)
                Text(stringResource(Res.string.sync_status, syncState.uploaded, syncState.waiting), color = PhotoPackColors.Brown, modifier = TextSides)
                syncState.problem?.let { Text(syncState.message ?: stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                FolderChoice(library.folders, albums.albums, chosen, sync::choose)
                UploadChoice(photos.access, sync.library.accessDenied(), photos.ask, sync.library::openSettings, chosen, sync::choose)
                NetworkChoice(chosen, sync::choose)
                PageTitleLine(Res.string.settings_section_screenshots)
                ScreenshotChoice(chosen, sync::choose)
                ScreenshotNameChoice(chosen, sync::choose)
                PageTitleLine(Res.string.settings_section_remove)
                RemoveChoice(sync.library, chosen, sync::choose)
                ClearUploaded(sync, pill = true)
                PageTitleLine(Res.string.settings_section_cache)
                if (convertsHeic) Text(stringResource(Res.string.settings_converted_local), color = PhotoPackColors.Brown, modifier = TextSides)
                CacheSizeChoice(cache)
                CacheNewestChoice(cache)
                val megabytes = (used / (1024 * 1024)).toInt()
                val now = stringResource(Res.string.settings_used, megabytes)
                Text(
                    buildAnnotatedString {
                        append(now)
                        // The number and its unit, which stand last in every language.
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), now.indexOf(megabytes.toString()).coerceAtLeast(0), now.length)
                    },
                    color = PhotoPackColors.Brown,
                    modifier = TextSides,
                )
                IconWordPill(SearchSymbols.Delete, Res.string.settings_clear, {
                    scope.launch {
                        cache.clear()
                        services.thumbnails.forget()
                    }
                })
                PageTitleLine(Res.string.menu_recycle_bin)
                RecycleRulesChoice(services)
                notDeleted?.let {
                    Text(
                        if (it > 0) stringResource(Res.string.recycle_not_deleted, it) else stringResource(Res.string.problem_unexpected),
                        color = PhotoPackColors.Brown,
                        modifier = TextSides,
                    )
                }
                IconWordPill(SearchSymbols.Delete, Res.string.recycle_empty, { emptying = true })
            }
        }
    }
    if (emptying) {
        Popup(onDismissRequest = { emptying = false }, properties = PopupProperties(focusable = true)) {
            WindowVeil.Register()
            PurgeBox(onlyMarked = false, onDismiss = { emptying = false }) {
                emptying = false
                scope.launch {
                    val failed = services.api.emptyRecycleBin()
                    notDeleted = if (failed == 0) null else failed ?: 0
                }
            }
        }
    }
}

/** The heading of a part of a page. Its room is given by the [Stack] it stands in. */
@Composable
private fun PageTitleLine(title: StringResource) = SectionHeading(title, Modifier.titlePart(), 0.dp)

/** The room between the frame of an open group and the fields in it. */
private val FramePadding = 12.dp

/** With [FramePadding] a tick box, and a text that belongs to one, stands 22 in from the frame. */
internal val FrameTickInset = TextInset - FramePadding

/** How far in a tick box stands from the left: only in the frame of an open group of Settings is it more than nothing. */
internal val LocalTickInset = compositionLocalOf { 0.dp }

/**
 * One group of Settings: closed it is a framed dropdown; open it is filled with the edge colour in a brown line, and its
 * choices stand under it in a brown frame of their own, with 24 down to the next group (the owner, 2026-12-30). [filled]
 * has the edge colour also when it is closed, as the log of the tags.
 */
@Composable
private fun FoldRow(title: StringResource, filled: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = if (open) 12.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape)
                .background(if (open || filled) PhotoPackColors.Edge else PhotoPackColors.Cream)
                .border(1.dp, if (open) PhotoPackColors.Brown else PhotoPackColors.Edge, CircleShape)
                .clickable(role = Role.DropdownList) { open = !open }.padding(horizontal = TextInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(title), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
            DropArrow(open)
        }
        // The same room between the parts as in every box.
        if (open) {
            CompositionLocalProvider(LocalTickInset provides FrameTickInset) {
                Stack(Modifier.fillMaxWidth().border(1.dp, PhotoPackColors.Brown, RoundedCornerShape(22.dp)).padding(FramePadding), content = content)
            }
        }
    }
}

/** The two kinds of strip under an opened photo, drawn as empty boxes: a tap chooses, and the chosen one has the brown ring. */
@Composable
private fun StripChoice(cropped: Boolean, choose: (Boolean) -> Unit) {
    FieldLabel(Res.string.settings_photo_strip)
    StripSample(Res.string.strip_original, !cropped, listOf(85, 48, 85, 99, 48, 85, 64)) { choose(false) }
    StripSample(Res.string.strip_cropped, cropped, listOf(48, 48, 48, 54, 48, 48, 48)) { choose(true) }
}

@Composable
private fun StripSample(name: StringResource, chosen: Boolean, widths: List<Int>, onClick: () -> Unit) {
    val shape = RoundedCornerShape(TextInset)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .border(1.dp, if (chosen) PhotoPackColors.Brown else Color.Transparent, shape)
            .semantics { selected = chosen }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(name), color = PhotoPackColors.Brown, modifier = TextSides)
        // The strip ends where the round of the framed rows begins, and fades out towards its ends.
        Box(TextSides.fillMaxWidth().height(80.dp).fadedEnds().clipToBounds(), contentAlignment = Alignment.Center) {
            Row(Modifier.wrapContentWidth(unbounded = true), verticalAlignment = Alignment.CenterVertically) {
                widths.forEachIndexed { index, width ->
                    // The middle one is the chosen photo, with its blue frame.
                    if (index == widths.size / 2) {
                        Box(Modifier.padding(horizontal = 9.dp).size((width + 6).dp, 80.dp).background(PhotoPackColors.Edge).border(3.dp, PhotoPackColors.RoyalBlue))
                    } else {
                        Box(Modifier.padding(horizontal = 1.dp).size(width.dp, 64.dp).background(PhotoPackColors.Edge))
                    }
                }
            }
        }
    }
}

/** What stands above an opened photo about its place, each with an example. */
@Composable
private fun PlaceChoice(chosen: PlaceShown, choose: (PlaceShown) -> Unit) {
    Column {
        FieldLabel(Res.string.view_place)
        listOf(
            Triple(PlaceShown.Town, Res.string.view_place_town, "Gråsten"),
            Triple(PlaceShown.Street, Res.string.view_place_street, "Torvet, Gråsten"),
            Triple(PlaceShown.Full, Res.string.view_place_full, "Torvet 1, 6300 Gråsten, Denmark"),
        ).forEach { (shown, name, example) ->
            TickChoice(shown == chosen, { choose(shown) }) {
                Column {
                    Text(stringResource(name), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold)
                    Text(example, color = PhotoPackColors.Brown)
                }
            }
        }
    }
}

/** The place that the samples of the map show. */
private val SamplePlace = PlacePosition(54.9205, 9.5935)

/** The three ways to draw the map, each as a small map: a tap chooses, and the chosen one has the brown ring. */
@Composable
private fun MapChoice(services: AppServices, chosen: MapStyle, choose: (MapStyle) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(Res.string.view_map)
        listOf(
            MapStyle.Simple to Res.string.view_map_simple,
            MapStyle.Streets to Res.string.view_map_streets,
            MapStyle.Houses to Res.string.view_map_houses,
        ).forEach { (style, name) ->
            Sample(name, style == chosen, { choose(style) }) {
                SampleMap(services, Modifier.fillMaxWidth().height(120.dp).border(1.dp, PhotoPackColors.Edge), style, 16.0)
            }
        }
    }
}

/** Where the photos near an opened one lie on its map: in squares below it, or in a strip at the bottom. */
@Composable
private fun NearChoice(services: AppServices, strip: Boolean, choose: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(Res.string.view_near)
        Row {
            Sample(Res.string.view_near_below, !strip, { choose(false) }) {
                Column(Modifier.size(130.dp, 180.dp).border(1.dp, PhotoPackColors.Edge)) {
                    SampleMap(services, Modifier.fillMaxWidth().height(90.dp), LocalMapStyle.current, 15.0)
                    Column(Modifier.padding(4.dp).clipToBounds(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        repeat(2) { line ->
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(3) { at ->
                                    val first = line == 0 && at == 2
                                    Box(
                                        Modifier.size(39.dp).background(PhotoPackColors.Edge)
                                            .then(if (first) Modifier.border(2.dp, PhotoPackColors.RoyalBlue) else Modifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Sample(Res.string.view_near_strip, strip, { choose(true) }) {
                Column(Modifier.size(130.dp, 180.dp).border(1.dp, PhotoPackColors.Edge)) {
                    SampleMap(services, Modifier.fillMaxWidth().height(136.dp), LocalMapStyle.current, 15.0)
                    Row(
                        Modifier.fillMaxWidth().height(44.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(5) { at ->
                            if (at == 2) {
                                Box(Modifier.size(24.dp, 32.dp).background(PhotoPackColors.Edge).border(2.dp, PhotoPackColors.RoyalBlue))
                            } else {
                                Box(Modifier.size(20.dp, 26.dp).background(PhotoPackColors.Edge))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SampleMap(services: AppServices, modifier: Modifier, style: MapStyle, zoom: Double) = StreetMap(
    loadTile = services.api::tile,
    view = StreetView(SamplePlace, zoom),
    onView = {},
    modifier = modifier,
    circle = false,
    pin = if (zoom < 16) null else MapPin(SamplePlace, {}, {}, {}),
    style = style,
    still = true,
)

/** A sample with its name over it, in a brown ring when it is the chosen one. */
@Composable
private fun Sample(name: StringResource, chosen: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(TextInset)
    Column(
        Modifier.clip(shape)
            .border(1.dp, if (chosen) PhotoPackColors.Brown else Color.Transparent, shape)
            .semantics { selected = chosen }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(name), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = 12.dp))
        content()
    }
}

private fun Modifier.fadedEnds() = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    val fade = (48.dp.toPx() / size.width).coerceAtMost(0.5f)
    drawRect(
        Brush.horizontalGradient(0f to Color.Transparent, fade to Color.Black, 1f - fade to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
}

// The same choices as the server takes and the web page shows; 0 is off.
private val RULE_DAYS = listOf(0, 30, 90, 180, 365)
private val RULE_GIGABYTES = listOf(0, 1, 5, 10, 50)
private val RULE_PHOTOS = listOf(0, 100, 500, 1000, 5000)

/**
 * The rules that empty the recycle bin, also in the setup at the first login. Every one is off until the user chooses it,
 * and nothing is sent before Save, because what a rule removes is gone for good.
 */
@Composable
internal fun RecycleRulesChoice(services: AppServices) {
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<RecycleRules?>(null) }
    var chosen by remember { mutableStateOf(RecycleRules()) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(services.api) {
        when (val result = services.api.recycleRules()) {
            is ApiResult.Ok -> {
                saved = result.value
                chosen = result.value
            }
            is ApiResult.Failed -> problem = result.problem
        }
    }
    Stack {
        Text(stringResource(Res.string.recycle_rules_note), color = PhotoPackColors.Brown, modifier = TextSides)
        problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
        val kept = saved ?: return@Stack
        val off = stringResource(Res.string.settings_off)
        val days = RULE_DAYS.associateWith { if (it == 0) off else stringResource(Res.string.recycle_rules_days, it) }
        val sizes = RULE_GIGABYTES.associateWith { if (it == 0) off else stringResource(Res.string.settings_gigabytes, it) }
        val numbers = RULE_PHOTOS.associateWith { if (it == 0) off else stringResource(Res.string.recycle_rules_photos, it) }
        LimitChoice(Res.string.recycle_rules_older, RULE_DAYS, chosen.days, { days[it] ?: it.toString() }) { chosen = chosen.copy(days = it) }
        LimitChoice(Res.string.recycle_rules_size, RULE_GIGABYTES, chosen.gigabytes, { sizes[it] ?: it.toString() }) {
            chosen = chosen.copy(gigabytes = it)
        }
        LimitChoice(Res.string.recycle_rules_count, RULE_PHOTOS, chosen.photos, { numbers[it] ?: it.toString() }) {
            chosen = chosen.copy(photos = it)
        }
        if (failed) Text(stringResource(Res.string.recycle_rules_not_saved), color = PhotoPackColors.Brown, modifier = TextSides)
        if (chosen == kept) return@Stack
        if (chosen.on) Text(stringResource(Res.string.recycle_rules_warning), color = PhotoPackColors.Brown, modifier = TextSides)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietPill(
                Res.string.people_cancel,
                {
                    chosen = kept
                    failed = false
                },
                Modifier.weight(1f),
            )
            PillButton(
                Res.string.places_save,
                {
                    val wanted = chosen
                    saving = true
                    scope.launch {
                        failed = !services.api.saveRecycleRules(wanted)
                        if (!failed) saved = wanted
                        saving = false
                    }
                },
                Modifier.weight(1f),
                saving = saving,
                kind = "recycle-rules",
            )
        }
    }
}

/** A row of Settings that opens a page of its own. */
@Composable
private fun PageRow(title: StringResource, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape)
            .background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .clickable(role = Role.Button, onClick = open).padding(horizontal = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(title), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        PageArrow()
    }
}

/** What stands on the button that makes a tag of a category, and on its box. */
private fun makeWords(category: String): Pair<StringResource, StringResource> = when (category) {
    PlaceCategory -> Res.string.tag_make_place to Res.string.places_new
    "beach_access" -> Res.string.tag_make_holiday to Res.string.tag_new_holiday
    "celebration" -> Res.string.tag_make_event to Res.string.tag_new_event
    "person" -> Res.string.tag_make_person to Res.string.tag_new_person
    else -> Res.string.tag_make to Res.string.tag_new
}

private class TagQuestion(val text: String, val yes: () -> Unit)

// The main categories of a tag, each by the name of its icon, as the server keeps them.
private val TagCategories = listOf(
    "location_on" to Res.string.tag_category_places,
    "beach_access" to Res.string.tag_category_holidays,
    "celebration" to Res.string.tag_category_events,
    "person" to Res.string.menu_people,
)

/** The four categories in a row, light brown; the chosen one is brown, and a touch on it takes the choice away. */
@Composable
internal fun CategoryRow(chosen: String, choose: (String) -> Unit) {
    val icons = rememberIconSet()
    Row(Modifier.fillMaxWidth().padding(horizontal = TextInset), horizontalArrangement = Arrangement.SpaceBetween) {
        TagCategories.forEach { (name, label) ->
            val on = name == chosen
            val said = stringResource(label)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                Modifier.size(TopButtonSize).clip(CircleShape)
                    .background(if (on) PhotoPackColors.Brown else PhotoPackColors.Edge)
                    .border(1.dp, if (on) PhotoPackColors.Brown else PhotoPackColors.Edge, CircleShape)
                    .semantics {
                        contentDescription = said
                        selected = on
                    }
                    .clickable(role = Role.Button) { choose(if (on) "" else name) },
                contentAlignment = Alignment.Center,
            ) {
                // Holidays is kept as beach_access; the owner chose the suitcase for it (2026-12-30).
                icons?.icon(if (name == "beach_access") "travel" else name)?.let {
                    Icon(it, contentDescription = null, tint = if (on) PhotoPackColors.Cream else PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
                }
            }
            Text(said, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A pill with a name in it: blue when it is the chosen one. */
@Composable
private fun NamePill(text: String, on: Boolean, modifier: Modifier = Modifier, small: Boolean = false, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        modifier.height(if (small) NameHeight else PillHeight).clip(CircleShape)
            .background(if (on) PhotoPackColors.RoyalBlue else PhotoPackColors.Cream)
            .border(1.dp, if (on) PhotoPackColors.RoyalBlue else PhotoPackColors.Edge, CircleShape)
            .semantics { selected = on }
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold)
            .padding(horizontal = if (small) 12.dp else TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (on) PhotoPackColors.Cream else PhotoPackColors.Brown,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = if (small) 12.sp else TextUnit.Unspecified,
        )
    }
}

/**
 * Every tag, and every name made in PhotoPack, on a page of its own. The four icons at the top are the main categories
 * and filter the tags. A touch marks a tag; the blue button in the bottom bar renames the one marked or merges several. A
 * place has a location of its own: a touch opens it, and holding it marks it. The light brown button makes a tag of the
 * chosen category. The log with undo stands fast at the bottom, also when the keyboard is up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsPage(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<TagAdmin?>(null) }
    var marked by remember { mutableStateOf(emptyList<String>()) }
    var filter by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf<TagSort?>(null) }
    var ascending by remember { mutableStateOf(true) }
    var sorting by remember { mutableStateOf(false) }
    // When each tag was made, for the sorting by date.
    var made by remember { mutableStateOf(emptyMap<String, Long>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<Problem?>(null) }
    var version by remember { mutableStateOf(0) }
    var changing by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<TagQuestion?>(null) }
    var making by remember { mutableStateOf(false) }
    // The place that is open, or a new one that has no tag yet.
    var placing by remember { mutableStateOf<PlaceTag?>(null) }
    fun run(act: suspend () -> String?) {
        changing = false
        question = null
        scope.launch {
            problem = act()
            if (problem == null) marked = emptyList()
            version++
        }
    }
    fun confirm(text: String, act: suspend () -> String?) {
        question = TagQuestion(text) { run(act) }
    }
    LaunchedEffect(version) {
        (services.api.tags() as? ApiResult.Ok)?.let { known -> made = known.value.associate { it.name.lowercase() to it.created } }
    }
    LaunchedEffect(version) {
        while (true) {
            when (val result = services.api.tagAdmin()) {
                is ApiResult.Ok -> {
                    state = result.value
                    failed = null
                    marked = marked.filter { tag -> result.value.tags.any { it.name == tag } }
                }
                is ApiResult.Failed -> failed = result.problem
            }
            if (state?.runs?.any { it.working } != true) break
            delay(2000)
        }
    }
    val now = state
    val busy = now?.runs?.any { it.working } == true
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().veiled(changing || making || placing != null || question != null)) {
            ScreenFrame(Res.string.settings_section_tags, onBack, underKeyboard = true) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                val room = maxHeight
                Column(Modifier.fillMaxSize()) {
                    // The search, the sorting and the categories stay while the tags scroll under them (the owner, 2026-12-30).
                    Row(
                        Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, top = EdgePadding),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) { SearchField(search, { search = it }, Res.string.tags_search) }
                        SortButton(sorting) { sorting = !sorting }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize()) {
                            Column(Modifier.padding(start = EdgePadding, end = EdgePadding, top = 12.dp)) {
                                CategoryRow(filter) { filter = it }
                                MakeButton(makeWords(filter).first) { if (filter == PlaceCategory) placing = PlaceTag(null) else making = true }
                            }
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                failed?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                                problem?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
                                if (now != null) {
                                    if (!now.writable) Text(stringResource(Res.string.tag_admin_off), color = PhotoPackColors.Brown, modifier = TextSides)
                                    if (now.tags.isEmpty()) {
                                        Text(stringResource(Res.string.tag_admin_none), color = PhotoPackColors.Brown, modifier = TextSides)
                                    } else {
                                        FlowRow(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            val wanted = search.trim()
                                            now.tags.filter { (filter.isEmpty() || it.category == filter) && it.name.contains(wanted, ignoreCase = true) }
                                                .map { it.copy(created = made[it.name.lowercase()] ?: 0) }.ordered(sort, ascending).forEach { tag ->
                                                val on = tag.name in marked
                                                val mark = { marked = if (on) marked - tag.name else marked + tag.name }
                                                val opens = tag.category == PlaceCategory && marked.isEmpty()
                                                NamePill(tag.name, on, small = true, onHold = if (opens) mark else null) { if (opens) placing = PlaceTag(tag) else mark() }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (sorting) {
                            TagSortMenu(sort, ascending, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = EdgePadding)) { by, up ->
                                sort = by
                                ascending = up
                                sorting = false
                            }
                        }
                    }
                    // The bar is there only while something is marked.
                    if (marked.isNotEmpty()) {
                        BottomBar {
                            PillButton(
                                if (marked.size > 1) Res.string.tag_admin_merge else Res.string.people_rename,
                                onClick = { changing = true },
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                            )
                        }
                    }
                    if (now != null) TagLog(services, now, !busy, ::confirm, Modifier.heightIn(max = room * 0.55f))
                }
                }
            }
        }
        if (changing && now != null) {
            val tags = now.tags.filter { it.name in marked }.sortedBy { marked.indexOf(it.name) }
            ChangeTags(services, tags, onDismiss = { changing = false }, run = ::run, confirm = ::confirm)
        }
        placing?.let { open ->
            PlaceTagBox(
                services,
                open,
                onDone = {
                    placing = null
                    version++
                },
                onClose = { placing = null },
            )
        }
        if (making) {
            NewTagBox(
                services,
                filter,
                title = makeWords(filter).second,
                onPlace = { name ->
                    making = false
                    placing = PlaceTag(null, name)
                },
                onDone = {
                    making = false
                    version++
                },
                onClose = { making = false },
            )
        }
        question?.let { asked ->
            BoxOverlay(
                { question = null },
                bar = { PillButton(Res.string.tag_admin_yes, { asked.yes() }) },
            ) {
                Text(asked.text, color = PhotoPackColors.Brown, modifier = TextSides)
            }
        }
    }
}

/** The box of Rename and Merge, in the middle of the screen: the names on top of each other, the categories under them. */
@Composable
private fun ChangeTags(
    services: AppServices,
    tags: List<TagCount>,
    onDismiss: () -> Unit,
    run: (suspend () -> String?) -> Unit,
    confirm: (String, suspend () -> String?) -> Unit,
) {
    val from = tags.map { it.name }
    if (from.isEmpty()) return
    val merge = from.size > 1
    var keep by remember { mutableStateOf(from.first()) }
    var name by remember { mutableStateOf(from.first()) }
    var category by remember { mutableStateOf(tags.firstNotNullOfOrNull { it.category }.orEmpty()) }
    val close = stringResource(Res.string.menu_close)
    val removeQuestion = stringResource(Res.string.tag_admin_delete_question, from.joinToString())
    SystemBack(onDismiss)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = close }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onDismiss),
        )
        Column(
            Modifier.align(Alignment.Center)
                .safeDrawingPadding()
                .imePadding()
                .padding(EdgePadding)
                .fillMaxWidth()
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, BoxShape)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { CircleButton(PeopleSymbols.Close, close, onDismiss) }
            if (merge) {
                from.forEach { n -> NamePill(n, n == keep, Modifier.fillMaxWidth()) { keep = n } }
            } else {
                val hint = stringResource(Res.string.tag_admin_new_name)
                PillField(name, { name = it.take(64) }, hint)
            }
            Box(Modifier.padding(vertical = 12.dp)) { CategoryRow(category) { category = it } }
            PillButton(
                if (merge) Res.string.tag_admin_merge else Res.string.people_rename,
                onClick = {
                    val to = if (merge) keep else name.trim()
                    val chosen = category
                    if (to.isNotEmpty()) run { services.api.changeAllTags(from, to, chosen) }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            // A name that no file has as a tag cannot be taken out of any file.
            if (tags.any { it.count > 0 || it.made }) {
                Text(
                    stringResource(Res.string.action_delete),
                    color = PhotoPackColors.Brown,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clickable(role = Role.Button) {
                            onDismiss()
                            confirm(removeQuestion) { services.api.changeAllTags(from, "") }
                        }
                        .padding(vertical = 12.dp),
                )
            }
        }
    }
}

/** What has been done to the tags, newest first, each with Undo while it can be taken back. */
@Composable
private fun TagLog(services: AppServices, now: TagAdmin, idle: Boolean, confirm: (String, suspend () -> String?) -> Unit, modifier: Modifier) {
    val may = now.writable && idle
    if (now.runs.isNotEmpty()) {
        Column(modifier.fillMaxWidth()) {
            HorizontalDivider(color = PhotoPackColors.Edge)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding)) {
                FoldRow(Res.string.tag_admin_log, filled = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        now.runs.forEach { run -> TagRunEntry(services, run, may, confirm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagRunEntry(services: AppServices, run: TagRun, may: Boolean, confirm: (String, suspend () -> String?) -> Unit) {
    val words = Modifier.padding(horizontal = FrameTickInset)
    val what = if (run.to.isEmpty()) {
        stringResource(Res.string.tag_admin_deleted, run.from.joinToString())
    } else {
        run.from.joinToString() + " → " + run.to
    }
    val word = stringResource(
        when (run.state) {
            "running" -> Res.string.tag_admin_running
            "undoing" -> Res.string.tag_admin_undoing
            "undone" -> Res.string.tag_admin_undone
            "stopped" -> Res.string.tag_admin_stopped
            else -> Res.string.tag_admin_done
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(run.date + "  " + run.user, color = PhotoPackColors.Brown, modifier = words)
        Text(what, color = PhotoPackColors.Brown, modifier = words)
        Text(stringResource(Res.string.tag_admin_changed, word, run.changed, run.total), color = PhotoPackColors.Brown, modifier = words)
        if (run.failed > 0) Text(stringResource(Res.string.tag_admin_failed, run.failed), color = PhotoPackColors.Brown, modifier = words)
        if (run.canUndo && may) {
            val undo = stringResource(Res.string.tag_admin_undo_question)
            QuietPill(Res.string.geotags_undo, onClick = { confirm(undo) { services.api.undoTagRun(run.id) } }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** How many photos a person must be in before being shown under People and asked about in Face training. */
@Composable
internal fun MinPhotos(services: AppServices) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<Int?>(null) }
    var notRead by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    LaunchedEffect(services.api) {
        when (val result = services.api.minPhotos()) {
            is PeopleResult.Ok -> chosen = result.value
            is PeopleResult.Failed -> notRead = true
            else -> Unit
        }
    }
    // Said once for both choices about people: [FrontOnly] is read from the same answer.
    if (notRead) Text(stringResource(Res.string.settings_not_read), color = PhotoPackColors.Brown, modifier = TextSides)
    chosen?.let { number ->
        Text(stringResource(Res.string.settings_min_photos, number), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
        Dropdown(number, MinPhotosChoices, { it.toString() }, { next ->
            scope.launch {
                when (val result = services.api.setMinPhotos(next)) {
                    is PeopleResult.Ok -> {
                        chosen = next
                        problem = null
                    }
                    is PeopleResult.Failed -> problem = result.problem
                    else -> Unit
                }
            }
        })
    }
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
}

private val MinPhotosChoices = listOf(1, 2, 3, 4, 5, 10, 20)

/** Whether profiles are left out of the faces that are suggested. Stands under [MinPhotos], which says it when they cannot be read. */
@Composable
internal fun FrontOnly(services: AppServices) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    LaunchedEffect(services.api) {
        when (val result = services.api.frontOnly()) {
            is PeopleResult.Ok -> on = result.value
            else -> Unit
        }
    }
    on?.let { checked ->
        CheckRow(Res.string.settings_front_only, checked) { next ->
            scope.launch {
                when (val result = services.api.setFrontOnly(next)) {
                    is PeopleResult.Ok -> {
                        on = next
                        problem = null
                    }
                    is PeopleResult.Failed -> problem = result.problem
                    else -> Unit
                }
            }
        }
    }
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
}

/** The heading of a group: the name in bold between two lines, as "Albums" in the editor of the left column. */
@Composable
internal fun SectionHeading(title: StringResource, modifier: Modifier = Modifier, air: Dp = 12.dp) {
    Row(
        modifier.fillMaxWidth().padding(vertical = air).then(TextSides),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
        Text(stringResource(title), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold)
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
    }
}
