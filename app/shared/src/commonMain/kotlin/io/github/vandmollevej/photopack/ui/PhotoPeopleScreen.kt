package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.max
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.PhotoTag
import io.github.vandmollevej.photopack.net.PictureBox
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.addPhotoPerson
import io.github.vandmollevej.photopack.net.peopleNames
import io.github.vandmollevej.photopack.net.photoPeople
import io.github.vandmollevej.photopack.net.unassignFace
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.resources.Res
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoPeopleScreen(photo: Photo, services: AppServices, faces: FaceImageLoader<ImageBitmap>, onBack: () -> Unit, onAdded: ((PhotoTag) -> Unit)? = null) {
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
    val picture by rememberPicture(photo.id, photo.turn) { services.thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn) }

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
        (services.api.peopleNames() as? PeopleResult.Ok)?.let { names -> known = names.value.filter { it.name != null } }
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
                onAdded?.invoke(result.value)
            }
            busy = false
        }
    }

    // The window in its full height: the large picture, the names in a list that rolls, the name field at the bottom
    // (the owner chose this from the sketches, 2026-12-29).
    BoxOverlay(onBack, title = stringResource(Res.string.viewer_add_person), scrolls = false, tall = true) {
      BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val pictureHeight = minOf(PictureHeight, maxHeight * 0.6f)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(pictureHeight).clipToBounds(), contentAlignment = Alignment.Center) {
            if (picture.loading) {
                val shape = if (photo.width > 0 && photo.height > 0) Modifier.aspectRatio(photo.width.toFloat() / photo.height) else Modifier.fillMaxSize()
                Box(shape.loadingGradient(true))
            }
            picture.image?.let { bitmap ->
                // Two fingers pinch and move the picture, a double tap zooms in and out again; one finger still taps a face
                // or drags a frame, also while zoomed in.
                // The picture whole inside its place; it starts zoomed so far that it fills the place.
                val ratio = bitmap.width.toFloat() / bitmap.height
                val whole = if (ratio > maxWidth / maxHeight) DpSize(maxWidth, maxWidth / ratio) else DpSize(maxHeight * ratio, maxHeight)
                val fill = max(maxWidth / whole.width, maxHeight / whole.height).coerceIn(1f, MaxZoom)
                val wholePx = with(LocalDensity.current) { Size(whole.width.toPx(), whole.height.toPx()) }
                var zoom by remember(fill) { mutableStateOf(fill) }
                var shift by remember(fill) { mutableStateOf(Offset.Zero) }
                var sharp by remember { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(zoom > 1f) {
                    if (zoom > 1f && sharp == null) sharp = services.thumbnails.sharp(photo.id, photo.turn, photo.heic)
                }
                val faceTags by rememberUpdatedState(tags)
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(wholePx, fill) {
                            val middle = Offset(size.width / 2f, size.height / 2f)
                            // Where a touch is on the picture itself, in shares of it.
                            fun spot(at: Offset): Offset {
                                val local = (at - middle - shift) / zoom
                                return Offset((local.x / wholePx.width + 0.5f).coerceIn(0f, 1f), (local.y / wholePx.height + 0.5f).coerceIn(0f, 1f))
                            }
                            // A picture larger than its place always covers it.
                            fun show(to: Float, moved: Offset) {
                                zoom = to
                                val x = max(0f, (wholePx.width * to - size.width) / 2f)
                                val y = max(0f, (wholePx.height * to - size.height) / 2f)
                                shift = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
                            }
                            // Zooms so that what is under [at] stays there.
                            fun zoomAt(at: Offset, to: Float, pan: Offset) = show(to, at - middle - (at - middle - shift) * (to / zoom) + pan)
                            var lastTap = 0L
                            var lastAt = Offset.Zero
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val from = down.position
                                var two = false
                                var dragged = false
                                var time = down.uptimeMillis
                                while (true) {
                                    val event = awaitPointerEvent()
                                    time = event.changes.first().uptimeMillis
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size > 1) {
                                        two = true
                                        mark = null
                                        val at = event.calculateCentroid(useCurrent = false)
                                        if (at.isSpecified) zoomAt(at, (zoom * event.calculateZoom()).coerceIn(1f, MaxZoom), event.calculatePan())
                                        event.changes.forEach { it.consume() }
                                    } else if (!two) {
                                        val change = pressed.first()
                                        if (!dragged && (change.position - from).getDistance() > viewConfiguration.touchSlop) {
                                            dragged = true
                                            face = null
                                        }
                                        if (dragged) {
                                            change.consume()
                                            val a = spot(from)
                                            val b = spot(change.position)
                                            val x0 = min(a.x, b.x)
                                            val y0 = min(a.y, b.y)
                                            val w = abs(b.x - a.x)
                                            val h = abs(b.y - a.y)
                                            // The smallest mark is as small on the screen, however far the picture is zoomed in.
                                            mark = if (w * zoom >= SmallestMark && h * zoom >= SmallestMark) PictureBox(x0, y0, w, h) else null
                                        }
                                    }
                                }
                                if (two || dragged) return@awaitEachGesture
                                if (time - lastTap < viewConfiguration.doubleTapTimeoutMillis && (from - lastAt).getDistance() < viewConfiguration.touchSlop * 3) {
                                    lastTap = 0L
                                    if (zoom > 1f) show(1f, Offset.Zero) else zoomAt(from, (fill * DoubleTapZoom).coerceAtMost(MaxZoom), Offset.Zero)
                                } else {
                                    lastTap = time
                                    lastAt = from
                                    val at = spot(from)
                                    val hit = faceTags.firstOrNull {
                                        !it.box.isWhole && at.x >= it.box.x && at.x <= it.box.x + it.box.w && at.y >= it.box.y && at.y <= it.box.y + it.box.h
                                    }
                                    face = hit?.faceId
                                    mark = null
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                  Box(
                      Modifier.requiredSize(whole).graphicsLayer {
                          scaleX = zoom
                          scaleY = zoom
                          translationX = shift.x
                          translationY = shift.y
                      },
                  ) {
                    Image(sharp ?: bitmap, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                    Canvas(Modifier.fillMaxSize()) {
                        fun frame(box: PictureBox, chosen: Boolean) = drawRect(
                            color = if (chosen) PhotoPackColors.RoyalBlue else PhotoPackColors.Cream,
                            topLeft = Offset(box.x * size.width, box.y * size.height),
                            size = Size(box.w * size.width, box.h * size.height),
                            // The lines stay as thin when the picture is zoomed in.
                            style = Stroke((if (chosen) 4.dp else 2.dp).toPx() / zoom),
                        )
                        tags.filter { !it.box.isWhole }.forEach { frame(it.box, it.faceId == face) }
                        mark?.let { frame(it, true) }
                    }
                  }
                }
            }
        }
            message?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
            // Those who are on the photo already; a tap takes one off again.
            val named = tags.filter { it.name != null }
            if (named.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2),
                    verticalArrangement = Arrangement.spacedBy(EdgePadding / 2),
                ) {
                    named.forEach { tag ->
                        TextPill(
                            stringResource(Res.string.people_on_photo_remove, tag.name.orEmpty()),
                            onClick = {
                                scope.launch {
                                    say(services.api.unassignFace(tag.faceId))
                                    version++
                                }
                            },
                            modifier = Modifier.widthIn(min = PersonPillWidth),
                            height = NameHeight,
                        )
                    }
                }
            }
            // The suggestions are the names that hold what is typed.
            val matching = known.filter { it.name.orEmpty().holdsTyped(name) }
            // One name on each line; the list alone rolls.
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                items(matching, key = { it.id }) { person ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                        FaceCircle(person.coverFaceId, faces, Modifier.size(NameHeight))
                        QuietTextPill(person.name.orEmpty(), { add(person.name.orEmpty()) }, Modifier.weight(1f), enabled = !busy, height = NameHeight)
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2),
            ) {
                NameField(name, { name = it }, Res.string.people_on_photo_name, !busy, { add(name) }, Modifier.weight(1f))
                TextPill(stringResource(Res.string.people_on_photo_add), { add(name) }, Modifier.widthIn(min = PersonPillWidth), enabled = !busy)
            }
        }
      }
    }
}

/** Does the name hold what is typed? Spaces and capital letters do not count, so "annab" finds Anna B. */
internal fun String.holdsTyped(typed: String): Boolean =
    filterNot { it.isWhitespace() }.contains(typed.filterNot { it.isWhitespace() }, ignoreCase = true)

private val PersonPillWidth = 120.dp
private val PictureHeight = 360.dp

/** The same limits as the large view of a photo. */
private const val MaxZoom = 5f
private const val DoubleTapZoom = 2f
