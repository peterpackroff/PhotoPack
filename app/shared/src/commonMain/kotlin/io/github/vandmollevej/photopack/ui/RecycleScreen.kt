package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import io.github.vandmollevej.photopack.resources.photo_not_shown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import io.github.vandmollevej.photopack.resources.sort_name
import io.github.vandmollevej.photopack.resources.sort_deleted
import io.github.vandmollevej.photopack.resources.geotags_sort_date
import io.github.vandmollevej.photopack.resources.view_list
import io.github.vandmollevej.photopack.resources.view_grid
import io.github.vandmollevej.photopack.resources.recycle_empty
import io.github.vandmollevej.photopack.resources.recycle_delete_selected
import io.github.vandmollevej.photopack.resources.recycle_warning
import io.github.vandmollevej.photopack.resources.recycle_warning_all
import io.github.vandmollevej.photopack.resources.recycle_warning_selected
import io.github.vandmollevej.photopack.resources.recycle_not_deleted
import io.github.vandmollevej.photopack.resources.recycle_deleted_on
import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.net.purge
import io.github.vandmollevej.photopack.net.emptyRecycleBin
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.Recycled
import io.github.vandmollevej.photopack.net.recycled
import io.github.vandmollevej.photopack.net.recycledThumbnail
import io.github.vandmollevej.photopack.net.recycleUsed
import io.github.vandmollevej.photopack.net.restore
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.empty_screen
import io.github.vandmollevej.photopack.resources.menu_recycle_bin
import io.github.vandmollevej.photopack.resources.problem_unexpected
import io.github.vandmollevej.photopack.resources.recycle_not_restored
import io.github.vandmollevej.photopack.resources.recycle_restore
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The recycle bin: the large box with the photos that the user has deleted; Restore stands at its bottom right while
 * photos are marked. A tap shows a photo large; a held finger marks it, and while photos are marked a tap marks.
 */
