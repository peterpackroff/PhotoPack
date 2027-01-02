package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import io.github.vandmollevej.photopack.net.nameLinked
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.unlinkPerson
import io.github.vandmollevej.photopack.net.whoIsIt
import io.github.vandmollevej.photopack.net.WhoIsIt
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.PeopleController
import io.github.vandmollevej.photopack.resources.check_faces
import io.github.vandmollevej.photopack.resources.check_swipe
import io.github.vandmollevej.photopack.resources.menu_face_training
import io.github.vandmollevej.photopack.resources.people_none_identified
import io.github.vandmollevej.photopack.resources.people_not_set_up
import io.github.vandmollevej.photopack.resources.people_unnamed
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.who_linked
import io.github.vandmollevej.photopack.resources.who_name
import io.github.vandmollevej.photopack.resources.who_shuffle
import io.github.vandmollevej.photopack.resources.who_title
import io.github.vandmollevej.photopack.resources.who_unknown
import io.github.vandmollevej.photopack.resources.who_unlink
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource

/** The three ways to recognise faces: who is this, many faces of a person at once, and face by face with a swipe. */
internal enum class FaceWay(val title: StringResource) {
    Training(Res.string.menu_face_training),
    Check(Res.string.check_faces),
    Swipe(Res.string.check_swipe),
    ;

    val icon: ImageVector
        get() = when (this) {
            Training -> Symbols.Face
            Check -> Symbols.Group
            Swipe -> PeopleSymbols.Swipe
        }
}

/** Face training from People and from the page of a person: at the top right, to the left of the button for the view. */
@Composable
internal fun FaceTrainingButton(onClick: () -> Unit) {
    CircleButton(
        Symbols.Person,
        stringResource(Res.string.menu_face_training),
        onClick = onClick,
        mark = Symbols.FaceFinderMark,
        gap = Symbols.FaceFinderGap,
    )
}

/** At the top of each of the three pages: the icons of the two others (the owner, 2026-12-30). */
@Composable
internal fun OtherWays(now: FaceWay, onSwitch: (FaceWay) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FaceWay.entries.filter { it != now }.forEach { way ->
            CircleButton(way.icon, stringResource(way.title), { onSwitch(way) })
        }
    }
}

/**
 * The three pages that recognise faces, from one to another by the icons at the top. Two of them ask about one person: the
 * one that is [opened], or else the one that is chosen first, and that stays chosen from page to page.
 */
