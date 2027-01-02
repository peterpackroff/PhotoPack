package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.people.GroupsController
import io.github.vandmollevej.photopack.resources.people_groups
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import io.github.vandmollevej.photopack.resources.check_faces
import io.github.vandmollevej.photopack.resources.geotags_undo
import io.github.vandmollevej.photopack.resources.check_is_this
import io.github.vandmollevej.photopack.resources.check_remove
import io.github.vandmollevej.photopack.resources.check_swipe
import io.github.vandmollevej.photopack.resources.training_done
import io.github.vandmollevej.photopack.net.PeopleResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.clickable
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.byTime
import io.github.vandmollevej.photopack.domain.favouritesFirst
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.TeamAlbum
import io.github.vandmollevej.photopack.net.resetPersonChoices
import io.github.vandmollevej.photopack.resources.people_reset_person
import io.github.vandmollevej.photopack.resources.settings_reset
import io.github.vandmollevej.photopack.resources.settings_reset_people_note
import io.github.vandmollevej.photopack.people.ChosenFilters
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.PeopleSource
import io.github.vandmollevej.photopack.people.PersonFacesController
import io.github.vandmollevej.photopack.people.PersonFacesState
import io.github.vandmollevej.photopack.people.PersonFilters
import io.github.vandmollevej.photopack.people.PersonPhotosController
import io.github.vandmollevej.photopack.people.PersonPhotosState
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.people_cancel
import io.github.vandmollevej.photopack.resources.people_photos_count
import io.github.vandmollevej.photopack.resources.people_edit
import io.github.vandmollevej.photopack.resources.people_show_faces
import io.github.vandmollevej.photopack.resources.people_unnamed
import io.github.vandmollevej.photopack.resources.training_name_hint
import io.github.vandmollevej.photopack.resources.training_not_a_face
import io.github.vandmollevej.photopack.resources.training_not_this
import io.github.vandmollevej.photopack.resources.training_save
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.github.vandmollevej.photopack.resources.setup_next
import io.github.vandmollevej.photopack.resources.sync_no
import io.github.vandmollevej.photopack.resources.sync_yes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.vandmollevej.photopack.net.parseRfc3339Millis
import io.github.vandmollevej.photopack.sync.rfc3339
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.person_born
import io.github.vandmollevej.photopack.resources.person_died
import io.github.vandmollevej.photopack.resources.viewer_months
import org.jetbrains.compose.resources.stringArrayResource

/**
 * One person (requirement R47): the photos that the person is in, as the photo overview shows photos, and the faces of the
 * person, where a wrong one is taken out (tap it, then "Not [name]"), and the name can be changed. A name that another
 * person already has joins the two, which is how two people that are the same are made one. [onBack] also closes the page
 * after a new name, because the person may be another one then; the list of people is read again after it closes.
 */
