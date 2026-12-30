package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.menu_close
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.layout.BoxWithConstraints
import io.github.vandmollevej.photopack.net.Address
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.library.GeotagsState
import io.github.vandmollevej.photopack.net.MapPoint
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.places_address
import io.github.vandmollevej.photopack.resources.places_all
import io.github.vandmollevej.photopack.resources.places_icon
import io.github.vandmollevej.photopack.resources.places_name
import io.github.vandmollevej.photopack.resources.places_new
import io.github.vandmollevej.photopack.resources.places_ok
import io.github.vandmollevej.photopack.resources.places_save
import io.github.vandmollevej.photopack.resources.places_search_icon
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.ThumbnailResult
import io.github.vandmollevej.photopack.resources.camera
import io.github.vandmollevej.photopack.resources.camera_denied
import io.github.vandmollevej.photopack.resources.camera_unavailable
import io.github.vandmollevej.photopack.resources.places_device_photos
import io.github.vandmollevej.photopack.resources.places_gallery
import io.github.vandmollevej.photopack.resources.places_own_photos
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The place that is being made. */
internal class PlaceDraft {
    var name by mutableStateOf("")
    var icon by mutableStateOf("")
    /** A square JPEG in base64, shown instead of the icon; empty when an icon is used. */
    var picture by mutableStateOf("")
    var query by mutableStateOf("")
    var address by mutableStateOf<String?>(null)
    var view by mutableStateOf(NoPhotos)
    val radius: Double get() = circleRadius(view)
    /** Whether somebody has said where it is: moved the map, or chosen an address. */
    var chosen by mutableStateOf(false)

    /** Starts over, with the map where the most photos are. */
    fun reset(state: GeotagsState) {
        name = ""
        icon = ""
        picture = ""
        query = ""
        address = null
        chosen = false
        startAt(state.points)
    }

    /** The map begins where the most photos are. */
    fun startAt(points: List<MapPoint>?) {
        val most = points?.maxByOrNull { it.count }?.position
        view = if (most == null) NoPhotos else viewOfCircle(most, NEW_RADIUS)
    }
}

private const val NEW_RADIUS = 150.0
private val NoPhotos = StreetView(PlacePosition(56.0, 10.5), CIRCLE_ZOOM)

/** The street map with the circle of a place, and the address search over it, with its answers. */
@Composable
internal fun PlaceMap(
    draft: PlaceDraft,
    addresses: List<Address>,
    loadTile: suspend (Int, Int, Int) -> ByteArray?,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        StreetMap(
            loadTile = loadTile,
            view = draft.view,
            onView = {
                draft.view = it
                draft.chosen = true
            },
            modifier = Modifier.fillMaxSize(),
        )
        // The search lies over the map, and so do its answers.
        Column(Modifier.padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SubmitField(
                draft.query,
                stringResource(Res.string.places_address),
                { draft.query = it },
                Modifier.fillMaxWidth(),
                onSearch = { onSearch(draft.query) },
            )
            if (addresses.isNotEmpty()) {
                AddressList(addresses) { found ->
                    draft.address = found.text
                    draft.query = found.text
                    draft.view = viewOfCircle(found.position, NEW_RADIUS)
                    draft.chosen = true
                    onClearSearch()
                }
            }
        }
    }
}

/** The answers of the address search, over the map. */
@Composable
internal fun AddressList(addresses: List<Address>, onPick: (Address) -> Unit) {
    LazyColumn(Modifier.background(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge)) {
        items(addresses) { found ->
            Text(
                found.text,
                color = PhotoPackColors.Brown,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(found) }.padding(12.dp),
            )
        }
    }
}

/** A field that is sent with the search key of the keyboard. */
@Composable
internal fun SubmitField(
    text: String,
    hint: String,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    val clear = stringResource(Res.string.menu_close)
    PillField(
        text,
        onText,
        hint,
        modifier,
        leading = if (onSearch == null) null else {
            { Icon(SearchSymbols.Search, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.padding(end = 8.dp)) }
        },
        keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Done),
        keyboardActions = KeyboardActions(
            onSearch = {
                focus.clearFocus()
                onSearch?.invoke()
            },
            onDone = { focus.clearFocus() },
        ),
        // A search has a cross that empties it while something is written.
        trailing = if (onSearch == null || text.isEmpty()) trailing else {
            {
                Box(
                    Modifier.size(PillHeight).clip(CircleShape).clickable(role = Role.Button) { onText("") }.semantics { contentDescription = clear },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PeopleSymbols.Close, contentDescription = null, tint = PhotoPackColors.Brown)
                }
                trailing?.invoke()
                Unit
            }
        },
    )
}

