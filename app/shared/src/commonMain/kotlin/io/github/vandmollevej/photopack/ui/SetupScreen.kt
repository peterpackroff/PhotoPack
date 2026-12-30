package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.settings_section_view
import io.github.vandmollevej.photopack.resources.view_intro
import io.github.vandmollevej.photopack.resources.setup_help_convert
import io.github.vandmollevej.photopack.resources.action_convert
import io.github.vandmollevej.photopack.resources.menu_recycle_bin
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.welcome_title
import io.github.vandmollevej.photopack.resources.welcome_what
import io.github.vandmollevej.photopack.resources.welcome_safe
import io.github.vandmollevej.photopack.resources.welcome_start
import io.github.vandmollevej.photopack.resources.welcome_about
import io.github.vandmollevej.photopack.resources.about_version
import io.github.vandmollevej.photopack.resources.about_copyright
import io.github.vandmollevej.photopack.resources.about_owned
import io.github.vandmollevej.photopack.resources.about_no_copy
import io.github.vandmollevej.photopack.resources.about_others
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.sync.nowMillis
import io.github.vandmollevej.photopack.sync.rfc3339
import io.github.vandmollevej.photopack.resources.setup_help_remove_title
import io.github.vandmollevej.photopack.resources.setup_help_remove
import io.github.vandmollevej.photopack.resources.setup_help_limit_title
import io.github.vandmollevej.photopack.resources.setup_help_limit
import io.github.vandmollevej.photopack.resources.setup_help_cache_title
import io.github.vandmollevej.photopack.resources.setup_help_cache
import io.github.vandmollevej.photopack.resources.setup_help_clear_title
import io.github.vandmollevej.photopack.resources.setup_help_clear
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.blur
import androidx.compose.ui.semantics.Role
import io.github.vandmollevej.photopack.resources.setup_help_folder_title
import io.github.vandmollevej.photopack.resources.setup_help_folder
import io.github.vandmollevej.photopack.resources.setup_help_access_title
import io.github.vandmollevej.photopack.resources.setup_help_access
import io.github.vandmollevej.photopack.resources.setup_help_auto_title
import io.github.vandmollevej.photopack.resources.setup_help_auto
import io.github.vandmollevej.photopack.resources.setup_help_scope_title
import io.github.vandmollevej.photopack.resources.setup_help_scope
import io.github.vandmollevej.photopack.resources.setup_help_delete_title
import io.github.vandmollevej.photopack.resources.setup_help_delete
import io.github.vandmollevej.photopack.resources.setup_learn_more
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.resources.setup_done
import io.github.vandmollevej.photopack.resources.setup_later
import io.github.vandmollevej.photopack.resources.setup_next
import io.github.vandmollevej.photopack.resources.setup_title_upload
import io.github.vandmollevej.photopack.resources.setup_title_screenshots
import io.github.vandmollevej.photopack.resources.setup_title_files
import io.github.vandmollevej.photopack.resources.setup_title_space
import io.github.vandmollevej.photopack.resources.setup_title_after
import io.github.vandmollevej.photopack.resources.setup_after_admin
import io.github.vandmollevej.photopack.resources.setup_after_allowed
import io.github.vandmollevej.photopack.resources.setup_after_change
import io.github.vandmollevej.photopack.resources.setup_after_more
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.MyFolderQuestion
import io.github.vandmollevej.photopack.net.Place
import io.github.vandmollevej.photopack.resources.my_folder_title
import io.github.vandmollevej.photopack.resources.my_folder_intro
import io.github.vandmollevej.photopack.resources.my_folder_in
import io.github.vandmollevej.photopack.resources.my_folder_goes
import io.github.vandmollevej.photopack.resources.my_folder_refused
import io.github.vandmollevej.photopack.resources.my_folder_home
import io.github.vandmollevej.photopack.net.Me
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

// The layout is the owner's (see docs/DESIGN.md): a box like the other boxes, with the page number, the bold intro and a
// couple of questions, all at the left. Under the box a fixed line with "Set up later" (plain text) and Next.

private enum class Step { Folder, Upload, Deletion, View, Screenshots, Network, Live, Video, Name, Conflicts, Remove, Face, Sharing, After }

private val Pages = listOf(
    listOf(Step.Folder, Step.Upload, Step.Deletion),
    listOf(Step.View),
    listOf(Step.Screenshots, Step.Network),
    listOf(Step.Live, Step.Video, Step.Name, Step.Conflicts),
    listOf(Step.Remove, Step.Face),
    // Nothing to choose: what can be done later, under Settings.
    listOf(Step.After),
)

