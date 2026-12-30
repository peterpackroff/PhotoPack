package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.ActionResult
import io.github.vandmollevej.photopack.net.Address
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.PhotoFilter
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.PlaceAction
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.areaAround
import io.github.vandmollevej.photopack.net.metresBetween
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.action_cancel
import io.github.vandmollevej.photopack.resources.change_all
import io.github.vandmollevej.photopack.resources.change_all_one
import io.github.vandmollevej.photopack.resources.change_button
import io.github.vandmollevej.photopack.resources.change_only
import io.github.vandmollevej.photopack.resources.change_place
import io.github.vandmollevej.photopack.resources.near_photos
import io.github.vandmollevej.photopack.resources.near_photos_one
import io.github.vandmollevej.photopack.resources.places_address
import io.github.vandmollevej.photopack.sync.PlaceShown
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow

/** Where the photo was taken, when that is known. */
internal fun Photo.position(): PlacePosition? {
    return PlacePosition(latitude ?: return null, longitude ?: return null)
}

/** The addresses that have been asked for since the app was started, by the position. */
private val askedAddresses = mutableMapOf<PlacePosition, Address>()

/** A photo must be looked at this long before its address is asked for, so that leafing through many asks for none. */
private const val AddressPause = 400L

/**
 * What stands above an opened photo about where it was taken: the town, or as much of the address as was chosen in Settings
 * under View. The town stands there until the address is known, and stays when it cannot be had.
 */
@Composable
internal fun placeWords(photo: Photo, town: String, current: Boolean, services: AppServices): String {
    val shown = services.sync.settings.collectAsState().value.placeShown
    val words by produceState(town, photo.id, town, shown, current, photo.latitude, photo.longitude) {
        value = town
        val at = photo.position()
        if (shown == PlaceShown.Town || at == null) return@produceState
        val address = askedAddresses[at] ?: run {
            if (!current) return@produceState
            delay(AddressPause)
            (services.api.addressAt(at) as? ApiResult.Ok)?.value?.firstOrNull()?.also { askedAddresses[at] = it }
        } ?: return@produceState
        value = if (shown == PlaceShown.Street) address.streetAndTown else address.full
    }
    return words
}

/** The server takes this many photos in one change. */
private const val MaxChanged = 10_000

/** Gives photos the place of an address. The country of the position is found by the server. */
internal suspend fun setPlace(api: PhotoPackApi, ids: List<String>, address: Address, position: PlacePosition): ApiResult<ActionResult> {
    var changed = 0
    var failed = 0
    for (some in ids.chunked(MaxChanged)) {
        when (val result = api.changePlaces(some, PlaceAction.Set, address.country, address.kept, position)) {
            is ApiResult.Ok -> {
                changed += result.value.changed
                failed += result.value.failed.size
            }
            is ApiResult.Failed -> if (changed == 0) return result else failed += some.size
        }
    }
    return ApiResult.Ok(ActionResult(changed, failed))
}

private val Distances = listOf(50, 100, 250, 500, 1_000, 5_000)

private fun distance(metres: Int) = if (metres < 1_000) "$metres m" else "${metres / 1_000} km"

/** The map so near that the ring of [metres] fills about as much of it as in the sketch, and a little below its middle. */
private fun viewOf(at: PlacePosition, metres: Int): StreetView {
    val zoom = (16.0 - ln(metres / 100.0) / ln(2.0)).coerceAtMost(17.0)
    val metresPerDp = 40_075_016.686 * cos(at.latitude * PI / 180) / (256 * 2.0.pow(zoom))
    // The buttons and the field lie over the top of the map.
    return StreetView(PlacePosition(at.latitude + 50 * metresPerDp / 111_195, at.longitude), zoom)
}

/**
 * Where a photo was taken, on a map, with the photos taken near it (the owner, 2026-12-30). The pin is moved with a tap on the
 * map, by dragging it, or by a search; then the question comes whether only this photo or all of them get the new place.
 */
