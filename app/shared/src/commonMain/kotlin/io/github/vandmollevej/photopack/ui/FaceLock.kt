package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.face_every
import io.github.vandmollevej.photopack.resources.face_heading
import io.github.vandmollevej.photopack.resources.face_log_in
import io.github.vandmollevej.photopack.resources.face_once
import io.github.vandmollevej.photopack.resources.face_other
import io.github.vandmollevej.photopack.sync.SyncController
import io.github.vandmollevej.photopack.sync.SyncSettings
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/**
 * Face ID, or what the phone has in its place. [available] is false on a phone without a lock, [foreground] while the app
 * is on the screen, and [ask] tells whether the user was recognised.
 */
class FaceLock(val available: Boolean, val foreground: Boolean, val ask: (onResult: (Boolean) -> Unit) -> Unit)

/** [onLeave] is called when the app leaves the screen. */
@Composable
expect fun rememberFaceLock(onLeave: () -> Unit): FaceLock

/** Lays a lock over [content] until Face ID has recognised the user, when that is chosen for every time. */
@Composable
internal fun FaceGate(sync: SyncController, lock: MutableState<Boolean>, atLogin: MutableState<Boolean>, onOtherAccount: () -> Unit, content: @Composable () -> Unit) {
    val settings by sync.settings.collectAsState()
    var locked by lock
    val wanted by rememberUpdatedState(settings.setupSeen && settings.faceEvery)
    val face = rememberFaceLock(onLeave = { if (wanted) locked = true })
    val on = (wanted || atLogin.value) && face.available
    // Choosing it in Settings does not lock the app at once.
    LaunchedEffect(on) { if (!on) locked = false }
    Box(Modifier.fillMaxSize()) {
        content()
        if (on && locked) {
            LaunchedEffect(face.foreground) { if (face.foreground) face.ask { if (it) { locked = false; atLogin.value = false } } }
            Box(
                Modifier.fillMaxSize().background(PhotoPackColors.Cream).pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PhotoPackLogo(Modifier.align(Alignment.CenterHorizontally))
                    PillButton(Res.string.face_log_in, { face.ask { if (it) { locked = false; atLogin.value = false } } }, Modifier.fillMaxWidth())
                    QuietPill(Res.string.face_other, onOtherAccount, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Whether Face ID is asked for every time the app is opened. Nothing is shown on a phone that cannot. */
@Composable
internal fun FaceChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit, heading: Boolean = false) {
    if (!rememberFaceLock(onLeave = {}).available) return
    if (heading) SectionHeading(Res.string.face_heading)
    CheckRow(Res.string.face_every, settings.faceEvery) { choose(settings.copy(faceEvery = it)) }
    if (!settings.faceEvery) Text(stringResource(Res.string.face_once), color = PhotoPackColors.Brown, modifier = TextSides)
}