@Composable
internal fun PersonPage(
    services: AppServices,
    source: PeopleSource,
    faces: FaceImageLoader<ImageBitmap>,
    opened: Person,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // A new name stays on the page; a name that another person has makes the two one, under the other's id.
    var person by remember(opened.id) { mutableStateOf(opened) }
    val photos = remember(person.id) { PersonPhotosController(source, person.id, scope) }
    val faceList = remember(person.id) { PersonFacesController(source, person.id, scope) }
    DisposableEffect(person.id) {
        photos.start()
        faceList.start()
        onDispose {
            photos.stop()
            faceList.stop()
        }
    }
    val photoState by photos.state.collectAsState()
    val faceState by faceList.state.collectAsState()
    // Edit: the name, the faces and the two ways to check them. It stays open when a new name moves the page to another id.
    var editing by remember(opened.id) { mutableStateOf(false) }
    var typed by remember(opened.id) { mutableStateOf(opened.name.orEmpty()) }
    var sent by remember(opened.id) { mutableStateOf<String?>(null) }
    var selected by remember(person.id) { mutableStateOf<String?>(null) }
    val groups = remember(person.id) { GroupsController(source, scope) }
    val groupState by groups.state.collectAsState()
    var showGroups by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id) { groups.load() }
    val name = person.name ?: stringResource(Res.string.people_unnamed)

    LaunchedEffect(faceState.renamed) {
        val done = faceState.renamed ?: return@LaunchedEffect
        faceList.renameSeen()
        person = person.copy(id = done.personId, name = sent)
    }

    // The name saves itself: on Done, when Edit closes, and when the page is left.
    val unsaved = { typed.trim().takeIf { editing && it.isNotEmpty() && it != person.name && it != sent } }
    val save = {
        unsaved()?.let {
            sent = it
            faceList.rename(it)
        }
        Unit
    }
    val leaving by rememberUpdatedState({ unsaved()?.let { name -> CoroutineScope(Dispatchers.Default).launch { source.name(person.id, name) } } })
    DisposableEffect(Unit) { onDispose { leaving() } }
    val close = {
        save()
        editing = false
    }

    // The two ways to check who is in the person: face by face with a swipe, or many at once.
    var check by remember(person.id) { mutableStateOf<FaceWay?>(null) }
    val leaveCheck = {
        check = null
        photos.retry()
        faceList.retry()
    }
    check?.let { way ->
        FaceRecognitionScreen(services, way, person, leaveCheck)
        return
    }

    val buttons: (@Composable () -> Unit)? = if (!editing || person.name == null) null else {
        {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleButton(Symbols.Group, stringResource(Res.string.check_faces), { check = FaceWay.Check })
                CircleButton(PeopleSymbols.Swipe, stringResource(Res.string.check_swipe), { check = FaceWay.Swipe })
            }
        }
    }

    // What the shell gives a page: the marking of photos and the plus for them.
    val buttonsBelow = LocalPageButtons.current
    val room = buttonsBelow?.height ?: 0.dp
    val selection = buttonsBelow?.selection ?: Selection()
    val mark: (Selection) -> Unit = { buttonsBelow?.mark?.invoke(it, photoState.photos) }
    // Nothing stays marked when the page shows something else or is left.
    val unmark by rememberUpdatedState({ mark(Selection()) })
    LaunchedEffect(editing, showGroups) { if (editing || showGroups) unmark() }
    DisposableEffect(person.id) { onDispose { unmark() } }
    // Read again when the marked photos have been changed.
    val revision = buttonsBelow?.revision ?: 0
    val seen = remember(person.id) { revision }
    LaunchedEffect(revision) {
        if (revision != seen) {
            photos.retry()
            faceList.retry()
        }
    }

    // The same views and filter as in the gallery, which it opens with too (the owner, 2026-12-30).
    var view by remember(person.id) { mutableStateOf(LibraryView()) }
    var chosen by remember(person.id) { mutableStateOf(ChosenFilters()) }
    var filterOpen by remember(person.id) { mutableStateOf(false) }
    var filters by remember(person.id) { mutableStateOf(PersonFilters()) }
    LaunchedEffect(person.id, revision) {
        // An older server has none, and the box is then without these lines.
        (source.personFilters(person.id) as? PeopleResult.Ok)?.let { filters = it.value }
    }

    // A tapped face is shown large, over the blurred page.
    val large = selected.takeIf { editing && !showGroups }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().veiled(large != null || filterOpen)) {
            // The plus stands at the top while photos are marked.
            val top: (@Composable () -> Unit)? = if (editing || showGroups) {
                buttons
            } else {
                {
                    if (selection.isSelecting) buttonsBelow?.plus?.invoke() else FaceTrainingButton { check = FaceWay.Training }
                    PersonFilterButton(filterOpen, view, chosen) { filterOpen = true }
                }
            }
            ScreenFrame(title = Res.string.menu_people, name = name, onBack = { if (selection.isSelecting) unmark() else if (editing) close() else onBack() }, action = top) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = EdgePadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    ) {
                        // The face of the person in the newest photo (by when it was taken, not by when it was named).
                        val newest = photoState.photos.firstOrNull()?.id
                        val face = faceState.faces.firstOrNull { it.photoId == newest }?.id
                        if (face == null && (photoState.loading || faceState.loading)) {
                            SkeletonCell(round = true, modifier = Modifier.size(PersonFaceSize))
                        } else {
                            FaceCircle(face ?: person.coverFaceId, faces, Modifier.size(PersonFaceSize))
                        }
                        Spacer(Modifier.weight(1f))
                        if (person.name != null) {
                            QuietPill(Res.string.people_groups, {
                                close()
                                showGroups = !showGroups
                            }, Modifier.widthIn(min = RenameWidth))
                        }
                        if (editing) {
                            PillButton(Res.string.people_edit, close, Modifier.widthIn(min = RenameWidth))
                        } else {
                            QuietPill(Res.string.people_edit, {
                                typed = person.name.orEmpty()
                                sent = null
                                showGroups = false
                                editing = true
                            }, Modifier.widthIn(min = RenameWidth))
                        }
                    }
                    if (editing) {
                        Box(Modifier.padding(horizontal = EdgePadding)) {
                            NameField(
                                value = typed,
                                onValueChange = { typed = it },
                                label = Res.string.training_name_hint,
                                enabled = !faceState.busy,
                                onDone = save,
                            )
                        }
                        // Only here, under Edit, are the days shown (the owner, 2026-12-31).
                        if (person.name != null) {
                            PersonDays(source, person.id) {
                                // The faces from before the birth have left the person.
                                photos.retry()
                                faceList.retry()
                                scope.launch { (source.person(person.id) as? PeopleResult.Ok)?.let { person = it.value } }
                            }
                        }
                    }
                    faceState.message?.let { Text(it, color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
                    if (showGroups) {
                        groupState.problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding)) }
                        PersonGroups(person.id, groupState.groups, groups)
                        return@Column
                    }
                    if (editing) {
                        FacesView(faceState, faces, { selected = it }, faceList, room) { ResetPerson(services, person, onBack) }
                    } else {
                        PhotosView(services, person, photoState, photos, room, selection, mark, view, filters, chosen)
                    }
                }
            }
        }
        large?.let { LargeFace(it, name, faces, faceState.busy, faceList) { selected = null } }
        if (filterOpen) {
            PersonFilterBox(
                view = view,
                onView = {
                    unmark()
                    view = it
                },
                teamAlbums = LocalPageButtons.current?.teamAlbums.orEmpty(),
                filters = filters,
                chosen = chosen,
                onChosen = {
                    unmark()
                    chosen = it
                },
                faces = faces,
                onDismiss = { filterOpen = false },
            )
        }
    }
}

