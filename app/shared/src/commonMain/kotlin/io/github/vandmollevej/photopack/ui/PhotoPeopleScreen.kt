package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.PhotoTag
import io.github.vandmollevej.photopack.net.PictureBox
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.addPhotoPerson
import io.github.vandmollevej.photopack.net.people
import io.github.vandmollevej.photopack.net.photoPeople
import io.github.vandmollevej.photopack.net.unassignFace
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.back
import io.github.vandmollevej.photopack.resources.people_on_photo_add
import io.github.vandmollevej.photopack.resources.people_on_photo_failed
import io.github.vandmollevej.photopack.resources.people_on_photo_hint
import io.github.vandmollevej.photopack.resources.people_on_photo_name
import io.github.vandmollevej.photopack.resources.people_on_photo_remove
import io.github.vandmollevej.photopack.resources.viewer_add_person
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.min

/** The smallest mark that counts, as a share of the picture: less than this is a tap that slipped. */
private const val SmallestMark = 0.03f

/**
 * Who is in one photo. A tap on a face, or a mark dragged on the picture, says where the next person goes; with neither
 * the person is put on the photo as a whole.
 */
@Composable
internal fun PhotoPeopleScreen(photo: Photo, services: AppServices, faces: FaceImageLoader<ImageBitmap>, onBack: () -> Unit) {
    SystemBack(onBack)
    val scope = rememberCoroutineScope()
    var tags by remember { mutableStateOf<List<PhotoTag>>(emptyList()) }
    var known by remember { mutableStateOf<List<Person>>(emptyList()) }
    var face by remember { mutableStateOf<String?>(null) }
    var mark by remember { mutableStateOf<PictureBox?>(null) }
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    val image by produceState<ImageBitmap?>(initialValue = null, photo.id, photo.turn) {
        value = services.thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn)
    }

    suspend fun say(result: PeopleResult<*>) {
        message = when (result) {
            is PeopleResult.Ok -> null
            is PeopleResult.Failed -> result.message ?: getString(result.problem.sentence())
            PeopleResult.NotSetUp -> getString(Res.string.people_on_photo_failed)
        }
    }
    LaunchedEffect(version) {
        val result = services.api.photoPeople(photo.id)
        if (result is PeopleResult.Ok) tags = result.value else say(result)
        (services.api.people(null) as? PeopleResult.Ok)?.let { page -> known = page.value.people.filter { it.name != null } }
    }

    fun add(who: String) {
        if (busy || who.isBlank()) return
        busy = true
        scope.launch {
            val result = services.api.addPhotoPerson(photo.id, who.trim(), face, mark)
            say(result)
            if (result is PeopleResult.Ok) {
                name = ""
                face = null
                mark = null
                version++
            }
            busy = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = EdgePadding, vertical = EdgePadding / 2)) {
            CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onBack, Modifier.align(Alignment.CenterStart))
            Text(stringResource(Res.string.viewer_add_person), color = PhotoPackColors.Brown, modifier = Modifier.align(Alignment.Center))
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            image?.let { bitmap ->
                Box(Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height)) {
                    Image(bitmap, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(tags) {
                                detectTapGestures { at ->
                                    val x = at.x / size.width
                                    val y = at.y / size.height
                                    val hit = tags.firstOrNull {
                                        !it.box.isWhole && x >= it.box.x && x <= it.box.x + it.box.w && y >= it.box.y && y <= it.box.y + it.box.h
                                    }
                                    face = hit?.faceId
                                    mark = null
                                }
                            }
                            .pointerInput(Unit) {
                                var from = Offset.Zero
                                var to = Offset.Zero
                                detectDragGestures(
                                    onDragStart = {
                                        from = it
                                        to = it
                                        face = null
                                        mark = null
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        to = change.position
                                        val x0 = (min(from.x, to.x) / size.width).coerceIn(0f, 1f)
                                        val y0 = (min(from.y, to.y) / size.height).coerceIn(0f, 1f)
                                        val w = (abs(to.x - from.x) / size.width).coerceAtMost(1f - x0)
                                        val h = (abs(to.y - from.y) / size.height).coerceAtMost(1f - y0)
                                        mark = if (w >= SmallestMark && h >= SmallestMark) PictureBox(x0, y0, w, h) else null
                                    },
                                )
                            },
                    ) {
                        fun frame(box: PictureBox, chosen: Boolean) = drawRect(
                            color = if (chosen) PhotoPackColors.RoyalBlue else PhotoPackColors.Cream,
                            topLeft = Offset(box.x * size.width, box.y * size.height),
                            size = Size(box.w * size.width, box.h * size.height),
                            style = Stroke((if (chosen) 4.dp else 2.dp).toPx()),
                        )
                        tags.filter { !it.box.isWhole }.forEach { frame(it.box, it.faceId == face) }
                        mark?.let { frame(it, true) }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = EdgePadding), verticalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
            Text(message ?: stringResource(Res.string.people_on_photo_hint), color = PhotoPackColors.Brown)
            // Those who are on the photo already; a tap takes one off again.
            val named = tags.filter { it.name != null }
            if (named.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                    items(named, key = { it.faceId }) { tag ->
                        TextPill(
                            stringResource(Res.string.people_on_photo_remove, tag.name.orEmpty()),
                            onClick = {
                                scope.launch {
                                    say(services.api.unassignFace(tag.faceId))
                                    version++
                                }
                            },
                            modifier = Modifier.width(PersonPillWidth),
                        )
                    }
                }
            }
            if (known.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                    items(known, key = { it.id }) { person ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4)) {
                            FaceCircle(person.coverFaceId, faces, Modifier.size(PillHeight))
                            QuietTextPill(person.name.orEmpty(), { add(person.name.orEmpty()) }, Modifier.width(PersonPillWidth), enabled = !busy)
                        }
                    }
                }
            }
            Row(
                Modifier.padding(bottom = EdgePadding / 2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2),
            ) {
                NameField(name, { name = it }, Res.string.people_on_photo_name, !busy, { add(name) }, Modifier.weight(1f))
                TextPill(stringResource(Res.string.people_on_photo_add), { add(name) }, Modifier.width(PersonPillWidth), enabled = !busy)
            }
        }
    }
}

private val PersonPillWidth = 120.dp
