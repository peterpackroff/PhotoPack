package io.github.vandmollevej.photopack.ui

import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import io.github.vandmollevej.photopack.net.addTags
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.PhotoDetails
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.photoDetails
import io.github.vandmollevej.photopack.net.photoPeople
import io.github.vandmollevej.photopack.net.renamePhoto
import io.github.vandmollevej.photopack.net.setCaption
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val CardShape = RoundedCornerShape(24.dp)

/** Three tags are in sight in their row: three circles of 44 and the room between them. */
private val TagWindow = 148.dp

/**
 * What is under the picture after a swipe up: the album, the people, the place, the tags, the caption, and the date with
 * the name of the file. Everything can be changed. [ViewerActions.revision] goes up when something was changed elsewhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoDetailsList(photo: Photo, services: AppServices, actions: ViewerActions, modifier: Modifier = Modifier) {
    // Each photo has its own: nothing typed or read for one is shown for the next.
    key(photo.id) { Details(photo, services, actions, modifier) }
}

/** What has been typed and is not saved, and what was saved last. Null is untouched. */
private class Edits {
    var name by mutableStateOf<String?>(null)
    var caption by mutableStateOf<String?>(null)
    var savedName by mutableStateOf<String?>(null)
    var savedCaption by mutableStateOf<String?>(null)

    fun newName(details: PhotoDetails?): String? {
        val was = savedName ?: details?.name?.substringBeforeLast('.') ?: return null
        return name?.trim()?.takeIf { it.isNotEmpty() && it != was }
    }

    fun newCaption(details: PhotoDetails?): String? = caption?.takeIf { it != (savedCaption ?: details?.caption.orEmpty()) }

    /** Saves what was changed; the server's words for the first that could not be saved, else null. */
    suspend fun save(photo: Photo, services: AppServices, details: PhotoDetails?): String? {
        var problem: String? = null
        newName(details)?.let { typed ->
            val error = services.api.renamePhoto(photo.id, typed)
            if (error == null) savedName = typed else problem = error
        }
        newCaption(details)?.let { typed ->
            val error = services.api.setCaption(photo.id, typed)
            if (error == null) savedCaption = typed else if (problem == null) problem = error
        }
        return problem
    }
}

/** For what is saved while the details are put away: it must not stop with them. */
private val Leaving = CoroutineScope(SupervisorJob() + Dispatchers.Default)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(photo: Photo, services: AppServices, actions: ViewerActions, modifier: Modifier) {
    var saved by remember { mutableStateOf(0) }
    val details by produceState<PhotoDetails?>(null, photo.id, actions.revision, saved) {
        val found = services.api.photoDetails(photo.id)
        if (found is ApiResult.Ok) value = found.value
    }
    val people by produceState<List<String>>(emptyList(), photo.id, actions.revision) {
        val found = services.api.photoPeople(photo.id)
        if (found is PeopleResult.Ok) value = found.value.mapNotNull { it.name }.distinct()
    }
    val tags by produceState<List<TagCount>>(emptyList(), photo.id, actions.revision) {
        val found = services.api.tags()
        if (found is ApiResult.Ok) value = found.value
    }
    val symbols = rememberIconSet()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val notSaved = stringResource(Res.string.details_not_saved)
    val edits = remember { Edits() }
    var problem by remember { mutableStateOf<String?>(null) }
    val read = rememberUpdatedState(details)
    // Put away, or on to the next photo: what was typed is saved by itself.
    DisposableEffect(Unit) {
        onDispose {
            val last = read.value
            if (edits.newName(last) != null || edits.newCaption(last) != null) Leaving.launch { edits.save(photo, services, last) }
        }
    }
    var saving by remember { mutableStateOf(false) }
    val save: () -> Unit = {
        focus.clearFocus()
        saving = true
        scope.launch {
            val error = edits.save(photo, services, details)
            saving = false
            problem = error?.ifBlank { notSaved }
            if (error == null) saved++
        }
    }
    Column(modifier) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailCard({ actions.onAlbum(photo) }) {
                CardIcon(Symbols.Folder)
                Link(stringResource(Res.string.action_move_album))
            }
            DetailCard({ actions.onAddPerson(photo) }) {
                CardIcon(Symbols.Person)
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    people.forEach { name ->
                        Box(
                            Modifier.height(NameHeight).background(PhotoPackColors.RoyalBlue, CircleShape).padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(name, color = PhotoPackColors.Cream, maxLines = 1)
                        }
                    }
                }
                Text(stringResource(Res.string.details_add_person), color = PhotoPackColors.RoyalBlue)
            }
            DetailCard({ actions.onLocation(photo) }) {
                CardIcon(Symbols.LocationOn)
                val place = details?.place ?: photo.place
                if (place == null) {
                    Link(stringResource(Res.string.details_add_location))
                } else {
                    Text(place, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
                }
            }
            DetailCard({ actions.onTags(photo) }) {
                CardIcon(SearchSymbols.Tag)
                Row(Modifier.width(TagWindow).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // A tap puts the tag on the photo; one that it has is blue. A tag without an icon shows its name.
                    tags.sortedByDescending { it.count }.forEach { tag ->
                        val on = details?.tags.orEmpty().any { it.equals(tag.name, ignoreCase = true) }
                        val add: () -> Unit = {
                            scope.launch {
                                if (!on && services.api.addTags(listOf(photo.id), listOf(tag.name)) is ApiResult.Ok) saved++
                            }
                        }
                        val icon = tag.icon?.let { symbols?.icon(it) }
                        val ink = if (on) PhotoPackColors.Cream else PhotoPackColors.Brown
                        val shape = if (icon != null) Modifier.size(NameHeight) else Modifier.height(NameHeight)
                        IconRing(shape.clip(CircleShape).clickable(role = Role.Button, onClick = add), on) {
                            if (icon != null) {
                                Icon(icon, contentDescription = tag.name, tint = ink)
                            } else {
                                Text(tag.name, color = ink, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp))
                            }
                        }
                    }
                }
                Link(stringResource(Res.string.details_add_tags))
            }
            Caption(edits, details?.caption.orEmpty(), save)
            DateCard(photo, details, edits, save) { actions.onDate(photo) }
            DetailCard({ actions.onCopy(photo) }) {
                CardIcon(SearchSymbols.Copy)
                Link(stringResource(Res.string.action_copy))
            }
            DetailCard({ actions.onDuplicate(photo) }) {
                CardIcon(SearchSymbols.Duplicate)
                Link(stringResource(Res.string.action_duplicate))
            }
            DetailCard({ actions.onDownload(photo) }) {
                CardIcon(Symbols.Download)
                Link(stringResource(Res.string.action_download))
            }
            actions.onConvert?.takeIf { photo.heic }?.let { convert ->
                DetailCard({ convert(photo) }) { Link(stringResource(Res.string.action_convert)) }
            }
            if (photo.sharedIn.isNotEmpty()) {
                DetailCard({ actions.onTakeBack(photo) }) {
                    CardIcon(PeopleSymbols.Close)
                    Link(stringResource(Res.string.team_take_back_sharing))
                }
            }
            problem?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
        }
        if (edits.newName(details) != null || edits.newCaption(details) != null) {
            PillButton(Res.string.places_save, save, Modifier.fillMaxWidth().padding(horizontal = EdgePadding, vertical = 8.dp), saving = saving, kind = "photo-details")
        }
    }
}

