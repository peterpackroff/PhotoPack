package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.net.Storage
import io.github.vandmollevej.photopack.net.storage
import io.github.vandmollevej.photopack.net.storageTold
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.vandmollevej.photopack.domain.MediaKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import androidx.compose.foundation.layout.ColumnScope
import io.github.vandmollevej.photopack.net.PhotoOpen
import io.github.vandmollevej.photopack.net.PushOpen
import io.github.vandmollevej.photopack.net.notifications
import androidx.compose.ui.geometry.Rect
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.net.ApiResult
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.vandmollevej.photopack.domain.byTime
import io.github.vandmollevej.photopack.domain.favouritesFirst
import io.github.vandmollevej.photopack.domain.AlbumOrder
import io.github.vandmollevej.photopack.domain.AlbumSort
import io.github.vandmollevej.photopack.domain.FoundKind
import io.github.vandmollevej.photopack.domain.inside
import io.github.vandmollevej.photopack.domain.sortedFor
import io.github.vandmollevej.photopack.domain.topLevel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import io.github.vandmollevej.photopack.library.AlbumsState
import io.github.vandmollevej.photopack.library.UploadFile
import io.github.vandmollevej.photopack.sync.rfc3339
import io.github.vandmollevej.photopack.resources.album_upload
import io.github.vandmollevej.photopack.resources.album_upload_failed
import io.github.vandmollevej.photopack.resources.album_uploaded
import io.github.vandmollevej.photopack.resources.album_uploading
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import io.github.vandmollevej.photopack.domain.Footer
import io.github.vandmollevej.photopack.domain.FooterItem
import io.github.vandmollevej.photopack.domain.FooterTool
import io.github.vandmollevej.photopack.domain.MAX_ALBUMS
import io.github.vandmollevej.photopack.resources.album_empty
import io.github.vandmollevej.photopack.resources.album_moved
import io.github.vandmollevej.photopack.resources.album_no_write
import io.github.vandmollevej.photopack.resources.album_none
import io.github.vandmollevej.photopack.resources.album_not_moved
import io.github.vandmollevej.photopack.resources.back
import io.github.vandmollevej.photopack.resources.share_big
import io.github.vandmollevej.photopack.resources.tag_no_write
import io.github.vandmollevej.photopack.resources.tag_not_saved
import io.github.vandmollevej.photopack.resources.tag_saved
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.PhotoFilter
import io.github.vandmollevej.photopack.net.TagChange
import io.github.vandmollevej.photopack.people.ApiPeopleSource
import io.github.vandmollevej.photopack.people.FaceImageLoader
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.tappableElement
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.runtime.key
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.pointer.pointerInput
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.resources.camera_denied
import io.github.vandmollevej.photopack.resources.camera_saved
import io.github.vandmollevej.photopack.resources.camera_unavailable
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.domain.MenuActions
import io.github.vandmollevej.photopack.domain.MenuState
import io.github.vandmollevej.photopack.domain.Route
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.domain.Zoom
import io.github.vandmollevej.photopack.domain.groupTimeline
import io.github.vandmollevej.photopack.net.ActionResult
import io.github.vandmollevej.photopack.net.TeamAlbum
import io.github.vandmollevej.photopack.net.revokeFromTeam
import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.resources.action_share
import io.github.vandmollevej.photopack.resources.action_failed
import io.github.vandmollevej.photopack.resources.action_done
import io.github.vandmollevej.photopack.resources.share_done
import io.github.vandmollevej.photopack.resources.team_album_no_photos
import io.github.vandmollevej.photopack.net.PlaceAction
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.ThumbnailResult
import io.github.vandmollevej.photopack.net.deletePhotos
import io.github.vandmollevej.photopack.net.duplicate
import io.github.vandmollevej.photopack.net.setDate
import io.github.vandmollevej.photopack.net.setFavorite
import io.github.vandmollevej.photopack.net.SharingResult
import io.github.vandmollevej.photopack.net.sharePhotoIds
import io.github.vandmollevej.photopack.net.shares
import io.github.vandmollevej.photopack.library.LibraryPhase
import io.github.vandmollevej.photopack.library.LibraryState
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.sort
import io.github.vandmollevej.photopack.resources.album_new
import io.github.vandmollevej.photopack.resources.camera
import io.github.vandmollevej.photopack.resources.camera_photo
import io.github.vandmollevej.photopack.resources.camera_video
import io.github.vandmollevej.photopack.resources.camera_video_saved
import io.github.vandmollevej.photopack.resources.empty_screen
import io.github.vandmollevej.photopack.resources.library_empty
import io.github.vandmollevej.photopack.resources.library_no_folders
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu
import io.github.vandmollevej.photopack.resources.plus
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no sizes have been given yet. These are simple placeholders (see docs/DESIGN.md).
private val ButtonWidth = 96.dp

/** Where the left column is kept on the phone. */
private const val FooterKey = "photopack.footer"

/** Set once the phone has been asked for leave to show messages. */
private const val NOTICES_ASKED = "notices.asked"
private const val RecentViewedKey = "recentViewed"
private const val AlbumSortKey = "album-sort"

/**
 * The shell of the app: a burger button and the buttons of the left column at the bottom left (Photos, Albums and Delte to
 * begin with; holding one edits the column), a round camera button at the bottom right, and a plus above the column while
 * photos are marked (requirements R38, R44, R46, R65). The burger button opens the menu: a box in the middle of the screen
 * ([MenuOverlay]). The screen behind a box is blurred.
 */