/** What the shell gives the page of a person; [height] is the room that is kept free at the bottom. */
internal class PageButtons(
    val height: Dp,
    /** The marked photos of the page; the plus acts on them. */
    val selection: Selection,
    /** Grows when photos have been changed, so that the page reads them again. */
    val revision: Int,
    val mark: (Selection, List<Photo>) -> Unit,
    val plus: @Composable () -> Unit,
    /** The shared albums that the filter of the page can narrow to. */
    val teamAlbums: List<TeamAlbum> = emptyList(),
    /** Shows a photo large, over the page; the list is what is leafed through, in the order shown. */
    val open: (Photo, List<Photo>) -> Unit = { _, _ -> },
)

internal val LocalPageButtons = compositionLocalOf<PageButtons?> { null }

/**
 * The day the person was born, with the cross that sets the day of death, which then has a field of its own. A tap on a
 * field opens the calendar, which starts in the year 2000 when no day is set, so that it is as far to every other year.
 */
@Composable
private fun PersonDays(source: PeopleSource, personId: String, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val months = stringArrayResource(Res.array.viewer_months)
    var loaded by remember(personId) { mutableStateOf(false) }
    var born by remember(personId) { mutableStateOf<String?>(null) }
    var died by remember(personId) { mutableStateOf<String?>(null) }
    // Which calendar is up: true the day of death, false the birthday, null none.
    var picking by remember(personId) { mutableStateOf<Boolean?>(null) }
    var problem by remember(personId) { mutableStateOf<String?>(null) }
    var failed by remember(personId) { mutableStateOf<Problem?>(null) }
    LaunchedEffect(personId) {
        (source.person(personId) as? PeopleResult.Ok)?.let {
            born = it.value.born
            died = it.value.died
            loaded = true
        }
    }
    // An older server does not know the days, and there is then nothing to set.
    if (!loaded) return

    fun save(newBorn: String?, newDied: String?) {
        scope.launch {
            when (val result = source.setDates(personId, newBorn, newDied)) {
                is PeopleResult.Ok -> {
                    born = newBorn
                    died = newDied
                    problem = null
                    failed = null
                    onChanged()
                }
                is PeopleResult.Failed -> {
                    problem = result.message
                    failed = result.problem
                }
                PeopleResult.NotSetUp -> Unit
            }
        }
    }

    fun shown(day: String): String {
        if (day.length == 4) return day // only the year is known
        val (year, month, date) = day.split("-").map { it.toInt() }
        return "$date ${months.getOrNull(month - 1).orEmpty().take(3)} $year"
    }

    val bornLabel = stringResource(Res.string.person_born)
    val diedLabel = stringResource(Res.string.person_died)
    Column(Modifier.padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            DayField(born?.let(::shown), bornLabel, PeopleSymbols.Calendar, { picking = false }, { save(null, died) }, Modifier.weight(1f))
            CircleButton(PeopleSymbols.Cross, diedLabel, { picking = true }, selected = died != null, size = PillHeight)
        }
        died?.let { day ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                DayField(shown(day), diedLabel, PeopleSymbols.Cross, { picking = true }, { save(born, null) }, Modifier.weight(1f))
                Spacer(Modifier.size(PillHeight))
            }
        }
        (problem ?: failed?.let { stringResource(it.sentence()) })?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
    }

    picking?.let { death ->
        val kept = if (death) died else born
        val year = kept?.takeIf { it.length == 4 }?.toInt()
        val current = kept?.takeIf { year == null }?.let { parseRfc3339Millis("${it}T00:00:00Z") }
        DateBox(
            current,
            onDismiss = { picking = null },
            month = current ?: year?.let { parseRfc3339Millis("$it-01-01T00:00:00Z") } ?: YearTwoThousand,
            onYear = {
                picking = null
                if (death) save(born, it.toString()) else save(it.toString(), died)
            },
            year = year,
        ) { millis ->
            val day = rfc3339(millis).take(10)
            picking = null
            if (death) save(born, day) else save(day, died)
        }
    }
}

