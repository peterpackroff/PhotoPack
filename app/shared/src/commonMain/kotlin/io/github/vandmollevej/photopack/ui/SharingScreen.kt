package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.domain.Album
import io.github.vandmollevej.photopack.net.ActionResult
import io.github.vandmollevej.photopack.net.TeamSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.net.FolderGrant
import io.github.vandmollevej.photopack.net.NewShare
import io.github.vandmollevej.photopack.net.Share
import io.github.vandmollevej.photopack.net.SharingResult
import io.github.vandmollevej.photopack.net.createShare
import io.github.vandmollevej.photopack.net.setFolderGrant
import io.github.vandmollevej.photopack.net.setPublicUrl
import io.github.vandmollevej.photopack.net.sharingSettings
import io.github.vandmollevej.photopack.net.splitNames
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for these screens. Only what the app already has: the four colours, the pill, the
// selected and not selected look of a round button, the platform's text fields and checkbox (see docs/DESIGN.md).

/** The lifetime of a share that does not end. */
private const val NeverExpires = 0

/** The lifetimes a share can be given, in hours. */
internal val Lifetimes: List<Pair<Int, StringResource>> = listOf(
    NeverExpires to Res.string.share_never,
    1 to Res.string.share_1_hour,
    24 to Res.string.share_1_day,
    168 to Res.string.share_7_days,
    720 to Res.string.share_30_days,
    8760 to Res.string.share_1_year,
)