@Composable
internal fun PhotoPlaceBox(
    services: AppServices,
    photo: Photo,
    onOpen: (Photo) -> Unit,
    onClose: () -> Unit,
    onChange: (ids: List<String>, address: Address, position: PlacePosition) -> Unit,
) {
    val origin = photo.position() ?: return
    val settings by services.sync.settings.collectAsState()
    val api = services.api
    var radius by remember(photo.id) { mutableStateOf(100) }
    var near by remember(photo.id) { mutableStateOf(listOf(photo)) }
    // Only a complete list may be changed as a whole.
    var complete by remember(photo.id) { mutableStateOf(false) }
    var view by remember(photo.id) { mutableStateOf(viewOf(origin, 100)) }
    var pin by remember(photo.id) { mutableStateOf(origin) }
    var typed by remember(photo.id) { mutableStateOf("") }
    var sent by remember(photo.id) { mutableStateOf("") }
    var found by remember(photo.id) { mutableStateOf<List<Address>>(emptyList()) }
    var problem by remember(photo.id) { mutableStateOf<StringResource?>(null) }
    /** Where the pin was put, until its address is known. */
    var moved by remember(photo.id) { mutableStateOf<PlacePosition?>(null) }
    var question by remember(photo.id) { mutableStateOf<Address?>(null) }

    LaunchedEffect(photo.id, radius) {
        complete = false
        val all = LinkedHashMap<String, Photo>()
        val filter = PhotoFilter(area = areaAround(origin, radius.toDouble()))
        var cursor: String? = null
        while (true) {
            val page = api.photos(cursor, filter = filter)
            if (page !is ApiResult.Ok) {
                problem = (page as ApiResult.Failed).problem.sentence()
                break
            }
            page.value.photos.forEach { other ->
                val at = other.position()
                if (at != null && metresBetween(origin, at) <= radius) all[other.id] = other
            }
            val next = page.value.nextCursor
            if (next == null || next == cursor) {
                if (photo.id !in all) all[photo.id] = photo
                near = all.values.sortedByDescending { it.takenAtEpochMillis }
                complete = true
                break
            }
            cursor = next
        }
    }
    LaunchedEffect(photo.id) {
        val here = (api.addressAt(origin) as? ApiResult.Ok)?.value?.firstOrNull() ?: return@LaunchedEffect
        if (typed.isEmpty() && moved == null) typed = here.text
    }
    LaunchedEffect(sent) {
        if (sent.isBlank()) return@LaunchedEffect
        when (val result = api.addresses(sent)) {
            is ApiResult.Ok -> {
                found = result.value
                problem = null
            }
            is ApiResult.Failed -> problem = result.problem.sentence()
        }
        sent = ""
    }
    LaunchedEffect(moved) {
        val at = moved ?: return@LaunchedEffect
        when (val result = api.addressAt(at)) {
            is ApiResult.Ok -> {
                question = result.value.firstOrNull()
                typed = question?.text.orEmpty()
                problem = null
            }
            is ApiResult.Failed -> problem = result.problem.sentence()
        }
    }
    fun back() {
        pin = origin
        moved = null
        question = null
        typed = ""
    }

    SystemBack { if (question != null) back() else onClose() }
    Box(Modifier.fillMaxSize()) {
        BoxOverlay(onClose, large = true, bleed = true, scrolls = false) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                StreetMap(
                    loadTile = api::tile,
                    view = view,
                    onView = { view = it },
                    modifier = Modifier.fillMaxSize(),
                    circle = false,
                    pin = MapPin(
                        pin,
                        onPlace = {
                            pin = it
                            found = emptyList()
                            moved = it
                        },
                        onDrag = { pin = it },
                        onTap = {},
                        onDropped = { moved = it },
                    ),
                    ring = origin to radius.toDouble(),
                )
                Column(
                    Modifier.padding(start = EdgePadding, end = EdgePadding, top = TopButtonSize + EdgePadding * 2),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SubmitField(typed, stringResource(Res.string.places_address), { typed = it }, Modifier.fillMaxWidth()) {
                        sent = typed.trim()
                    }
                    problem?.let { Text(stringResource(it), color = PhotoPackColors.Brown, modifier = TextSides) }
                    if (found.isNotEmpty()) {
                        AddressList(found) { picked ->
                            found = emptyList()
                            typed = picked.text
                            pin = picked.position
                            view = viewOf(picked.position, radius)
                            question = picked
                        }
                    }
                }
            }
            val title: @Composable (Modifier) -> Unit = {
                Text(
                    if (near.size == 1) stringResource(Res.string.near_photos_one) else stringResource(Res.string.near_photos, near.size),
                    color = PhotoPackColors.Brown,
                    fontWeight = FontWeight.SemiBold,
                    modifier = it,
                )
            }
            val choose: (Int) -> Unit = {
                radius = it
                view = viewOf(origin, it)
            }
            if (settings.mapStrip) {
                Column(Modifier.fillMaxWidth().padding(vertical = EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        title(Modifier.weight(1f).padding(start = TextInset))
                        Dropdown(radius, Distances, ::distance, choose, Modifier.weight(1f))
                    }
                    LazyRow(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = Alignment.CenterVertically, reverseLayout = true) {
                        items(near, key = { it.id }) { item ->
                            StripThumb(item, selected = item.id == photo.id, cropped = settings.stripCropped, services = services) { onOpen(item) }
                        }
                    }
                }
            } else {
                Column(Modifier.weight(1f).fillMaxWidth().padding(top = EdgePadding)) {
                    title(TextSides.padding(bottom = 8.dp))
                    Dropdown(radius, Distances, ::distance, choose, Modifier.fillMaxWidth(0.5f).padding(bottom = 12.dp))
                    // The newest at the top right, as in every list of photos.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        LazyVerticalGrid(
                            GridCells.Fixed(3),
                            Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(near, key = { it.id }) { item -> NearPhoto(item, item.id == photo.id, services) { onOpen(item) } }
                        }
                    }
                }
            }
        }
        question?.let { address ->
            ChangeQuestion(
                address = address,
                count = near.size,
                complete = complete,
                radius = radius,
                onRadius = { radius = it },
                onCancel = ::back,
                onChange = { all -> onChange(if (all) near.map { it.id } else listOf(photo.id), address, pin) },
            )
        }
    }
}