@Composable
fun AppShell(services: AppServices, onLogout: () -> Unit = {}, startRoute: Route? = null) {
    val library = services.library
    val albums = services.albums
    val thumbnails = services.thumbnails
    var tab by remember { mutableStateOf(FooterTool.Photos) }
    var openAlbum by remember { mutableStateOf<FooterItem.Pinned?>(null) }
    var footer by remember { mutableStateOf(Footer.decode(services.store.read(FooterKey))) }
    var editing by remember { mutableStateOf(false) }
    val drag = remember { FooterDrag() }
    var menuState by remember { mutableStateOf(MenuState()) }
    var plusBox by remember { mutableStateOf<PlusBox?>(null) }
    var route by remember { mutableStateOf(startRoute) }
    var sharing by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newShare by remember { mutableStateOf(false) }
    // The album that is shared whole, when it is, and the folder of a shared album that is open.
    var sharingAlbum by remember { mutableStateOf<Album?>(null) }
    var openShared by remember { mutableStateOf<SharedPlace?>(null) }
    var teamBox by remember { mutableStateOf<TeamBox?>(null) }
    // What the filter box of an open album shows of it, and how.
    // The gallery opens as chosen under Settings; what is changed in it afterwards does not change that choice.
    val gallery by services.sync.settings.collectAsState()
    var albumView by remember { mutableStateOf(LibraryView(mode = gallery.galleryMode)) }
    var albumViewOpen by remember { mutableStateOf(false) }
    var albumSort by remember { mutableStateOf(AlbumOrder.of(services.store.read(AlbumSortKey))) }
    var selection by remember { mutableStateOf(Selection()) }
    var viewing by remember { mutableStateOf<Photo?>(null) }
    // The photos that the page of the favorites shows, in its order: the large picture pages through these there.
    var favouriteOrder by remember { mutableStateOf(emptyList<String>()) }
    // The photos of the page that the large picture was opened from, such as a person or a place.
    var pageOrder by remember { mutableStateOf(emptyList<Photo>()) }
    var tagging by remember { mutableStateOf<Photo?>(null) }
    var cropping by remember { mutableStateOf<Photo?>(null) }
    // Goes up after every change of a photo, so that the details under the large picture are read again.
    var revision by remember { mutableStateOf(0) }
    // The search at the top of Photos: what is typed, what is searched among, and what of the found is open.
    var searchText by remember { mutableStateOf("") }
    var searchKind by remember { mutableStateOf<SearchKind?>(null) }
    var foundPerson by remember { mutableStateOf<Person?>(null) }
    var foundPhotos by remember { mutableStateOf<Pair<String, List<PhotoFilter>>?>(null) }
    var tagMessage by remember { mutableStateOf<String?>(null) }
    var tagChange by remember { mutableStateOf<TagChange?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var routeRun by remember { mutableStateOf(0) }
    // The photos of the person page that is open, so that the plus can act on the marked ones.
    var pagePhotos by remember { mutableStateOf<List<Photo>>(emptyList()) }
    var pageSharing by remember { mutableStateOf<Set<String>?>(null) }
    var period by remember { mutableStateOf<Zoom?>(null) }
    var jumpTo by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf(LibraryView(mode = gallery.galleryMode)) }
    LaunchedEffect(gallery.galleryMode) {
        view = view.copy(mode = gallery.galleryMode)
        albumView = albumView.copy(mode = gallery.galleryMode)
    }
    // What the plus box works on: the marked photos, or the one that is open.
    var actionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    val copyImage = rememberImageCopier()
    val saver = rememberMediaSaver()
    var download by remember { mutableStateOf<DownloadStep?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var sortOpen by remember { mutableStateOf(false) }
    var sortPart by remember { mutableStateOf(SortPart.All) }
    // What was last looked at and last shared, for the cards of the search page.
    var viewedIds by remember { mutableStateOf(services.store.read(RecentViewedKey)?.split(',').orEmpty()) }
    var sharedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var foundList by remember { mutableStateOf<Pair<String, List<Photo>>?>(null) }
    // The place that was tapped above a picture.
    var tappedPlace by remember { mutableStateOf<String?>(null) }
    var mapped by remember { mutableStateOf<Photo?>(null) }
    LaunchedEffect(viewing) {
        val id = viewing?.id ?: return@LaunchedEffect
        viewedIds = (listOf(id) + (viewedIds - id)).take(30)
        services.store.write(RecentViewedKey, viewedIds.joinToString(","))
    }
    LaunchedEffect(searchOpen) {
        if (!searchOpen) return@LaunchedEffect
        val newest = (services.api.shares(withMe = false) as? SharingResult.Ok)?.value?.firstOrNull() ?: return@LaunchedEffect
        sharedIds = (services.api.sharePhotoIds(newest.id) as? SharingResult.Ok)?.value.orEmpty()
    }
    val searching = searchOpen || searchText.isNotBlank() || searchKind != null
    val searchable = rememberSearchable(services, searching)
    val scope = rememberCoroutineScope()
    val peopleSource = remember(services.api) { ApiPeopleSource(services.api) }
    val faces = remember(peopleSource) { FaceImageLoader<ImageBitmap>(peopleSource, decode = ::decodeImage, weigh = ImageBitmap::memoryBytes) }
    LaunchedEffect(actionMessage) {
        if (actionMessage != null) {
            delay(8000)
            actionMessage = null
        }
    }
    LaunchedEffect(tagChange, tagMessage) {
        if (tagChange != null || tagMessage != null) {
            delay(8000)
            tagChange = null
            tagMessage = null
        }
    }
    var cameraMessage by remember { mutableStateOf<StringResource?>(null) }
    val camera = rememberCameraLauncher { result ->
        if (result == CameraResult.Saved || result == CameraResult.VideoSaved) services.sync.cameraTaken()
        cameraMessage = when (result) {
            CameraResult.Saved -> Res.string.camera_saved
            CameraResult.VideoSaved -> Res.string.camera_video_saved
            CameraResult.PermissionDenied -> Res.string.camera_denied
            CameraResult.Unavailable -> Res.string.camera_unavailable
            CameraResult.Cancelled -> null
        }
    }
    // Where the phone's camera cannot switch itself, the button first asks: photo or video.
    var cameraChoice by remember { mutableStateOf(false) }
    val openCamera: () -> Unit = { if (cameraHasVideoSwitch) camera(false) else cameraChoice = true }
    LaunchedEffect(cameraMessage) {
        if (cameraMessage != null) {
            delay(6000)
            cameraMessage = null
        }
    }
    val state by library.state.collectAsState()
    // What Delte shows: every photo of the shared folders of the NAS, not those in a user's own home.
    val sharedPhotos = remember(state.photos, state.folders) {
        val shared = state.folders.filter { it.kind == "shared" }.map { it.id }.toSet()
        state.photos.filter { it.folderId in shared }
    }
    val albumsState by albums.state.collectAsState()
    // The box of the plus of an open album.
    var uploadOpen by remember { mutableStateOf(false) }
    var uploadTo by remember { mutableStateOf<FooterItem.Pinned?>(null) }
    val openPicker = rememberPhotoPicker { picked ->
        uploadTo?.let { target ->
            albums.upload(
                target.folderId,
                target.path,
                picked.map { UploadFile(it.path, it.name, it.size, rfc3339(it.takenAtEpochMillis)) },
                release = { SystemFileSystem.delete(Path(it.path), mustExist = false) },
            )
        }
    }
    LaunchedEffect(albumsState.moved, albumsState.failure, albumsState.uploaded) {
        if (albumsState.moved != null || albumsState.failure != null || albumsState.uploaded != null) {
            delay(8000)
            albums.clearMessage()
        }
    }
    LaunchedEffect(albums, tab, editing, plusBox) {
        val pinned = footer.items.any { it is FooterItem.Pinned }
        if (tab == FooterTool.Albums || editing || plusBox == PlusBox.PickAlbum || pinned) albums.refresh()
    }
    val actions = remember(onLogout) { MenuActions(onOpen = { route = it }, onLogOut = onLogout) }

    // Narrows the photos to one person, or back to all; the list changes when their photos are known.
    fun choosePerson(person: Person?) {
        selection = Selection()
        if (person == null) {
            view = view.copy(person = null, personPhotos = emptySet())
        } else {
            scope.launch {
                val ids = photosOf(services, person).map { it.id }.toSet()
                view = view.copy(person = person.id, personPhotos = ids)
            }
        }
    }
    fun show(next: FooterTool) {
        tab = next
        openAlbum = null
        openShared = null
        uploadOpen = false
        albums.close()
        selection = Selection()
        albumViewOpen = false
    }
    // Another album starts with everything shown; the view and the order stay.
    fun showAll() {
        albumViewOpen = false
        albumView = albumView.copy(filter = ItemFilter.All, team = "", person = null, personPhotos = emptySet())
    }
    fun openPinned(album: FooterItem.Pinned) {
        tab = FooterTool.Albums
        openAlbum = album
        openShared = null
        uploadOpen = false
        selection = Selection()
        showAll()
        albums.open(album.folderId, album.path)
    }
    fun openSharedAlbum(album: TeamAlbum, sub: String) {
        tab = FooterTool.Albums
        openAlbum = null
        openShared = SharedPlace(album.group, sub)
        uploadOpen = false
        selection = Selection()
        showAll()
        albums.open(album.folderId, sub)
    }
    // Back goes one folder up, and from the top of a shared album to the list of albums.
    fun closeShared(album: TeamAlbum, sub: String) {
        if (sub.isEmpty()) show(FooterTool.Albums) else openSharedAlbum(album, sub.substringBeforeLast('/', ""))
    }
    // Asked for at the start, and again when something has been uploaded or could not be.
    var storageNotice by remember { mutableStateOf<Storage?>(null) }
    val uploads by services.sync.engine.state.collectAsState()
    var storageAsked by remember { mutableStateOf<List<Any?>?>(null) }
    LaunchedEffect(uploads.running, uploads.problem, albumsState.uploaded, albumsState.failure) {
        val now = listOf(uploads.uploaded, uploads.problem, albumsState.uploaded, albumsState.failure)
        if (uploads.running || now == storageAsked) return@LaunchedEffect
        val room = services.api.storage()
        // Not before the answer: a new round that cuts the question off must ask again.
        storageAsked = now
        if (room?.notice != null) storageNotice = room
    }
    // The address of the phone can change, so it is given again at every start when any message is wanted, once the phone has
    // been asked for leave after the setup.
    val tellPhone = rememberTellPhone(services)
    LaunchedEffect(services) {
        if (services.store.read(NOTICES_ASKED) == null) return@LaunchedEffect
        val saved = services.api.notifications()
        if (saved != null && saved.push.isNotEmpty()) tellPhone(saved.android) {}
    }
    // A tap on a notification opens its folder.
    val wanted by PushOpen.wanted.collectAsState()
    LaunchedEffect(wanted) {
        val folder = wanted ?: return@LaunchedEffect
        PushOpen.wanted.value = null
        route = null
        if (folder.path.isEmpty()) show(FooterTool.Photos)
        else openPinned(FooterItem.Pinned(folder.folderId, folder.path, folder.path.substringAfterLast('/'), null))
    }
    // A tap on a widget opens its photo, as soon as the library has it.
    val wantedPhoto by PhotoOpen.wanted.collectAsState()
    LaunchedEffect(wantedPhoto, state.photos) {
        val id = wantedPhoto ?: return@LaunchedEffect
        val photo = state.photos.firstOrNull { it.id == id } ?: return@LaunchedEffect
        PhotoOpen.wanted.value = null
        route = null
        show(FooterTool.Photos)
        viewing = photo
    }
    fun sortAlbums(next: AlbumSort) {
        albumSort = albumSort.chose(next)
        services.store.write(AlbumSortKey, albumSort.stored)
    }
    // Back goes one folder up, and from a folder at the top to the list of albums.
    fun closeAlbum(album: FooterItem.Pinned) {
        val parent = albumsState.albums.firstOrNull { it.folderId == album.folderId && it.path == album.path.substringBeforeLast('/', "") }
        if (parent == null) show(FooterTool.Albums) else openPinned(FooterItem.Pinned(parent.folderId, parent.path, parent.title, parent.covers.firstOrNull()))
    }
    fun keep(next: Footer) {
        if (next != footer) {
            footer = next
            services.store.write(FooterKey, next.encode())
        }
    }
    fun drop(reach: Float) {
        keep(drag.dropped(footer, reach))
    }
    val reach = with(LocalDensity.current) { CircleSize.toPx() }
    // Where the left column begins, from the top of the screen: the burger menu lies above it.
    // The search and the filter of Albums, each a box.
    var albumSearchOpen by remember { mutableStateOf(false) }
    var albumFilterOpen by remember { mutableStateOf(false) }
    var albumText by remember { mutableStateOf("") }
    var albumKind by remember { mutableStateOf<SearchKind?>(null) }
    val closeAlbumSearch = {
        albumSearchOpen = false
        albumFilterOpen = false
        albumText = ""
    }
    val albumBoxOpen = albumSearchOpen || albumFilterOpen
    // Geotags, the search and the recycle bin are boxes over the app, so what is behind them is blurred as behind the other boxes.
    val boxOpen = menuState.isOpen || plusBox != null || sortOpen || searchOpen || albumBoxOpen || albumViewOpen || teamBox != null || route == Route.Geotags || route == Route.RecycleBin || cameraChoice || tappedPlace != null || mapped != null
    val sharedAlbum = openShared?.let { place -> albumsState.team.albums.firstOrNull { it.group == place.group } }
    // The photos that the screen shows now: those of the open album, or all of them.
    val shown = if (openAlbum != null || openShared != null) albumsState.photos else state.photos
    // A page with an arrow back covers the left column and the camera (the owner, 2026-12-30).
    val onPage = tab == FooterTool.Albums && (openAlbum != null || sharedAlbum != null)
    val footerHeight = if (onPage) BottomPadding else (CircleSize + 12.dp) * (footer.items.size + 2) + BottomPadding * 2

    // What a shortcut opens, from the left column or from the search of Albums.
    fun openShortcut(item: FooterItem) {
        when (item) {
            is FooterItem.Tool -> item.tool.route?.let { route = it } ?: show(item.tool)
            is FooterItem.Pinned -> openPinned(item)
            is FooterItem.Found -> when (item.kind) {
                FoundKind.Person -> foundPerson = Person(item.id, item.name, 0, 0, item.extra.ifEmpty { null })
                FoundKind.Place -> foundPhotos = item.name to listOf(PhotoFilter(country = item.id, place = item.extra.ifEmpty { null }))
                FoundKind.Tag -> foundPhotos = item.name to listOf(PhotoFilter(tag = item.id))
            }
        }
    }

    // The column and the ground round it take every touch, so none gets through to the photos below. The plus is the
    // top one: a new album on Albums, and what can be done with the marked photos. A page has its plus at the top.
    val plus = when {
        editing -> null
        selection.isSelecting && tab != FooterTool.Shared -> Res.string.plus to PlusBox.Actions
        tab == FooterTool.Albums && openAlbum == null && openShared == null -> Res.string.album_new to PlusBox.NewAlbum
        else -> null
    }
    // A pinned album shows the first photo it has now: photos get new ids when they are moved.
    val shownFooter = Footer(
        footer.items.map { kept ->
            if (kept is FooterItem.Pinned) {
                val now = albumsState.albums.firstOrNull { it.folderId == kept.folderId && it.path == kept.path }
                if (now == null) kept else kept.copy(cover = now.covers.firstOrNull())
            } else {
                kept
            }
        },
    )
    // The buttons at the bottom are glass: they blur the photos behind them.
    val glass = rememberHazeState()
    // The photos go on under the status bar and the top buttons, with the brown fade over them.
    val topGlass = rememberHazeState()
    val statusTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val barHeight = statusTop + TopButtonSize + EdgePadding
    // Over the home indicator of an iPhone as the iPhone's own buttons are, but above the navigation buttons of Android.
    val underButtons = WindowInsets.tappableElement.only(WindowInsetsSides.Bottom)
    // The plus at the top of a page: what can be done with the marked photos, or else the plus of the open album.
    val pagePlus: @Composable () -> Unit = {
        CircleButton(
            Symbols.Add,
            stringResource(Res.string.plus),
            onClick = {
                menuState = menuState.dismissed()
                if (selection.isSelecting) {
                    actionIds = selection.ids
                    plusBox = PlusBox.Actions
                } else {
                    uploadOpen = true
                }
            },
        )
    }
    Box(Modifier.fillMaxSize().background(PhotoPackColors.Cream)) {
        // Everything behind a box is blurred while it is open.
        val back = openAlbum?.takeIf { tab == FooterTool.Albums }
        if (back != null) SystemBack { closeAlbum(back) }
        val place = openShared?.takeIf { tab == FooterTool.Albums }
        if (place != null && sharedAlbum != null) SystemBack { closeShared(sharedAlbum, place.sub) }
        if (searchOpen) {
            SystemBack {
                searchOpen = false
                searchText = ""
                searchKind = null
            }
        }
        val swipe = when {
            back != null -> Modifier.swipeBack { closeAlbum(back) }
            place != null && sharedAlbum != null -> Modifier.swipeBack { closeShared(sharedAlbum, place.sub) }
            else -> Modifier
        }
        val sharingBox = route == Route.Sharing && sharing.isNotEmpty()
        // What lies over every screen of the shell, and what lies over the start page only. Both are blurred the same way.
        val overAll = menuState.isOpen || storageNotice != null || plusBox != null || teamBox != null || tagging != null || sharingBox || download != null
        val overShell = overAll || boxOpen || uploadOpen
        Box(Modifier.fillMaxSize().veiled(overShell).then(swipe)) {
            // The buttons at the top stay clear of the status bar, or they cannot be reached.
            Box(Modifier.fillMaxSize().hazeSource(glass).background(PhotoPackColors.Cream).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                val album = openAlbum
                if (tab == FooterTool.Photos) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            if (state.photos.isNotEmpty()) {
                                Column(Modifier.fillMaxSize()) {
                                    // The photos that came before a failure stay, and the failure is said above them.
                                    if (state.phase == LibraryPhase.Failed) {
                                        LibraryMessage(state, onRetry = library::retry, modifier = Modifier.padding(top = barHeight).padding(EdgePadding))
                                    }
                                    val shown = remember(state.photos, view) { view.apply(state.photos) }
                                    // Android shows the note until it is closed, when there are HEIC photos.
                                    var noteClosed by remember { mutableStateOf(services.store.read(HeicNoteClosed) != null) }
                                    val hasHeic = remember(state.photos) { state.photos.any { it.heic } }
                                    val note = convertsHeic && !noteClosed && hasHeic
                                    if (note) {
                                        HeicNote(
                                            onClose = {
                                                services.store.write(HeicNoteClosed, "true")
                                                noteClosed = true
                                            },
                                            modifier = Modifier.padding(top = if (state.phase == LibraryPhase.Failed) 0.dp else barHeight).padding(horizontal = EdgePadding),
                                        )
                                    }
                                    if (shown.isEmpty()) {
                                        Text(stringResource(Res.string.search_nothing), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = TextInset).padding(top = if (state.phase == LibraryPhase.Failed) 0.dp else barHeight).padding(EdgePadding))
                                    }
                                    PhotoOverview(
                                        photos = shown,
                                        oldestFirst = view.oldestFirst,
                                        favouritesFirst = view.favouritesFirst,
                                        order = listOf(view.byAdded, view.filter, view.team, view.person, view.screenshots),
                                        mode = view.mode,
                                        selection = selection,
                                        onSelectionChange = { selection = it },
                                        thumbnails = thumbnails,
                                        onOpen = { photo ->
                                            // As on the iPhone: a year opens its months, and a month all photos at that place.
                                            val at = period
                                            if (at == null) {
                                                viewing = state.photos.firstOrNull { it.id == photo.id } ?: photo
                                            } else {
                                                jumpTo = groupTimeline(listOf(photo), at).first().key
                                                period = if (at == Zoom.Year) Zoom.Month else null
                                            }
                                        },
                                        jumpTo = jumpTo,
                                        onJumped = { jumpTo = null },
                                        bottomPadding = footerHeight,
                                        modifier = Modifier.weight(1f).hazeSource(topGlass),
                                        // Under a message the photos begin where it ends.
                                        topPadding = if (state.phase == LibraryPhase.Failed || shown.isEmpty() || note) 0.dp else barHeight,
                                        period = period,
                                    )
                                }
                            } else if (state.phase == LibraryPhase.Loading || (state.phase == LibraryPhase.Ready && !state.complete)) {
                                SkeletonGrid(3, padding = PaddingValues(top = barHeight))
                            } else {
                                LibraryMessage(state, onRetry = library::retry, modifier = Modifier.align(if (state.phase == LibraryPhase.Failed) Alignment.TopStart else Alignment.Center).padding(top = barHeight).padding(EdgePadding))
                            }
                        }
                        TopFade(topGlass, statusTop)
                        LibraryBar(
                            filtered = view.filter != ItemFilter.All || view.person != null,
                            onSort = { sortOpen = true },
                            onSearch = {
                                selection = Selection()
                                searchOpen = true
                            },
                            modifier = Modifier.padding(top = statusTop),
                        )
                    }
                } else if (tab == FooterTool.Albums && album != null) {
                    val inside = albumsState.albums.inside(album.folderId, album.path).sortedFor(albumSort)
                    // An album with folders in it shows those, and after the last of them the photos that lie in the album
                    // itself, in one list that scrolls as a whole.
                    PhotoOverview(
                        photos = remember(albumsState.photos, albumView) { albumView.apply(albumsState.photos) },
                        oldestFirst = albumView.oldestFirst,
                        favouritesFirst = albumView.favouritesFirst,
                        mode = albumView.mode,
                        page = album.folderId to album.path,
                        selection = selection,
                        onSelectionChange = { selection = it },
                        thumbnails = thumbnails,
                        onOpen = { viewing = it },
                        bottomPadding = footerHeight,
                        modifier = Modifier.hazeSource(topGlass),
                        topPadding = barHeight,
                        order = listOf(albumSort, albumView.byAdded, albumView.filter, albumView.team, albumView.person, albumView.screenshots),
                        top = albumRows(inside, thumbnails) { openPinned(FooterItem.Pinned(it.folderId, it.path, it.title, it.covers.firstOrNull())) },
                    )
                    TopFade(topGlass, statusTop)
                    Row(
                        Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, top = statusTop),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onClick = { closeAlbum(album) })
                        PageTitle(albumsState.albums.firstOrNull { it.folderId == album.folderId && it.path == album.path }?.title ?: album.title, Modifier.weight(1f))
                        pagePlus()
                        AlbumViewButton(albumViewOpen, albumView) { albumViewOpen = true }
                    }
                    if (albumsState.photosLoading && albumsState.photos.isEmpty()) {
                        if (inside.isEmpty()) SkeletonGrid(3, padding = PaddingValues(top = barHeight))
                    } else if (albumsState.photos.isEmpty() && inside.isEmpty()) {
                        Text(
                            stringResource(Res.string.album_empty),
                            color = PhotoPackColors.Brown,
                            modifier = Modifier.align(Alignment.Center).padding(EdgePadding),
                        )
                        // Only an album with nothing in it can be deleted, by one who may write in it.
                        val own = albumsState.albums.firstOrNull { it.folderId == album.folderId && it.path == album.path }
                        if (own?.writable == true && albumsState.failure == null) {
                            DeleteAlbumButton(
                                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(underButtons).padding(BottomPadding),
                                onClick = {
                                    albums.delete(album.folderId, album.path) {
                                        keep(footer.remove(album.key))
                                        closeAlbum(album)
                                    }
                                },
                            )
                        }
                    }
                } else if (tab == FooterTool.Albums && place != null && sharedAlbum != null) {
                    SharedAlbumPage(
                        services = services,
                        album = sharedAlbum,
                        sub = place.sub,
                        photos = remember(albumsState.photos, albumView) { albumView.apply(albumsState.photos) },
                        loading = albumsState.photosLoading,
                        mode = albumView.mode,
                        oldestFirst = albumView.oldestFirst,
                        favouritesFirst = albumView.favouritesFirst,
                        order = listOf(albumView.byAdded, albumView.filter, albumView.team, albumView.person, albumView.screenshots),
                        selection = selection,
                        onSelectionChange = { selection = it },
                        onOpen = { viewing = it },
                        onFolder = { openSharedAlbum(sharedAlbum, it) },
                        onBack = { closeShared(sharedAlbum, place.sub) },
                        onBox = { teamBox = it },
                        glass = topGlass,
                        statusTop = statusTop,
                        barHeight = barHeight,
                        bottomPadding = footerHeight,
                        modeButton = {
                            if (selection.isSelecting) pagePlus()
                            AlbumViewButton(albumViewOpen, albumView) { albumViewOpen = true }
                        },
                    )
                } else if (tab == FooterTool.Albums) {
                    // The filter and the search stand at the top, as over the photos, and what went wrong right under them.
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            if (albumsState.albums.isEmpty() && albumsState.team.albums.isEmpty()) {
                                if (albumsState.loading) {
                                    SkeletonGrid(2, name = true, gap = 16.dp, padding = PaddingValues(start = EdgePadding, top = barHeight, end = EdgePadding))
                                } else {
                                    Column(Modifier.padding(top = barHeight).padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                        NoAlbums(albumsState, albums::refresh)
                                    }
                                }
                            } else {
                                AlbumGrid(
                                    albumsState.albums.topLevel().sortedFor(albumSort),
                                    thumbnails,
                                    onOpen = { openPinned(FooterItem.Pinned(it.folderId, it.path, it.title, it.covers.firstOrNull())) },
                                    modifier = Modifier.fillMaxSize().hazeSource(topGlass),
                                    contentPadding = PaddingValues(start = EdgePadding, top = barHeight, end = EdgePadding, bottom = footerHeight),
                                    shared = albumsState.team.albums,
                                    onOpenShared = { openSharedAlbum(it, "") },
                                    order = albumSort,
                                )
                            }
                        }
                        TopFade(topGlass, statusTop)
                        LibraryBar(
                            onSort = { albumFilterOpen = true },
                            onSearch = { albumSearchOpen = true },
                            sorting = albumKind != null,
                            modifier = Modifier.padding(top = statusTop),
                        )
                    }
                } else if (tab == FooterTool.Shared) {
                    if (sharedPhotos.isNotEmpty()) {
                        PhotoOverview(
                            photos = sharedPhotos,
                            mode = view.mode,
                            selection = Selection(),
                            onSelectionChange = {},
                            thumbnails = thumbnails,
                            onOpen = { viewing = it },
                            bottomPadding = footerHeight,
                            modifier = Modifier.hazeSource(topGlass),
                            topPadding = statusTop,
                        )
                        TopFade(topGlass, statusTop)
                    } else {
                        ShareButton(
                            Modifier.align(Alignment.BottomEnd).windowInsetsPadding(underButtons).padding(BottomPadding),
                            onClick = {
                                newShare = true
                                route = Route.Sharing
                            },
                        )
                    }
                } else {
                    Text(stringResource(Res.string.empty_screen), color = PhotoPackColors.Brown, modifier = Modifier.align(Alignment.Center))
                }
            }

            if (editing) {
                FooterEditor(services, albumsState.albums, thumbnails, rememberSearchable(services, true), faces, albumSort, ::sortAlbums, drag, onAdd = { keep(footer.add(it)) }, onDrop = { drop(reach) }, onDone = { editing = false },
                    noAlbums = if (albumsState.albums.isEmpty()) {
                        { modifier -> Box(modifier) { NoAlbums(albumsState, albums::refresh) } }
                    } else {
                        null
                    },
                )
            }

            if (!editing) {
                val moved = albumsState.moved
                val failure = albumsState.failure
                // Photos already says why the library could not be read; the same is not said twice.
                val saidAbove = tab == FooterTool.Photos && state.phase == LibraryPhase.Failed && failure?.problem == state.problem
                // The page of albums says at the top why its list could not be read.
                val saidOnAlbums = tab == FooterTool.Albums && openAlbum == null && albumsState.albums.isEmpty() && failure == albumsState.listFailure
                val message = when {
                    failure != null && !saidAbove && !saidOnAlbums -> failure.message ?: stringResource(failure.problem.sentence())
                    albumsState.uploading > 0 -> stringResource(Res.string.album_uploading, albumsState.uploading)
                    albumsState.uploaded?.let { it.failed > 0 } == true ->
                        stringResource(Res.string.album_upload_failed, albumsState.uploaded!!.sent, albumsState.uploaded!!.failed)
                    albumsState.uploaded != null -> stringResource(Res.string.album_uploaded, albumsState.uploaded!!.sent)
                    moved != null && moved.failed > 0 && moved.reason == "no write access" -> stringResource(Res.string.album_no_write)
                    moved != null && moved.failed > 0 -> stringResource(Res.string.album_not_moved, moved.failed)
                    moved != null -> stringResource(Res.string.album_moved, moved.moved)
                    actionMessage != null -> actionMessage
                    tagMessage != null -> tagMessage
                    tagChange?.reason == "no write access" -> stringResource(Res.string.tag_no_write)
                    tagChange?.let { it.failed > 0 } == true -> stringResource(Res.string.tag_not_saved, tagChange!!.failed)
                    tagChange != null -> stringResource(Res.string.tag_saved, tagChange!!.tagged)
                    else -> cameraMessage?.let { stringResource(it) }
                }
                message?.let {
                    Text(
                        it,
                        color = PhotoPackColors.Brown,
                        textAlign = TextAlign.End,
                        modifier = Modifier.align(Alignment.BottomEnd).pointerInput(Unit) { detectTapGestures { } }
                            .windowInsetsPadding(underButtons)
                            .padding(end = BottomPadding, bottom = if (onPage) BottomPadding else BottomPadding + CircleSize + EdgePadding)
                            .widthIn(max = 260.dp),
                    )
                }
                if (!onPage) {
                    CameraButton(Modifier.align(Alignment.BottomEnd).pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(underButtons).padding(BottomPadding), onClick = openCamera)
                }
            }
        }

        // The left column.
        val column: @Composable (Modifier, HazeState) -> Unit = { place, under ->
            BoxWithConstraints(
                place
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .windowInsetsPadding(underButtons),
                contentAlignment = Alignment.BottomStart,
            ) {
                // All the places, the burger button and the plus. A column taller than the screen is made smaller to fit.
                val places = 1 + (if (plus != null) 1 else 0) +
                    if (editing) toolRows(footer) + MAX_ALBUMS else footer.items.size
                val shrunk = ((maxHeight - BottomPadding * 2) / ((CircleSize + 12.dp) * places)).coerceAtMost(1f)
                val size = CircleSize * shrunk
                val gap = 12.dp * shrunk
                Column(
                    Modifier
                        .pointerInput(Unit) { detectTapGestures { } }
                        .padding(BottomPadding),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    CompositionLocalProvider(LocalGlass provides under) {
                    plus?.let { (label, box) ->
                        CircleButton(
                            Symbols.Add,
                            stringResource(label),
                            onClick = {
                                menuState = menuState.dismissed()
                                actionIds = selection.ids
                                plusBox = box
                            },
                            size = size,
                            iconSize = IconSize * shrunk,
                        )
                    }
                    CircleButton(
                        Symbols.Menu,
                        stringResource(Res.string.menu),
                        onClick = { if (editing) editing = false else menuState = menuState.toggled() },
                        size = size,
                        iconSize = IconSize * shrunk,
                    )
                    FooterStack(
                        footer = shownFooter,
                        size = size,
                        gap = gap,
                        editing = editing,
                        drag = drag,
                        reach = reach,
                        thumbnails = thumbnails,
                        selected = { item ->
                            when (item) {
                                is FooterItem.Tool -> item.tool == tab && openAlbum == null
                                is FooterItem.Pinned -> item.key == openAlbum?.key
                                is FooterItem.Found -> false
                            }
                        },
                        onClick = { item ->
                            menuState = menuState.dismissed()
                            openShortcut(item)
                        },
                        onHold = {
                            menuState = menuState.dismissed()
                            selection = Selection()
                            editing = true
                        },
                        onRemove = { keep(footer.remove(it)) },
                        onDrop = { drop(reach) },
                    )
                    }
                }
            }
        }
        if (!onPage) column(Modifier.fillMaxSize().veiled(overShell), glass)

        DraggedButton(drag, thumbnails)

        val box = teamBox
        if (box != null && sharedAlbum != null) {
            SystemBack { teamBox = null }
            val sub = openShared?.sub.orEmpty()
            when (box) {
                TeamBox.Plus -> TeamPlusBox(sharedAlbum, sub, onDismiss = { teamBox = null }, onBox = { teamBox = it })
                TeamBox.Invite -> TeamInviteBox(services, sharedAlbum, onDismiss = { teamBox = null })
                TeamBox.NewFolder, TeamBox.Rename -> TeamNameBox(services, box, sharedAlbum, sub, onDismiss = { teamBox = null })
            }
        }

        if (albumBoxOpen) {
            SystemBack { if (albumFilterOpen && albumSearchOpen) albumFilterOpen = false else closeAlbumSearch() }
        }
        if (albumSearchOpen && !albumFilterOpen) {
            val found = rememberSearchable(services, true)
            AlbumSearchBox(
                albumText,
                { albumText = it },
                albumKind,
                onClose = closeAlbumSearch,
                menu = { close ->
                    AlbumFilterRows(services, albumKind, { albumKind = it; albumText = ""; close() }) { person ->
                        close()
                        closeAlbumSearch()
                        scope.launch { foundList = person.name.orEmpty() to photosOf(services, person) }
                    }
                },
            ) { modifier ->
                ShortcutGrid(albumKind ?: SearchKind.Albums, albumText, albumsState.albums, found, thumbnails, faces, albumSort, modifier) { item ->
                    Modifier.clickable(role = Role.Button) {
                        closeAlbumSearch()
                        openShortcut(item)
                    }
                }
            }
        }
        if (albumFilterOpen) {
            FilterBox(
                albumKind,
                albumSort,
                onSort = {
                    sortAlbums(it)
                    albumFilterOpen = false
                },
                onDismiss = { albumFilterOpen = false },
                services = services,
                onPerson = { person ->
                    closeAlbumSearch()
                    scope.launch { foundList = person.name.orEmpty() to photosOf(services, person) }
                },
                onChoose = {
                    albumKind = it
                    albumText = ""
                    albumFilterOpen = false
                    // What is chosen is listed in the search.
                    if (it != null) albumSearchOpen = true
                },
            )
        }

        // The plus of an open album with nothing marked: the same box as the plus of the marked photos.
        val uploadAlbum = openAlbum
        if (uploadOpen && uploadAlbum != null) {
            SystemBack { uploadOpen = false }
            val noPhotos = stringResource(Res.string.team_album_no_photos)
            BoxOverlay({ uploadOpen = false }, cross = false) {
                Stack(Modifier.rowPart().fillMaxWidth()) {
                    if (albumsState.albums.none { "${it.folderId}/${it.path}" == albumsState.open && !it.writable }) {
                        MenuRow(stringResource(Res.string.album_upload)) {
                            uploadOpen = false
                            uploadTo = uploadAlbum
                            openPicker()
                        }
                    }
                    // Shares the whole album; marked photos are shared from the plus box.
                    MenuRow(stringResource(Res.string.action_share), icon = Symbols.Share) {
                        uploadOpen = false
                        if (albumsState.photos.isEmpty()) {
                            actionMessage = noPhotos
                        } else {
                            sharingAlbum = albumsState.albums.firstOrNull { it.folderId == uploadAlbum.folderId && it.path == uploadAlbum.path }
                            sharing = albumsState.photos.map { it.id }.toSet()
                            route = Route.Sharing
                        }
                    }
                }
            }
        }

        if (!sortOpen) sortPart = SortPart.All
        if (searchOpen && !sortOpen) {
            val closeSearch = {
                searchOpen = false
                searchText = ""
                searchKind = null
            }
            val byId = remember(state.photos) { state.photos.associateBy { it.id } }
            SearchPage(
                text = searchText,
                onText = { searchText = it },
                kind = searchKind,
                photos = state.photos,
                places = searchable.places,
                viewed = viewedIds.mapNotNull { byId[it] },
                shared = sharedIds.mapNotNull { byId[it] },
                thumbnails = thumbnails,
                onRecent = { title, list -> foundList = title to list },
                onSuggestion = { foundPhotos = it.title to it.filters },
                onSort = {
                    sortPart = SortPart.Order
                    sortOpen = true
                },
                filterMenu = { close ->
                    PersonChoices(services, view.person) { person ->
                        close()
                        closeSearch()
                        choosePerson(person)
                    }
                    SearchKind.entries.filter { it != SearchKind.People }.forEach {
                        MenuRow(stringResource(it.title), filter = it == searchKind) {
                            searchKind = it.takeIf { k -> k != searchKind }
                            close()
                        }
                    }
                    BoxDivider()
                    FilterLines(
                        view,
                        onView = {
                            view = it
                            selection = Selection()
                        },
                        teamAlbums = albumsState.team.albums,
                        favourites = true,
                        onDone = {
                            close()
                            closeSearch()
                        },
                    )
                },
                filtered = view.filter != ItemFilter.All || view.person != null,
                sorting = false,
                onClose = closeSearch,
                header = {
                    LibraryBar(
                        onSort = {
                            sortPart = SortPart.All
                            sortOpen = true
                        },
                        onSearch = closeSearch,
                        searching = true,
                        bottom = 8.dp,
                    )
                },
            ) { resultsModifier ->
                SearchResults(
                    text = searchText,
                    kind = searchKind,
                    all = searchable,
                    albums = albumsState.albums,
                    thumbnails = thumbnails,
                    faces = faces,
                    // Room for the keyboard, which lies over the box.
                    bottomPadding = WindowInsets.ime.asPaddingValues().calculateBottomPadding(),
                    onPerson = { foundPerson = it },
                    onPlace = {
                        val filter = if (it.ownPlace != null) PhotoFilter(ownPlace = it.ownPlace) else PhotoFilter(country = it.country, place = it.place)
                        foundPhotos = it.title to listOf(filter)
                    },
                    onAlbum = {
                        closeSearch()
                        openPinned(FooterItem.Pinned(it.folderId, it.path, it.title, it.covers.firstOrNull()))
                    },
                    onTag = { foundPhotos = it.name to listOf(PhotoFilter(tag = it.name)) },
                    modifier = resultsModifier,
                )
            }
        }

        if (albumViewOpen && (openAlbum != null || openShared != null)) {
            SortMenu(
                view = albumView,
                onView = {
                    albumView = it
                    selection = Selection()
                },
                onDismiss = { albumViewOpen = false },
                teamAlbums = albumsState.team.albums,
                persons = {
                    PersonChoices(services, albumView.person) { person ->
                        albumViewOpen = false
                        selection = Selection()
                        if (person == null) {
                            albumView = albumView.copy(person = null, personPhotos = emptySet())
                        } else {
                            scope.launch {
                                val ids = photosOf(services, person).map { it.id }.toSet()
                                albumView = albumView.copy(person = person.id, personPhotos = ids)
                            }
                        }
                    }
                },
                // The button stands where the one that opened the box stands, so that the box hangs right under it.
                header = {
                    Row(
                        Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, bottom = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        AlbumViewButton(true, albumView) { albumViewOpen = false }
                    }
                },
                views = { ViewIcons(albumView.mode) { albumView = albumView.copy(mode = it) } },
                // Only an album with folders in it has something to order.
                order = albumSort.takeIf { openAlbum?.let { albumsState.albums.inside(it.folderId, it.path).isNotEmpty() } == true },
                onOrder = {
                    sortAlbums(it)
                    albumViewOpen = false
                },
            )
        }

        if (sortOpen) {
            SortMenu(
                view = view,
                onView = {
                    // Another choice of what is shown leaves the search, so that it can be seen.
                    if (it.filter != view.filter || it.team != view.team) {
                        searchOpen = false
                        searchText = ""
                        searchKind = null
                    }
                    view = it
                    selection = Selection()
                },
                onDismiss = {
                    sortOpen = false
                    sortPart = SortPart.All
                },
                part = sortPart,
                teamAlbums = albumsState.team.albums,
                views = if (tab == FooterTool.Photos && !searchOpen) {
                    { ViewIcons(view.mode) { view = view.copy(mode = it) } }
                } else {
                    null
                },
                persons = {
                    PersonChoices(services, view.person) { person ->
                        sortOpen = false
                        searchOpen = false
                        choosePerson(person)
                    }
                },
                header = if (tab == FooterTool.Photos) {
                    {
                        LibraryBar(
                            onSort = { sortOpen = false },
                            onSearch = {
                                sortOpen = false
                                selection = Selection()
                                searchOpen = true
                            },
                            sorting = true,
                            bottom = 8.dp,
                        )
                    }
                } else {
                    null
                },
                periods = if (tab == FooterTool.Photos && !searchOpen) {
                    {
                        PeriodPill(
                            period,
                            onPeriod = {
                                period = it
                                jumpTo = null
                                sortOpen = false
                            },
                            Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    null
                },
                kind = searchKind,
                onKind = if (searchOpen) {
                    {
                        searchKind = it
                        sortOpen = false
                    }
                } else {
                    null
                },
            )
        }

        // The page of a person covers the left column and the camera; its plus stands at the top.
        val pageButtons = PageButtons(BottomPadding, selection, revision, mark = { next, photos ->
            selection = next
            pagePhotos = photos
        }, plus = pagePlus, teamAlbums = albumsState.team.albums, open = { photo, list ->
            pageOrder = list
            viewing = state.photos.firstOrNull { it.id == photo.id } ?: photo
        })
        LaunchedEffect(viewing == null) { if (viewing == null) pageOrder = emptyList() }

        // What was opened from the search covers the app.
        Box(Modifier.fillMaxSize().veiled(overAll)) {
            CompositionLocalProvider(LocalPageButtons provides pageButtons) {
                // The pages with photos of their own lie under the large picture, so that their photos can be opened.
                route?.takeIf { it == Route.People || it == Route.Geotags }?.let {
                    key(routeRun) {
                        if (it == Route.People) PeopleScreen(services, onBack = { route = null })
                        else GeotagsScreen(services, onBack = { route = null })
                    }
                }
                foundPerson?.let { PersonPage(services, peopleSource, faces, it, onBack = { foundPerson = null }) }
            }
            if (route == Route.Favourites) {
                CompositionLocalProvider(LocalPageButtons provides pageButtons) {
                    key(routeRun) {
                        FavouritesPage(
                            services,
                            faces,
                            photos = remember(state.photos) { state.photos.filter { it.favorite } },
                            loading = !state.complete,
                            onOpen = { photo, list ->
                                favouriteOrder = list.map { it.id }
                                viewing = state.photos.firstOrNull { it.id == photo.id } ?: photo
                            },
                            onBack = { route = null },
                        )
                    }
                }
            }
            foundPhotos?.let { (title, filters) ->
                FoundPhotos(services, title, filters, view.mode, onOpen = { viewing = it }, onBack = { foundPhotos = null })
            }
            foundList?.let { (title, list) ->
                FoundPhotos(services, title, emptyList(), view.mode, onOpen = { viewing = it }, onBack = { foundList = null }, fixed = list)
            }
            tappedPlace?.let { name ->
                NamedPlaceBox(services, name, onOpen = { viewing = it }, onClose = { tappedPlace = null })
            }
        }

        val targets = (state.photos + shown + pagePhotos).distinctBy { it.id }.filter { it.id in actionIds }
        val writable = state.folders.filter { it.rights.upload }
        // Does something with the photos on the server, says how it went and reads the library again.
        fun act(action: suspend (List<String>) -> ApiResult<ActionResult>) {
            val ids = actionIds.toList()
            selection = Selection()
            plusBox = null
            scope.launch {
                actionMessage = when (val result = action(ids)) {
                    is ApiResult.Ok -> if (result.value.failed == 0) {
                        getString(Res.string.action_done, result.value.changed)
                    } else {
                        getString(Res.string.action_failed, result.value.changed, result.value.failed)
                    }
                    is ApiResult.Failed -> getString(result.problem.sentence())
                }
                library.reload(ids)
                revision++
                albums.reread()
            }
        }
        mapped?.let { photo ->
            PhotoPlaceBox(
                services,
                photo,
                onOpen = { viewing = it },
                onClose = { mapped = null },
                onChange = { ids, address, position ->
                    mapped = null
                    actionIds = ids.toSet()
                    act { setPlace(services.api, it, address, position) }
                },
            )
        }
        // Fetches the chosen files and puts them in the gallery of the phone.
        fun fetchAll(photos: List<Photo>, videos: Boolean, convert: Boolean) {
            download = DownloadStep.Running(0, photos.size)
            downloadJob = scope.launch {
                var saved = 0
                if (saver.allowed()) {
                    photos.forEachIndexed { at, photo ->
                        val ids = saveToPhone(services, saver, photo, videos, convert)
                        if (ids != null) {
                            services.sync.engine.skip(ids)
                            saved++
                        }
                        download = DownloadStep.Running(at + 1, photos.size)
                    }
                }
                download = null
                actionMessage = if (saved == photos.size) {
                    getString(Res.string.download_done, saved)
                } else {
                    getString(Res.string.download_failed, saved, photos.size - saved)
                }
            }
        }
        fun askJpg(photos: List<Photo>, videos: Boolean) {
            val heic = if (convertsHeic) photos.count { it.heic } else 0
            val always = services.store.read(DownloadAlwaysJpg) == "true"
            if (heic > 0 && !always) {
                download = DownloadStep.AskJpg(photos, videos, heic)
            } else {
                fetchAll(photos, videos, heic > 0)
            }
        }
        fun startDownload(photos: List<Photo>) {
            plusBox = null
            selection = Selection()
            val live = photos.count { it.kind == MediaKind.Live }
            if (live > 0) download = DownloadStep.AskLive(photos, live) else askJpg(photos, false)
        }
        fun copy(photo: Photo) {
            plusBox = null
            selection = Selection()
            scope.launch {
                val reply = services.api.thumbnail(photo.id, ThumbSize.Large, ThumbFit.Original)
                val done = reply is ThumbnailResult.Bytes && copyImage(reply.data)
                actionMessage = getString(if (done) Res.string.action_copied else Res.string.action_not_copied)
            }
        }
        fun convert(photos: List<Photo>) {
            plusBox = null
            selection = Selection()
            scope.launch {
                var done = 0
                photos.forEach { if (services.thumbnails.convert(it.id, it.turn)) done++ }
                actionMessage = if (done == photos.size) {
                    getString(Res.string.action_converted, done)
                } else {
                    getString(Res.string.action_convert_failed, done, photos.size - done)
                }
            }
        }
        viewing?.let { start ->
            // Kept between redraws: made again at every one of them it freezes the screen while the library comes.
            val shown = remember(start.id, tab, openAlbum, openShared, view, albumView, state.photos, sharedPhotos, albumsState.photos, route, favouriteOrder, pageOrder) {
                if (pageOrder.any { it.id == start.id }) {
                    val byId = state.photos.associateBy { it.id }
                    // A photo that was deleted leaves the list when the library has been read again.
                    return@remember pageOrder.mapNotNull { byId[it.id] ?: it.takeIf { !state.complete } }
                }
                if (route == Route.Favourites) {
                    val byId = state.photos.associateBy { it.id }
                    val among = favouriteOrder.mapNotNull { byId[it] }
                    if (among.any { it.id == start.id }) return@remember among
                }
                val list = if (tab == FooterTool.Shared && sharedPhotos.any { it.id == start.id }) sharedPhotos
                else if ((openAlbum != null || openShared != null) && tab == FooterTool.Albums) albumView.copy(byAdded = false).apply(albumsState.photos)
                // Only the filter of the view: the order is by the time taken, and these are the photos themselves.
                else view.copy(byAdded = false).apply(state.photos)
                val inOrder = list.byTime(oldestFirst = if (tab == FooterTool.Photos) view.oldestFirst else tab == FooterTool.Albums && albumView.oldestFirst)
                val favouritesFirst = if (tab == FooterTool.Photos) view.favouritesFirst else tab == FooterTool.Albums && albumView.favouritesFirst
                if (favouritesFirst) inOrder.favouritesFirst() else inOrder
            }
            val countries = searchable.places?.countries.orEmpty()
            fun open(photo: Photo, box: PlusBox) {
                actionIds = setOf(photo.id)
                plusBox = box
            }
            // Blurred while a box lies over it: Share, the plus, adding a person, a download.
            Box(Modifier.fillMaxSize().veiled(overAll)) {
                PhotoViewer(
                    photos = shown,
                    start = start,
                    services = services,
                    actions = ViewerActions(
                        isFavorite = { photo -> state.photos.firstOrNull { it.id == photo.id }?.favorite ?: photo.favorite },
                        onFavorite = { photo ->
                            val on = !(state.photos.firstOrNull { it.id == photo.id }?.favorite ?: photo.favorite)
                            actionIds = setOf(photo.id)
                            act { services.api.setFavorite(it, on) }
                        },
                        onShare = {
                            // A page that is open stays under the sharing.
                            if (route != null || foundPerson != null) {
                                pageSharing = setOf(it.id)
                            } else {
                                sharing = setOf(it.id)
                                sharingAlbum = null
                                route = Route.Sharing
                            }
                        },
                        onAddPerson = { tagging = it },
                        onCrop = { cropping = it },
                        onDelete = { open(it, PlusBox.Delete) },
                        onDate = { open(it, PlusBox.Date) },
                        onCopy = { copy(it) },
                        onDuplicate = { photo ->
                            actionIds = setOf(photo.id)
                            act { services.api.duplicate(it) }
                        },
                        onDownload = { startDownload(listOf(it)) },
                        onConvert = if (convertsHeic) ({ convert(listOf(it)) }) else null,
                        onTakeBack = { open(it, PlusBox.TakeBack) },
                        placeOf = { it.place },
                        onPlace = { photo, name ->
                            viewing = null
                            // Without a position there is nothing to show on a map, only the photos of that name.
                            if (photo.position() != null) mapped = photo else tappedPlace = name
                        },
                        onAlbum = { open(it, PlusBox.PickAlbum) },
                        onLocation = { open(it, PlusBox.Location) },
                        onTags = { open(it, PlusBox.Tags) },
                        revision = revision,
                    ),
                    onBack = { viewing = null },
                )
            }
        }

        // The sync's questions cover the photos, but not a screen that is open.
        val syncSettings by services.sync.settings.collectAsState()
        if (syncSettings.setupSeen) SyncPrompts(services)
        val askNotices = rememberAskNotices()
        LaunchedEffect(syncSettings.setupSeen) {
            if (syncSettings.setupSeen && services.store.read(NOTICES_ASKED) == null) {
                services.store.write(NOTICES_ASKED, "1")
                val saved = services.api.notifications()
                // Giving the address asks for leave too, but not where there is no address to give.
                if (saved != null && saved.push.isNotEmpty() && saved.android != null) tellPhone(saved.android) {} else {
                    askNotices()
                    if (saved != null && saved.push.isNotEmpty()) tellPhone(null) {}
                }
            }
        }
        // Told again at every start, also for a setup from before the server kept it.
        LaunchedEffect(syncSettings.setupSeen) { if (syncSettings.setupSeen) services.api.setupDone() }

        // Last, so that it covers everything, the footer included.
        Box(Modifier.fillMaxSize().veiled(menuState.isOpen || storageNotice != null || (route != null && (plusBox != null || download != null)))) {
            CompositionLocalProvider(LocalPageButtons provides pageButtons) {
                // A new run starts the screen afresh, also when the menu opens the one that is shown.
                key(routeRun) {
                    route?.let {
                        RouteScreen(it, services, sharing, newShare, sharingAlbum, onShared = { result ->
                            scope.launch {
                                actionMessage = if (result.failed == 0) getString(Res.string.share_done) else getString(Res.string.action_failed, result.changed, result.failed)
                            }
                            library.reload()
                            albums.reread()
                        }, go = { route = it }, onBack = {
                            route = null
                            sharingAlbum = null
                            newShare = false
                            sharing = emptySet()
                        })
                    }
                }
            }
        }

        pageSharing?.let { ids ->
            SharingScreen(services, onBack = { pageSharing = null }, marked = ids, onShared = { result ->
                scope.launch {
                    actionMessage = if (result.failed == 0) getString(Res.string.share_done) else getString(Res.string.action_failed, result.changed, result.failed)
                }
            })
        }

        tagging?.let {
            PhotoPeopleScreen(it, services, faces, onBack = {
                tagging = null
                revision++
            })
        }
        cropping?.let { photo ->
            PhotoEditScreen(
                photo,
                services,
                onSaved = {
                    cropping = null
                    viewing = null
                    library.reload()
                },
                onBack = { cropping = null },
            )
        }

        when (val step = download) {
            is DownloadStep.AskLive -> LiveDownloadBox(step.live, onDismiss = { download = null }) { askJpg(step.photos, it) }
            is DownloadStep.AskJpg -> JpgDownloadBox(step.heic, onDismiss = { download = null }) { doNotAsk ->
                if (doNotAsk) services.store.write(DownloadAlwaysJpg, "true")
                fetchAll(step.photos, step.videos, true)
            }
            is DownloadStep.Running -> DownloadingBox(step.done, step.total) {
                downloadJob?.cancel()
                download = null
            }
            null -> {}
        }

        storageNotice?.let { room ->
            room.notice?.let { notice ->
                StorageWarning(room, notice) {
                    storageNotice = null
                    scope.launch { services.api.storageTold(notice) }
                }
            }
        }

        when (plusBox) {
            PlusBox.Actions -> {
                val favorite = targets.isNotEmpty() && targets.all { it.favorite }
                PlusActions(
                    onDismiss = { plusBox = null },
                    actions = PhotoActionList(
                        onPerson = targets.singleOrNull()?.let { photo ->
                            {
                                plusBox = null
                                selection = Selection()
                                tagging = photo
                            }
                        },
                        onCopy = targets.singleOrNull()?.let { photo -> { copy(photo) } },
                        onDuplicate = { act { services.api.duplicate(it) } },
                        onConvert = targets.filter { it.heic }.takeIf { convertsHeic && it.isNotEmpty() }?.let { photos -> { convert(photos) } },
                        onShare = {
                            // From the page of a person the Share screen lies over the page, which is there again after it.
                            if (route != null || foundPerson != null) {
                                pageSharing = actionIds
                            } else {
                                sharing = actionIds
                                sharingAlbum = null
                                route = Route.Sharing
                            }
                            selection = Selection()
                            plusBox = null
                        },
                        onDownload = { startDownload(targets) },
                        favorite = favorite,
                        onFavorite = { act { services.api.setFavorite(it, !favorite) } },
                        onAlbum = { plusBox = PlusBox.PickAlbum },
                        onTags = { plusBox = PlusBox.Tags },
                        onDate = { plusBox = PlusBox.Date },
                        onLocation = { plusBox = PlusBox.Location },
                        onDelete = { plusBox = PlusBox.Delete },
                        onTakeBack = if (targets.any { it.sharedIn.isNotEmpty() }) ({ plusBox = PlusBox.TakeBack }) else null,
                    ),
                )
            }
            PlusBox.Delete -> {
                val chosen = services.sync.settings.value
                DeleteBox(actionIds.size, onDismiss = { plusBox = null }, warn = chosen.deleteFromServer && chosen.warnOnDelete) { doNotWarn ->
                    if (doNotWarn) services.sync.choose(chosen.copy(warnOnDelete = false))
                    act { ids ->
                        if (!chosen.deleteFromServer) {
                            // Only the phone's copies go; the server keeps the photos.
                            val here = services.sync.engine.onPhone(ids)
                            val gone = here.isEmpty() || services.sync.engine.clear(here)
                            return@act ApiResult.Ok(ActionResult(if (gone) here.size else 0, if (gone) 0 else here.size, null))
                        }
                        val result = services.api.deletePhotos(ids)
                        if (result == null) {
                            ApiResult.Failed(Problem.ServerFailed)
                        } else {
                            ApiResult.Ok(ActionResult(result.deleted.size, ids.size - result.deleted.size, result.reason))
                        }
                    }
                }
            }
            PlusBox.TakeBack -> TakeBackBox(onDismiss = { plusBox = null }) { act { services.api.revokeFromTeam(it) } }
            PlusBox.Date -> DateBox(
                current = targets.firstOrNull()?.takenAtEpochMillis ?: 0L,
                onDismiss = { plusBox = null },
                onSave = { millis -> act { services.api.setDate(it, rfc3339(millis)) } },
            )
            PlusBox.Location -> LocationBox(services.api, onDismiss = { plusBox = null }, onChoose = { address, position ->
                act { ids ->
                    setPlace(services.api, ids, address, position)
                }
            })
            PlusBox.Tags -> TagBox(
                api = services.api,
                photoIds = actionIds.toList(),
                scope = scope,
                onDismiss = {
                    plusBox = null
                    selection = Selection()
                    library.reload()
                    revision++
                },
                onChanged = { result ->
                    when (result) {
                        is ApiResult.Ok -> if (result.value.failed > 0) tagChange = result.value
                        is ApiResult.Failed -> scope.launch { tagMessage = getString(result.problem.sentence()) }
                    }
                    library.reload()
                    revision++
                },
            )
            PlusBox.PickAlbum -> PickAlbum(
                albumsState.albums,
                albumsState.loading,
                thumbnails,
                onDismiss = { plusBox = null },
                onPick = {
                    albums.move(it, actionIds.toList())
                    selection = Selection()
                    plusBox = null
                },
                onNew = { plusBox = PlusBox.NewAlbum },
            )
            PlusBox.NewAlbum -> NewAlbum(
                folders = writable,
                preferred = targets.firstOrNull()?.folderId,
                onDismiss = { plusBox = null },
                onCreate = { folderId, name ->
                    albums.create(folderId, name, actionIds.toList())
                    selection = Selection()
                    plusBox = null
                },
            )
            null -> Unit
        }

        // Above everything, the column included: the whole screen is blurred, and the box shows in its full height.
        if (menuState.isOpen) {
            MenuOverlay(
                tags = state.me?.manageTags == true,
                onDismiss = { menuState = menuState.dismissed() },
                onChoose = { item ->
                    routeRun++
                    foundPerson = null
                    menuState = menuState.choose(item, actions)
                },
            )
        }

        // Photo or video, before the camera of a phone that cannot switch between them itself.
        if (cameraChoice) {
            BoxOverlay({ cameraChoice = false }, cross = false, narrow = true) {
                Column(Modifier.fillMaxWidth()) {
                    listOf(Res.string.camera_photo to false, Res.string.camera_video to true).forEach { (title, video) ->
                        MenuRow(stringResource(title), iconSlot = false) {
                            cameraChoice = false
                            camera(video)
                        }
                    }
                }
            }
        }

        // At the first login, over everything (requirement R69).
        if (!syncSettings.setupSeen) SetupScreen(services)
    }
}