@Composable
internal fun RecycleScreen(services: AppServices, onBack: () -> Unit) {
    var deleted by remember { mutableStateOf<List<Recycled>?>(null) }
    var marked by remember { mutableStateOf(emptySet<Recycled>()) }
    var large by remember { mutableStateOf<Recycled?>(null) }
    val drag = remember { DragMarking<Recycled>() }
    var failure by remember { mutableStateOf<ApiResult.Failed?>(null) }
    // Null: nothing to say. Zero or less: the server could not be asked.
    var notRestored by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    var asList by remember { mutableStateOf(services.store.read(VIEW_KEY) != "grid") }
    var order by remember { mutableStateOf(RecycleOrder.of(services.store.read(RECYCLE_SORT_KEY))) }
    // A new order starts at the top.
    val grid = remember(order) { LazyGridState() }
    var sortOpen by remember { mutableStateOf(false) }
    var sortAt by remember { mutableStateOf(Rect.Zero) }
    // Set while the warning is shown: whether only the marked ones are to go, or everything.
    var purging by remember { mutableStateOf<Boolean?>(null) }
    var notDeleted by remember { mutableStateOf<Int?>(null) }
    var held by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(reading) {
        held = services.api.recycleUsed()
        when (val result = services.api.recycled()) {
            is ApiResult.Ok -> {
                deleted = result.value
                failure = null
            }
            is ApiResult.Failed -> failure = result
        }
    }
    Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().veiled(sortOpen || purging != null || large != null)) {
    BigBox(
        stringResource(Res.string.menu_recycle_bin),
        onBack,
        header = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // The button shows the view that it changes to.
                CircleButton(
                    if (asList) SearchSymbols.GridView else SearchSymbols.ListBulleted,
                    stringResource(if (asList) Res.string.view_grid else Res.string.view_list),
                    {
                        asList = !asList
                        services.store.write(VIEW_KEY, if (asList) "list" else "grid")
                    },
                )
                SortButton(sortOpen) {
                    sortAt = it
                    sortOpen = true
                }
            }
        },
        action = {
            if (marked.isNotEmpty()) {
                ActionPill(
                    stringResource(Res.string.recycle_restore),
                    onClick = {
                        busy = true
                        scope.launch {
                            val failed = services.api.restore(marked.toList())
                            notRestored = if (failed == 0) null else failed ?: 0
                            notDeleted = null
                            marked = emptySet()
                            busy = false
                            reading++
                            services.library.reload()
                        }
                    },
                    enabled = !busy,
                )
            }
        },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconWordPill(SearchSymbols.Delete, Res.string.recycle_empty, { if (!busy) purging = false }, wide = true)
            held?.let { UsedNow(it) }
            val message = failure?.let { stringResource(it.problem.sentence()) }
                ?: notRestored?.let {
                    if (it > 0) stringResource(Res.string.recycle_not_restored, it) else stringResource(Res.string.problem_unexpected)
                }
                ?: notDeleted?.let {
                    if (it > 0) stringResource(Res.string.recycle_not_deleted, it) else stringResource(Res.string.problem_unexpected)
                }
            message?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
            val list = remember(deleted, order) { deleted?.let(order::sorted) }
            when {
                list == null -> if (failure == null) SkeletonGrid(if (asList) 1 else 3, Modifier.weight(1f))
                list.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(Res.string.empty_screen), color = PhotoPackColors.Brown)
                }
                else -> {
                    LazyVerticalGrid(
                        GridCells.Fixed(if (asList) 1 else 3),
                        Modifier.weight(1f).fillMaxWidth()
                            .dragMarking(drag, list, marked, selecting = marked.isNotEmpty(), grid, topCovered = 0.dp, bottomCovered = 0.dp) { marked = it },
                        state = grid,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(list, key = { it.folderId + "/" + it.path }) { item ->
                            val tap = { if (marked.isEmpty()) large = item else marked = if (item in marked) marked - item else marked + item }
                            val selecting = marked.isNotEmpty()
                            val cell = Modifier.dragMarkingCell(drag, item)
                            if (asList) {
                                Row(
                                    cell.fillMaxWidth().tapped(item, tap),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    RecycledCell(services, item, item in marked, selecting, Modifier.size(72.dp), tap)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(item.name, color = PhotoPackColors.Brown, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.takenAt.take(10), color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
                                        Text(stringResource(Res.string.recycle_deleted_on, item.deletedAt.take(10)), color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            } else {
                                RecycledCell(services, item, item in marked, selecting, cell, tap)
                            }
                        }
                    }
                    // Well below the pictures: it deletes for good.
                    if (marked.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.recycle_delete_selected),
                            color = PhotoPackColors.Brown,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth()
                                .clickable(enabled = !busy, role = Role.Button) { purging = true },
                        )
                    }
                }
            }
        }
    }
    }
    if (sortOpen) {
        SystemBack { sortOpen = false }
        ArrowSortBox(
            sortAt,
            listOf(
                stringResource(Res.string.geotags_sort_date),
                stringResource(Res.string.sort_name),
                stringResource(Res.string.sort_deleted),
            ),
            chosen = order.by.ordinal,
            ascending = order.ascending,
            onChoose = {
                order = order.chose(RecycleBy.entries[it])
                services.store.write(RECYCLE_SORT_KEY, order.stored)
                sortOpen = false
            },
            onDismiss = { sortOpen = false },
        )
    }
    large?.let { LargeRecycled(services, it) { large = null } }
    purging?.let { onlyMarked ->
        SystemBack { purging = null }
        PurgeBox(onlyMarked, onDismiss = { purging = null }) {
            val chosen = marked.toList()
            purging = null
            busy = true
            scope.launch {
                val failed = if (onlyMarked) services.api.purge(chosen) else services.api.emptyRecycleBin()
                notDeleted = if (failed == 0) null else failed ?: 0
                notRestored = null
                marked = emptySet()
                busy = false
                reading++
            }
        }
    }
    }
}

