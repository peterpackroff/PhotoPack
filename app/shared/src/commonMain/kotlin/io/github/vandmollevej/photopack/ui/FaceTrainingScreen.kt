package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.peopleNames
import io.github.vandmollevej.photopack.resources.viewer_add_person
import io.github.vandmollevej.photopack.domain.Photo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.net.NameSuggestion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.TrainingItem
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.TrainingController
import io.github.vandmollevej.photopack.people.TrainingPhase
import io.github.vandmollevej.photopack.people.TrainingState
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu_face_training
import io.github.vandmollevej.photopack.resources.people_loading
import io.github.vandmollevej.photopack.resources.people_none_yet
import io.github.vandmollevej.photopack.resources.people_not_set_up
import io.github.vandmollevej.photopack.resources.people_off
import io.github.vandmollevej.photopack.resources.people_photos_count
import io.github.vandmollevej.photopack.resources.training_done
import io.github.vandmollevej.photopack.resources.training_ignore_person
import io.github.vandmollevej.photopack.resources.training_name_hint
import io.github.vandmollevej.photopack.resources.training_not_a_face
import io.github.vandmollevej.photopack.resources.training_not_this
import io.github.vandmollevej.photopack.resources.training_save
import io.github.vandmollevej.photopack.resources.training_take_out
import io.github.vandmollevej.photopack.resources.training_skip
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/**
 * Face training (requirements R24 and R47), opened from the burger menu or from People: the faces that nobody has named are
 * shown one group at a time, the clearest face first, and the user says who it is: with one tap
 * on a name that the group looks like, or by typing a name. The answers are kept on the NAS and the program learns from
 * them, so it asks less and less. [services] holds the server, the library and the thumbnails.
 */