private val Titles = listOf(
    Res.string.setup_title_upload,
    Res.string.setup_title_screenshots,
    Res.string.setup_title_files,
    Res.string.setup_title_space,
    Res.string.setup_title_after,
)

/** The setup at the first login (requirement R69): every answer is kept at once, so that it goes on where it was left. */
@Composable
internal fun SetupScreen(services: AppServices) {
    val sync = services.sync
    val settings by sync.settings.collectAsState()
    val library by services.library.state.collectAsState()
    val photos = rememberPhotoAccess(sync.library)
    val albums by services.albums.state.collectAsState()
    LaunchedEffect(services.albums) { services.albums.refresh() }
    // A page of its own before the last one, only for a user who has shared albums.
    val sharing = if (albums.team.albums.isEmpty()) emptyList() else listOf(listOf(Step.Sharing))
    val asked = Pages.map { page -> page.filter { it != Step.Live || sync.library.hasLivePhotos } }
    val pages = asked.dropLast(1) + sharing + asked.takeLast(1)
    val at = settings.setupStep.coerceIn(0, pages.lastIndex)

    // The user's own PhotoPack folder to begin with (requirement R62), else the one called photo, else the first one.
    val writable = library.folders.filter { it.rights.upload }
    LaunchedEffect(writable, settings.folderId) {
        if (settings.folderId.isEmpty() && writable.isNotEmpty()) {
            val folder = writable.firstOrNull { it.own || (it.kind == "personal" && it.name == "PhotoPack") }
                ?: writable.firstOrNull { it.name.equals("photo", ignoreCase = true) } ?: writable.first()
            sync.choose(settings.copy(folderId = folder.id))
        }
    }

    var help by remember { mutableStateOf(false) }

    // The welcome stands before the first question, and not again once the setup is under way.
    var welcomed by rememberSaveable { mutableStateOf(at > 0) }
    if (!welcomed) {
        Welcome { welcomed = true }
        return
    }

    // Where the user's own PhotoPack folder shall be: asked once, before the questions.
    var placed by rememberSaveable { mutableStateOf(at > 0) }
    if (!placed) {
        MyFolder(services) { id ->
            if (id != null) sync.choose(settings.copy(folderId = id, folderPath = ""))
            placed = true
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .then(if (help) Modifier.blur(BackgroundBlur) else Modifier)
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .imePadding(),
    ) {
        // The questions in a box of the same form as the other boxes; the buttons on a line of their own under it.
        Column(Modifier.weight(1f).fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, top = EdgePadding)) {
            val shape = RoundedCornerShape(28.dp)
            key(at) {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .border(1.dp, PhotoPackColors.Edge, shape)
                        .clip(shape)
                        .verticalScroll(rememberScrollState())
                        .padding(EdgePadding),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("${at + 1}/${pages.size}", color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
                    val title = when {
                        Step.View in pages[at] -> Res.string.settings_section_view
                        Step.Sharing in pages[at] -> Res.string.menu_sharing
                        Step.After in pages[at] -> Titles.last()
                        // The titles know nothing of the page of the view, which stands second.
                        else -> Titles[if (at == 0) 0 else at - 1]
                    }
                    Text(stringResource(title), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
                    pages[at].forEach { step ->
                        when (step) {
                            Step.View -> ViewChoice(services, Res.string.view_intro)
                            Step.Folder -> FolderChoice(library.folders, albums.albums, settings, sync::choose)
                            Step.Upload -> UploadChoice(photos.access, sync.library.accessDenied(), photos.ask, sync.library::openSettings, settings, sync::choose)
                            Step.Deletion -> ServerDeletionChoice(settings, sync::choose)
                            Step.Screenshots -> ScreenshotChoice(settings, sync::choose)
                            Step.Network -> NetworkChoice(settings, video = false, sync::choose)
                            Step.Name -> {
                                NameChoice(settings, sync::choose)
                                ScreenshotNameChoice(settings, sync::choose)
                            }
                            Step.Live -> LiveChoice(settings, sync::choose)
                            Step.Video -> NetworkChoice(settings, video = true, sync::choose)
                            Step.Conflicts -> ConflictRows(settings, sync::choose)
                            Step.Face -> {
                                FaceChoice(settings, sync::choose)
                                Stack { MessageParts(services, reminders = false) }
                            }
                            Step.Sharing -> TeamAutoChoice(services)
                            Step.After -> AfterSetup(library.me)
                            Step.Remove -> {
                                RemoveChoice(sync.library, settings, sync::choose)
                                RemoveLimits(sync.library, settings, sync::choose)
                                CacheChoice(services.cache)
                                ClearUploaded(sync)
                                SectionHeading(Res.string.menu_recycle_bin)
                                RecycleRulesChoice(services, used = null)
                                SectionHeading(Res.string.menu_people)
                                MinPhotos(services)
                                FrontOnly(services)
                            }
                        }
                    }
                }
            }
            // Right under the box, at the right: the longer explanation of the questions on the first and the last page.
            if (at == 0 || Step.Remove in pages[at]) {
                Row(
                    Modifier.align(Alignment.End).clickable(role = Role.Button) { help = true }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(Res.string.setup_learn_more), color = PhotoPackColors.Brown)
                    Icon(SearchSymbols.Info, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(IconSize))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(EdgePadding), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.setup_later),
                color = PhotoPackColors.Brown,
                modifier = Modifier.clickable { sync.choose(settings.withoutUpload().copy(setupSeen = true)) }.padding(vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            val last = at == pages.lastIndex
            PillButton(
                if (last) Res.string.setup_done else Res.string.setup_next,
                onClick = { sync.choose(if (last) settings.copy(setupSeen = true) else settings.copy(setupStep = at + 1)) },
                modifier = Modifier.widthIn(min = 96.dp),
            )
        }
    }

    if (help) SetupHelp(space = Step.Remove in pages[at]) { help = false }
}

/** The place of the PhotoPack folder. [onDone] gets the id of the folder, null when none was made or none was to be. */
@Composable
private fun MyFolder(services: AppServices, onDone: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf<MyFolderQuestion?>(null) }
    var places by remember { mutableStateOf(emptyMap<String, List<Place>>()) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    var chosen by remember { mutableStateOf("/PhotoPack") }
    var refused by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun read(path: String) {
        val result = services.api.myFolderPlaces(path)
        if (result is ApiResult.Ok) places = places + (path to result.value)
    }
    LaunchedEffect(Unit) {
        val asked = (services.api.myFolder() as? ApiResult.Ok)?.value
        if (asked == null || !asked.ask) return@LaunchedEffect onDone(null)
        if (asked.canChoose) read("")
        question = asked
    }
    val asked = question
    if (asked == null) {
        Box(Modifier.fillMaxSize().background(PhotoPackColors.Cream))
        return
    }

    fun make(parent: String, leave: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val result = services.api.makeMyFolder(parent)
            busy = false
            if (result is ApiResult.Ok) {
                services.library.reload()
                onDone(result.value)
            } else if (leave) {
                onDone(null)
            } else {
                refused = true
            }
        }
    }

    val home = stringResource(Res.string.my_folder_home)
    val where = if (chosen == "/PhotoPack") "PhotoPack" else (chosen.trim('/').split('/').mapIndexed { i, part -> if (i == 0 && part == "home") home else part } + "PhotoPack").joinToString(" / ")

    @Composable
    fun place(at: Place, depth: Int) {
        val isOpen = at.path in open
        FolderRow(
            if (depth == 0 && at.name == "home") home else at.name,
            depth,
            chosen = chosen == at.path,
            // PhotoPack's own folder has nothing to unfold.
            more = at.path != "/PhotoPack",
            open = isOpen,
            onChoose = { chosen = at.path; refused = false },
        ) {
            if (at.path == "/PhotoPack") {
                chosen = at.path
                refused = false
                return@FolderRow
            }
            open = if (isOpen) open - at.path else open + at.path
            if (!isOpen && at.path !in places) scope.launch { read(at.path) }
        }
        if (isOpen) places[at.path].orEmpty().forEach { child -> place(child, depth + 1) }
    }

    Column(Modifier.fillMaxSize().background(PhotoPackColors.Cream).pointerInput(Unit) { detectTapGestures { } }.safeDrawingPadding()) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(start = EdgePadding, end = EdgePadding, top = EdgePadding)) {
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .border(1.dp, PhotoPackColors.Edge, shape)
                    .clip(shape)
                    .verticalScroll(rememberScrollState())
                    .padding(EdgePadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(Res.string.my_folder_title), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold)
                Text(stringResource(Res.string.my_folder_intro), color = PhotoPackColors.Brown)
                if (asked.canChoose) {
                    Text(stringResource(Res.string.my_folder_in), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold)
                    Column { places[""].orEmpty().forEach { place(it, 0) } }
                }
                Text(stringResource(Res.string.my_folder_goes, where), color = PhotoPackColors.Brown)
                if (refused) Text(stringResource(Res.string.my_folder_refused), color = PhotoPackColors.Brown)
            }
        }
        Row(Modifier.fillMaxWidth().padding(EdgePadding), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.setup_later),
                color = PhotoPackColors.Brown,
                modifier = Modifier.clickable { make("/PhotoPack", leave = true) }.padding(vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            PillButton(Res.string.setup_next, onClick = { make(chosen, leave = false) }, modifier = Modifier.widthIn(min = 96.dp))
        }
    }
}

