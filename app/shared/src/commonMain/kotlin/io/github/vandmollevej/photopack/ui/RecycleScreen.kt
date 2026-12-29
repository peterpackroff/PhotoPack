package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.Recycled
import io.github.vandmollevej.photopack.net.recycled
import io.github.vandmollevej.photopack.net.recycledThumbnail
import io.github.vandmollevej.photopack.net.restore
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.empty_screen
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.menu_recycle_bin
import io.github.vandmollevej.photopack.resources.problem_unexpected
import io.github.vandmollevej.photopack.resources.recycle_not_restored
import io.github.vandmollevej.photopack.resources.recycle_restore
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * The recycle bin: a box with the X at its top left, the photos that the user has deleted, and at the bottom of the
 * screen the bar where Restore stands while photos are marked. A tap marks a photo.
 */
@Composable
internal fun RecycleScreen(services: AppServices, onBack: () -> Unit) {
    var deleted by remember { mutableStateOf<List<Recycled>?>(null) }
    var marked by remember { mutableStateOf(emptySet<Recycled>()) }
    val drag = remember { DragMarking<Recycled>() }
    val grid = rememberLazyGridState()
    var failure by remember { mutableStateOf<ApiResult.Failed?>(null) }
    // Null: nothing to say. Zero or less: the server could not be asked.
    var notRestored by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reading) {
        when (val result = services.api.recycled()) {
            is ApiResult.Ok -> {
                deleted = result.value
                failure = null
            }
            is ApiResult.Failed -> failure = result
        }
    }
    SystemBack(onBack)
    Column(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(EdgePadding)
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, BoxShape)
                .padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleButton(PeopleSymbols.Close, stringResource(Res.string.menu_close), onBack)
                Text(stringResource(Res.string.menu_recycle_bin), color = PhotoPackColors.Brown)
            }
            val message = failure?.let { stringResource(it.problem.sentence()) }
                ?: notRestored?.let {
                    if (it > 0) stringResource(Res.string.recycle_not_restored, it) else stringResource(Res.string.problem_unexpected)
                }
            message?.let { Text(it, color = PhotoPackColors.Brown) }
            val list = deleted
            when {
                list == null -> if (failure == null) ShowLoading()
                list.isEmpty() -> Text(stringResource(Res.string.empty_screen), color = PhotoPackColors.Brown)
                else -> LazyVerticalGrid(
                    GridCells.Fixed(3),
                    Modifier.weight(1f).fillMaxWidth()
                        .dragMarking(drag, list, marked, selecting = true, grid, bottomPadding = 0.dp) { marked = it },
                    state = grid,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(list, key = { it.folderId + "/" + it.path }) { item ->
                        RecycledCell(services, item, item in marked, Modifier.dragMarkingCell(drag, item)) {
                            marked = if (item in marked) marked - item else marked + item
                        }
                    }
                }
            }
        }
        // The bottom of the screen is for buttons.
        Column(Modifier.fillMaxWidth().background(PhotoPackColors.Cream)) {
            HorizontalDivider(color = PhotoPackColors.Edge)
            Box(
                Modifier.fillMaxWidth().safeDrawingPadding().height(96.dp).padding(horizontal = BottomPadding),
                contentAlignment = Alignment.Center,
            ) {
                if (marked.isNotEmpty()) {
                    PillButton(
                        Res.string.recycle_restore,
                        onClick = {
                            busy = true
                            scope.launch {
                                val failed = services.api.restore(marked.toList())
                                notRestored = if (failed == 0) null else failed ?: 0
                                marked = emptySet()
                                busy = false
                                reading++
                                services.library.reload()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecycledCell(services: AppServices, item: Recycled, marked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(initialValue = null, item) {
        value = services.api.recycledThumbnail(item)?.let { withContext(Dispatchers.Default) { runCatching { decodeImage(it) }.getOrNull() } }
    }
    Box(
        modifier
            .aspectRatio(1f)
            .background(PhotoPackColors.Edge)
            .then(if (marked) Modifier.border(3.dp, PhotoPackColors.RoyalBlue) else Modifier)
            .clickable(onClick = onClick),
    ) {
        image?.let { Image(bitmap = it, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (marked) {
            Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(24.dp).background(PhotoPackColors.RoyalBlue, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(16.dp))
            }
        }
    }
}