@Composable
fun FaceTrainingScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val source = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(source) { FaceImageLoader<ImageBitmap>(source, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    val controller = remember(source) { TrainingController(source, scope) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }
    val state by controller.state.collectAsState()

    // The photo of the face that is shown large, and that face, while the user points at the right face on the photo.
    var framing by remember { mutableStateOf<Pair<String, String?>?>(null) }

    ScreenFrame(title = Res.string.menu_face_training, onBack = onBack) {
        val item = state.item
        when {
            state.phase == TrainingPhase.Asking && item != null -> Question(state, item, services, faces, controller, onFrame = { photoId, face -> framing = photoId to face })
            else -> Column(
                Modifier.fillMaxSize().padding(EdgePadding),
                Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                when (state.phase) {
                    TrainingPhase.Loading -> SkeletonCell(round = true, name = true, modifier = Modifier.widthIn(max = 192.dp))
                    TrainingPhase.Asking -> Text(stringResource(Res.string.people_loading), color = PhotoPackColors.Brown)
                    TrainingPhase.Finished -> Text(stringResource(Res.string.training_done), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
                    TrainingPhase.Off -> Text(stringResource(Res.string.people_off), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
                    // Face recognition is getting ready on the NAS. That is nothing the user has to know about.
                    TrainingPhase.Preparing -> Text(stringResource(Res.string.people_none_yet), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
                    TrainingPhase.NotSetUp -> Text(stringResource(Res.string.people_not_set_up), color = PhotoPackColors.Brown, textAlign = TextAlign.Center)
                    TrainingPhase.Failed -> {
                        RetryWhenBack(state.problem, controller::retry)
                        Text(
                            stringResource((state.problem ?: Problem.Unexpected).sentence()),
                            color = PhotoPackColors.Brown,
                            textAlign = TextAlign.Center,
                        )
                        PillButton(Res.string.library_retry, controller::retry, Modifier.widthIn(max = 420.dp).fillMaxWidth())
                    }
                }
            }
        }
    }
    framing?.let { (photoId, shown) ->
        PhotoPeopleScreen(
            Photo(photoId, takenAtEpochMillis = 0),
            services,
            faces,
            onBack = { framing = null },
            onAdded = { tag ->
                framing = null
                controller.framed(tag.faceId, shown)
            },
        )
    }
}

/** The small faces of the group, and how far they reach up over the clearest face. */
private val SampleSize = 76.dp
private val SampleOverlap = 70.dp

/** One group of faces and the ways to answer. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Question(state: TrainingState, item: TrainingItem, services: AppServices, faces: FaceImageLoader<ImageBitmap>, controller: TrainingController, onFrame: (String, String?) -> Unit) {
    var typed by remember(item.personId) { mutableStateOf("") }
    val canAnswer = !state.busy
    // The names to choose from while typing.
    var known by remember { mutableStateOf(emptyList<Person>()) }
    LaunchedEffect(item.personId) {
        (services.api.peopleNames() as? PeopleResult.Ok)?.let { names -> known = names.value.filter { it.name != null } }
    }
    // The keyboard takes half the screen: the field and Save are scrolled up above it, the names over them.
    val answerInView = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(keyboard, typed) {
        if (keyboard > 0) answerInView.bringIntoView()
    }
    Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The face that is shown large: the one that was tapped among the small ones, else the leftmost.
        var tapped by remember(item.personId) { mutableStateOf<String?>(null) }
        val shown = tapped?.takeIf { it in item.faceIds } ?: item.faceIds.firstOrNull()
        val shownPhoto = item.photoIds.getOrNull(item.faceIds.indexOf(shown))?.ifEmpty { null }
            ?: item.photoId.takeIf { shown == item.faceIds.firstOrNull() }
        // The small faces lie in front of the lower part of the large face.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(-SampleOverlap),
        ) {
            // A tap shows the whole photo, to point at or draw around the right face when there are two on the picture.
            val frameLabel = stringResource(Res.string.viewer_add_person)
            Box(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(0.7f)
                    .semantics { contentDescription = frameLabel }
                    .clickable(enabled = canAnswer && shownPhoto != null, role = Role.Button) { shownPhoto?.let { onFrame(it, shown) } },
            ) {
                FaceCircle(shown, faces, Modifier.fillMaxWidth())
            }
            // The faces that get the name. A tap shows one large; its cross takes it away.
            if (item.faceIds.size > 1) {
                val takeOutLabel = stringResource(Res.string.training_take_out)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.faceIds.forEach { id ->
                        Box(Modifier.size(SampleSize).clickable(enabled = canAnswer, role = Role.Button) { tapped = id }) {
                            val edge = if (id == shown) PhotoPackColors.RoyalBlue else Color.White
                            FaceCircle(id, faces, Modifier.fillMaxSize().border(3.dp, edge, CircleShape))
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(PhotoPackColors.Cream)
                                    .border(1.dp, PhotoPackColors.Edge, CircleShape)
                                    .semantics { contentDescription = takeOutLabel }
                                    .clickable(enabled = canAnswer, role = Role.Button) { controller.takeOut(id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }
            }
        }
        Text(stringResource(Res.string.people_photos_count, item.photos), color = PhotoPackColors.Brown, modifier = TextSides)

        // The people that this group looks like: a tap on the name says yes, the cross says no.
        if (typed.isBlank() && item.suggestions.isNotEmpty()) {
            FlowRow(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item.suggestions.forEach { suggestion ->
                    SuggestionPill(suggestion, faces, canAnswer, { controller.accept(suggestion) }, { controller.refuse(suggestion) })
                }
            }
        }

        // While a name is typed, the known names that match it stand over the field instead.
        if (typed.isNotBlank()) KnownNames(known.filter { it.name.orEmpty().holdsTyped(typed) }, faces, canAnswer, controller::name)

        // The field and Save, which are kept above the keyboard.
        Column(
            Modifier.fillMaxWidth().bringIntoViewRequester(answerInView),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NameField(
                value = typed,
                onValueChange = { typed = it },
                label = Res.string.training_name_hint,
                enabled = canAnswer,
                onDone = { controller.name(typed) },
                modifier = Modifier.widthIn(max = 420.dp),
            )
            PillButton(
                Res.string.training_save,
                onClick = { controller.name(typed) },
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                enabled = canAnswer && typed.isNotBlank(),
                saving = state.busy && state.saving,
                kind = "face-name",
            )
        }
        Row(
            Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QuietPill(Res.string.training_skip, controller::skip, Modifier.weight(1f), enabled = canAnswer)
            QuietPill(Res.string.training_not_a_face, controller::notAPerson, Modifier.weight(1f), enabled = canAnswer)
        }
        state.message?.let { Text(it, color = PhotoPackColors.Brown, textAlign = TextAlign.Center) }
        state.problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, textAlign = TextAlign.Center) }
    }
    // Alone at the bottom, away from Skip: an underlined text, and a tap does it at once.
    // It never rides up with the keyboard, where it would be hit instead of Save: the keyboard takes its place.
    if (keyboard == 0) {
        Text(
            stringResource(Res.string.training_ignore_person),
            color = PhotoPackColors.Brown,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(EdgePadding)
                .clickable(enabled = canAnswer, role = Role.Button) { controller.ignorePerson() }
                .padding(vertical = 8.dp),
        )
    }
    }
}

/** The known names that match what is typed, one on each line with the person's face, as in Add person. */
@Composable
private fun KnownNames(matching: List<Person>, faces: FaceImageLoader<ImageBitmap>, enabled: Boolean, onPick: (String) -> Unit) {
    if (matching.isEmpty()) return
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
        matching.forEach { person ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                FaceCircle(person.coverFaceId, faces, Modifier.size(NameHeight))
                QuietTextPill(person.name.orEmpty(), { onPick(person.name.orEmpty()) }, Modifier.weight(1f), enabled = enabled, height = NameHeight)
            }
        }
    }
}

/** A name that the group looks like: the first name with the person's face standing out of the pill, and a cross that says no. */
@Composable
private fun SuggestionPill(
    suggestion: NameSuggestion,
    faces: FaceImageLoader<ImageBitmap>,
    enabled: Boolean,
    onAccept: () -> Unit,
    onRefuse: () -> Unit,
) {
    Row(
        Modifier
            .height(NameHeight)
            .background(PhotoPackColors.RoyalBlue, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onAccept)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Larger than the pill: more of it stands above than below.
        FaceCircle(
            suggestion.coverFaceId,
            faces,
            Modifier.requiredSize(50.dp).offset(y = (-3).dp).border(2.dp, Color.White, CircleShape),
        )
        Text(
            suggestion.name.trim().substringBefore(' '),
            color = PhotoPackColors.Cream,
            fontSize = 14.sp,
            maxLines = 1,
            modifier = Modifier.padding(start = 6.dp, end = 8.dp),
        )
        val refuse = stringResource(Res.string.training_not_this, suggestion.name)
        Box(
            Modifier
                .size(width = 32.dp, height = NameHeight)
                .clickable(enabled = enabled, role = Role.Button, onClick = onRefuse)
                .semantics { contentDescription = refuse },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(24.dp).border(1.dp, PhotoPackColors.Cream, CircleShape), contentAlignment = Alignment.Center) {
                Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(14.dp))
            }
        }
    }
}