/** 1 January 2000, where the calendar starts when no day is set. */
private const val YearTwoThousand = 946_684_800_000L

@Composable
private fun DayField(day: String?, label: String, icon: ImageVector, onOpen: () -> Unit, onClear: () -> Unit, modifier: Modifier) {
    val close = stringResource(Res.string.menu_close)
    PillField(
        value = day.orEmpty(),
        onValueChange = {},
        hint = label,
        modifier = modifier,
        leading = {
            Icon(icon, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.padding(end = 8.dp).size(TopIconSize))
        },
        trailing = if (day == null) null else {
            { FieldButton(PeopleSymbols.Close, close, PhotoPackColors.Brown, onClear) }
        },
        onOpen = onOpen,
    )
}

/** One face of the person, large: say that it is not this person, or leave it. */
@Composable
private fun LargeFace(
    id: String,
    name: String,
    loader: FaceImageLoader<ImageBitmap>,
    busy: Boolean,
    controller: PersonFacesController,
    onClose: () -> Unit,
) {
    BigBox(
        title = "",
        onClose = onClose,
        action = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextPill(
                    stringResource(Res.string.training_not_this, name),
                    onClick = {
                        controller.takeOut(id)
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                )
                QuietPill(Res.string.people_cancel, onClose, Modifier.weight(1f))
            }
        },
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                FaceCircle(id, loader, Modifier.widthIn(max = 420.dp).fillMaxWidth(0.7f))
            }
            QuietPill(
                Res.string.training_not_a_face,
                {
                    controller.notAFace(id)
                    onClose()
                },
                Modifier.fillMaxWidth().padding(horizontal = EdgePadding),
                enabled = !busy,
            )
        }
    }
}

/** Takes back the name and the yes and no that this user has said about this person. It asks once before it does. */
@Composable
private fun ResetPerson(services: AppServices, person: Person, onReset: () -> Unit) {
    val scope = rememberCoroutineScope()
    var asking by remember(person.id) { mutableStateOf(false) }
    var problem by remember(person.id) { mutableStateOf<Problem?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!asking) {
            Text(
                stringResource(Res.string.people_reset_person),
                color = PhotoPackColors.Brown,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(horizontal = TextInset).clickable(role = Role.Button) { asking = true },
            )
        } else {
            Text(stringResource(Res.string.settings_reset_people_note), color = PhotoPackColors.Brown, modifier = TextSides)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuietPill(Res.string.people_cancel, { asking = false }, Modifier.weight(1f))
                PillButton(
                    Res.string.settings_reset,
                    {
                        scope.launch {
                            val result = services.api.resetPersonChoices(person.id)
                            problem = (result as? PeopleResult.Failed)?.problem
                            asking = false
                            if (result is PeopleResult.Ok) onReset()
                        }
                    },
                    Modifier.weight(1f),
                )
            }
        }
        problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
    }
}

