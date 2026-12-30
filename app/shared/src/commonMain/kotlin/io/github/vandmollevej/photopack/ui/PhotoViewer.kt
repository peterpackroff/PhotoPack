package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import io.github.vandmollevej.photopack.resources.details_screenshot
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.civilFromEpochMillis
import io.github.vandmollevej.photopack.net.LoginKeys
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.back
import io.github.vandmollevej.photopack.resources.photo_not_shown
import io.github.vandmollevej.photopack.resources.viewer_add_person
import io.github.vandmollevej.photopack.resources.viewer_crop
import io.github.vandmollevej.photopack.resources.viewer_delete
import io.github.vandmollevej.photopack.resources.viewer_favorite
import io.github.vandmollevej.photopack.resources.viewer_live
import io.github.vandmollevej.photopack.resources.viewer_months
import io.github.vandmollevej.photopack.resources.viewer_pause
import io.github.vandmollevej.photopack.resources.viewer_play
import io.github.vandmollevej.photopack.resources.viewer_share
import io.github.vandmollevej.photopack.resources.viewer_video_failed
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import io.github.vandmollevej.photopack.net.deviceHeaders

/** What the buttons of the viewer do; the screen that opens the viewer decides. */
data class ViewerActions(
    val isFavorite: (Photo) -> Boolean,
    val onFavorite: (Photo) -> Unit,
    val onShare: (Photo) -> Unit,
    val onAddPerson: (Photo) -> Unit,
    val onCrop: (Photo) -> Unit,
    val onDelete: (Photo) -> Unit,
    val onDate: (Photo) -> Unit,
    val onCopy: (Photo) -> Unit,
    val onDuplicate: (Photo) -> Unit,
    val onDownload: (Photo) -> Unit,
    /** Null where HEIC cannot be converted. */
    val onConvert: ((Photo) -> Unit)?,
    val onTakeBack: (Photo) -> Unit,
    val placeOf: (Photo) -> String?,
    /** A tap on the place above the picture. */
    val onPlace: (Photo, String) -> Unit,
    val onAlbum: (Photo) -> Unit,
    val onLocation: (Photo) -> Unit,
    val onTags: (Photo) -> Unit,
    /** Goes up when something about a photo has been changed, so that the details are read again. */
    val revision: Int = 0,
)

// The layout is that of the iPhone's own Photos viewer, in the app's colours, with the owner's changes: taller thumbnails
// at the bottom, the place as plain text with a pin just above the picture, and the LIVE button on the picture itself.
private val ThumbWidth = 48.dp
private val ThumbHeight = ThumbWidth + EdgePadding
private val ThumbGap = 2.dp
private val CurrentThumbGap = EdgePadding / 2
private val CurrentThumbWidth = 60.dp
private val CurrentThumbHeight = 80.dp
private val CurrentThumbFrame = 3.dp
private val SmallIconSize = 18.dp
private const val MaxZoom = 5f

// Measured on the owner's picture of the iPhone's viewer (402 points wide).
private val MiddleWidth = 162.dp
private val HomeIndicator = 40.dp

/** How far a finger goes up or down before the details come or go, and the share of the screen the picture keeps. */
private val SwipeDistance = 48.dp
private const val PictureShare = 0.4f

/** Just above the middle, so that the picture does not sit low under an empty space. */
private val PictureAlignment = BiasAlignment(0f, -0.5f)

/**
 * One photo or video over the whole app. [photos] is in the order shown, newest first; as in the iPhone's Photos app the
 * newest is at the right. A [start] that is not among [photos] is shown alone.
 */
