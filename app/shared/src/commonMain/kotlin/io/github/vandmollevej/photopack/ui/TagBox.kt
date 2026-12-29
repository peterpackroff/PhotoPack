package io.github.vandmollevej.photopack.ui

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
    val symbols = rememberIconSet()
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
            SearchField(search, { search = it }, Res.string.tags_search)
            val shown = known.filter { it.name.contains(search.trim(), ignoreCase = true) }.sortedByDescending { it.count }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Room over the first row for the name of a tag that is held.
                val top = 36.dp
                val rows = ((maxHeight - top + TagGap) / (TagSize + TagGap)).toInt().coerceAtLeast(1)
                Column(Modifier.padding(top = top), verticalArrangement = Arrangement.spacedBy(TagGap)) {
                    shown.take(rows * TagsInRow).chunked(TagsInRow).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { tag ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    TagCell(tag.name, has(tag.name), tag.icon?.let { symbols?.icon(it) }) { if (has(tag.name)) take(tag.name) else give(tag.name) }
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

/** A tag: its icon in a ring, blue when the photos have it. A tap chooses; holding a finger on it says its name. */
@Composable
private fun TagCell(name: String, chosen: Boolean, icon: ImageVector?, onTap: () -> Unit) {
    var held by remember(name) { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    Box(contentAlignment = Alignment.TopCenter) {
        IconRing(
            Modifier
                // Without an icon it is a pill with the name, as wide as its column.
                .then(if (icon == null) Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(TagSize) else Modifier.size(TagSize))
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
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp),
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