/** The screen of a [Route]. Each is in its own file, and gets [services] and the way back. */
@Composable
private fun RouteScreen(
    route: Route,
    services: AppServices,
    sharing: Set<String>,
    newShare: Boolean,
    sharingAlbum: Album?,
    onShared: (ActionResult) -> Unit,
    go: (Route) -> Unit,
    onBack: () -> Unit,
) {
    when (route) {
        // Drawn under the large picture, where what was opened from the search is.
        Route.Favourites -> Unit
        Route.Sharing -> SharingScreen(services, onBack, sharing, newShare, sharingAlbum, onShared)
        Route.SharedItems -> SharedItemsScreen(services, onBack)
        // Drawn under the large picture, with the pages that have photos.
        Route.Geotags, Route.People -> Unit
        Route.Tags -> TagsPage(services, onBack)
        Route.Help -> HelpPage(onBack)
        Route.FaceTraining -> FaceRecognitionScreen(services, FaceWay.Training, onBack = onBack)
        Route.CheckFaces -> FaceRecognitionScreen(services, FaceWay.Check, onBack = onBack)
        Route.SwipeFaces -> FaceRecognitionScreen(services, FaceWay.Swipe, onBack = onBack)
        Route.WhoIsIt -> WhoScreen(services, onBack = onBack)
        Route.Settings -> SettingsScreen(services, onBack, onRecycleBin = { go(Route.RecycleBin) })
        Route.RecycleBin -> RecycleScreen(services, onBack = { go(Route.Settings) })
    }
}

