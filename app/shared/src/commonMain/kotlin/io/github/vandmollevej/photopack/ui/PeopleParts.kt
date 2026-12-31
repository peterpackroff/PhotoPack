package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.resources.people_edit
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextOverflow
import io.github.vandmollevej.photopack.net.PeopleGroup
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.people.GroupsController
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.people_cancel
import io.github.vandmollevej.photopack.resources.people_group_add
import io.github.vandmollevej.photopack.resources.people_group_delete
import io.github.vandmollevej.photopack.resources.people_group_delete_ask
import io.github.vandmollevej.photopack.resources.people_group_from
import io.github.vandmollevej.photopack.resources.people_group_name
import io.github.vandmollevej.photopack.resources.people_group_new
import io.github.vandmollevej.photopack.resources.people_group_remove
import io.github.vandmollevej.photopack.resources.people_unnamed
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: nothing has been given for the look of People and Face training (requirement R47).
// Everything here is made from what the app already has (docs/DESIGN.md): the
// four colours, the pill of the footer buttons, the round buttons, the frame in the edge colour that waits for a picture,
// and the sizes that are already in use (44 dp, 16 dp, 12 dp, 4 dp).

/**
 * The picture of a face as a circle. It is an empty frame in the edge colour until the picture has come from the server, and
 * stays one when the server has none. The size is the width that the caller gives it.
 */
@Composable
internal fun FaceCircle(faceId: String?, loader: FaceImageLoader<ImageBitmap>, modifier: Modifier = Modifier) {
    var image by remember(faceId) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(faceId) { mutableStateOf(faceId != null) }
    LaunchedEffect(faceId) {
        image = if (faceId == null) null else loader.load(faceId)
        loading = false
    }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(PhotoPackColors.Edge)
            .loadingGradient(loading),
    ) {
        image?.let {
            Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The pill of the footer buttons (blue, cream text) with a text that is not a fixed one, such as a name. */
@Composable
internal fun TextPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = PillHeight) {
    val opening = triggering(onClick) { place, close -> TextPill(text, close, place, height = height) }
    Box(
        modifier
            .then(opening.place)
            .height(height)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(enabled = enabled, role = Role.Button, onClick = opening.click)
            .padding(horizontal = TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = PhotoPackColors.Cream, maxLines = 1)
    }
}

/** The pill of a footer button that is not selected (cream, a frame in the edge colour, brown text). */
@Composable
internal fun QuietPill(label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val opening = triggering(onClick) { place, close -> PillButton(label, close, place) }
    Box(
        modifier
            .then(opening.place)
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = opening.click)
            .padding(horizontal = TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = PhotoPackColors.Brown)
    }
}

/** [QuietPill] with a text that is not a fixed one, such as the name of a folder. */
@Composable
internal fun QuietTextPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = PillHeight) {
    val opening = triggering(onClick) { place, close -> TextPill(text, close, place, height = height) }
    Box(
        modifier
            .then(opening.place)
            .height(height)
            .clip(CircleShape)
            .background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = opening.click)
            .padding(horizontal = TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = PhotoPackColors.Brown, maxLines = 1)
    }
}

/** A field for a name, in the colours of the fields of the login: a blue frame while it is in use, the edge colour otherwise. With [clearable] a cross empties it. */
@Composable
internal fun NameField(
    value: String,
    onValueChange: (String) -> Unit,
    label: StringResource,
    enabled: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    clearable: Boolean = false,
) {
    val clear = stringResource(Res.string.menu_close)
    PillField(
        value = value,
        onValueChange = onValueChange,
        hint = stringResource(label),
        modifier = modifier,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailing = if (!clearable || value.isEmpty()) null else {
            { FieldButton(PeopleSymbols.Close, clear, PhotoPackColors.Brown) { onValueChange("") } }
        },
    )
}

/**
 * People as round faces with their names, three in a row. [ticked] marks the chosen ones (as marked photos are marked), and
 * [remove] puts a cross at the top right of each face. [header] stands above them.
 */