@Composable
private fun DetailCard(onClick: (() -> Unit)?, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(1.dp, PhotoPackColors.Edge, CardShape)
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .heightIn(min = 56.dp)
            .padding(horizontal = TextInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun CardIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
}

/** The blue words at the right of a card. */
@Composable
private fun RowScope.Link(text: String) {
    Text(text, color = PhotoPackColors.RoyalBlue, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.weight(1f))
}

@Composable
private fun Caption(edits: Edits, caption: String, onDone: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val typed = edits.caption ?: caption
    val open: (() -> Unit)? = if (editing) null else { { editing = true } }
    DetailCard(open) {
        CardIcon(PenSymbol)
        if (editing) {
            PillField(
                typed,
                { edits.caption = it.take(1000) },
                stringResource(Res.string.details_caption),
                Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    editing = false
                    onDone()
                }),
            )
        } else if (typed.isBlank()) {
            Link(stringResource(Res.string.details_add_caption))
        } else {
            Text(typed, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        }
    }
}

/** "Monday • 28 Dec 2026 • 09.11", the name of the file, and the size. */
@Composable
private fun DateCard(photo: Photo, details: PhotoDetails?, edits: Edits, onDone: () -> Unit, onDate: () -> Unit) {
    val months = stringArrayResource(Res.array.viewer_months)
    val weekdays = stringArrayResource(Res.array.viewer_weekdays)
    val date = civilFromEpochMillis(photo.takenAtEpochMillis, 0)
    val days = photo.takenAtEpochMillis.floorDiv(86_400_000L)
    val weekday = weekdays.getOrNull((days + 3).mod(7L).toInt()).orEmpty() // 1 January 1970 was a Thursday.
    val minutes = (photo.takenAtEpochMillis.mod(86_400_000L) / 60_000L).toInt()
    val time = "${(minutes / 60).toString().padStart(2, '0')}.${(minutes % 60).toString().padStart(2, '0')}"
    val month = months.getOrNull(date.month - 1).orEmpty().take(3)

    val file = details?.name.orEmpty()
    val stem = file.substringBeforeLast('.')
    val typed = edits.name ?: stem
    val width = details?.width ?: photo.width
    val height = details?.height ?: photo.height

    Column(
        Modifier.fillMaxWidth().border(1.dp, PhotoPackColors.Edge, CardShape).padding(horizontal = TextInset, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDate),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$weekday • ${date.day} $month ${date.year} • $time", color = PhotoPackColors.Brown, modifier = TextSides.weight(1f))
            Text(stringResource(Res.string.action_adjust_date), color = PhotoPackColors.RoyalBlue, maxLines = 1)
        }
        if (details != null) {
            PillField(
                typed,
                { edits.name = it.take(100) },
                stringResource(Res.string.details_name),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
            )
        }
        if (width > 0 && height > 0) {
            val megapixels = (width.toLong() * height / 1_000_000f).roundToInt()
            Text(stringResource(Res.string.details_size, megapixels.toString(), width, height), color = PhotoPackColors.Brown, modifier = TextSides)
        }
    }
}

/** Material Symbols `edit`. */
private val PenSymbol: ImageVector by lazy {
    materialSymbol("edit", "M200-200h57l391-391-57-57-391 391v57Zm-80 80v-170l528-527q12-11 26.5-17t30.5-6q16 0 31 6t26 18l55 56q12 11 17.5 26t5.5 30q0 16-5.5 30.5T817-647L290-120H120Z")
}
