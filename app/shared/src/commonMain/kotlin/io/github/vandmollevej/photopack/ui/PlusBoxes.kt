package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import io.github.vandmollevej.photopack.resources.person_only_year
import io.github.vandmollevej.photopack.resources.person_select_year
import io.github.vandmollevej.photopack.sync.nowMillis
import io.github.vandmollevej.photopack.domain.Photo
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.vandmollevej.photopack.resources.sync_delete_from_server
import io.github.vandmollevej.photopack.resources.delete_do_not_warn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import io.github.vandmollevej.photopack.resources.places_address
import io.github.vandmollevej.photopack.resources.places_ok
import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.net.Address
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import io.github.vandmollevej.photopack.net.ApiResult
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
internal enum class PlusBox { Actions, PickAlbum, NewAlbum, Tags, Delete, Date, Location, TakeBack }

/** What can be done with the marked photos, or with the one that is open. */
internal class PhotoActionList(
    /** Null when more than one photo is marked: people are put on one picture at a time. */
    val onPerson: (() -> Unit)?,
    /** Null when more than one photo is marked: only one picture fits the clipboard. */
    val onCopy: (() -> Unit)?,
    val onDuplicate: () -> Unit,
    val onShare: () -> Unit,
    val onDownload: () -> Unit,
    val favorite: Boolean,
    val onFavorite: () -> Unit,
    val onAlbum: () -> Unit,
    val onTags: () -> Unit,
    val onDate: () -> Unit,
    val onLocation: () -> Unit,
    val onDelete: () -> Unit,
    /** Null when none of the photos is shared to a shared album. */
    val onTakeBack: (() -> Unit)? = null,
    /** "Convert to jpg"; null when no marked photo is HEIC, and on iPhone. */
    val onConvert: (() -> Unit)? = null,
)

/**
 * The box of the plus: what is added to a photo at the top, then Move to album, Share and Favourite,
 * Adjust date, Copy and Duplicate, and Delete last (the owner, 2026-12-30). It is for marked photos only: the large view has
 * no plus, and what can be done with that photo stands under the swipe up.
 */
@Composable
internal fun PlusActions(onDismiss: () -> Unit, actions: PhotoActionList) {
    // No cross: the plus closes it, and so does a touch outside (the owner, 2026-12-29).
    BoxOverlay(onDismiss, cross = false) {
        Stack(Modifier.rowPart().fillMaxWidth()) {
            Row(Modifier.fillMaxWidth()) {
                actions.onPerson?.let { TopAction(Symbols.Person, stringResource(Res.string.action_person), Modifier.weight(1f), it) }
                TopAction(Symbols.LocationOn, stringResource(Res.string.action_location), Modifier.weight(1f), actions.onLocation)
                TopAction(SearchSymbols.Tag, stringResource(Res.string.search_group_tags), Modifier.weight(1f), actions.onTags)
            }
            BoxDivider()
            MenuRow(stringResource(Res.string.action_move_album), icon = Symbols.Folder, onClick = actions.onAlbum)
            BoxDivider()
            MenuRow(stringResource(Res.string.action_share), icon = Symbols.Share, onClick = actions.onShare)
            actions.onTakeBack?.let { MenuRow(stringResource(Res.string.team_take_back_sharing), icon = PeopleSymbols.Close, onClick = it) }
            MenuRow(stringResource(Res.string.action_download), icon = Symbols.Download, onClick = actions.onDownload)
            MenuRow(
                stringResource(if (actions.favorite) Res.string.action_unfavourite else Res.string.action_favourite),
                icon = SearchSymbols.Favorite,
                onClick = actions.onFavorite,
            )
            actions.onConvert?.let { MenuRow(stringResource(Res.string.action_convert), onClick = it) }
            BoxDivider()
            MenuRow(stringResource(Res.string.action_adjust_date), icon = SearchSymbols.Info, onClick = actions.onDate)
            BoxDivider()
            Row(Modifier.fillMaxWidth()) {
                actions.onCopy?.let { TopAction(SearchSymbols.Copy, stringResource(Res.string.action_copy), Modifier.weight(1f), it) }
                TopAction(SearchSymbols.Duplicate, stringResource(Res.string.action_duplicate), Modifier.weight(1f), actions.onDuplicate)
            }
            BoxDivider()
            MenuRow(stringResource(Res.string.action_delete), icon = SearchSymbols.Delete, onClick = actions.onDelete)
        }
    }
}

@Composable
private fun TopAction(icon: ImageVector, title: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(role = Role.Button, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Brown)
        Text(title, color = PhotoPackColors.Brown)
    }
}

