package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.domain.folderTitle
import io.github.vandmollevej.photopack.domain.folderTitlePath
import io.github.vandmollevej.photopack.net.ActionResult
import io.github.vandmollevej.photopack.net.AlbumResult
import io.github.vandmollevej.photopack.net.NewShare
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.SharingResult
import io.github.vandmollevej.photopack.net.TeamAlbum
import io.github.vandmollevej.photopack.net.TeamAuto
import io.github.vandmollevej.photopack.net.TeamSource
import io.github.vandmollevej.photopack.net.createShare
import io.github.vandmollevej.photopack.net.createTeamFolder
import io.github.vandmollevej.photopack.net.renameFolder
import io.github.vandmollevej.photopack.net.shareToTeam
import io.github.vandmollevej.photopack.net.teamInvitable
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// Shared albums (requirements R74 and R75), made of what the app already has: the overview, the boxes, pills and fields.

/** The folder of a shared album that is open: [sub] is below the album of [group], "" for its top. */
internal data class SharedPlace(val group: String, val sub: String)

/** The box of a shared album that is open: its plus, a new album in it, its new name, or inviting somebody to see it. */
internal enum class TeamBox { Plus, NewFolder, Rename, Invite }

@Composable
private fun AlbumResult.Failed.said(): String = message ?: stringResource(problem.sentence())

/** An open shared album: its title, the folders in it, and its photos in the normal overview. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SharedAlbumPage(
    services: AppServices,
    album: TeamAlbum,
    sub: String,
    photos: List<Photo>,
    loading: Boolean,
    mode: ViewMode,
    selection: Selection,
    onSelectionChange: (Selection) -> Unit,
    onOpen: (Photo) -> Unit,
    onFolder: (String) -> Unit,
    onBack: () -> Unit,
    onBox: (TeamBox) -> Unit,
    glass: HazeState,
    statusTop: Dp,
    barHeight: Dp,
    bottomPadding: Dp,
    modeButton: @Composable () -> Unit,
    oldestFirst: Boolean = false,
    order: Any? = null,
) {
    val folders = album.foldersIn(sub)
    Box {
        val chips: List<@Composable () -> Unit> = if (folders.isEmpty()) emptyList() else listOf({
            FlowRow(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                folders.forEach { QuietTextPill(folderTitle(it.path), { onFolder(it.path) }, height = NameHeight) }
            }
        })
        PhotoOverview(
            photos = photos,
            mode = mode,
            oldestFirst = oldestFirst,
            order = order,
            page = album.group to sub,
            selection = selection,
            onSelectionChange = onSelectionChange,
            thumbnails = services.thumbnails,
            onOpen = onOpen,
            bottomPadding = bottomPadding,
            modifier = Modifier.hazeSource(glass),
            topPadding = barHeight,
            top = chips,
        )
        TopFade(glass, statusTop)
        Row(
            Modifier.fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, top = statusTop),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onClick = onBack)
            PageTitle(if (sub.isEmpty()) album.name else folderTitle(sub), Modifier.weight(1f))
            if (album.canMkdir || (album.canInvite && sub.isEmpty())) CircleButton(Symbols.Add, stringResource(Res.string.plus), onClick = { onBox(TeamBox.Plus) })
            if (sub.isEmpty()) QuietPill(Res.string.people_rename, { onBox(TeamBox.Rename) }, Modifier.widthIn(min = RenameWidth))
            modeButton()
        }
        if (photos.isEmpty() && folders.isEmpty()) {
            if (loading) {
                SkeletonGrid(3, padding = PaddingValues(top = barHeight))
            } else {
                Text(stringResource(Res.string.team_empty), color = PhotoPackColors.Brown, modifier = Modifier.align(Alignment.Center).padding(EdgePadding))
            }
        }
    }
}

/** The name of a new folder in the shared album, or what the user calls the album. */
@Composable
internal fun TeamNameBox(services: AppServices, box: TeamBox, album: TeamAlbum, sub: String, onDismiss: () -> Unit) {
    if (box == TeamBox.Rename) {
        RenameFolderBox(services, album.folderId, album.name, own = false, onDismiss)
        return
    }
    NameBox(Res.string.album_new, Res.string.album_name, "", null, onDismiss) { typed ->
        val result = services.api.createTeamFolder(album.group, if (sub.isEmpty()) typed else "$sub/$typed")
        if (result is AlbumResult.Ok) services.albums.loadTeam()
        result
    }
}

