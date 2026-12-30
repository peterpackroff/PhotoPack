package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.PeopleController
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.check_faces
import io.github.vandmollevej.photopack.resources.check_swipe
import io.github.vandmollevej.photopack.resources.menu_face_training
import io.github.vandmollevej.photopack.resources.people_unnamed
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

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