/** What a download asks about, and how far it is. */
internal sealed interface DownloadStep {
    /** There are Live Photos among the chosen: with their videos or without? */
    class AskLive(val photos: List<Photo>, val live: Int) : DownloadStep

    /** On Android: HEIC photos, to be saved as JPG? */
    class AskJpg(val photos: List<Photo>, val videos: Boolean, val heic: Int) : DownloadStep

    class Running(val done: Int, val total: Int) : DownloadStep
}

/** Where it is remembered that HEIC photos are converted without asking. */
internal const val DownloadAlwaysJpg = "download.jpg.always"

@Composable
internal fun LiveDownloadBox(count: Int, onDismiss: () -> Unit, onChoose: (videos: Boolean) -> Unit) {
    BoxOverlay(
        onDismiss,
        cross = false,
        bar = {
            QuietPill(Res.string.download_photo_only, { onChoose(false) }, Modifier.weight(1f))
            PillButton(Res.string.download_photo_video, { onChoose(true) }, Modifier.weight(1f))
        },
    ) {
        val question = if (count == 1) stringResource(Res.string.download_live_one) else stringResource(Res.string.download_live_many, count)
        Text(question, color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = TextInset).fillMaxWidth())
    }
}

@Composable
internal fun JpgDownloadBox(count: Int, onDismiss: () -> Unit, onConvert: (doNotAsk: Boolean) -> Unit) {
    var doNotAsk by remember { mutableStateOf(false) }
    BoxOverlay(
        onDismiss,
        cross = false,
        bar = {
            QuietPill(Res.string.action_cancel, onDismiss, Modifier.weight(1f))
            PillButton(Res.string.download_convert, { onConvert(doNotAsk) }, Modifier.weight(1f))
        },
    ) {
        val question = if (count == 1) stringResource(Res.string.download_convert_one) else stringResource(Res.string.download_convert_many, count)
        Text(question, color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = TextInset).fillMaxWidth())
        Row(
            Modifier.fillMaxWidth().heightIn(min = PillHeight)
                .toggleable(value = doNotAsk, role = Role.Checkbox) { doNotAsk = it },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TickBox(doNotAsk)
            Text(stringResource(Res.string.download_dont_ask), color = PhotoPackColors.Brown)
        }
    }
}

/** The download bar. A touch outside does nothing: Cancel stops it. */
@Composable
internal fun DownloadingBox(done: Int, total: Int, onCancel: () -> Unit) {
    SystemBack(onCancel)
    BoxOverlay({}, cross = false, bar = { QuietPill(Res.string.action_cancel, onCancel, Modifier.widthIn(min = 96.dp)) }) {
        ProgressPill(Res.string.downloading, if (total == 0) 0f else done.toFloat() / total, Modifier.fillMaxWidth())
    }
}

/** Asks before anything is deleted. */
@Composable
internal fun DeleteBox(count: Int, onDismiss: () -> Unit, warn: Boolean = false, onDelete: (doNotWarn: Boolean) -> Unit) {
    var doNotWarn by remember { mutableStateOf(false) }
    BoxOverlay(onDismiss, bar = { IconPill(SearchSymbols.Delete, Res.string.action_delete, { onDelete(doNotWarn) }) }) {
        if (!warn) {
            Text(stringResource(Res.string.action_delete_question, count), color = PhotoPackColors.Brown)
            return@BoxOverlay
        }
        // The warning says what the delete does; the square at the bottom silences it.
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(stringResource(Res.string.sync_delete_from_server), color = PhotoPackColors.Brown, modifier = TextSides)
            Row(
                Modifier.fillMaxWidth().heightIn(min = PillHeight)
                    .toggleable(value = doNotWarn, role = Role.Checkbox) { doNotWarn = it },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TickBox(doNotWarn)
                Text(stringResource(Res.string.delete_do_not_warn), color = PhotoPackColors.Brown)
            }
        }
    }
}