/** What the user calls a folder. Only the user's [own] folder gets the name itself, so the others say who sees it. */
@Composable
internal fun RenameFolderBox(services: AppServices, id: String, name: String, own: Boolean, onDismiss: () -> Unit) {
    NameBox(Res.string.people_rename, Res.string.album_name, name, if (own) null else Res.string.folder_name_own, onDismiss) { typed ->
        val result = services.api.renameFolder(id, typed)
        if (result is AlbumResult.Ok) {
            services.albums.loadTeam()
            services.library.reload()
        }
        result
    }
}

/** Asks for a name. It stays open, with what went wrong, when it could not be saved. */
@Composable
private fun NameBox(
    title: StringResource,
    hint: StringResource,
    start: String,
    note: StringResource?,
    onDismiss: () -> Unit,
    onSave: suspend (String) -> AlbumResult<Unit>,
) {
    var name by remember { mutableStateOf(start) }
    var failure by remember { mutableStateOf<AlbumResult.Failed?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save() {
        val typed = name.trim()
        if (typed.isEmpty() || saving) return
        saving = true
        scope.launch {
            val result = onSave(typed)
            saving = false
            if (result is AlbumResult.Failed) failure = result else onDismiss()
        }
    }
    BoxOverlay(onDismiss, bar = { PillButton(Res.string.tag_save, { save() }, saving = saving, kind = "team-folder") }) {
        Text(stringResource(title), color = PhotoPackColors.Brown, modifier = TextSides)
        ShareField(name, { name = it }, hint)
        note?.let { Text(stringResource(it), color = PhotoPackColors.Brown, modifier = TextSides) }
        failure?.let { Text(it.said(), color = PhotoPackColors.Brown, modifier = TextSides) }
    }
}

/** The plus of a shared album. Somebody is invited to see all of it, so that stands only at its top. */
@Composable
internal fun TeamPlusBox(album: TeamAlbum, sub: String, onDismiss: () -> Unit, onBox: (TeamBox) -> Unit) {
    BoxOverlay(onDismiss, tall = false) {
        Stack(Modifier.rowPart().fillMaxWidth()) {
            if (album.canMkdir) MenuRow(stringResource(Res.string.album_new), icon = Symbols.Folder) { onBox(TeamBox.NewFolder) }
            if (album.canInvite && sub.isEmpty()) MenuRow(stringResource(Res.string.team_invite), icon = Symbols.Person) { onBox(TeamBox.Invite) }
        }
    }
}

/** Invites persons outside the group to see the album. The administrator sees them in the window for permissions. */
@Composable
internal fun TeamInviteBox(services: AppServices, album: TeamAlbum, onDismiss: () -> Unit) {
    var people by remember { mutableStateOf<List<String>?>(null) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var hours by remember { mutableStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(album.group) {
        when (val result = services.api.teamInvitable(album.group)) {
            is AlbumResult.Ok -> people = result.value
            is AlbumResult.Failed -> {
                failure = result.message
                problem = result.problem
            }
        }
    }
    fun send() {
        if (sending) return
        sending = true
        failure = null
        problem = null
        scope.launch {
            val new = NewShare(kind = "users", folderId = album.folderId, expiresInHours = hours, userIds = chosen.toList())
            when (val result = services.api.createShare(new)) {
                is SharingResult.Ok -> onDismiss()
                is SharingResult.Failed -> {
                    failure = result.message
                    problem = result.problem
                }
            }
            sending = false
        }
    }
    val invite = stringResource(Res.string.team_invite)
    BigBox(
        title = "$invite · ${album.name}",
        onClose = onDismiss,
        action = if (chosen.isEmpty()) null else ({ ActionPill(invite, ::send, saving = sending, kind = "team-invite") }),
    ) {
        Stack(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EdgePadding), above = EdgePadding) {
            val list = people
            if (list != null && list.isEmpty()) {
                Line(stringResource(Res.string.team_nobody))
            } else if (list != null) {
                MenuHeading(stringResource(Res.string.team_only_view))
                list.forEach { name ->
                    MenuRow(name, chosen = name in chosen, iconSlot = false) { chosen = if (name in chosen) chosen - name else chosen + name }
                }
                BoxDivider()
                MenuHeading(stringResource(Res.string.share_expires_after))
                Lifetimes.forEach { (h, label) -> MenuRow(stringResource(label), chosen = hours == h, iconSlot = false) { hours = h } }
            }
            problem?.let { Line(failure ?: stringResource(it.sentence())) }
        }
    }
}

private enum class ShareStep { Choose, Merge, Create }

/**
 * Sharing to a shared album: which one, and then a new folder or into one that is there. [name] is what a new folder is
 * called to begin with.
 */
@Composable
internal fun TeamShareBox(services: AppServices, source: TeamSource, name: String, onDismiss: () -> Unit, onShared: (ActionResult) -> Unit) {
    var albums by remember { mutableStateOf<List<TeamAlbum>?>(null) }
    LaunchedEffect(Unit) { albums = services.albums.loadTeam().albums.filter { it.canUpload } }
    var group by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf(ShareStep.Choose) }
    var folder by remember { mutableStateOf("") }
    var fresh by remember { mutableStateOf(name) }
    var failure by remember { mutableStateOf<AlbumResult.Failed?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SystemBack(onDismiss)
    val all = albums ?: return
    val album = all.firstOrNull { it.group == group } ?: all.firstOrNull()

    fun send(path: String, create: Boolean) {
        val to = album ?: return
        if (sending) return
        sending = true
        failure = null
        scope.launch {
            when (val result = services.api.shareToTeam(to.group, path, create, source)) {
                is AlbumResult.Ok -> onShared(result.value)
                is AlbumResult.Failed -> failure = result
            }
            sending = false
        }
    }
    val bar = when {
        album == null -> Res.string.places_ok
        step == ShareStep.Choose -> null
        else -> Res.string.action_share
    }
    BoxOverlay(
        onDismiss,
        bar = bar?.let { label ->
            {
                PillButton(label, {
                    when {
                        album == null -> onDismiss()
                        step == ShareStep.Merge -> send(folder, false)
                        fresh.isNotBlank() -> send(fresh.trim(), true)
                    }
                }, saving = sending, kind = "team-share")
            }
        },
    ) {
        if (album == null) {
            Text(stringResource(Res.string.team_none), color = PhotoPackColors.Brown, modifier = TextSides)
            return@BoxOverlay
        }
        Text(
            stringResource(
                when (step) {
                    ShareStep.Choose -> Res.string.team_album
                    ShareStep.Merge -> Res.string.team_merge
                    ShareStep.Create -> Res.string.team_create
                },
            ),
            color = PhotoPackColors.Brown,
            modifier = TextSides,
        )
        when (step) {
            ShareStep.Choose -> {
                Dropdown(album, all, { it.name }, { group = it.group })
                if (album.canMkdir) PillButton(Res.string.team_create, { step = ShareStep.Create }, Modifier.fillMaxWidth())
                QuietPill(Res.string.team_merge, {
                    folder = ""
                    step = ShareStep.Merge
                }, Modifier.fillMaxWidth())
            }
            ShareStep.Merge -> Dropdown(folder, listOf("") + album.folders.map { it.path }, { if (it.isEmpty()) album.name else folderTitlePath(it) }, { folder = it })
            ShareStep.Create -> ShareField(fresh, { fresh = it }, Res.string.team_folder_name)
        }
        failure?.let { Text(it.said(), color = PhotoPackColors.Brown, modifier = TextSides) }
    }
}

/** New photos shared by themselves: one folder for each group, off to begin with. For Settings and the first login. */
@Composable
internal fun TeamAutoChoice(services: AppServices) {
    val state by services.albums.state.collectAsState()
    val team = state.team
    val albums = team.albums.filter { it.canUpload }
    if (albums.isEmpty()) return
    var failure by remember { mutableStateOf<AlbumResult.Failed?>(null) }
    val scope = rememberCoroutineScope()
    fun save(next: TeamAuto) {
        scope.launch { failure = services.albums.saveTeamAuto(next) as? AlbumResult.Failed }
    }
    // Only the groups that have an album now are kept.
    val chosen = albums.mapNotNull { album -> team.auto.destinations[album.group]?.let { album.group to it } }.toMap()
    val off = stringResource(Res.string.team_off)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CheckRow(Res.string.team_auto, team.auto.enabled) { save(TeamAuto(it, chosen)) }
        if (team.auto.enabled) {
            albums.forEach { album ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.team_where, album.name), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
                    Dropdown(
                        chosen[album.group].orEmpty(),
                        listOf("", ".") + album.folders.map { it.path },
                        { if (it.isEmpty()) off else if (it == ".") album.name else folderTitlePath(it) },
                        { path -> save(TeamAuto(true, if (path.isEmpty()) chosen - album.group else chosen + (album.group to path))) },
                    )
                }
            }
            Text(stringResource(Res.string.team_can_take_back), color = PhotoPackColors.Brown, modifier = TextSides)
        }
        failure?.let { Text(it.said(), color = PhotoPackColors.Brown, modifier = TextSides) }
    }
}

/** Asks before shared photos are taken back. */
@Composable
internal fun TakeBackBox(onDismiss: () -> Unit, onTakeBack: () -> Unit) {
    BoxOverlay(onDismiss, bar = { PillButton(Res.string.team_take_back, onTakeBack) }) {
        Text(stringResource(Res.string.team_take_back_question), color = PhotoPackColors.Brown)
        Text(stringResource(Res.string.team_take_back_note), color = PhotoPackColors.Brown)
    }
}