/** Asked before anything in the recycle bin is deleted for good: the marked ones, or everything. */
@Composable
internal fun PurgeBox(onlyMarked: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit) =
    ForeverBox(if (onlyMarked) Res.string.recycle_warning_selected else Res.string.recycle_warning_all, onDismiss, onDelete)

/** The warning before photos are deleted for good; [text] says which. */
@Composable
internal fun ForeverBox(text: StringResource, onDismiss: () -> Unit, onDelete: () -> Unit) {
    BoxOverlay(onDismiss, bar = { IconPill(SearchSymbols.Delete, Res.string.action_delete, onDelete) }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(Res.string.recycle_warning),
                color = PhotoPackColors.Brown,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = TextSides,
            )
            Text(
                stringResource(text),
                color = PhotoPackColors.Brown,
                modifier = TextSides,
            )
        }
    }
}

private const val VIEW_KEY = "recycle_view"
private const val RECYCLE_SORT_KEY = "recycle_sort"

private enum class RecycleBy { Taken, Name, Deleted }

private data class RecycleOrder(val by: RecycleBy, val ascending: Boolean) {
    /** A tap on the chosen order turns it round; another one starts with A–Z, or with the newest first. */
    fun chose(next: RecycleBy) = if (next == by) copy(ascending = !ascending) else RecycleOrder(next, next == RecycleBy.Name)

    fun sorted(list: List<Recycled>): List<Recycled> {
        val up = when (by) {
            RecycleBy.Taken -> list.sortedBy { it.takenAt }
            RecycleBy.Name -> list.sortedBy { it.name.lowercase() }
            RecycleBy.Deleted -> list.sortedBy { it.deletedAt }
        }
        return if (ascending) up else up.reversed()
    }

    val stored: String get() = by.name + if (ascending) " up" else ""

    companion object {
        fun of(stored: String?): RecycleOrder {
            val by = RecycleBy.entries.firstOrNull { it.name == stored?.substringBefore(' ') } ?: return RecycleOrder(RecycleBy.Deleted, false)
            return RecycleOrder(by, stored.orEmpty().endsWith(" up"))
        }
    }
}

@Composable
private fun RecycledCell(services: AppServices, item: Recycled, marked: Boolean, selecting: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val picture by rememberPicture(item) {
        services.api.recycledThumbnail(item)?.let { withContext(Dispatchers.Default) { runCatching { decodeImage(it) }.getOrNull() } }
    }
    Box(
        modifier
            .aspectRatio(1f)
            .background(PhotoPackColors.Edge)
            .loadingGradient(picture.loading)
            .then(if (marked) Modifier.border(3.dp, PhotoPackColors.RoyalBlue) else Modifier)
            .tapped(item, onTap),
    ) {
        picture.image?.let { Image(bitmap = it, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (selecting) MarkCircle(marked, Modifier.align(Alignment.TopStart).padding(8.dp))
    }
}

/** A tap that is not a held finger: holding is taken by dragMarking, which marks. */
private fun Modifier.tapped(key: Any, onTap: () -> Unit): Modifier = composed {
    val tap by rememberUpdatedState(onTap)
    pointerInput(key) { detectTapGestures(onTap = { tap() }, onLongPress = {}) }
}

/** A deleted photo, large. */
@Composable
private fun LargeRecycled(services: AppServices, item: Recycled, onClose: () -> Unit) {
    val picture by rememberPicture(item) {
        services.api.recycledThumbnail(item, large = true)?.let { withContext(Dispatchers.Default) { runCatching { decodeImage(it) }.getOrNull() } }
    }
    BigBox(item.name, onClose) {
        Box(Modifier.fillMaxSize().padding(EdgePadding).loadingGradient(picture.loading), contentAlignment = Alignment.Center) {
            val image = picture.image
            if (image != null) {
                Image(bitmap = image, contentDescription = item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else if (!picture.loading) {
                Text(stringResource(Res.string.photo_not_shown), color = PhotoPackColors.Brown)
            }
        }
    }
}
