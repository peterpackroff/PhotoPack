package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.setup_done
import io.github.vandmollevej.photopack.resources.setup_later
import io.github.vandmollevej.photopack.resources.setup_next
import io.github.vandmollevej.photopack.resources.setup_title
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for the setup. It is a full screen with one question at a time, made of what the app
// has (see docs/DESIGN.md). "Set up later" is plain text at the bottom left, as the owner chose.

private enum class Step { Folder, Upload, Screenshots, Network, Name, Live, Remove }

/** The setup at the first login (requirement R69): every answer is kept at once, so that it goes on where it was left. */
@Composable
internal fun SetupScreen(services: AppServices) {
    val sync = services.sync
    val settings by sync.settings.collectAsState()
    val library by services.library.state.collectAsState()
    val photos = rememberPhotoAccess(sync.library)
    val steps = Step.entries.filter { it != Step.Live || sync.library.hasLivePhotos }
    val at = settings.setupStep.coerceIn(0, steps.lastIndex)

    // The folder called photo to begin with (requirement R62), else the first one the user may upload to.
    val writable = library.folders.filter { it.rights.upload }
    LaunchedEffect(writable, settings.folderId) {
        if (settings.folderId.isEmpty() && writable.isNotEmpty()) {
            val folder = writable.firstOrNull { it.name.equals("photo", ignoreCase = true) } ?: writable.first()
            sync.choose(settings.copy(folderId = folder.id))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .imePadding()
            .padding(EdgePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(Res.string.setup_title), color = PhotoPackColors.Brown)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            key(at) {
                when (steps[at]) {
                    Step.Folder -> FolderChoice(library.folders, settings, sync::choose)
                    Step.Upload -> UploadChoice(photos.access, photos.ask, settings, sync::choose)
                    Step.Screenshots -> ScreenshotChoice(settings, sync::choose)
                    Step.Network -> NetworkChoice(settings, sync::choose)
                    Step.Name -> NameChoice(settings, sync::choose)
                    Step.Live -> LiveChoice(settings, sync::choose)
                    Step.Remove -> RemoveChoice(sync.library, settings, sync::choose)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.setup_later),
                color = PhotoPackColors.Brown,
                modifier = Modifier.clickable { sync.choose(settings.copy(setupSeen = true)) }.padding(vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            val last = at == steps.lastIndex
            PillButton(
                if (last) Res.string.setup_done else Res.string.setup_next,
                onClick = { sync.choose(if (last) settings.copy(setupSeen = true) else settings.copy(setupStep = at + 1)) },
                modifier = Modifier.width(96.dp),
            )
        }
    }
}