/** One of a few: the tick of the chosen one and the name. Every single choice of the app is this one. */
@Composable
internal fun Choice(label: String, chosen: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(PillHeight).selectable(selected = chosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TickBox(chosen)
        Text(label, color = PhotoPackColors.Brown)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Choices(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        content()
    }
}

@Composable
internal fun ShareField(value: String, onValueChange: (String) -> Unit, label: StringResource, hidden: Boolean = false) {
    PillField(
        value,
        onValueChange,
        stringResource(label),
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
internal fun Line(text: String) = Text(text, color = PhotoPackColors.Brown, modifier = TextSides)

/** What went wrong: the server's own sentence when it gave one. */
@Composable
internal fun Failure(failure: SharingResult.Failed) =
    Line(failure.message ?: stringResource(failure.problem.sentence()))

@Composable
internal fun Scrolling(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(EdgePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
    }
}

private enum class Page { Form, Pick, Who }

/**
 * Sharing (requirement R64), opened from the burger menu: share a folder or selected photos as a link, with people or with
 * a group. An administrator also names here who may share, and the public address of links.
 */
@Composable
fun SharingScreen(
    services: AppServices,
    onBack: () -> Unit,
    marked: Set<String> = emptySet(),
    newShare: Boolean = false,
    /** Set when [marked] are all the photos of this album, which is then shared whole to a shared album. */
    album: Album? = null,
    onShared: (ActionResult) -> Unit = {},
) {
    val library by services.library.state.collectAsState()
    var page by remember { mutableStateOf(Page.Form) }
    // The form is only for a new share, after the plus; otherwise the screen lists the shares that exist.
    // With [marked] photos (from the plus on the photos) the screen starts on the form, with them as what is shared.
    var adding by remember { mutableStateOf(newShare || marked.isNotEmpty()) }
    var selection by remember { mutableStateOf(Selection(marked)) }
    var folderId by remember { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf("group") }
    var hours by remember { mutableStateOf(NeverExpires) }
    var password by remember { mutableStateOf("") }
    var oneTime by remember { mutableStateOf(false) }
    var allowDownload by remember { mutableStateOf(true) }
    var recipients by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<Share?>(null) }
    // The box of sharing to a shared album, which takes the place of the form.
    var toTeam by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<SharingResult.Failed?>(null) }
    var working by remember { mutableStateOf(false) }
    // How many files are still to be fetched for the phone's share dialog, and whether that failed.
    var left by remember { mutableStateOf(0) }
    var notSent by remember { mutableStateOf(false) }
    val sharer = rememberFileSharer()
    val scope = rememberCoroutineScope()

    val folders = library.folders.filter { it.rights.share }
    val photos = folderId == null

    val close = {
        if (marked.isNotEmpty()) {
            onBack()
        } else {
            adding = false
            made = null
        }
    }
    val boxOpen = adding && page == Page.Form
    // With marked photos the box lies over the photos themselves (the app blurs them); else over the list of shares.
    if (!boxOpen || marked.isEmpty()) {
        Box(Modifier.fillMaxSize().then(if (boxOpen) Modifier.blur(BackgroundBlur) else Modifier)) {
            ScreenFrame(
                title = Res.string.menu_sharing,
                onBack = {
                    when {
                        !adding || page == Page.Form -> onBack()
                        else -> page = Page.Form
                    }
                },
                // A new share: an empty form.
                action = {
                    CircleButton(
                        Symbols.Add,
                        stringResource(Res.string.share_new),
                        onClick = {
                            adding = true
                            made = null
                            failure = null
                            page = Page.Form
                        },
                    )
                },
            ) {
                when {
                    !adding -> SharedItemsList(services, null, {}, chooser = false)
                    page == Page.Who -> WhoMayShare(services)
                    page == Page.Pick -> Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            PhotoOverview(
                                photos = library.photos,
                                mode = ViewMode.Squares,
                                selection = selection,
                                onSelectionChange = { selection = it },
                                tapSelects = true,
                                thumbnails = services.thumbnails,
                            )
                        }
                        Column(Modifier.padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Line(
                                if (selection.isSelecting) stringResource(Res.string.share_selected, selection.ids.size)
                                else stringResource(Res.string.share_pick_hint),
                            )
                            PillButton(Res.string.share_save, { page = Page.Form }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
    if (!boxOpen) return

    if (toTeam) {
        TeamShareBox(
            services,
            source = if (album != null) TeamSource.WholeAlbum(album.folderId, album.path) else TeamSource.Photos(selection.ids.toList()),
            name = album?.title.orEmpty(),
            onDismiss = { toTeam = false },
            onShared = {
                onShared(it)
                onBack()
            },
        )
        return
    }

    SystemBack(close)
    val done = made
    val link = done?.url
    val clipboard = LocalClipboardManager.current
    var copied by remember(link) { mutableStateOf(false) }
    val something = !photos || selection.isSelecting
    val someone = kind != "group" || group != null
    val ready = done == null && something && someone && !working

    fun send() {
        working = true
        notSent = false
        val ids = selection.ids.toList()
        scope.launch {
            sharer.clear()
            var fetched = true
            for ((i, id) in ids.withIndex()) {
                left = ids.size - i
                val file = services.api.original(id)
                if (file == null || !sharer.add(file.name, file.bytes)) {
                    fetched = false
                    break
                }
            }
            left = 0
            notSent = !(fetched && sharer.open())
            working = false
        }
    }

    fun create() {
        working = true
        failure = null
        scope.launch {
            val new = NewShare(
                kind = kind,
                folderId = folderId,
                photoIds = if (photos) selection.ids.toList() else emptyList(),
                expiresInHours = hours,
                password = password,
                oneTime = oneTime && allowDownload,
                allowDownload = allowDownload,
                recipients = splitNames(recipients),
                group = group,
            )
            when (val result = services.api.createShare(new)) {
                is SharingResult.Ok -> {
                    made = result.value
                    password = ""
                    selection = Selection()
                }
                is SharingResult.Failed -> failure = result
            }
            working = false
        }
    }

    // The box, and under it the bar with the button that does it, at the bottom right.
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // It hangs at the same height as the other boxes of the app.
            BoxOverlay(close, header = { Spacer(Modifier.height(TopButtonSize + EdgePadding)) }) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircleButton(PeopleSymbols.Close, stringResource(Res.string.menu_close), close)
                        Line(done?.title ?: stringResource(Res.string.share_create))
                    }
                    BoxDivider()
                    if (done != null) {
                        if (link == null) {
                            Line(stringResource(Res.string.share_done))
                        } else {
                            Line(stringResource(Res.string.share_link_ready))
                            SelectionContainer { Line(link) }
                        }
                    } else {
                        MenuHeading(stringResource(Res.string.share_what))
                        MenuRow(
                            if (selection.isSelecting) stringResource(Res.string.share_photos_selected, selection.ids.size)
                            else stringResource(Res.string.share_photos),
                            chosen = photos,
                        ) {
                            folderId = null
                            if (marked.isEmpty()) page = Page.Pick
                        }
                        folders.forEach { f ->
                            MenuRow(f.name, chosen = folderId == f.id) {
                                folderId = f.id
                                // A whole folder is not sent file by file through the phone.
                                if (kind == "others") kind = "group"
                            }
                        }
                        BoxDivider()
                        MenuHeading(stringResource(Res.string.share_with))
                        MenuRow(stringResource(Res.string.share_kind_group), chosen = kind == "group") { kind = "group" }
                        if (kind == "group") {
                            Column(Modifier.padding(start = 32.dp)) {
                                library.me?.groups.orEmpty().forEach { g -> MenuRow(g, chosen = group == g) { group = g } }
                            }
                        }
                        if (photos) {
                            MenuRow(stringResource(Res.string.share_kind_others), chosen = kind == "others") { kind = "others" }
                        }
                        MenuRow(stringResource(Res.string.share_kind_link), chosen = kind == "link") { kind = "link" }
                        if (photos && selection.isSelecting) MenuRow(stringResource(Res.string.team_album)) { toTeam = true }

                        if (kind == "link") {
                            BoxDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ShareField(password, { password = it }, Res.string.share_password, hidden = true)
                                CheckLine(Res.string.share_allow_download, allowDownload) { allowDownload = it }
                                // A one-time download is a download, so it is only offered when download is allowed.
                                if (allowDownload) CheckLine(Res.string.share_one_time, oneTime) { oneTime = it }
                                ShareField(recipients, { recipients = it }, Res.string.share_recipients)
                            }
                        }
                        // What is sent through the phone is a copy, which cannot end.
                        if (kind != "others") {
                            BoxDivider()
                            MenuHeading(stringResource(Res.string.share_expires_after))
                            Lifetimes.forEach { (h, label) -> MenuRow(stringResource(label), chosen = hours == h) { hours = h } }
                        }

                        failure?.let { Failure(it) }
                        if (left > 0) Line(stringResource(Res.string.share_fetching, left))
                        if (notSent) Line(stringResource(Res.string.share_not_sent))
                        if (library.me?.isAdmin == true) {
                            BoxDivider()
                            MenuRow(stringResource(Res.string.share_who)) { page = Page.Who }
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(PhotoPackColors.Cream).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(EdgePadding).height(CircleSize),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (link != null) {
                PillButton(
                    if (copied) Res.string.share_copied else Res.string.share_copy,
                    {
                        clipboard.setText(AnnotatedString(link))
                        copied = true
                    },
                )
            }
            if (ready) {
                CircleButton(
                    Symbols.Share,
                    stringResource(Res.string.share_create),
                    onClick = { if (kind == "others") send() else create() },
                    selected = true,
                    size = CircleSize,
                )
            }
        }
    }
}

/** A check box with its text; the whole line is the switch. */
@Composable
private fun CheckLine(label: StringResource, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(PillHeight).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TickBox(checked)
        Line(stringResource(label))
    }
}

/** For administrators: who may share in each folder, and the address that new links begin with. */
@Composable
private fun WhoMayShare(services: AppServices) {
    var folders by remember { mutableStateOf<List<FolderGrant>>(emptyList()) }
    var address by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<SharingResult.Failed?>(null) }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        when (val result = services.api.sharingSettings()) {
            is SharingResult.Ok -> {
                folders = result.value.folders
                address = result.value.publicUrl
            }
            is SharingResult.Failed -> failure = result
        }
    }
    // Which of the Save buttons is waiting for the server: "address" or the id of the folder.
    var saving by remember { mutableStateOf<Any?>(null) }
    fun save(button: Any, request: suspend () -> SharingResult<Unit>) {
        saved = false
        failure = null
        saving = button
        scope.launch {
            when (val result = request()) {
                is SharingResult.Ok -> saved = true
                is SharingResult.Failed -> failure = result
            }
            saving = null
        }
    }

    Scrolling {
        failure?.let { Failure(it) }
        if (saved) Line(stringResource(Res.string.share_saved))
        Line(stringResource(Res.string.share_address))
        ShareField(address, { address = it }, Res.string.share_address)
        PillButton(Res.string.share_save, { save("address") { services.api.setPublicUrl(address.trim()) } }, Modifier.fillMaxWidth(), saving = saving == "address", kind = "share-address")
        Line(stringResource(Res.string.share_who_hint))
        folders.forEach { folder ->
            var users by remember(folder) { mutableStateOf(folder.users.joinToString(", ")) }
            var groups by remember(folder) { mutableStateOf(folder.groups.joinToString(", ")) }
            Line(folder.name)
            ShareField(users, { users = it }, Res.string.share_users)
            ShareField(groups, { groups = it }, Res.string.share_groups)
            PillButton(
                Res.string.share_save,
                { save(folder.folderId) { services.api.setFolderGrant(folder.folderId, splitNames(users), splitNames(groups)) } },
                Modifier.fillMaxWidth(),
                saving = saving == folder.folderId,
                kind = "share-folder",
            )
        }
    }
}
