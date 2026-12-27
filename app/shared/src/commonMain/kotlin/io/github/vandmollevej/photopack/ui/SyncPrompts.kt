package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.conflict_for_all
import io.github.vandmollevej.photopack.resources.conflict_keep_both
import io.github.vandmollevej.photopack.resources.conflict_no_place
import io.github.vandmollevej.photopack.resources.conflict_on_phone
import io.github.vandmollevej.photopack.resources.conflict_on_server
import io.github.vandmollevej.photopack.resources.conflict_replace
import io.github.vandmollevej.photopack.resources.conflict_skip
import io.github.vandmollevej.photopack.resources.conflict_title
import io.github.vandmollevej.photopack.resources.deleted_delete
import io.github.vandmollevej.photopack.resources.deleted_keep
import io.github.vandmollevej.photopack.resources.deleted_title
import io.github.vandmollevej.photopack.sync.Conflict
import io.github.vandmollevej.photopack.sync.ConflictChoice
import io.github.vandmollevej.photopack.sync.rfc3339
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for these questions. Each is a full screen made of what the app has.

/** The questions of the sync that wait for the user: a name that is taken, and photos deleted on the phone. */
@Composable
internal fun SyncPrompts(services: AppServices) {
    val state by services.sync.engine.state.collectAsState()
    val conflict = state.conflicts.firstOrNull()
    if (conflict != null) {
        ConflictScreen(services, conflict)
    } else if (state.deleted.isNotEmpty()) {
        DeletedScreen(services, state.deleted)
    }
}

@Composable
private fun PromptFrame(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(EdgePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun ConflictScreen(services: AppServices, conflict: Conflict) {
    val engine = services.sync.engine
    val scope = rememberCoroutineScope()
    var forAll by remember { mutableStateOf(false) }
    val local by produceState<ImageBitmap?>(null, conflict.asset.id) {
        value = services.sync.library.thumbnail(conflict.asset.id)?.let { runCatching { decodeImage(it) }.getOrNull() }
    }
    val server = conflict.server
    val position by produceState("", conflict.asset.id) {
        value = services.sync.library.location(conflict.asset.id)?.let { "${it.first}, ${it.second}" }.orEmpty()
    }
    val remote by produceState<ImageBitmap?>(null, server.photo?.id) {
        value = server.photo?.let { services.thumbnails.load(it.id, ThumbSize.Medium, ThumbFit.Original) }
    }
    fun answer(choice: ConflictChoice) {
        scope.launch { engine.choose(conflict, choice, forAll) }
    }
    PromptFrame {
        Text(stringResource(Res.string.conflict_title), color = PhotoPackColors.Brown)
        Text(conflict.name, color = PhotoPackColors.Brown)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val stamp = conflict.asset.stamp
            Side(
                stringResource(Res.string.conflict_on_phone),
                local,
                date = stamp.take(10) + " " + stamp.drop(11).take(5).replace('.', ':'),
                place = server.phonePlace.ifEmpty { position },
            )
            Side(
                stringResource(Res.string.conflict_on_server),
                remote,
                date = server.photo?.let { rfc3339(it.takenAtEpochMillis).take(16).replace('T', ' ') }.orEmpty(),
                place = server.serverPlace,
            )
        }
        CheckRow(Res.string.conflict_for_all, forAll) { forAll = it }
        PillButton(Res.string.conflict_keep_both, { answer(ConflictChoice.KeepBoth) }, Modifier.fillMaxWidth())
        QuietPill(Res.string.conflict_replace, { answer(ConflictChoice.Replace) }, Modifier.fillMaxWidth())
        QuietPill(Res.string.conflict_skip, { answer(ConflictChoice.Skip) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RowScope.Side(title: String, image: ImageBitmap?, date: String, place: String) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = PhotoPackColors.Brown)
        Box(Modifier.fillMaxWidth().aspectRatio(1f).border(1.dp, PhotoPackColors.Edge)) {
            image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
        Text(date, color = PhotoPackColors.Brown)
        Text(place.ifEmpty { stringResource(Res.string.conflict_no_place) }, color = PhotoPackColors.Brown)
    }
}

@Composable
private fun DeletedScreen(services: AppServices, ids: List<String>) {
    val scope = rememberCoroutineScope()
    fun answer(alsoOnServer: Boolean) {
        scope.launch { services.sync.engine.answerDeleted(ids, alsoOnServer) }
    }
    PromptFrame {
        Text(stringResource(Res.string.deleted_title, ids.size), color = PhotoPackColors.Brown)
        ids.take(12).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { id ->
                    val photoId = services.sync.photoIdOf(id)
                    val image by produceState<ImageBitmap?>(null, photoId) {
                        value = photoId?.let { services.thumbnails.load(it, ThumbSize.Medium, ThumbFit.Square) }
                    }
                    Box(Modifier.weight(1f).aspectRatio(1f).border(1.dp, PhotoPackColors.Edge)) {
                        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
        QuietPill(Res.string.deleted_delete, { answer(true) }, Modifier.fillMaxWidth())
        PillButton(Res.string.deleted_keep, { answer(false) }, Modifier.fillMaxWidth())
    }
}