/**
 * What the Photos tab says when there is nothing to show yet, or when something has gone wrong. A failure always says what
 * (the one plain sentence of its [Problem]) and offers to try again: a server that cannot be reached must never look like
 * a library without photos.
 */
@Composable
private fun LibraryMessage(state: LibraryState, onRetry: () -> Unit, modifier: Modifier) {
    Column(
        modifier.widthIn(max = 420.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val text = when {
            state.phase == LibraryPhase.Failed -> (state.problem ?: Problem.Unexpected).sentence()
            state.phase == LibraryPhase.Loading || !state.complete -> null // The empty fields say it.
            state.folders.isEmpty() -> Res.string.library_no_folders
            else -> Res.string.library_empty
        }
        if (state.phase == LibraryPhase.Failed) {
            RetryWhenBack(state.problem, onRetry)
            text?.let { FailureMessage(it, onRetry) }
        } else {
            text?.let { Sentence(it) }
        }
    }
}

/** A sentence of two lines has its heading in the first. */
@Composable
private fun Sentence(text: StringResource) {
    val lines = stringResource(text).split('\n')
    if (lines.size > 1) Text(lines.first(), color = PhotoPackColors.Brown, style = MaterialTheme.typography.titleLarge)
    Text(lines.last(), color = PhotoPackColors.Brown)
}

/** Whether the server answers again; null where nobody can ask it. */
internal val LocalReachable = staticCompositionLocalOf<(suspend () -> Boolean)?> { null }

private const val RETRY_MILLIS = 3_000L

/**
 * Stands beside a "Try again" button: after a failure of the connection the server is asked again on its own, and the
 * button is pressed for the user as soon as it answers. The sentence stays where it is until then.
 */
@Composable
internal fun RetryWhenBack(problem: Problem?, onRetry: () -> Unit) {
    val reachable = LocalReachable.current ?: return
    if (problem != Problem.HomeNetworkOnly && problem != Problem.Unreachable && problem != Problem.PhotoPackDown) return
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(Unit) {
        while (true) {
            delay(RETRY_MILLIS)
            if (reachable()) retry()
        }
    }
}

/** What went wrong, and a button to try again. */
@Composable
private fun FailureMessage(text: StringResource, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Sentence(text)
        PillButton(Res.string.library_retry, onRetry, Modifier.width(ButtonWidth * 2))
    }
}