/** A new date for the photos. The time of day of [current] is kept. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateBox(
    current: Long?,
    onDismiss: () -> Unit,
    month: Long? = current,
    /** With this, "Only the year" can be ticked, and a year alone is then chosen and given here. */
    onYear: ((Int) -> Unit)? = null,
    /** The year that is chosen to begin with, when only a year was said. */
    year: Int? = null,
    onSave: (Long) -> Unit,
) {
    val day = 86_400_000L
    val picker = rememberDatePickerState(initialSelectedDateMillis = current, initialDisplayedMonthMillis = month)
    val brown = PhotoPackColors.Brown
    var yearOnly by remember { mutableStateOf(year != null) }
    var chosenYear by remember { mutableStateOf(year) }
    BoxOverlay(
        onDismiss,
        // The years scroll by themselves.
        scrolls = !yearOnly,
        bar = {
            PillButton(Res.string.tag_save, {
                if (yearOnly) chosenYear?.let { onYear?.invoke(it) }
                else picker.selectedDateMillis?.let { onSave(it + (current?.mod(day) ?: 0L)) }
            })
        },
    ) {
        if (yearOnly) {
            YearGrid(chosenYear, { chosenYear = it }, Modifier.weight(1f))
        } else DatePicker(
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
        if (onYear != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = PillHeight)
                    .toggleable(value = yearOnly, role = Role.Checkbox) { on ->
                        // The year of the day that was chosen is kept.
                        if (on && chosenYear == null) picker.selectedDateMillis?.let { chosenYear = civilFromEpochMillis(it, 0).year }
                        yearOnly = on
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TickBox(yearOnly)
                Text(stringResource(Res.string.person_only_year), color = PhotoPackColors.Brown)
            }
        }
    }
}

/** The years, newest last, three in a row, opened at the chosen one or at 2000. */
@Composable
private fun YearGrid(chosen: Int?, onChoose: (Int) -> Unit, modifier: Modifier) {
    val now = remember { civilFromEpochMillis(nowMillis(), 0).year }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = ((chosen ?: 2000) - FirstYear - 9).coerceAtLeast(0))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.person_select_year), color = PhotoPackColors.Brown)
        Text(chosen?.toString().orEmpty(), color = PhotoPackColors.Brown, style = MaterialTheme.typography.headlineLarge)
        HorizontalDivider(color = PhotoPackColors.Edge)
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items((FirstYear..now).toList()) { year ->
                Box(
                    Modifier.height(36.dp).clip(CircleShape)
                        .then(if (year == chosen) Modifier.background(PhotoPackColors.RoyalBlue) else Modifier)
                        .clickable(role = Role.Button) { onChoose(year) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(year.toString(), color = if (year == chosen) PhotoPackColors.Cream else PhotoPackColors.Brown)
                }
            }
        }
    }
}

/** The first year of the calendar of the platform. */
private const val FirstYear = 1900

/**
 * A new place for the photos: found by a search, or by the pin that is placed on the map. Its address stands in the field at
 * the top, and the blue tick there is OK.
 */
