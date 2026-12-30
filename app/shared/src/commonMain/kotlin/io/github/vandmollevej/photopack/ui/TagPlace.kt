package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.Address
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.TagCount
import io.github.vandmollevej.photopack.net.TagPlace
import io.github.vandmollevej.photopack.net.changeAllTags
import io.github.vandmollevej.photopack.net.newTag
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.places_name
import io.github.vandmollevej.photopack.resources.places_new
import io.github.vandmollevej.photopack.resources.places_save
import io.github.vandmollevej.photopack.resources.tag_admin_delete_question
import io.github.vandmollevej.photopack.resources.tag_admin_yes
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The category Places, by the name of its icon, as the server keeps it. */
internal const val PlaceCategory = "location_on"

/** The place whose box is open: [tag], or a new one that may have been given a [name] already. */
internal class PlaceTag(val tag: TagCount?, val name: String = tag?.name.orEmpty())

/** The light brown button that makes a tag. */
@Composable
internal fun MakeButton(label: StringResource, onClick: () -> Unit) {
    Box(
        Modifier.padding(top = 12.dp).fillMaxWidth().height(PillHeight).clip(CircleShape).background(PhotoPackColors.Edge)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = PhotoPackColors.Brown)
    }
}

/**
 * The box of a tag that is a place: its name, and its own location as a circle on the street map. The location is only sent
 * when it has been chosen, so that a place that has none does not get where the map happens to be.
 */
@Composable
internal fun PlaceTagBox(services: AppServices, open: PlaceTag, onDone: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val tag = open.tag
    val draft = remember(open) {
        PlaceDraft().apply {
            name = open.name
            tag?.place?.let {
                query = it.address
                address = it.address
                view = viewOfCircle(it.position, it.radius)
            }
        }
    }
    var addresses by remember { mutableStateOf<List<Address>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<StringResource?>(null) }
    var saving by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    if (tag?.place == null) {
        LaunchedEffect(open) {
            val points = (services.api.mapPoints() as? ApiResult.Ok)?.value?.first
            if (!draft.chosen) draft.startAt(points)
        }
    }
    fun send(act: suspend () -> String?) {
        if (saving) return
        saving = true
        scope.launch {
            problem = act()
            saving = false
            if (problem == null) onDone()
        }
    }
    val ready = draft.name.isNotBlank() && (tag != null || draft.chosen) && !saving
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().veiled(asking)) {
            BigBox(
                title = tag?.name ?: stringResource(Res.string.places_new),
                onClose = onClose,
                action = {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (tag != null && (tag.count > 0 || tag.made)) {
                                Text(
                                    stringResource(Res.string.action_delete),
                                    color = PhotoPackColors.Brown,
                                    textDecoration = TextDecoration.Underline,
                                    modifier = Modifier.clickable(role = Role.Button) { asking = true }.padding(horizontal = TextInset, vertical = 10.dp),
                                )
                            }
                        }
                        ActionPill(
                            stringResource(Res.string.places_save),
                            onClick = {
                                val place = if (draft.chosen) TagPlace(draft.view.center, draft.radius, draft.address.orEmpty()) else null
                                val name = draft.name.trim()
                                send {
                                    if (tag == null) {
                                        services.api.newTag(name, PlaceCategory, place)
                                    } else {
                                        services.api.changeAllTags(listOf(tag.name), name, PlaceCategory, place)
                                    }
                                }
                            },
                            enabled = ready,
                            saving = saving,
                            kind = "place",
                        )
                    }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    SubmitField(
                        draft.name,
                        stringResource(Res.string.places_name),
                        { draft.name = it.take(64) },
                        Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = 12.dp),
                    )
                    val words = Modifier.padding(horizontal = EdgePadding + TextInset)
                    problem?.let { Text(it, color = PhotoPackColors.Brown, modifier = words) }
                    failed?.let { Text(stringResource(it), color = PhotoPackColors.Brown, modifier = words) }
                    PlaceMap(
                        draft,
                        addresses,
                        services.api::tile,
                        onSearch = { text ->
                            scope.launch {
                                when (val result = services.api.addresses(text.trim())) {
                                    is ApiResult.Ok -> {
                                        addresses = result.value
                                        failed = null
                                    }
                                    is ApiResult.Failed -> failed = result.problem.sentence()
                                }
                            }
                        },
                        onClearSearch = { addresses = emptyList() },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
        if (asking && tag != null) {
            BoxOverlay(
                { asking = false },
                bar = {
                    PillButton(Res.string.tag_admin_yes, {
                        asking = false
                        send { services.api.changeAllTags(listOf(tag.name), "") }
                    })
                },
            ) {
                Text(stringResource(Res.string.tag_admin_delete_question, tag.name), color = PhotoPackColors.Brown, modifier = TextSides)
            }
        }
    }
}

/**
 * The box of a new tag, in the middle of the screen: its name, and the four categories when none was chosen on the page. A
 * place goes on to its map ([onPlace]).
 */
@Composable
internal fun NewTagBox(services: AppServices, category: String, title: StringResource, onPlace: (String) -> Unit, onDone: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(category) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val close = stringResource(Res.string.menu_close)
    SystemBack(onClose)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = close }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClose),
        )
        Column(
            Modifier.align(Alignment.Center)
                .safeDrawingPadding()
                .imePadding()
                .padding(EdgePadding)
                .fillMaxWidth()
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, BoxShape)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { CircleButton(PeopleSymbols.Close, close, onClose) }
            PillField(name, { name = it.take(64) }, stringResource(title))
            problem?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
            if (category.isEmpty()) {
                Box(Modifier.padding(vertical = 12.dp)) { CategoryRow(chosen) { if (it == PlaceCategory) onPlace(name.trim()) else chosen = it } }
            }
            PillButton(
                Res.string.places_save,
                onClick = {
                    if (name.isNotBlank() && !saving) {
                        saving = true
                        scope.launch {
                            problem = services.api.newTag(name.trim(), chosen)
                            saving = false
                            if (problem == null) onDone()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                saving = saving,
            )
        }
    }
}