@Composable
fun PhotoViewer(photos: List<Photo>, start: Photo, services: AppServices, actions: ViewerActions, onBack: () -> Unit) {
    // Decided once: a start photo that is deleted later must give way to its neighbour, not be shown alone.
    val alone = remember(start.id) { photos.none { it.id == start.id } }
    val list = if (alone) listOf(start) else photos
    val current by rememberUpdatedState(list)
    val first = remember(start.id) { list.indexOfFirst { it.id == start.id }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = first) { current.size }
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = first)
    val scope = rememberCoroutineScope()
    var zoomed by remember { mutableStateOf(false) }
    // A swipe up on the picture shows what is known of the photo; a swipe down puts it away again.
    var details by remember { mutableStateOf(false) }
    val swipeDistance = with(LocalDensity.current) { SwipeDistance.toPx() }
    val canSwipe by rememberUpdatedState(!zoomed)

    val cache = rememberCacheFolder() + "-viewer"
    DisposableEffect(cache) { onDispose { deleteFiles(cache) } }

    SystemBack { if (details) details = false else onBack() }
    val leave by rememberUpdatedState(onBack)
    LaunchedEffect(list.isEmpty()) { if (list.isEmpty()) leave() }
    val photo = list.getOrNull(pager.currentPage) ?: list.lastOrNull() ?: return

    // The strip leafs: while it is moved by hand, the photo in its middle is the one shown, and the strip is left alone.
    val dragged by strip.interactionSource.collectIsDraggedAsState()
    var byHand by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) byHand = true }
    LaunchedEffect(strip) {
        snapshotFlow { if (byHand) strip.middleItem() else null }.collect { if (it != null) pager.scrollToPage(it) }
    }
    LaunchedEffect(byHand, dragged, strip.isScrollInProgress) {
        if (byHand && !dragged && !strip.isScrollInProgress) {
            // A flick is let run out first; it starts a moment after the finger is lifted.
            delay(StripRest)
            byHand = false
            strip.animateScrollToItem(pager.currentPage.coerceIn(0, current.lastIndex.coerceAtLeast(0)))
        }
    }
    LaunchedEffect(pager.currentPage, list.size) {
        if (!byHand) strip.animateScrollToItem(pager.currentPage.coerceIn(0, list.lastIndex))
    }

    Column(
        Modifier
            .then(if (zoomed) Modifier else Modifier.swipeBack(onBack))
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            // Not at the bottom: the bottom row sets its own distance to the edge of the screen.
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        if (!details) TopRow(photo, onBack)
        HorizontalPager(
            state = pager,
            // The picture moves up and gives the lower part of the screen to the details.
            modifier = Modifier.weight(if (details) PictureShare else 1f).fillMaxWidth().pointerInput(Unit) {
                var moved = 0f
                detectVerticalDragGestures(
                    onDragStart = { moved = 0f },
                    onDragEnd = {
                        if (canSwipe && moved < -swipeDistance) details = true
                        if (canSwipe && moved > swipeDistance) details = false
                    },
                ) { _, amount -> moved += amount }
            },
            reverseLayout = true,
            userScrollEnabled = !zoomed,
            pageSpacing = EdgePadding,
            key = { list.getOrNull(it)?.id ?: it },
        ) { page ->
            val shown = list.getOrNull(page) ?: return@HorizontalPager
            Page(
                photo = shown,
                current = page == pager.settledPage,
                place = actions.placeOf(shown),
                onPlace = { actions.onPlace(shown, it) },
                services = services,
                cache = cache,
                onZoomed = { zoomed = it },
                screenshotTag = details && shown.isScreenshot,
            )
        }
        if (details) {
            PhotoDetailsList(photo, services, actions, Modifier.weight(1f - PictureShare).fillMaxWidth())
        } else BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = EdgePadding)) {
            val cropped = services.sync.settings.collectAsState().value.stripCropped
            // Room at both ends, so that also the first and the last thumbnail can stand in the middle.
            val side = ((maxWidth - thumbWidth(shapeOf(photo).takeUnless { cropped }, selected = true) - CurrentThumbGap * 2) / 2).coerceAtLeast(0.dp)
            LazyRow(
                state = strip,
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = side),
                modifier = Modifier.fillMaxWidth().height(CurrentThumbHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(list, key = { _, item -> item.id }) { index, item ->
                    StripThumb(item, selected = item.id == photo.id, cropped = cropped, services = services) {
                        scope.launch { pager.scrollToPage(index) }
                    }
                }
            }
        }
        BottomRow(photo, actions)
    }
}

