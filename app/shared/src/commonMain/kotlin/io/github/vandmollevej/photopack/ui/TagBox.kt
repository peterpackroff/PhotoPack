package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.tags
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/** The tags to give the marked photos: the ones that are used already to pick from, and a field for new ones. */
@Composable
internal fun TagBox(api: PhotoPackApi, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var known by remember { mutableStateOf<List<TagCount>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var typed by remember { mutableStateOf("") }
    LaunchedEffect(api) {
        val tags = api.tags()
        if (tags is ApiResult.Ok) known = tags.value
    }
    BoxOverlay(onDismiss) {
        Text(stringResource(Res.string.search_group_tags), color = PhotoPackColors.Brown)
        known.forEach { tag ->
            Choice(tag.name, tag.name in chosen) { chosen = if (tag.name in chosen) chosen - tag.name else chosen + tag.name }
        }
        ShareField(typed, { typed = it }, Res.string.tag_new)
        PillButton(
            Res.string.tag_save,
            {
                // Several new tags are written with commas between them.
                val all = (chosen + typed.split(',').map { it.trim() }.filter { it.isNotEmpty() }).toList()
                if (all.isNotEmpty()) onSave(all)
            },
            Modifier.fillMaxWidth(),
        )
    }
}