/** A square photo; the one the map was opened from has the blue frame. */
@Composable
private fun NearPhoto(photo: Photo, current: Boolean, services: AppServices, onClick: () -> Unit) {
    val picture by rememberThumbnail(photo.id, photo.turn, none = { services.thumbnails.hasNone(photo.id, ThumbSize.Medium, ThumbFit.Square, photo.turn) }) { services.thumbnails.load(photo.id, ThumbSize.Medium, ThumbFit.Square, photo.turn) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).background(PhotoPackColors.Edge).loadingGradient(picture.loading)
            .semantics { selected = current }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        picture.image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (current) Box(Modifier.fillMaxSize().border(3.dp, PhotoPackColors.RoyalBlue))
    }
}

/** A box to tick, of which one is chosen, at the first line of what stands beside it. */
@Composable
internal fun TickChoice(chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = TextInset, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 3.dp)) { TickBox(chosen) }
        content()
    }
}

/** Which photos get the new place: only the one, or all that were taken near the old place. */
@Composable
private fun ChangeQuestion(
    address: Address,
    count: Int,
    complete: Boolean,
    radius: Int,
    onRadius: (Int) -> Unit,
    onCancel: () -> Unit,
    onChange: (all: Boolean) -> Unit,
) {
    var all by remember { mutableStateOf(true) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onCancel() } }.safeDrawingPadding().padding(EdgePadding),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().clip(BoxShape).background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, BoxShape)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(stringResource(Res.string.change_place), color = PhotoPackColors.Brown, style = MaterialTheme.typography.titleLarge, modifier = TextSides)
            Text(address.text, color = PhotoPackColors.Brown, modifier = TextSides.padding(top = 4.dp, bottom = 16.dp))
            TickChoice(!all, { all = false }) { Text(stringResource(Res.string.change_only), color = PhotoPackColors.Brown) }
            TickChoice(all, { all = true }) {
                Text(
                    if (count == 1) stringResource(Res.string.change_all_one) else stringResource(Res.string.change_all, count),
                    color = PhotoPackColors.Brown,
                )
            }
            // Under the words of its line: the box to tick is 18 wide, with 12 between.
            Dropdown(radius, Distances, ::distance, {
                all = true
                onRadius(it)
            }, Modifier.padding(start = TextInset + 30.dp).fillMaxWidth(0.6f))
            Row(
                Modifier.fillMaxWidth().padding(top = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                QuietPill(Res.string.action_cancel, onCancel)
                PillButton(Res.string.change_button, { onChange(all) }, enabled = !all || complete)
            }
        }
    }
}