@Composable
internal fun FaceRecognitionScreen(services: AppServices, start: FaceWay, opened: Person? = null, onBack: () -> Unit) {
    var way by remember { mutableStateOf(start) }
    var chosen by remember { mutableStateOf(opened?.takeIf { it.name != null }) }
    if (way == FaceWay.Training) {
        FaceTrainingScreen(services, onSwitch = { way = it }, onBack = onBack)
        return
    }
    val scope = rememberCoroutineScope()
    val source = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(source) { FaceImageLoader<ImageBitmap>(source, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    val person = chosen
    if (person == null) {
        val controller = remember(source) { PeopleController(source, scope) }
        DisposableEffect(controller) {
            controller.start()
            onDispose { controller.stop() }
        }
        val state by controller.state.collectAsState()
        ScreenFrame(title = way.title, onBack = onBack, action = { OtherWays(way) { way = it } }) {
            PeopleContent(state, faces, onOpen = { chosen = it }, onRetry = controller::retry, onTrain = { way = FaceWay.Training })
        }
        return
    }
    val name = person.name ?: stringResource(Res.string.people_unnamed)
    // Back to where the person was chosen.
    val back = { if (person == opened) onBack() else chosen = null }
    if (way == FaceWay.Swipe) {
        SwipeCheck(source, faces, person, name, scope, onSwitch = { way = it }, onBack = back)
    } else {
        GridCheck(source, faces, person, name, scope, onSwitch = { way = it }, onBack = back)
    }
}

private enum class WhoShows { All, Unknown, Linked }

/**
 * "Who is it?" (the owner, 2027-01-02): every person as a circle and nothing else. The buttons at the top keep those that are
 * linked to nobody and have no name, show those that look like the same one chained together, and mix the circles.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhoScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val source = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(source) { FaceImageLoader<ImageBitmap>(source, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    var data by remember { mutableStateOf<WhoIsIt?>(null) }
    var failed by remember { mutableStateOf<PeopleResult<Any?>?>(null) }
    var shows by remember { mutableStateOf(WhoShows.All) }
    var order by remember { mutableStateOf(emptyList<String>()) }
    var open by remember { mutableStateOf<Person?>(null) }
    var naming by remember { mutableStateOf<List<String>?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        when (val result = services.api.whoIsIt()) {
            is PeopleResult.Ok -> data = result.value
            is PeopleResult.NotSetUp -> failed = result
            is PeopleResult.Failed -> failed = result
        }
    }
    // What a button asked for is done, and the page is read again.
    fun change(ask: suspend () -> PeopleResult<Unit>) {
        scope.launch {
            failed = null
            val result = ask()
            if (result !is PeopleResult.Ok) failed = result
            naming = null
            reload++
        }
    }

    val person = open
    if (person != null) {
        PersonPage(services, source, faces, person, onBack = {
            open = null
            reload++
        })
        return
    }
    fun pick(wanted: WhoShows) {
        shows = if (shows == wanted) WhoShows.All else wanted
        naming = null
    }
    ScreenFrame(
        title = if (shows == WhoShows.Unknown) Res.string.who_unknown else Res.string.who_title,
        onBack = onBack,
        titleBelow = true,
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleButton(PeopleSymbols.PersonOff, stringResource(Res.string.who_unknown), { pick(WhoShows.Unknown) }, selected = shows == WhoShows.Unknown)
                CircleButton(
                    Symbols.Person,
                    stringResource(Res.string.who_linked),
                    { pick(WhoShows.Linked) },
                    selected = shows == WhoShows.Linked,
                    mark = Symbols.LinkMark,
                    gap = Symbols.LinkGap,
                )
                CircleButton(PeopleSymbols.Shuffle, stringResource(Res.string.who_shuffle), { order = data?.people.orEmpty().map { it.id }.shuffled() })
            }
        },
    ) {
        val shown = data
        val problem = failed
        Column(Modifier.fillMaxSize()) {
            if (problem != null) {
                val words = (problem as? PeopleResult.Failed)?.let { it.message ?: stringResource(it.problem.sentence()) }
                    ?: stringResource(Res.string.people_not_set_up)
                Text(words, color = PhotoPackColors.Brown, modifier = Modifier.padding(EdgePadding))
            }
            if (shown == null) {
                if (problem == null) SkeletonGrid(3, round = true, name = false, gap = 12.dp, padding = PaddingValues(EdgePadding))
                return@Column
            }
            val place = order.withIndex().associate { it.value to it.index }
            val people = shown.people.sortedBy { place[it.id] ?: order.size }
            val linked = shown.links.flatten().toSet()
            val byId = shown.people.associateBy { it.id }
            val sets = shown.links.map { set -> set.mapNotNull(byId::get) }.filter { it.size > 1 }
                .sortedBy { set -> set.minOf { place[it.id] ?: order.size } }
            val circles = if (shows == WhoShows.Unknown) people.filter { it.name == null && it.id !in linked } else people
            if (if (shows == WhoShows.Linked) sets.isEmpty() else circles.isEmpty()) {
                Text(
                    stringResource(Res.string.people_none_identified),
                    color = PhotoPackColors.Brown,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(EdgePadding),
                )
            } else if (shows == WhoShows.Linked) {
                LazyColumn(contentPadding = PaddingValues(EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(sets, key = { it.first().id }) { set ->
                        val ids = set.map { it.id }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(
                                Modifier.border(1.dp, PhotoPackColors.Edge, RoundedCornerShape(24.dp)).padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                set.forEachIndexed { index, one ->
                                    if (index > 0) {
                                        Icon(PeopleSymbols.Link, null, tint = PhotoPackColors.Brown, modifier = Modifier.size(24.dp).align(Alignment.CenterVertically))
                                    }
                                    Box(Modifier.size(88.dp)) {
                                        // A tap on a face asks for the name of the whole set.
                                        FaceCircle(one.coverFaceId, faces, Modifier.fillMaxWidth().clickable(role = Role.Button) { naming = ids })
                                        val unlink = stringResource(Res.string.who_unlink)
                                        FaceCross(
                                            Modifier.align(Alignment.TopEnd)
                                                .semantics { contentDescription = unlink }
                                                .clickable(role = Role.Button) { change { services.api.unlinkPerson(one.id, ids - one.id) } },
                                        )
                                    }
                                }
                            }
                            if (naming == ids) {
                                GroupNameField(Res.string.who_name, set.firstNotNullOfOrNull { it.name }.orEmpty()) { name ->
                                    change { services.api.nameLinked(ids, name) }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(EdgePadding),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(circles, key = { it.id }) { one ->
                        val label = one.name ?: stringResource(Res.string.people_unnamed)
                        FaceCircle(
                            one.coverFaceId,
                            faces,
                            Modifier.fillMaxWidth().semantics { contentDescription = label }.clickable(role = Role.Button) { open = one },
                        )
                    }
                }
            }
        }
    }
}