@Composable
internal fun PeopleFaces(
    people: List<Person>,
    faces: FaceImageLoader<ImageBitmap>,
    onOpen: (Person) -> Unit,
    modifier: Modifier = Modifier,
    ticked: Set<String>? = null,
    remove: ((Person) -> Unit)? = null,
    firstNames: Boolean = false,
    header: @Composable () -> Unit = {},
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier,
        contentPadding = PaddingValues(EdgePadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        items(people, key = { it.id }) { person ->
            Column(
                Modifier.clickable(role = Role.Button) { onOpen(person) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box {
                    FaceCircle(person.coverFaceId, faces, Modifier.fillMaxWidth())
                    if (ticked != null) {
                        val on = person.id in ticked
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .then(if (on) Modifier.background(PhotoPackColors.RoyalBlue) else Modifier.border(2.dp, PhotoPackColors.Cream, CircleShape)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (remove != null) {
                        val label = stringResource(Res.string.people_group_remove)
                        FaceCross(
                            Modifier.align(Alignment.TopEnd)
                                .semantics { contentDescription = label }
                                .clickable(role = Role.Button) { remove(person) },
                        )
                    }
                }
                Text(
                    person.name?.let { if (firstNames) it.trim().substringBefore(' ') else it } ?: stringResource(Res.string.people_unnamed),
                    color = PhotoPackColors.Brown,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The small cross at the corner of a face: it takes the face, or the person, out. The cross itself is half as wide. */
@Composable
internal fun FaceCross(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(size / 2))
    }
}

/** A field that makes or renames a group: Done on the keyboard saves. */
@Composable
internal fun GroupNameField(label: StringResource, initial: String = "", onSave: (String) -> Unit) {
    var typed by remember(initial) { mutableStateOf(initial) }
    NameField(
        value = typed,
        onValueChange = { typed = it },
        label = label,
        enabled = true,
        onDone = {
            if (typed.isNotBlank()) {
                onSave(typed)
                typed = initial
            }
        },
    )
}

/**
 * One group: its people, and for its owner the name, the adding and removing of people, and at the bottom the deleting of
 * the group. [people] are those who can be added (the named ones).
 */
@Composable
internal fun GroupPage(
    group: PeopleGroup,
    people: List<Person>,
    faces: FaceImageLoader<ImageBitmap>,
    groups: GroupsController,
    onOpen: (Person) -> Unit,
    onBack: () -> Unit,
) {
    var adding by remember(group.id) { mutableStateOf(false) }
    // Edit, as on the page of a person: the name, the adding and removing of people and the deleting of the group.
    var editing by remember(group.id) { mutableStateOf(false) }
    var typed by remember(group.id) { mutableStateOf(group.name) }
    var sent by remember(group.id) { mutableStateOf<String?>(null) }
    var deleting by remember(group.id) { mutableStateOf(false) }
    // Deleting never rides up with the keyboard, where it would be hit by mistake.
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // What has been ticked here; saved at once, and shown before the server has answered.
    var ticked by remember(group.id, adding) { mutableStateOf(group.people.map { it.id }.toSet()) }

    // The name saves itself: on Done, when Edit closes, and when the page is left.
    val save = {
        typed.trim().takeIf { editing && it.isNotEmpty() && it != group.name && it != sent }?.let {
            sent = it
            groups.rename(group.id, it)
        }
        Unit
    }
    val leaving by rememberUpdatedState(save)
    DisposableEffect(group.id) { onDispose { leaving() } }
    val close = {
        save()
        deleting = false
        editing = false
    }

    if (adding) {
        ScreenFrame(title = Res.string.menu_people, name = group.name, onBack = { adding = false }) {
            PeopleFaces(
                people.filter { it.name != null },
                faces,
                onOpen = {
                    val member = it.id !in ticked
                    ticked = if (member) ticked + it.id else ticked - it.id
                    groups.setMember(group.id, it.id, member)
                },
                modifier = Modifier.fillMaxSize(),
                ticked = ticked,
            )
        }
        return
    }
    ScreenFrame(title = Res.string.menu_people, name = group.name, onBack = { if (editing) close() else onBack() }) {
        Column(Modifier.fillMaxSize()) {
            PeopleFaces(
                group.people,
                faces,
                onOpen,
                Modifier.weight(1f).fillMaxWidth(),
                remove = if (editing) { person -> groups.setMember(group.id, person.id, false) } else null,
                firstNames = true,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (group.mine) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (editing) {
                                PillButton(Res.string.people_edit, close, Modifier.widthIn(min = RenameWidth))
                            } else {
                                QuietPill(Res.string.people_edit, {
                                    typed = group.name
                                    sent = null
                                    editing = true
                                }, Modifier.widthIn(min = RenameWidth))
                            }
                        }
                        if (editing) {
                            NameField(
                                value = typed,
                                onValueChange = { typed = it },
                                label = Res.string.people_group_name,
                                enabled = true,
                                onDone = save,
                            )
                            PillButton(Res.string.people_group_add, {
                                save()
                                adding = true
                            }, Modifier.fillMaxWidth())
                        }
                    } else {
                        Text(stringResource(Res.string.people_group_from, group.ownerName), color = PhotoPackColors.Brown, modifier = TextSides)
                    }
                }
            }
            if (editing && !typing) {
                Column(
                    Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = BottomPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (deleting) {
                        Text(stringResource(Res.string.people_group_delete_ask, group.name), color = PhotoPackColors.Brown, modifier = TextSides)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconPill(SearchSymbols.Delete, Res.string.people_group_delete, {
                                groups.delete(group.id)
                                onBack()
                            }, Modifier.weight(1f))
                            QuietPill(Res.string.people_cancel, { deleting = false }, Modifier.weight(1f))
                        }
                    } else {
                        // The trash can and the word stand at opposite sides, both in brown.
                        val label = stringResource(Res.string.people_group_delete)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(PillHeight)
                                    .semantics { contentDescription = label }
                                    .clickable(role = Role.Button) { deleting = true },
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Icon(SearchSymbols.Delete, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
                            }
                            Box(
                                Modifier.height(PillHeight).clickable(role = Role.Button) { deleting = true },
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Text(stringResource(Res.string.action_delete), color = PhotoPackColors.Brown)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The groups of the user for one person: a tick puts the person in, and is saved at once. */
@Composable
internal fun PersonGroups(personId: String, groups: List<PeopleGroup>, controller: GroupsController) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EdgePadding)) {
        groups.filter { it.mine }.forEach { group ->
            val member = group.people.any { it.id == personId }
            Row(
                Modifier.fillMaxWidth().height(PillHeight).clickable(role = Role.Checkbox) { controller.setMember(group.id, personId, !member) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TickBox(member)
                Text(group.name, color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        GroupNameField(Res.string.people_group_new) { controller.create(it, member = personId) }
    }
}