/** Why there are no albums to show: the list is being read, could not be read, or there are none. */
@Composable
private fun NoAlbums(state: AlbumsState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val problem = state.listFailure?.problem
    if (state.loading) {
        SkeletonLines(modifier)
    } else if (problem != null) {
        RetryWhenBack(problem, onRetry)
        FailureMessage(problem.sentence(), onRetry = onRetry, modifier = modifier)
    } else {
        Text(stringResource(Res.string.album_none), color = PhotoPackColors.Brown, modifier = modifier.padding(horizontal = TextInset))
    }
}

/** The filter button of an open album, blue while its box is open or something is left out. */
@Composable
private fun AlbumViewButton(open: Boolean, view: LibraryView, onClick: () -> Unit) {
    CircleButton(
        SearchSymbols.FilterList,
        stringResource(Res.string.search_filter),
        onClick,
        selected = open || view.filter != ItemFilter.All || view.person != null,
    )
}

/** The views as icons side by side, the chosen one with a brown ring (requirement R71; the owner, 2026-12-30). */
@Composable
internal fun ViewIcons(mode: ViewMode, onChoose: (ViewMode) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ViewMode.entries.forEach { each ->
            val on = each == mode
            Box(
                Modifier.size(PillHeight)
                    .clip(CircleShape)
                    .border(1.dp, if (on) PhotoPackColors.Brown else Color.Transparent, CircleShape)
                    .semantics { selected = on }
                    .clickable(role = Role.Tab) { onChoose(each) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(each.icon(), contentDescription = stringResource(viewLabel(each)), tint = PhotoPackColors.Brown, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** The big plus in the middle of the Shared tab, with "Del" under it: a new share. As big as the camera button. */
@Composable
private fun ShareButton(modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(CircleSize).clip(CircleShape).background(PhotoPackColors.RoyalBlue.copy(alpha = ButtonAlpha)), contentAlignment = Alignment.Center) {
            Icon(Symbols.Add, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(IconSize))
        }
        Text(stringResource(Res.string.share_big), color = PhotoPackColors.Brown, modifier = TextSides)
    }
}

/** The camera button (requirement R25): a plain cream circle with the edge ring and the Material Symbols camera in blue, nothing else.
 * It is not see-through (the owner's choice, 2026-12-28). */
@Composable
private fun CameraButton(modifier: Modifier, onClick: () -> Unit) {
    val label = stringResource(Res.string.camera)
    Box(
        modifier
            .size(CircleSize)
            .clip(CircleShape)
            .background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, CircleShape)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Symbols.PhotoCamera,
            contentDescription = null,
            tint = PhotoPackColors.RoyalBlue,
            modifier = Modifier.size(IconSize),
        )
    }
}

/** Saves one photo to the phone; gives the ids it got there, or null when it could not. */
private suspend fun saveToPhone(services: AppServices, saver: MediaSaver, photo: Photo, videos: Boolean, convert: Boolean): List<String>? {
    val original = services.api.original(photo.id) ?: return null
    val base = original.name.substringBeforeLast('.')
    var name = original.name
    var bytes = original.bytes
    if (convert && photo.heic) {
        val jpeg = withContext(Dispatchers.Default) {
            uprightJpeg(original.bytes, photo.turn, DownloadMaxSide)?.let { keepExif(original.bytes, it) }
        } ?: return null
        name = "$base.jpg"
        bytes = jpeg
    }
    val live = if (videos && photo.kind == MediaKind.Live) {
        val reply = services.api.send(HttpMethod.Get, "/photos/${photo.id.encodeURLPathPart()}/live", slow = true)
        if (reply == null || reply.first != 200) return null
        "$base.mov" to reply.second
    } else {
        null
    }
    return saver.save(name, bytes, photo.kind == MediaKind.Video, live)
}

/** The longest side of a converted download: the whole of any picture a phone takes. */
private const val DownloadMaxSide = 8192