@Composable
private fun TopRow(photo: Photo, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = EdgePadding, vertical = EdgePadding / 2)) {
        CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onBack, Modifier.align(Alignment.CenterStart))
        Box(
            Modifier
                .align(Alignment.Center)
                .height(TopButtonSize)
                .padding(horizontal = EdgePadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(dateAndTime(photo), color = PhotoPackColors.Brown, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** "5 May  09.50". The server gives the time of the camera's own clock as UTC, so it is read as UTC. */
@Composable
private fun dateAndTime(photo: Photo): String {
    val months = stringArrayResource(Res.array.viewer_months)
    val date = civilFromEpochMillis(photo.takenAtEpochMillis, 0)
    val minutes = (photo.takenAtEpochMillis.mod(86_400_000L) / 60_000L).toInt()
    val hour = (minutes / 60).toString().padStart(2, '0')
    val minute = (minutes % 60).toString().padStart(2, '0')
    return "${date.day} ${months.getOrNull(date.month - 1).orEmpty()}  $hour.$minute"
}

@Composable
private fun BottomRow(photo: Photo, actions: ViewerActions) {
    val favorite = actions.isFavorite(photo)
    // As on the iPhone: the row ends 28 dp above the edge, over the home indicator. A taller system bar is kept clear.
    val inset = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val below = if (inset <= HomeIndicator) BottomPadding else inset + EdgePadding / 2
    Box(Modifier.fillMaxWidth().padding(start = BottomPadding, end = BottomPadding, bottom = below)) {
        // The icons stand free, without circles or a box (the owner, 2026-12-29).
        PillIcon(
            Symbols.Share,
            stringResource(Res.string.viewer_share),
            Modifier.align(Alignment.CenterStart),
            iconSize = IconSize,
        ) { actions.onShare(photo) }
        Row(
            Modifier.align(Alignment.Center).width(MiddleWidth).height(CircleSize),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            PillIcon(
                if (favorite) ViewerSymbols.HeartFilled else ViewerSymbols.Heart,
                stringResource(Res.string.viewer_favorite),
                selected = favorite,
            ) { actions.onFavorite(photo) }
            PillIcon(Symbols.Person, stringResource(Res.string.viewer_add_person)) { actions.onAddPerson(photo) }
            PillIcon(ViewerSymbols.Crop, stringResource(Res.string.viewer_crop)) { actions.onCrop(photo) }
        }
        PillIcon(
            ViewerSymbols.Delete,
            stringResource(Res.string.viewer_delete),
            Modifier.align(Alignment.CenterEnd),
            iconSize = IconSize,
        ) { actions.onDelete(photo) }
    }
}

/** Cream with the edge line, as the round buttons are. */
@Composable
private fun Modifier.pill(): Modifier =
    clip(CircleShape).glass(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, CircleShape)

@Composable
private fun PillIcon(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    iconSize: Dp = TopIconSize,
    onClick: () -> Unit,
) {
    val opening = triggering(onClick) { place, close ->
        CircleButton(icon, label, close, place, selected = true, size = CircleSize, iconSize = iconSize)
    }
    Box(
        modifier
            .then(opening.place)
            .size(CircleSize)
            .clip(CircleShape)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .clickable(role = Role.Button, onClick = opening.click),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) PhotoPackColors.RoyalBlue else PhotoPackColors.Brown,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Width by height of the photo as it is shown, or null when the server does not know it. */
private fun shapeOf(photo: Photo): Float? {
    if (photo.width <= 0 || photo.height <= 0) return null
    val shape = photo.width.toFloat() / photo.height
    return if (photo.turn == 90 || photo.turn == 270) 1f / shape else shape
}

/** The thumbnail nearest the middle of the strip. */
private fun LazyListState.middleItem(): Int? {
    val info = layoutInfo
    val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - middle) }?.index
}

private const val StripRest = 100L

/** The height is that of the strip; the width follows the picture, so that nothing of it is cut off. */
private fun thumbWidth(shape: Float?, selected: Boolean): Dp {
    if (shape == null) return if (selected) CurrentThumbWidth else ThumbWidth
    if (!selected) return ThumbHeight * shape
    return (CurrentThumbHeight - CurrentThumbFrame * 2) * shape + CurrentThumbFrame * 2
}

@Composable
internal fun StripThumb(photo: Photo, selected: Boolean, cropped: Boolean, services: AppServices, onClick: () -> Unit) {
    val picture by rememberThumbnail(photo.id, photo.turn, ready = { services.thumbnails.ready(photo.id, ThumbSize.Medium, ThumbFit.Original, photo.turn) }, none = { services.thumbnails.hasNone(photo.id, ThumbSize.Medium, ThumbFit.Original, photo.turn) }) { services.thumbnails.load(photo.id, ThumbSize.Medium, ThumbFit.Original, photo.turn) }
    Box(
        Modifier
            .padding(horizontal = if (selected) CurrentThumbGap else ThumbGap / 2)
            .width(thumbWidth(if (cropped) null else picture.image?.let { it.width.toFloat() / it.height } ?: shapeOf(photo), selected))
            .height(if (selected) CurrentThumbHeight else ThumbHeight)
            .background(PhotoPackColors.Edge)
            .loadingGradient(picture.loading)
            .then(if (selected) Modifier.border(CurrentThumbFrame, PhotoPackColors.RoyalBlue) else Modifier)
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = picture.image
        if (bitmap != null) {
            // Inside the blue frame, so that the frame covers none of the picture.
            val inside = Modifier.fillMaxSize().padding(if (selected) CurrentThumbFrame else 0.dp)
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = inside)
        } else if (photo.kind == MediaKind.Video) {
            Icon(ViewerSymbols.Play, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(SmallIconSize))
        }
    }
}

/** One page: the place, and under it the picture or the video. */
@Composable
private fun Page(
    photo: Photo,
    current: Boolean,
    place: String?,
    onPlace: (String) -> Unit,
    services: AppServices,
    cache: String,
    onZoomed: (Boolean) -> Unit,
    screenshotTag: Boolean,
) {
    // Loading until the server has answered; after that a missing picture is said, so the screen is never just empty.
    val picture by rememberPicture(photo.id, photo.turn) {
        // A HEIC photo that has been converted to JPEG on this phone is shown sharp at once.
        val converted = if (photo.heic) services.thumbnails.converted(photo.id, photo.turn) else null
        converted ?: services.thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn)
    }
    val video = photo.kind == MediaKind.Video
    val live = photo.kind == MediaKind.Live
    var started by remember(photo.id) { mutableStateOf(false) } // the play button or a tap on LIVE
    var paused by remember(photo.id) { mutableStateOf(false) }
    var held by remember(photo.id) { mutableStateOf(false) } // a finger is being held on the picture
    var failed by remember(photo.id) { mutableStateOf(false) }
    var scale by remember(photo.id) { mutableStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var pictureSize by remember(photo.id) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(current) {
        if (!current) {
            started = false
            paused = false
            held = false
            scale = 1f
            offset = Offset.Zero
        }
    }
    LaunchedEffect(current, scale > 1f) { if (current) onZoomed(scale > 1f) }

    // Zooming fetches more pixels, and the picture changes to them when they are there. It is let go of with the page.
    var sharp by remember(photo.id, photo.turn) { mutableStateOf<ImageBitmap?>(null) }
    val wantsSharp = current && !video && scale > 1f
    LaunchedEffect(photo.id, photo.turn, wantsSharp, picture.image != null) {
        if (wantsSharp && sharp == null && picture.image != null) sharp = services.thumbnails.sharp(photo.id, photo.turn, photo.heic)
    }

    val wantsVideo = current && (video || live) && (started || held)
    val playing = held || (started && !paused)
    val source by produceState<MediaSource?>(initialValue = null, photo.id, wantsVideo) {
        value = null
        if (wantsVideo) {
            failed = false
            value = mediaSource(services, photo, cache)
            if (value == null) failed = true
        }
    }

    // The gestures are on the whole page: a zoomed picture covers more than its own box, and must be zoomed out from
    // anywhere on it.
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(photo.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var moved = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        // Only a picture can be zoomed: the text shown while it loads keeps its size.
                        if ((picture.image != null || video) && (fingers >= 2 || scale > 1f)) {
                            val pan = event.calculatePan()
                            moved += pan
                            // A finger that rests on a zoomed picture is left to the hold that plays it.
                            if (fingers >= 2 || moved.getDistance() > viewConfiguration.touchSlop) {
                                scale = (scale * event.calculateZoom()).coerceIn(1f, MaxZoom)
                                val x = pictureSize.width * (scale - 1f) / 2f
                                val y = pictureSize.height * (scale - 1f) / 2f
                                offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(photo.id) {
                detectTapGestures(
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            held = false
                        }
                    },
                    onLongPress = { if (video || live) held = true },
                    onDoubleTap = {
                        if (picture.image != null || video) {
                            scale = if (scale > 1f) 1f else 2f
                            offset = Offset.Zero
                        }
                    },
                    onTap = { if (video && started) paused = !paused },
                )
            },
        contentAlignment = PictureAlignment,
    ) {
        if (screenshotTag) {
            Text(
                stringResource(Res.string.details_screenshot),
                color = PhotoPackColors.Brown,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .zIndex(1f)
                    .padding(EdgePadding / 2)
                    .pill()
                    .padding(horizontal = EdgePadding * 3 / 4, vertical = EdgePadding / 4),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (!place.isNullOrBlank()) {
                val words = placeWords(photo, place, current, services)
                Row(
                    Modifier.clickable { onPlace(place) }.padding(horizontal = EdgePadding, vertical = EdgePadding / 4),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4),
                ) {
                    Icon(Symbols.LocationOn, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(SmallIconSize))
                    Text(
                        words,
                        color = PhotoPackColors.Brown,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // The box has the shape of the picture, so that the place and the LIVE button sit right on its edges.
            val bitmap = sharp ?: picture.image
            val ratio = when {
                photo.width > 0 && photo.height > 0 -> photo.width.toFloat() / photo.height
                bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
                else -> null
            }
            val shape = if (ratio != null) Modifier.weight(1f, fill = false).aspectRatio(ratio) else Modifier.weight(1f).fillMaxWidth()
            Box(
                shape
                    .onSizeChanged { pictureSize = it }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    .loadingGradient(picture.loading),
                contentAlignment = Alignment.Center,
            ) {
                val from = source
                // The still stays on top of the player until the video has a picture of its own, so nothing blinks.
                var rolling by remember(from) { mutableStateOf(false) }
                val player = from?.takeIf { wantsVideo && !failed }
                if (player != null) {
                    VideoPlayer(
                        source = player,
                        playing = playing,
                        // A Live photo goes round for as long as the finger stays down.
                        loop = live && held,
                        onStarted = { rolling = true },
                        onEnded = {
                            started = false
                            paused = false
                        },
                        onFailed = { failed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (bitmap != null) {
                    if (player == null || !rolling) {
                        Image(bitmap, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                } else if (!video && !picture.loading) {
                    Note(stringResource(Res.string.photo_not_shown))
                }
                if (wantsVideo && failed) Note(stringResource(Res.string.viewer_video_failed))
                if (video && !held && scale == 1f) {
                    if (!playing) {
                        CircleButton(
                            ViewerSymbols.Play,
                            stringResource(Res.string.viewer_play),
                            {
                                started = true
                                paused = false
                            },
                            size = CircleSize,
                            iconSize = IconSize,
                        )
                    } else {
                        CircleButton(
                            ViewerSymbols.Pause,
                            stringResource(Res.string.viewer_pause),
                            { paused = true },
                            Modifier.align(Alignment.BottomCenter).padding(EdgePadding / 2),
                        )
                    }
                }
                if (live && scale == 1f) {
                    LiveButton(
                        onTap = { started = !started },
                        onHold = { held = it },
                        modifier = Modifier.align(Alignment.TopStart).padding(EdgePadding / 2),
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = PhotoPackColors.Brown, textAlign = TextAlign.Center, modifier = Modifier.padding(EdgePadding))
}

/** The LIVE button on the picture: a tap plays the video once, holding it plays for as long as it is held. */
@Composable
private fun LiveButton(onTap: () -> Unit, onHold: (Boolean) -> Unit, modifier: Modifier) {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val label = stringResource(Res.string.viewer_live)
    DisposableEffect(Unit) { onDispose { hold(false) } }
    Row(
        modifier
            .pill()
            .semantics { contentDescription = label }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            hold(false)
                        }
                    },
                    onLongPress = { hold(true) },
                    onTap = { tap() },
                )
            }
            .padding(horizontal = EdgePadding / 2, vertical = EdgePadding / 4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4),
    ) {
        Icon(ViewerSymbols.Live, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(SmallIconSize))
        Text(label, color = PhotoPackColors.Brown, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * Where the player gets the video. With a remembered login it streams from the server with the session of that login.
 * A login that is not remembered is not in the store: the whole file is then fetched into the cache first.
 */
private suspend fun mediaSource(services: AppServices, photo: Photo, cache: String): MediaSource? {
    val part = if (photo.kind == MediaKind.Live) "live" else "original"
    val path = "/photos/${photo.id.encodeURLPathPart()}/$part"
    val baseUrl = services.store.read(LoginKeys.BaseUrl)
    val sid = services.store.read(LoginKeys.SessionId)
    if (baseUrl != null && sid != null) {
        val headers = mutableMapOf("Cookie" to "id=$sid")
        headers += deviceHeaders(services.store)
        services.store.read(LoginKeys.SynoToken)?.let { headers["X-SYNO-TOKEN"] = it }
        return MediaSource(baseUrl.trimEnd('/') + "/photopack/api/v1" + path, headers)
    }
    return withContext(Dispatchers.Default) {
        val name = "$cache/${photo.id.filter { it.isLetterOrDigit() }}-$part"
        listOf("$name.mov", "$name.mp4").firstOrNull { SystemFileSystem.exists(Path(it)) }?.let { return@withContext MediaSource(it) }
        val reply = services.api.send(HttpMethod.Get, path)
        if (reply == null || reply.first != 200) return@withContext null
        val bytes = reply.second
        // The players go by the ending of the name; a QuickTime file says so in its first bytes.
        val quickTime = bytes.size > 12 && bytes.decodeToString(8, 10) == "qt"
        val file = name + if (quickTime) ".mov" else ".mp4"
        try {
            SystemFileSystem.createDirectories(Path(cache))
            SystemFileSystem.sink(Path("$file.part")).buffered().use { it.write(bytes) }
            SystemFileSystem.atomicMove(Path("$file.part"), Path(file))
            MediaSource(file)
        } catch (e: Exception) {
            null
        }
    }
}

private fun deleteFiles(folder: String) {
    try {
        val path = Path(folder)
        if (!SystemFileSystem.exists(path)) return
        SystemFileSystem.list(path).forEach { SystemFileSystem.delete(it, mustExist = false) }
    } catch (e: Exception) {
        // The phone empties its cache itself when it needs the room.
    }
}

/** Material Symbols outlined, 24 px (see [Symbols]). */
internal object ViewerSymbols {
    val More: ImageVector by lazy {
        materialSymbol("more_horiz", "M240-400q-33 0-56.5-23.5T160-480q0-33 23.5-56.5T240-560q33 0 56.5 23.5T320-480q0 33-23.5 56.5T240-400Zm240 0q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-480q0 33-23.5 56.5T480-400Zm240 0q-33 0-56.5-23.5T640-480q0-33 23.5-56.5T720-560q33 0 56.5 23.5T800-480q0 33-23.5 56.5T720-400Z")
    }
    val Heart: ImageVector by lazy {
        materialSymbol("favorite", "m480-120-58-52q-101-91-167-157T150-447.5Q111-500 95.5-544T80-634q0-94 63-157t157-63q52 0 99 22t81 62q34-40 81-62t99-22q94 0 157 63t63 157q0 46-15.5 90T810-447.5Q771-395 705-329T538-172l-58 52Zm0-108q96-86 158-147.5t98-107q36-45.5 50-81t14-70.5q0-60-40-100t-100-40q-47 0-87 26.5T518-680h-76q-15-41-55-67.5T300-774q-60 0-100 40t-40 100q0 35 14 70.5t50 81q36 45.5 98 107T480-228Zm0-273Z")
    }
    val HeartFilled: ImageVector by lazy {
        materialSymbol("favorite_fill1", "m480-120-58-52q-101-91-167-157T150-447.5Q111-500 95.5-544T80-634q0-94 63-157t157-63q52 0 99 22t81 62q34-40 81-62t99-22q94 0 157 63t63 157q0 46-15.5 90T810-447.5Q771-395 705-329T538-172l-58 52Z")
    }
    val Crop: ImageVector by lazy {
        // Two corners and two arrows, as the iPhone's own Crop button.
        materialSymbol("crop_rotate_ios", "M159-640h450a29 29 0 0 1 0 58H159a29 29 0 0 1 0-58ZM312-796a29 29 0 0 1 58 0v447a29 29 0 0 1-58 0ZM341-378h460a29 29 0 0 1 0 58H341a29 29 0 0 1 0-58ZM582-611a29 29 0 0 1 58 0v447a29 29 0 0 1-58 0ZM627-875a192 192 0 0 1 192 192v69a26 26 0 0 1-52 0v-69a140 140 0 0 0-140-140ZM506-849L627-922v146ZM333-85a192 192 0 0 1-192-192v-69a26 26 0 0 1 52 0v69a140 140 0 0 0 140 140ZM454-111L333-38v-146Z")
    }
    val Delete: ImageVector by lazy {
        materialSymbol("delete", "M280-120q-33 0-56.5-23.5T200-200v-520h-40v-80h200v-40h240v40h200v80h-40v520q0 33-23.5 56.5T680-120H280Zm400-600H280v520h400v-520ZM360-280h80v-360h-80v360Zm160 0h80v-360h-80v360ZM280-720v520-520Z")
    }
    val Play: ImageVector by lazy {
        materialSymbol("play_arrow", "M320-200v-560l440 280-440 280Zm80-280Zm0 134 210-134-210-134v268Z")
    }
    val Pause: ImageVector by lazy {
        materialSymbol("pause", "M520-200v-560h240v560H520Zm-320 0v-560h240v560H200Zm400-80h80v-400h-80v400Zm-320 0h80v-400h-80v400Zm0-400v400-400Zm320 0v400-400Z")
    }
    val Live: ImageVector by lazy {
        materialSymbol("motion_photos_on", "M480-80q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-43 9-84.5t26-80.5l62 62q-8 26-12.5 51.5T160-480q0 134 93 227t227 93q134 0 227-93t93-227q0-134-93-227t-227-93q-27 0-52.5 4.5T377-783l-61-61q40-18 80-27t84-9q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80ZM220-680q-25 0-42.5-17.5T160-740q0-25 17.5-42.5T220-800q25 0 42.5 17.5T280-740q0 25-17.5 42.5T220-680Zm260 200Z")
    }
}
