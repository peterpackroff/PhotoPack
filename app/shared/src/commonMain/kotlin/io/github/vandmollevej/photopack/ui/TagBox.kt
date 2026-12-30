package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.sort_date
import io.github.vandmollevej.photopack.resources.geotags_sort_name
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.TagChange
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.addTags
import io.github.vandmollevej.photopack.net.photoDetails
import io.github.vandmollevej.photopack.net.removeTags
import io.github.vandmollevej.photopack.net.setTagIcon
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.stringResource

private val TagSize = NameHeight
private val TagGap = 12.dp
private val TagPadding = 12.dp

/** How the tags are sorted once a sorting is chosen. */
private enum class TagSort { Name, Created }

private enum class TagStep { Choose, New, Icon }

/**
 * The tags of the photos: the tags there are , under the categories and the search, packed until a sorting is chosen; a tap gives
 * the tag to the photos or takes it away, and holding a finger on an icon says its name. What the photos have stands over
 * the box while it is open. [scope] is the app's, so that a file that is being written is not given up with the box.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagBox(
    api: PhotoPackApi,
    photoIds: List<String>,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onChanged: (ApiResult<TagChange>) -> Unit,
) {
    var known by remember { mutableStateOf<List<TagCount>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var search by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf<TagSort?>(null) }
    var ascending by remember { mutableStateOf(true) }
    var sorting by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf(TagStep.Choose) }
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf<String?>(null) }
    // One write of the files at a time.
    val writing = remember { Mutex() }
    var version by remember { mutableStateOf(0) }
    LaunchedEffect(api, version) {
        val tags = api.tags()
        if (tags is ApiResult.Ok) known = tags.value
    }
    LaunchedEffect(photoIds) {
        val one = photoIds.singleOrNull() ?: return@LaunchedEffect
        val details = api.photoDetails(one)
        if (details is ApiResult.Ok) chosen = details.value.tags.toSet()
    }
    fun has(tag: String) = chosen.any { it.equals(tag, ignoreCase = true) }
    fun give(tag: String, tagIcon: String? = null) {
        chosen = chosen + tag
        scope.launch {
            writing.withLock {
                if (tagIcon != null) api.setTagIcon(tag, tagIcon)
                onChanged(api.addTags(photoIds, listOf(tag)))
                version++
            }
        }
    }
    fun take(tag: String) {
        chosen = chosen.filterNot { it.equals(tag, ignoreCase = true) }.toSet()
        scope.launch {
            writing.withLock {
                onChanged(api.removeTags(photoIds, listOf(tag)))
                version++
            }
        }
    }
    val symbols = rememberIconSet()
    val icons = known.associate { it.name.lowercase() to it.icon }

    when (step) {
        TagStep.Choose -> BoxOverlay(
            onDismiss,
            tall = true,
            scrolls = false,
            corner = {
                FlowRow(
                    Modifier.padding(horizontal = EdgePadding, vertical = EdgePadding / 2),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chosen.forEach { tag ->
                        val symbol = icons[tag.lowercase()]?.let { symbols?.icon(it) }
                        val remove = stringResource(Res.string.tags_remove, tag)
                        Row(
                            Modifier.clip(CircleShape).clickable(role = Role.Button) { take(tag) }.semantics { contentDescription = remove },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconRing(if (symbol != null) Modifier.size(NameHeight) else Modifier.height(NameHeight)) {
                                if (symbol != null) {
                                    Icon(symbol, contentDescription = null, tint = PhotoPackColors.Brown)
                                } else {
                                    Text(tag, color = PhotoPackColors.Brown, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp))
                                }
                            }
                            Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown)
                        }
                    }
                }
            },
            bar = { PillButton(Res.string.tags_create, { step = TagStep.New; name = ""; icon = null }) },
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TagGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { SearchField(search, { search = it }, Res.string.tags_search) }
                SortButton(sorting) { sorting = !sorting }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(TagGap)) {
                    CategoryRow(category) { category = it }
                    val found = known.filter { it.name.contains(search.trim(), ignoreCase = true) && (category.isEmpty() || it.category == category) }
                    val shown = when (sort) {
                        TagSort.Name -> found.sortedBy { it.name.lowercase() }
                        TagSort.Created -> found.sortedBy { it.created }
                        null -> found
                    }.let { if (sort != null && !ascending) it.asReversed() else it }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val cell: @Composable (TagCount) -> Unit = { tag ->
                            TagCell(tag.name, has(tag.name), tag.icon?.let { symbols?.icon(it) }) { if (has(tag.name)) take(tag.name) else give(tag.name) }
                        }
                        val scrolling = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        if (sort == null) {
                            // As many as possible in one look: the widest first, each on the first line with room for it.
                            val measurer = rememberTextMeasurer()
                            val style = MaterialTheme.typography.labelMedium
                            val density = LocalDensity.current
                            val lines = packed(shown, maxWidth, TagGap) { tag ->
                                if (tag.icon != null) {
                                    TagSize
                                } else {
                                    with(density) { measurer.measure(tag.name, style, maxLines = 1).size.width.toDp() } + TagPadding * 2
                                }
                            }
                            Column(scrolling, verticalArrangement = Arrangement.spacedBy(TagGap)) {
                                lines.forEach { line -> Row(horizontalArrangement = Arrangement.spacedBy(TagGap)) { line.forEach { cell(it) } } }
                            }
                        } else {
                            FlowRow(
                                scrolling,
                                horizontalArrangement = Arrangement.spacedBy(TagGap),
                                verticalArrangement = Arrangement.spacedBy(TagGap),
                            ) { shown.forEach { cell(it) } }
                        }
                    }
                }
                if (sorting) {
                    Column(
                        Modifier.align(Alignment.TopEnd).width(240.dp).clip(BoxShape)
                            .background(PhotoPackColors.Cream)
                            .border(1.dp, PhotoPackColors.Edge, BoxShape)
                            .pointerInput(Unit) { detectTapGestures { } }
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(TagGap),
                    ) {
                        listOf(TagSort.Name to Res.string.geotags_sort_name, TagSort.Created to Res.string.sort_date).forEach { (by, label) ->
                            val on = sort == by
                            // Names start at A, dates with the newest.
                            val up = if (on) ascending else by == TagSort.Name
                            Row(
                                Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape)
                                    .border(1.dp, if (on) PhotoPackColors.RoyalBlue else Color.Transparent, CircleShape)
                                    .clickable(role = Role.Button) {
                                        ascending = if (on) !ascending else by == TagSort.Name
                                        sort = by
                                        sorting = false
                                    }
                                    .padding(horizontal = TextInset),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(label), color = PhotoPackColors.Brown, maxLines = 1)
                                Icon(
                                    if (up) SearchSymbols.North else SearchSymbols.South,
                                    contentDescription = null,
                                    tint = PhotoPackColors.Brown,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        TagStep.New -> BoxOverlay(
            { step = TagStep.Choose },
            bar = {
                PillButton(Res.string.tag_save, {
                    val tag = name.trim()
                    if (tag.isNotEmpty()) {
                        give(tag, icon)
                        step = TagStep.Choose
                    }
                })
            },
        ) {
            Text(stringResource(Res.string.tag_new), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = TextInset).fillMaxWidth())
            PillField(name, { name = it.take(64) }, stringResource(Res.string.tag_new))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon?.let { symbols?.icon(it) }?.let { Icon(it, contentDescription = null, tint = PhotoPackColors.Brown) }
                Text(
                    stringResource(Res.string.tags_add_icon),
                    color = PhotoPackColors.RoyalBlue,
                    modifier = Modifier.clickable(role = Role.Button) { step = TagStep.Icon }.padding(vertical = 12.dp),
                )
            }
        }
        TagStep.Icon -> IconPicker(
            symbols,
            current = icon.orEmpty(),
            onDone = {
                icon = it
                step = TagStep.New
            },
            onClose = { step = TagStep.New },
        )
    }
}

/** The tags in lines of at most [room]: the widest first, each on the first line with room for it. */
private fun packed(tags: List<TagCount>, room: Dp, gap: Dp, width: (TagCount) -> Dp): List<List<TagCount>> {
    val lines = mutableListOf<MutableList<TagCount>>()
    val used = mutableListOf<Dp>()
    tags.map { it to width(it) }.sortedByDescending { it.second.value }.forEach { (tag, wide) ->
        val at = used.indexOfFirst { it + gap + wide <= room }
        if (at < 0) {
            lines.add(mutableListOf(tag))
            used.add(wide)
        } else {
            lines[at].add(tag)
            used[at] = used[at] + gap + wide
        }
    }
    return lines
}

