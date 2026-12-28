package io.github.vandmollevej.photopack.ui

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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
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

private val TagSize = 56.dp
private val TagGap = 12.dp
private const val TagsInRow = 4

private enum class TagStep { Choose, New, Icon }

/**
 * The tags of the photos: the icons of the tags there are, the most used first, as many as fit on one screen; a tap gives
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
    val icons = known.associate { it.name.lowercase() to it.icon }

    when (step) {
        TagStep.Choose -> BoxOverlay(
            onDismiss,
            tall = true,
            corner = {
                FlowRow(
                    Modifier.padding(horizontal = EdgePadding, vertical = EdgePadding / 2),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chosen.forEach { tag ->
                        val symbol = tagIcon(icons[tag.lowercase()]) ?: return@forEach
                        val remove = stringResource(Res.string.tags_remove, tag)
                        Row(
                            Modifier.clip(CircleShape).clickable(role = Role.Button) { take(tag) }.semantics { contentDescription = remove },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconRing(Modifier.size(TopButtonSize)) { Icon(symbol, contentDescription = null, tint = PhotoPackColors.Brown) }
                            Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown)
                        }
                    }
                }
            },
            bar = { PillButton(Res.string.tags_create, { step = TagStep.New; name = ""; icon = null }) },
        ) {
            PillField(search, { search = it }, stringResource(Res.string.tags_search))
            val shown = known.filter { it.name.contains(search.trim(), ignoreCase = true) && tagIcon(it.icon) != null }.sortedByDescending { it.count }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Room over the first row for the name of a tag that is held.
                val top = 36.dp
                val rows = ((maxHeight - top + TagGap) / (TagSize + TagGap)).toInt().coerceAtLeast(1)
                Column(Modifier.padding(top = top), verticalArrangement = Arrangement.spacedBy(TagGap)) {
                    shown.take(rows * TagsInRow).chunked(TagsInRow).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { tag ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    TagCell(tag.name, has(tag.name), tag.icon) { if (has(tag.name)) take(tag.name) else give(tag.name) }
                                }
                            }
                            repeat(TagsInRow - row.size) { Box(Modifier.weight(1f)) }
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
            Text(stringResource(Res.string.tag_new), color = PhotoPackColors.Brown, modifier = Modifier.fillMaxWidth())
            PillField(name, { name = it.take(64) }, stringResource(Res.string.tag_new))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tagIcon(icon)?.let { Icon(it, contentDescription = null, tint = PhotoPackColors.Brown) }
                Text(
                    stringResource(Res.string.tags_add_icon),
                    color = PhotoPackColors.RoyalBlue,
                    modifier = Modifier.clickable(role = Role.Button) { step = TagStep.Icon }.padding(vertical = 12.dp),
                )
            }
        }
        TagStep.Icon -> IconBox(icon, onDismiss = { step = TagStep.New }) {
            icon = it
            step = TagStep.New
        }
    }
}

/** A tag: its icon in a ring, blue when the photos have it. A tap chooses; holding a finger on it says its name. */
@Composable
private fun TagCell(name: String, chosen: Boolean, icon: String?, onTap: () -> Unit) {
    var held by remember(name) { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    Box(contentAlignment = Alignment.TopCenter) {
        IconRing(
            Modifier
                .size(TagSize)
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
            tagIcon(icon)?.let { Icon(it, contentDescription = null, tint = if (chosen) PhotoPackColors.Cream else PhotoPackColors.Brown) }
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

private val IconMax = 64.dp
private val IconGap = 8.dp

/**
 * The icon of a new tag: every icon on one screen, made as small as it takes, with a search and a filter by category
 * (the owner, 2026-12-28: nothing is cut off and nothing scrolls).
 */
@Composable
private fun IconBox(current: String?, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var filtering by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(current) }
    val ok: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? =
        picked?.let { name -> { PillButton(Res.string.ok, { onChoose(name) }) } }
    BoxOverlay(onDismiss, large = true, title = stringResource(Res.string.tags_icon), bar = ok) {
        val inCategory = category?.let { wanted -> TagIconCategories.first { it.first == wanted }.second }
        val typed = search.trim().replace(' ', '_')
        val names = TagIconNames.filter { (inCategory == null || it in inCategory) && it.contains(typed, ignoreCase = true) }
        val filter = stringResource(Res.string.search_filter)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(
                Modifier.fillMaxSize().then(if (filtering) Modifier.blur(BackgroundBlur) else Modifier),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PillField(
                    search,
                    { search = it },
                    stringResource(Res.string.tags_icon_search),
                    trailing = {
                        Box(
                            Modifier.size(PillHeight).clip(CircleShape)
                                .clickable(role = Role.Button) { filtering = true }
                                .semantics { contentDescription = filter },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                SearchSymbols.FilterList,
                                contentDescription = null,
                                tint = if (category != null) PhotoPackColors.RoyalBlue else PhotoPackColors.Brown,
                            )
                        }
                    },
                )
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    // The largest size at which all of them fit.
                    var size = IconMax
                    var columns: Int
                    while (true) {
                        columns = ((maxWidth + IconGap) / (size + IconGap)).toInt().coerceAtLeast(1)
                        val rows = (names.size + columns - 1) / columns
                        if ((size + IconGap) * rows - IconGap <= maxHeight || size <= 16.dp) break
                        size -= 1.dp
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IconGap)) {
                        names.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(IconGap)) {
                                row.forEach { name ->
                                    val on = name == picked
                                    Box(
                                        Modifier.size(size)
                                            .clickable(role = Role.Button) { picked = if (on) null else name }
                                            .semantics {
                                                contentDescription = name.replace('_', ' ')
                                                selected = on
                                            },
                                    ) {
                                        IconRing(Modifier.fillMaxSize()) {
                                            tagIcon(name)?.let {
                                                Icon(it, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(size * 0.5f))
                                            }
                                        }
                                        if (on) {
                                            val badge = min(24.dp, size / 2)
                                            Box(
                                                Modifier.size(badge).background(PhotoPackColors.RoyalBlue, CircleShape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(Symbols.Check, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(badge * 0.75f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (filtering) {
                Column(
                    Modifier.fillMaxSize()
                        .background(PhotoPackColors.Cream, BoxShape)
                        .border(1.dp, PhotoPackColors.Edge, BoxShape)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    fun choose(next: String?) {
                        category = next
                        filtering = false
                    }
                    CategoryRow(stringResource(Res.string.tags_icon_all), category == null, null, Modifier.weight(1f)) { choose(null) }
                    BoxDivider()
                    TagIconCategories.forEach { (name, members) ->
                        CategoryRow(name, category == name, members.firstOrNull(), Modifier.weight(1f)) { choose(name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(title: String, chosen: Boolean, icon: String?, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = chosen },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TickMark(chosen)
        tagIcon(icon)?.let { Icon(it, contentDescription = null, tint = PhotoPackColors.Brown) }
        Text(title, color = PhotoPackColors.Brown)
    }
}