/** The box where a place is made: its name, its icon, and the circle on the street map. */
@Composable
internal fun NewPlaceBox(
    services: AppServices,
    state: GeotagsState,
    draft: PlaceDraft,
    icons: IconSet?,
    loadTile: suspend (Int, Int, Int) -> ByteArray?,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onChooseIcon: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    val ready = draft.name.isNotBlank() && (draft.icon.isNotEmpty() || draft.picture.isNotEmpty()) && !state.working
    var choosingGallery by remember { mutableStateOf(false) }
    var choosingOwn by remember { mutableStateOf(false) }
    var cameraMessage by remember { mutableStateOf<StringResource?>(null) }
    val use: (ByteArray?) -> Unit = { jpeg -> if (jpeg != null) draft.picture = Base64.encode(jpeg) }
    val scope = rememberCoroutineScope()
    val takePhoto = rememberCameraLauncher(onPhoto = { path -> scope.launch { use(withContext(Dispatchers.Default) { takeSquareJpeg(path) }) } }) { result ->
        cameraMessage = when (result) {
            CameraResult.PermissionDenied -> Res.string.camera_denied
            CameraResult.Unavailable -> Res.string.camera_unavailable
            CameraResult.Saved, CameraResult.VideoSaved, CameraResult.Cancelled -> null
        }
    }
    val openCamera: () -> Unit = { takePhoto(false) }
    val openDevicePhotos = rememberImagePicker { path -> scope.launch { use(withContext(Dispatchers.Default) { takeSquareJpeg(path) }) } }
    if (choosingOwn) {
        OwnPhotoPicker(
            services,
            onPick = { jpeg ->
                use(jpeg)
                choosingOwn = false
            },
            onClose = { choosingOwn = false },
        )
        return
    }
    Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().then(if (choosingGallery) Modifier.blur(BackgroundBlur) else Modifier)) {
    BigBox(
        title = stringResource(Res.string.places_new),
        onClose = onClose,
        action = { ActionPill(stringResource(Res.string.places_save), onSave, enabled = ready, saving = state.working, kind = "place") },
    ) {
        Column(Modifier.fillMaxSize()) {
            SubmitField(
                draft.name,
                stringResource(Res.string.places_name),
                { draft.name = it },
                Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = 12.dp),
            )
            state.ownProblem?.let {
                Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset))
            }
            cameraMessage?.let {
                Text(stringResource(it), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset))
            }
            PlaceMap(draft, state.addresses, loadTile, onSearch, onClearSearch, Modifier.weight(1f).fillMaxWidth())
            // What stands for the place: an icon, a photo taken now, or one from a gallery.
            Row(
                Modifier.padding(start = EdgePadding, end = EdgePadding, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                val iconLabel = stringResource(Res.string.places_icon)
                LabelledCircle(iconLabel) {
                    if (draft.picture.isNotEmpty()) {
                        PlacePicture(
                            draft.picture,
                            Modifier.size(CircleSize).clip(CircleShape).clickable(role = Role.Button, onClick = onChooseIcon)
                                .semantics { contentDescription = iconLabel },
                        )
                    } else {
                        val chosen = icons?.icon(draft.icon.ifEmpty { "image" })
                        if (chosen != null) CircleButton(chosen, iconLabel, onChooseIcon, selected = draft.icon.isNotEmpty(), size = CircleSize)
                    }
                }
                val cameraLabel = stringResource(Res.string.camera)
                LabelledCircle(cameraLabel) {
                    icons?.icon("photo_camera")?.let { CircleButton(it, cameraLabel, openCamera, size = CircleSize) }
                }
                val galleryLabel = stringResource(Res.string.places_gallery)
                LabelledCircle(galleryLabel) {
                    icons?.icon("photo_library")?.let { CircleButton(it, galleryLabel, { choosingGallery = true }, size = CircleSize) }
                }
            }
        }
    }
    }
    if (choosingGallery) {
        BoxOverlay(onDismiss = { choosingGallery = false }) {
            Column(Modifier.fillMaxWidth()) {
                MenuRow(stringResource(Res.string.places_device_photos)) {
                    choosingGallery = false
                    openDevicePhotos()
                }
                MenuRow(stringResource(Res.string.places_own_photos)) {
                    choosingGallery = false
                    choosingOwn = true
                }
            }
        }
    }
    }
}

/** A round button with its name under it. */
@Composable
private fun LabelledCircle(label: String, button: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        button()
        Text(label, color = PhotoPackColors.Brown)
    }
}