// UNSPECIFIED: the width of a footer button (docs/DESIGN.md), for the button that changes the name.
internal val RenameWidth = 96.dp

@Composable
private fun ColumnScope.PhotosView(
    services: AppServices,
    person: Person,
    state: PersonPhotosState,
    photos: PersonPhotosController,
    room: Dp,
    selection: Selection,
    onSelect: (Selection) -> Unit,
    view: LibraryView,
    filters: PersonFilters,
    chosen: ChosenFilters,
) {
    val narrowed = chosen.any || view.filter != ItemFilter.All
    val shown = remember(state.photos, view, filters, chosen) { chosen.apply(view.apply(state.photos), filters) }
    val places = remember(shown, filters, chosen) { chosen.byPlace(shown, filters) }?.map { (place, list) -> place.title() to list }
    if (state.problem != null) {
        RetryWhenBack(state.problem, photos::retry)
        Column(Modifier.padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource((state.problem ?: Problem.Unexpected).sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
            PillButton(Res.string.library_retry, photos::retry, Modifier.fillMaxWidth())
        }
    } else if (state.loading && state.photos.isEmpty()) {
        SkeletonGrid(3, Modifier.weight(1f))
        return
    } else {
        Text(
            stringResource(Res.string.people_photos_count, if (narrowed) shown.size else person.photos),
            color = PhotoPackColors.Brown,
            modifier = Modifier.padding(horizontal = EdgePadding + TextInset),
        )
    }
    val open = LocalPageButtons.current?.open
    PhotoOverview(
        photos = shown,
        mode = view.mode,
        oldestFirst = view.oldestFirst,
        favouritesFirst = view.favouritesFirst,
        order = listOf(view.byAdded, view.filter, view.team, chosen),
        groups = places,
        selection = selection,
        onSelectionChange = onSelect,
        thumbnails = services.thumbnails,
        onOpen = open?.let { show ->
            { tapped ->
                // By date added the list has other times than the photos: the photos themselves are shown.
                val byId = state.photos.associateBy { it.id }
                val inOrder = shown.mapNotNull { byId[it.id] }.byTime(oldestFirst = view.oldestFirst)
                show(byId[tapped.id] ?: tapped, if (view.favouritesFirst) inOrder.favouritesFirst() else inOrder)
            }
        },
        bottomPadding = room,
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun ColumnScope.FacesView(
    state: PersonFacesState,
    loader: FaceImageLoader<ImageBitmap>,
    onSelect: (String) -> Unit,
    controller: PersonFacesController,
    // The room that the buttons at the bottom take.
    room: Dp,
    // Stands alone under the last face.
    last: @Composable () -> Unit,
) {
    if (state.problem != null) {
        RetryWhenBack(state.problem, controller::retry)
        Column(Modifier.padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource((state.problem ?: Problem.Unexpected).sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
            PillButton(Res.string.library_retry, controller::retry, Modifier.fillMaxWidth())
        }
    } else if (state.loading && state.faces.isEmpty()) {
        SkeletonGrid(4, Modifier.weight(1f), round = true, gap = 12.dp, padding = PaddingValues(EdgePadding))
        return
    } else {
        Text(
            stringResource(Res.string.people_show_faces),
            color = PhotoPackColors.Brown,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp),
            modifier = Modifier.padding(horizontal = EdgePadding + TextInset),
        )
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(start = EdgePadding, top = EdgePadding, end = EdgePadding, bottom = EdgePadding + room),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(state.faces, key = { it.id }) { face ->
            FaceCircle(
                face.id,
                loader,
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onSelect(face.id) },
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) { last() }
    }
}

/** The picture that the person is known by, and the question; at the right end Reset, an icon without a ring. */
@Composable
private fun CheckHeader(faces: FaceImageLoader<ImageBitmap>, person: Person, name: String, onReset: () -> Unit) {
    Row(
        Modifier.padding(horizontal = EdgePadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FaceCircle(person.coverFaceId, faces, Modifier.size(CheckCoverSize))
        Text(stringResource(Res.string.check_is_this, name), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
        Box(Modifier.size(CircleSize).clickable(role = Role.Button, onClick = onReset), contentAlignment = Alignment.CenterEnd) {
            Icon(EditSymbols.Reset, contentDescription = stringResource(Res.string.settings_reset), tint = PhotoPackColors.Brown, modifier = Modifier.size(IconSize))
        }
    }
}

// UNSPECIFIED: the size of the picture beside the question, as in the sketch that the owner saw.
private val CheckCoverSize = 72.dp

// The picture at the top of the page of a person, as the round buttons of the boxes (docs/DESIGN.md).
private val PersonFaceSize = 128.dp

/**
 * "Is this [name]?" one face at a time: swipe right for yes, left for no. Every swipe goes to the server at once. The
 * answered faces lie at the bottom; a tap on one brings it up to be swiped again, while it stays where it is. Reset
 * takes the answered faces off the screen and changes no answer.
 */
@Composable
internal fun SwipeCheck(
    source: PeopleSource,
    faces: FaceImageLoader<ImageBitmap>,
    person: Person,
    name: String,
    scope: CoroutineScope,
    onSwitch: (FaceWay) -> Unit,
    onBack: () -> Unit,
) {
    var queue by remember { mutableStateOf(emptyList<String>()) }
    var yes by remember { mutableStateOf(emptyList<String>()) }
    var no by remember { mutableStateOf(emptyList<String>()) }
    // An answered face that is up again.
    var tapped by remember { mutableStateOf<String?>(null) }
    val drag = remember { SwipeDrag() }
    // The swipes that can be taken back, the latest last.
    var swipes by remember { mutableStateOf(emptyList<Swipe>()) }
    var answered by remember { mutableStateOf(emptySet<String>()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    // The answers go one after another, so that the last one about a face is the one that stays.
    val order = remember { Mutex() }

    suspend fun fetch() {
        loading = true
        when (val result = order.withLock { source.checkFaces(person.id) }) {
            is PeopleResult.Ok -> {
                queue = queue + result.value.filter { it !in answered && it !in queue }
                problem = null
            }
            is PeopleResult.Failed -> problem = result.problem
            PeopleResult.NotSetUp -> Unit
        }
        loading = false
    }
    LaunchedEffect(Unit) { fetch() }

    fun answer(isYes: Boolean) {
        val again = tapped
        val id = again ?: queue.firstOrNull() ?: return
        tapped = null
        if (again == null) queue = queue.drop(1)
        swipes = swipes + Swipe(id, if (id in yes) true else if (id in no) false else null, fromQueue = again == null)
        answered = answered + id
        yes = yes - id
        no = no - id
        if (isYes) yes = listOf(id) + yes else no = listOf(id) + no
        scope.launch {
            val result = order.withLock { source.answerFace(id, person.id, isYes) }
            problem = (result as? PeopleResult.Failed)?.problem
        }
        if (again == null && queue.isEmpty()) scope.launch { fetch() }
    }

    // The latest face comes up again, and what was answered about it is taken back on the server.
    fun undo() {
        val last = swipes.lastOrNull() ?: return
        swipes = swipes.dropLast(1)
        yes = yes - last.id
        no = no - last.id
        when (last.before) {
            true -> yes = listOf(last.id) + yes
            false -> no = listOf(last.id) + no
            null -> Unit
        }
        if (last.fromQueue) {
            answered = answered - last.id
            queue = listOf(last.id) + (queue - last.id)
            tapped = null
        } else {
            tapped = last.id
        }
        scope.launch {
            val result = order.withLock { source.takeBackAnswer(last.id, person.id) }
            problem = (result as? PeopleResult.Failed)?.problem
        }
    }

    ScreenFrame(title = FaceWay.Swipe.title, onBack = onBack, action = { OtherWays(FaceWay.Swipe, onSwitch) }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
            // Four faces across on each side. As many rows as there is room for under the large face, seven at most.
            val pool = minOf(PoolWidth, (maxWidth - EdgePadding * 2 - 12.dp) / 2)
            val cell = (pool - PoolGap * (PileColumns - 1)) / PileColumns
            val room = maxHeight - CheckCoverSize - 24.dp - minOf(SwipeFaceMax, maxWidth * 0.7f) - EdgePadding - PoolHeading
            val rows = ((room + PoolGap) / (cell + PoolGap)).toInt().coerceIn(2, PileRows)

            Box(Modifier.matchParentSize().onGloballyPositioned { page = it })
            GlowBehind(drag)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CheckHeader(faces, person, name) {
                    yes = emptyList()
                    no = emptyList()
                    tapped = null
                    swipes = emptyList()
                }
                problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
                // The whole field from under the question to the bottom is swiped, not only the face itself.
                val id = tapped ?: queue.firstOrNull()
                var fieldAt by remember { mutableStateOf(Offset.Zero) }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned { place -> page?.takeIf { it.isAttached }?.let { fieldAt = it.localPositionOf(place, Offset.Zero) } }
                        .pointerInput(id) {
                            if (id == null) return@pointerInput
                            var moved = 0f
                            var from = Offset.Zero
                            fun here(at: Offset) = (fieldAt + at) / density.density
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    moved = 0f
                                    from = here(it)
                                },
                                onDragEnd = {
                                    drag.rest()
                                    // A quarter of the face, wherever the finger is.
                                    val enough = drag.radius * density.density / 2f
                                    when {
                                        moved > enough -> answer(true)
                                        moved < -enough -> answer(false)
                                    }
                                },
                                onDragCancel = { drag.rest() },
                            ) { change, amount ->
                                change.consume()
                                moved += amount
                                drag.move(moved / density.density, here(change.position), from)
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (id != null) {
                            Box(
                                Modifier
                                    .widthIn(max = SwipeFaceMax)
                                    .fillMaxWidth(0.7f)
                                    .aspectRatio(1f)
                                    .onGloballyPositioned { place ->
                                        page?.takeIf { it.isAttached }?.let {
                                            val box = it.localBoundingBoxOf(place, clipBounds = false)
                                            drag.circle = box.center / density.density
                                            drag.radius = box.width / 2f / density.density
                                        }
                                    }
                            ) {
                                FaceCircle(
                                    id,
                                    faces,
                                    Modifier.fillMaxWidth().graphicsLayer {
                                        translationX = drag.pull * density.density
                                        rotationZ = drag.pull / 40f
                                    },
                                )
                            }
                        } else if (loading) {
                            SkeletonCell(modifier = Modifier.widthIn(max = 192.dp))
                        } else {
                            Text(stringResource(Res.string.training_done), color = PhotoPackColors.Brown)
                        }
                        if (swipes.isNotEmpty()) {
                            Text(
                                stringResource(Res.string.geotags_undo),
                                color = PhotoPackColors.RoyalBlue,
                                modifier = Modifier.align(Alignment.TopStart).clickable(role = Role.Button) { undo() }.padding(horizontal = EdgePadding, vertical = 12.dp),
                            )
                        }
                    }
                    // The refused to the left and the chosen to the right: the side that was swiped to.
                    Row(
                        Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = EdgePadding).height(PoolHeading + (cell + PoolGap) * rows - PoolGap),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Pool(Res.string.sync_no, NoRed, no, tapped, rows, pool, cell, fromLeft = true, faces) { tapped = it }
                        Pool(Res.string.sync_yes, YesGreen, yes, tapped, rows, pool, cell, fromLeft = false, faces) { tapped = it }
                    }
                }
            }
            GlowOver(drag)
        }
    }
}

/** One swipe: the face, what the piles said about it before, and whether it was the next in line. */
private class Swipe(val id: String, val before: Boolean?, val fromQueue: Boolean)

private val SwipeFaceMax = 420.dp
private val PoolWidth = 156.dp
private val PoolGap = 6.dp

// The word over a pile, and the 4 dp down to the faces.
private val PoolHeading = 32.dp

/** The answered faces of one side, with the word over them. The oldest lies in the corner; a full pile lets the oldest go. */
@Composable
private fun Pool(
    label: StringResource,
    color: Color,
    ids: List<String>,
    tapped: String?,
    rows: Int,
    width: Dp,
    cell: Dp,
    fromLeft: Boolean,
    faces: FaceImageLoader<ImageBitmap>,
    onTap: (String) -> Unit,
) {
    val places = remember(rows) { pile(rows) }
    val shown = ids.take(places.size).reversed()
    val step = cell + PoolGap
    Box(Modifier.width(width).fillMaxHeight()) {
        // The word stands over the faces just below it, the second column, and not over the outer one, which may be higher.
        val under = maxOf(minOf(shown.size, 1), shown.indices.count { places[it].column == 1 })
        Text(
            stringResource(label),
            color = PhotoPackColors.Brown,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).offset(y = if (under == 0) 0.dp else -(step * under - PoolGap + 4.dp)),
        )
        shown.forEachIndexed { at, id ->
            val place = places[at]
            key(id) {
                FaceCircle(
                    id,
                    faces,
                    Modifier
                        .align(if (fromLeft) Alignment.BottomStart else Alignment.BottomEnd)
                        .offset(x = step * (if (fromLeft) place.column else -place.column), y = -step * place.row)
                        .size(cell)
                        .drawBehind { drawCircle(color, radius = size.minDimension / 2f + 0.5.dp.toPx(), style = Stroke(1.dp.toPx())) }
                        .clip(CircleShape)
                        .then(if (id == tapped) Modifier.border(3.dp, PhotoPackColors.RoyalBlue, CircleShape) else Modifier)
                        .clickable(role = Role.Button) { onTap(id) },
                )
            }
        }
    }
}

/**
 * Many faces at once. The cross marks a face that is not the person; Next sends the marked ones as "no" and the others that
 * have been on the screen as "yes", and fetches new ones. Reset takes the crosses away. Leaving the screen sends only the "no".
 */
@Composable
internal fun GridCheck(
    source: PeopleSource,
    faces: FaceImageLoader<ImageBitmap>,
    person: Person,
    name: String,
    scope: CoroutineScope,
    onSwitch: (FaceWay) -> Unit,
    onBack: () -> Unit,
) {
    var shown by remember { mutableStateOf(emptyList<String>()) }
    var gone by remember { mutableStateOf(emptySet<String>()) }
    // A face counts as "yes" only when the user has had it on the screen.
    var seen by remember { mutableStateOf(emptySet<String>()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<Problem?>(null) }

    suspend fun fetch() {
        loading = true
        when (val result = source.checkFaces(person.id)) {
            is PeopleResult.Ok -> {
                shown = result.value
                // A face whose answer did not get through is among these again, so the warning is over.
                problem = null
            }
            is PeopleResult.Failed -> problem = result.problem
            PeopleResult.NotSetUp -> Unit
        }
        loading = false
    }
    LaunchedEffect(Unit) { fetch() }

    suspend fun send() {
        gone.forEach { id ->
            val result = source.answerFace(id, person.id, false)
            if (result is PeopleResult.Failed) problem = result.problem
        }
        gone = emptySet()
    }
    suspend fun confirm() {
        (seen - gone).filter { it in shown }.forEach { id ->
            val result = source.answerFace(id, person.id, true)
            if (result is PeopleResult.Failed) problem = result.problem
        }
        seen = emptySet()
    }
    // What is marked is sent when the screen is left, too.
    fun leave(then: () -> Unit) {
        scope.launch {
            send()
            then()
        }
    }

    ScreenFrame(title = FaceWay.Check.title, onBack = { leave(onBack) }, action = { OtherWays(FaceWay.Check) { way -> leave { onSwitch(way) } } }) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CheckHeader(faces, person, name) { gone = emptySet() }
            if (shown.isEmpty()) RetryWhenBack(problem) { scope.launch { fetch() } }
            problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
            if (loading) SkeletonGrid(3, Modifier.weight(1f), round = true, gap = 12.dp, padding = PaddingValues(EdgePadding))
            else if (shown.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(stringResource(Res.string.training_done), color = PhotoPackColors.Brown) }
            else LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(EdgePadding),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(shown, key = { it }) { id ->
                    val marked = id in gone
                    LaunchedEffect(id) { seen = seen + id }
                    Box {
                        FaceCircle(id, faces, Modifier.fillMaxWidth().then(if (marked) Modifier.blur(BackgroundBlur) else Modifier))
                        if (marked) {
                            Box(
                                Modifier.matchParentSize().clip(CircleShape).background(PhotoPackColors.RoyalBlue.copy(alpha = ButtonAlpha)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(CheckCoverSize))
                            }
                        }
                        val label = stringResource(Res.string.check_remove)
                        FaceCross(
                            Modifier.align(Alignment.TopEnd)
                                .semantics { contentDescription = label }
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { gone = if (marked) gone - id else gone + id },
                            size = 36.dp,
                        )
                    }
                }
            }
            PillButton(
                Res.string.setup_next,
                onClick = {
                    loading = true
                    problem = null
                    scope.launch {
                        confirm()
                        send()
                        fetch()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = EdgePadding),
                enabled = !loading,
            )
        }
    }
}
