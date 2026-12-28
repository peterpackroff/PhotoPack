package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.removeTag
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The tags to give the marked photos: the ones that are used already to pick from, and a field for new ones. With one
 * photo, the tags it has stand chosen with a cross that takes them off.
 */
@Composable
internal fun TagBox(
    api: PhotoPackApi,
    photo: Photo?,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
    onRemoved: () -> Unit,
    onNotRemoved: (Problem?) -> Unit,
) {
    var known by remember { mutableStateOf<List<String>>(emptyList()) }
    var has by remember { mutableStateOf(photo?.tags.orEmpty().toSet()) }
    var chosen by remember { mutableStateOf(has) }
    var typed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(api) {
        val tags = api.tags()
        if (tags is ApiResult.Ok) known = tags.value.map { it.name }
    }
    fun remove(tag: String) {
        val id = photo?.id ?: return
        scope.launch {
            when (val result = api.removeTag(id, tag)) {
                is ApiResult.Ok -> if (result.value) {
                    has = has - tag
                    chosen = chosen - tag
                    // A tag that no other photo has is gone.
                    val tags = api.tags()
                    if (tags is ApiResult.Ok) known = tags.value.map { it.name }
                    onRemoved()
                } else {
                    onNotRemoved(null)
                }
                is ApiResult.Failed -> onNotRemoved(result.problem)
            }
        }
    }
    BoxOverlay(onDismiss) {
        Box(Modifier.fillMaxWidth()) {
            CircleButton(PeopleSymbols.Close, stringResource(Res.string.menu_close), onDismiss)
            Text(stringResource(Res.string.tag_title), Modifier.align(Alignment.Center), color = PhotoPackColors.Brown)
        }
        ShareField(typed, { typed = it }, Res.string.tag_search)
        Choices {
            (known + chosen).distinct().filter { it.contains(typed.trim(), ignoreCase = true) }.forEach { tag ->
                TagChoice(tag, tag in chosen, onRemove = if (tag in has) ({ remove(tag) }) else null) {
                    chosen = if (tag in chosen) chosen - tag else chosen + tag
                }
            }
        }
        QuietPill(
            Res.string.tag_new,
            {
                // Several new tags are written with commas between them.
                val new = typed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (new.isNotEmpty()) {
                    chosen = chosen + new
                    typed = ""
                }
            },
            Modifier.fillMaxWidth(),
        )
        PillButton(
            Res.string.tag_save,
            {
                val new = (chosen - has).toList()
                if (new.isEmpty()) onDismiss() else onSave(new)
            },
            Modifier.fillMaxWidth(),
        )
        QuietPill(Res.string.action_cancel, onDismiss, Modifier.fillMaxWidth())
    }
}

/** A [Choice] of a tag, with a cross of its own when the photo has the tag. */
@Composable
private fun TagChoice(name: String, chosen: Boolean, onRemove: (() -> Unit)?, onClick: () -> Unit) {
    val look = if (chosen) {
        Modifier.background(PhotoPackColors.RoyalBlue)
    } else {
        Modifier.background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, CircleShape)
    }
    val text = if (chosen) PhotoPackColors.Cream else PhotoPackColors.Brown
    Row(
        Modifier.height(PillHeight).clip(CircleShape).then(look)
            .selectable(selected = chosen, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = EdgePadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, color = text)
        if (onRemove != null) {
            Icon(
                PeopleSymbols.Close,
                contentDescription = stringResource(Res.string.tag_remove),
                tint = text,
                modifier = Modifier.size(18.dp).clickable(role = Role.Button, onClick = onRemove),
            )
        }
    }
}