@Composable
internal fun LocationBox(api: PhotoPackApi, onDismiss: () -> Unit, onChoose: (Address, PlacePosition) -> Unit) {
    var typed by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Address>>(emptyList()) }
    var chosen by remember { mutableStateOf<Address?>(null) }
    var pin by remember { mutableStateOf<PlacePosition?>(null) }
    /** The pin that the address is asked for, with a number so that another tap asks again. */
    var asked by remember { mutableStateOf<Pair<Int, PlacePosition>?>(null) }
    var taps by remember { mutableStateOf(0) }
    var view by remember { mutableStateOf(StreetView(PlacePosition(56.0, 10.5), 6.0)) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(sent) {
        if (sent.isBlank()) return@LaunchedEffect
        when (val result = api.addresses(sent)) {
            is ApiResult.Ok -> {
                found = result.value
                problem = null
            }
            is ApiResult.Failed -> problem = result.problem.sentence()
        }
    }
    LaunchedEffect(asked) {
        val at = asked?.second ?: return@LaunchedEffect
        when (val result = api.addressAt(at)) {
            is ApiResult.Ok -> {
                chosen = result.value.firstOrNull()
                typed = chosen?.text.orEmpty()
                problem = null
            }
            is ApiResult.Failed -> problem = result.problem.sentence()
        }
    }
    /** The pin stands somewhere new: what the field says is not about it any more. */
    val move = { to: PlacePosition ->
        pin = to
        chosen = null
        typed = ""
        asked = null
        found = emptyList()
    }
    val ask = { at: PlacePosition -> asked = ++taps to at }
    BoxOverlay(onDismiss, large = true, bleed = true) {
        Box(Modifier.fillMaxSize()) {
            StreetMap(
                loadTile = api::tile,
                view = view,
                onView = { view = it },
                modifier = Modifier.fillMaxSize(),
                circle = false,
                pin = MapPin(pin, onPlace = { move(it); ask(it) }, onDrag = move, onTap = ask),
            )
            Column(
                Modifier.padding(start = EdgePadding, end = EdgePadding, top = TopButtonSize + EdgePadding * 2),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val ok = stringResource(Res.string.places_ok)
                val address = chosen?.takeIf { it.text == typed }
                val at = pin
                val tick: (@Composable () -> Unit)? = if (address == null || at == null) {
                    null
                } else {
                    {
                        Box(
                            Modifier
                                .size(PillHeight)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onChoose(address, at) }
                                .semantics { contentDescription = ok },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.RoyalBlue, modifier = Modifier.size(TopIconSize))
                        }
                    }
                }
                SubmitField(typed, stringResource(Res.string.places_address), { typed = it }, Modifier.fillMaxWidth(), trailing = tick) {
                    sent = typed.trim()
                }
                problem?.let { Text(stringResource(it), color = PhotoPackColors.Brown, modifier = TextSides) }
                if (found.isNotEmpty()) {
                    AddressList(found) { picked ->
                        chosen = picked
                        typed = picked.text
                        pin = picked.position
                        asked = null
                        view = StreetView(picked.position, 17.0)
                        found = emptyList()
                    }
                }
            }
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
    onNew: () -> Unit,
) {
    BoxOverlay(onDismiss, scrolls = false, bar = { PillButton(Res.string.album_new_plus, onNew) }) {
        Text(stringResource(Res.string.action_move_album), color = PhotoPackColors.Brown, modifier = TextSides)
        val writable = albums.filter { it.writable }
        if (writable.isEmpty()) {
            Text(stringResource(if (loading) Res.string.album_loading else Res.string.album_none), color = PhotoPackColors.Brown, modifier = TextSides)
        } else {
            // Every folder can be chosen here, so each is named with the folders it lies in.
            AlbumGrid(writable.sortedBy { it.path.lowercase() }, thumbnails, onPick, Modifier.weight(1f, fill = false), label = { it.titlePath })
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
    val create: (@Composable RowScope.() -> Unit)? = folder?.let { into ->
        { PillButton(Res.string.album_create, { if (name.isNotBlank()) onCreate(into.id, name.trim()) }) }
    }
    BoxOverlay(onDismiss, bar = create) {
        Text(stringResource(Res.string.album_new), color = PhotoPackColors.Brown, modifier = TextSides)
        if (folder == null) {
            Text(stringResource(Res.string.album_no_folder), color = PhotoPackColors.Brown, modifier = TextSides)
        } else {
            ShareField(name, { name = it }, Res.string.album_name)
            if (folders.size > 1) {
                Choices { folders.forEach { f -> Choice(f.name, f.id == folder.id) { chosen = f.id } } }
            }
        }
    }
}

/** Where it is remembered that the note about HEIC has been closed. */
internal const val HeicNoteClosed = "heic.note.closed"

private val PlusInCircle: ImageVector by lazy {
    materialSymbol("add_circle", "M440-280h80v-160h160v-80H520v-160h-80v160H280v80h160v160Zm40 200q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Zm0-320Z")
}

private val Cross: ImageVector by lazy {
    materialSymbol("close", "m256-200-56-56 224-224-224-224 56-56 224 224 224-224 56 56-224 224 224 224-56 56-224-224-224 224Z")
}

/** A sentence in which the first "+" is drawn as a plus in a circle, so that it is seen to be the button. */
@Composable
internal fun TextWithPlus(text: String, modifier: Modifier = Modifier) {
    val at = text.indexOf('+')
    Text(
        buildAnnotatedString {
            if (at < 0) {
                append(text)
            } else {
                append(text.substring(0, at))
                appendInlineContent("plus", "+")
                append(text.substring(at + 1))
            }
        },
        inlineContent = mapOf(
            "plus" to InlineTextContent(Placeholder(18.sp, 18.sp, PlaceholderVerticalAlign.TextCenter)) {
                Icon(PlusInCircle, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(18.dp))
            },
        ),
        color = PhotoPackColors.Brown,
        modifier = modifier,
    )
}

/** That HEIC pictures may look blurred and what to do about it, with a cross that closes it for good. */
@Composable
internal fun HeicNote(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().border(1.dp, PhotoPackColors.Edge, RoundedCornerShape(22.dp)).padding(start = TextInset, top = 4.dp, bottom = 4.dp),
    ) {
        TextWithPlus(stringResource(Res.string.heic_note), Modifier.weight(1f).padding(vertical = 10.dp))
        IconButton(onClose) {
            Icon(Cross, contentDescription = stringResource(Res.string.close), tint = PhotoPackColors.Brown, modifier = Modifier.size(20.dp))
        }
    }
}