/** The last page: what this user may do besides, and what is only found under Settings. */
@Composable
private fun AfterSetup(me: Me?) {
    if (me?.manageTags == true) {
        Text(stringResource(if (me.isAdmin) Res.string.setup_after_admin else Res.string.setup_after_allowed), color = PhotoPackColors.Brown, modifier = TextSides)
    }
    Text(stringResource(Res.string.setup_after_change), color = PhotoPackColors.Brown, modifier = TextSides)
    Text(stringResource(Res.string.setup_after_more), color = PhotoPackColors.Brown, modifier = TextSides)
}

/** What PhotoPack is, without a box, in the middle of the screen. */
@Composable
private fun Welcome(onStart: () -> Unit) {
    var about by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .then(if (about) Modifier.blur(BackgroundBlur) else Modifier)
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = BoxSides).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(Res.string.welcome_title), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
            Text(stringResource(Res.string.welcome_what), color = PhotoPackColors.Brown, modifier = TextSides)
            Text(stringResource(Res.string.welcome_safe), color = PhotoPackColors.Brown, modifier = TextSides)
            // The first thing to choose.
            LanguagePicker()
            // The one square button of the app, with more air above it than between the lines.
            Text(
                stringResource(Res.string.welcome_start),
                color = PhotoPackColors.RoyalBlue,
                fontSize = 17.sp,
                modifier = Modifier.padding(horizontal = TextInset)
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 32.dp)
                    .border(1.dp, PhotoPackColors.Brown, RectangleShape)
                    .clickable(role = Role.Button, onClick = onStart)
                    .padding(horizontal = TextInset, vertical = 12.dp),
            )
        }
        Text(
            stringResource(Res.string.welcome_about),
            color = PhotoPackColors.RoyalBlue,
            modifier = Modifier.align(Alignment.BottomCenter).clickable(role = Role.Button) { about = true }.padding(EdgePadding),
        )
    }
    if (about) About { about = false }
}