/** A tag: its icon in a ring, blue when the photos have it. A tap chooses; holding a finger on it says its name. */
@Composable
private fun TagCell(name: String, chosen: Boolean, icon: ImageVector?, onTap: () -> Unit) {
    var held by remember(name) { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    Box(contentAlignment = Alignment.TopCenter) {
        IconRing(
            Modifier
                // Without an icon it is a pill with the name, as wide as the name.
                .then(if (icon == null) Modifier.height(TagSize) else Modifier.size(TagSize))
                .pointerInput(name) {
                    detectTapGestures(
                        onPress = {
                            tryAwaitRelease()
                            held = false
                        },
                        onLongPress = { held = true },
                        onTap = { tap() },
                    )
                }
                .semantics {
                    contentDescription = name
                    role = Role.Button
                    selected = chosen
                    onClick {
                        tap()
                        true
                    }
                },
            chosen,
        ) {
            val ink = if (chosen) PhotoPackColors.Cream else PhotoPackColors.Brown
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = ink)
            } else {
                Text(
                    name,
                    color = ink,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = TagPadding),
                )
            }
        }
        if (held) {
            val shape = RoundedCornerShape(12.dp)
            Text(
                name,
                color = PhotoPackColors.Brown,
                maxLines = 1,
                modifier = Modifier
                    .offset(y = (-36).dp)
                    .wrapContentSize(unbounded = true)
                    .background(PhotoPackColors.Cream, shape)
                    .border(1.dp, PhotoPackColors.Edge, shape)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

/** A circle with the edge ring, as the round buttons are; blue when chosen. */
@Composable
internal fun IconRing(modifier: Modifier, chosen: Boolean = false, content: @Composable () -> Unit) {
    Box(
        modifier
            .background(if (chosen) PhotoPackColors.RoyalBlue else PhotoPackColors.Cream, CircleShape)
            .border(1.dp, PhotoPackColors.Edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}