/** The picture of a place, cut round by [modifier]. */
@Composable
internal fun PlacePicture(picture: String, modifier: Modifier, label: String? = null) {
    val image = remember(picture) { runCatching { decodeImage(Base64.decode(picture)) }.getOrNull() }
    Box(modifier) {
        if (image != null) Image(image, contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** The photos of PhotoPack, the newest first: a tap on one makes it the picture of the place. */
@Composable
private fun OwnPhotoPicker(services: AppServices, onPick: (ByteArray?) -> Unit, onClose: () -> Unit) {
    var photos by remember { mutableStateOf<List<Photo>>(emptyList()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun next() {
        loading = true
        when (val result = services.api.photos(cursor)) {
            is ApiResult.Failed -> {
                problem = result.problem
                more = false
            }
            is ApiResult.Ok -> {
                photos = photos + result.value.photos
                cursor = result.value.nextCursor
                more = cursor != null
            }
        }
        loading = false
    }
    LaunchedEffect(Unit) { next() }
    BigBox(title = stringResource(Res.string.places_own_photos), onClose = onClose) {
        Column(Modifier.fillMaxSize()) {
        problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
        if (loading && photos.isEmpty()) {
            SkeletonGrid(3, Modifier.weight(1f), padding = PaddingValues(horizontal = EdgePadding))
        } else {
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.fillMaxSize().padding(horizontal = EdgePadding),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(photos.size, key = { photos[it].id }) { index ->
                val photo = photos[index]
                // The next page is read when the last photo of this one comes on the screen.
                if (index == photos.lastIndex && more && !loading) LaunchedEffect(cursor) { next() }
                val image by produceState<ImageBitmap?>(null, photo.id) {
                    value = services.thumbnails.load(photo.id, ThumbSize.Medium, ThumbFit.Square, photo.turn)
                }
                Box(
                    Modifier.aspectRatio(1f).loadingGradient(image == null).clickable(role = Role.Button) {
                        scope.launch {
                            val got = services.api.thumbnail(photo.id, ThumbSize.Medium, ThumbFit.Square)
                            onPick((got as? ThumbnailResult.Bytes)?.let { withContext(Dispatchers.Default) { squareJpeg(it.data) } })
                        }
                    },
                ) {
                    image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
            }
        }
        }
        }
    }
}

private const val IconsInRow = 4
private val IconGap = 12.dp

/**
 * The box where the icon of a place is chosen: a search field with the filter by Google's subjects in it, the icons
 * below, a screen at a time to the side, and OK at the bottom when one is marked. A tap on the marked one takes the mark away.
 */
@Composable
internal fun IconPicker(icons: IconSet?, current: String, onDone: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf<String?>(null) }
    var marked by remember { mutableStateOf(current) }
    val all = stringResource(Res.string.places_all)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            BigBox(
                title = stringResource(Res.string.places_icon),
                onClose = onClose,
                action = if (marked.isEmpty()) {
                    null
                } else {
                    { ActionPill(stringResource(Res.string.places_ok), onClick = { onDone(marked) }) }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    SearchField(
                        text = text,
                        onText = { text = it },
                        hint = Res.string.places_search_icon,
                        filtered = subject != null,
                        menu = { close ->
                            MenuRow(all, filter = subject == null) {
                                subject = null
                                close()
                            }
                            icons?.subjects.orEmpty().forEach { name ->
                                MenuRow(name, filter = subject == name) {
                                    subject = name
                                    close()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = EdgePadding),
                    )
                    if (icons == null) {
                        SkeletonGrid(IconsInRow, Modifier.weight(1f), round = true, gap = IconGap, padding = PaddingValues(EdgePadding))
                    } else {
                        val wanted = text.trim().lowercase().replace(' ', '_')
                        val shown = remember(icons, wanted, subject) {
                            icons.names.filter { it.contains(wanted) && (subject == null || icons.subject(it) == subject) }
                        }
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = EdgePadding, vertical = 12.dp)) {
                            // As many whole rows as the height holds; the rest is on the pages to the side.
                            val rows = ((maxHeight + IconGap) / (CircleSize + IconGap)).toInt().coerceAtLeast(1)
                            val pages = remember(shown, rows) { shown.chunked(rows * IconsInRow) }
                            val pager = rememberPagerState { pages.size }
                            LaunchedEffect(shown) { pager.scrollToPage(0) }
                            HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = EdgePadding, verticalAlignment = Alignment.Top) { page ->
                                Column(verticalArrangement = Arrangement.spacedBy(IconGap)) {
                                    pages.getOrNull(page).orEmpty().chunked(IconsInRow).forEach { row ->
                                        Row(Modifier.fillMaxWidth()) {
                                            row.forEach { name ->
                                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                                    icons.icon(name)?.let { icon ->
                                                        CircleButton(
                                                            icon,
                                                            name.replace('_', ' '),
                                                            onClick = { marked = if (marked == name) "" else name },
                                                            selected = marked == name,
                                                            size = CircleSize,
                                                        )
                                                    }
                                                }
                                            }
                                            repeat(IconsInRow - row.size) { Box(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
