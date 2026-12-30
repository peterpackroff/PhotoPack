package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.LaunchedEffect
import io.github.vandmollevej.photopack.people.GroupsController
import io.github.vandmollevej.photopack.resources.people_group_name
import io.github.vandmollevej.photopack.resources.people_group_new
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.PeopleController
import io.github.vandmollevej.photopack.people.PeoplePhase
import io.github.vandmollevej.photopack.people.PeopleState
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu_face_training
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.people_none_identified
import io.github.vandmollevej.photopack.resources.people_not_set_up
import io.github.vandmollevej.photopack.resources.people_off
import io.github.vandmollevej.photopack.resources.people_progress
import io.github.vandmollevej.photopack.resources.people_unnamed
import io.github.vandmollevej.photopack.resources.people_working
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import io.github.vandmollevej.photopack.resources.people_suggestions

/**
 * People (requirement R47), opened from the burger menu: the people of the photos as round pictures of their faces with
 * their names (only those who have one: the trained ones), and the face finder at the top right that asks who the faces are that nobody has named
 * ([FaceTrainingScreen]). A tap on a person opens the photos that the person is in. What is shown rests only on the folders
 * that the user may read in DSM: the server sees to that. [services] holds the server, the library and the thumbnails.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val source = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(source) { FaceImageLoader<ImageBitmap>(source, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    val controller = remember(source) { PeopleController(source, scope) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }
    val state by controller.state.collectAsState()
    var open by remember { mutableStateOf<Person?>(null) }
    var training by remember { mutableStateOf(false) }
    val groups = remember(source) { GroupsController(source, scope) }
    LaunchedEffect(groups) { groups.load() }
    val groupState by groups.state.collectAsState()
    var openGroup by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    val group = groupState.groups.firstOrNull { it.id == openGroup }

    val person = open
    when {
        training -> FaceTrainingScreen(services, onBack = {
            training = false
            controller.retry() // what was answered has changed the people
            groups.load()
        })
        person != null -> PersonPage(services, source, faces, person, onBack = {
            open = null
            controller.retry() // a face may have been taken out, or the person renamed
            groups.load()
        })
        group != null -> GroupPage(group, state.people, faces, groups, onOpen = { open = it }, onBack = { openGroup = null })
        else -> ScreenFrame(
            title = Res.string.menu_people,
            onBack = onBack,
            // There at once: until the server has answered it is taken that there are faces to ask about.
            action = if (state.status?.let { it.faces > 0 } ?: (state.phase == PeoplePhase.Loading)) {
                {
                    CircleButton(
                        Symbols.Person,
                        stringResource(Res.string.menu_face_training),
                        onClick = { training = true },
                        mark = Symbols.FaceFinderMark,
                        gap = Symbols.FaceFinderGap,
                    )
                }
            } else {
                null
            },
        ) {
            PeopleContent(
                state = state,
                faces = faces,
                onOpen = { open = it },
                onRetry = controller::retry,
                onTrain = { training = true },
                choices = { PeopleChoices(services) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        groupState.groups.forEach { QuietTextPill(it.name, { openGroup = it.id }) }
                        QuietPill(Res.string.people_group_new, { naming = !naming })
                    }
                    if (naming) {
                        GroupNameField(Res.string.people_group_name) { name ->
                            naming = false
                            groups.create(name) { openGroup = it }
                        }
                    }
                    groupState.problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                }
            }
        }
    }
}

@Composable
private fun Message(text: StringResource, modifier: Modifier = Modifier) {
    Text(stringResource(text), color = PhotoPackColors.Brown, textAlign = TextAlign.Center, modifier = modifier)
}

@Composable
private fun PeopleContent(
    state: PeopleState,
    faces: FaceImageLoader<ImageBitmap>,
    onOpen: (Person) -> Unit,
    onRetry: () -> Unit,
    onTrain: () -> Unit,
    choices: @Composable () -> Unit,
    groupsHeader: @Composable () -> Unit,
) {
    val centred = Modifier.fillMaxSize().padding(EdgePadding)
    when {
        state.phase == PeoplePhase.Loading && state.people.isEmpty() ->
            SkeletonGrid(3, round = true, name = true, gap = 12.dp, padding = PaddingValues(EdgePadding))
        state.phase == PeoplePhase.NotSetUp -> Column(centred, Arrangement.Center, Alignment.CenterHorizontally) { Message(Res.string.people_not_set_up) }
        state.phase == PeoplePhase.Off -> Column(centred, Arrangement.Center, Alignment.CenterHorizontally) { Message(Res.string.people_off) }
        state.phase == PeoplePhase.Failed && state.people.isEmpty() ->
            Column(centred, Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                RetryWhenBack(state.problem, onRetry)
                Text(stringResource((state.problem ?: Problem.Unexpected).sentence()), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
                PillButton(Res.string.library_retry, onRetry, Modifier.widthIn(max = 420.dp).fillMaxWidth())
            }
        state.phase == PeoplePhase.Ready && state.people.isEmpty() -> Column(centred) {
            Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                val status = state.status
                if (status != null && status.state == "working") {
                    Message(Res.string.people_working)
                    Text(stringResource(Res.string.people_progress, status.photosDone, status.photosTotal), color = PhotoPackColors.Brown)
                }
                Message(Res.string.people_none_identified)
                PillButton(Res.string.menu_face_training, onTrain)
            }
            choices()
        }
        else -> PeopleGrid(state, faces, onOpen, onRetry, choices, groupsHeader)
    }
}

/** Which people are suggested: last on the page of the people (the owner, 2026-12-30). */
@Composable
private fun PeopleChoices(services: AppServices) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    SectionHeading(Res.string.people_suggestions)
    MinPhotos(services)
    // The square stands where the words do, as on the pages of Settings.
    CompositionLocalProvider(LocalTickInset provides TextInset) { FrontOnly(services) }
}

@Composable
private fun PeopleGrid(
    state: PeopleState,
    faces: FaceImageLoader<ImageBitmap>,
    onOpen: (Person) -> Unit,
    onRetry: () -> Unit,
    choices: @Composable () -> Unit,
    groupsHeader: @Composable () -> Unit,
) {
    val status = state.status
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(EdgePadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.phase == PeoplePhase.Failed) {
                    RetryWhenBack(state.problem, onRetry)
                    Text(stringResource((state.problem ?: Problem.Unexpected).sentence()), color = PhotoPackColors.Brown, modifier = TextSides)
                    PillButton(Res.string.library_retry, onRetry, Modifier.fillMaxWidth())
                }
                if (status != null && status.state == "working") {
                    Text(stringResource(Res.string.people_working), color = PhotoPackColors.Brown, modifier = TextSides)
                    Text(stringResource(Res.string.people_progress, status.photosDone, status.photosTotal), color = PhotoPackColors.Brown, modifier = TextSides)
                }
                if (state.phase == PeoplePhase.Ready) groupsHeader()
            }
        }
        items(state.people, key = { it.id }) { person ->
            Column(
                Modifier.clickable(role = Role.Button) { onOpen(person) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FaceCircle(person.coverFaceId, faces, Modifier.fillMaxWidth())
                Text(
                    person.name ?: stringResource(Res.string.people_unnamed),
                    color = PhotoPackColors.Brown,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
        // More people are on the way: their fields stand after those that have come.
        if (state.phase == PeoplePhase.Loading) items(3) { SkeletonCell(round = true, name = true) }
        if (state.phase == PeoplePhase.Ready) item(span = { GridItemSpan(maxLineSpan) }) { choices() }
    }
}