/** The version, the year and whose it is. */
@Composable
private fun About(onClose: () -> Unit) = BoxOverlay(onClose) {
    // The year of today, so that nobody has to change it.
    val year = remember { rfc3339(nowMillis()).take(4) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.about_version, appVersion()), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
        Text(stringResource(Res.string.about_copyright, year), color = PhotoPackColors.Brown, modifier = TextSides)
        Text(stringResource(Res.string.about_owned), color = PhotoPackColors.Brown, modifier = TextSides)
        Text(stringResource(Res.string.about_no_copy), color = PhotoPackColors.Brown, modifier = TextSides)
        Text(stringResource(Res.string.about_others), color = PhotoPackColors.Brown, modifier = TextSides)
    }
}

@Composable
private fun SetupHelp(space: Boolean, onClose: () -> Unit) = BoxOverlay(onClose) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (space) {
            HelpSection(Res.string.setup_help_remove_title, Res.string.setup_help_remove)
            HelpSection(Res.string.setup_help_limit_title, Res.string.setup_help_limit)
            HelpSection(Res.string.setup_help_cache_title, Res.string.setup_help_cache)
            HelpSection(Res.string.setup_help_clear_title, Res.string.setup_help_clear)
            if (convertsHeic) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.action_convert), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
                    TextWithPlus(stringResource(Res.string.setup_help_convert))
                }
            }
            return@Column
        }
        HelpSection(Res.string.setup_help_folder_title, Res.string.setup_help_folder)
        HelpSection(Res.string.setup_help_access_title, Res.string.setup_help_access)
        HelpSection(Res.string.setup_help_auto_title, Res.string.setup_help_auto)
        HelpSection(Res.string.setup_help_scope_title, Res.string.setup_help_scope)
        HelpSection(Res.string.setup_help_delete_title, Res.string.setup_help_delete)
    }
}

@Composable
private fun HelpSection(title: StringResource, text: StringResource) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(title), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
    Text(stringResource(text), color = PhotoPackColors.Brown, modifier = TextSides)
}
