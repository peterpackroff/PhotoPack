package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.settings_converted_local
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.RecycleRules
import io.github.vandmollevej.photopack.net.recycleRules
import io.github.vandmollevej.photopack.net.saveRecycleRules
import io.github.vandmollevej.photopack.resources.menu_recycle_bin
import io.github.vandmollevej.photopack.resources.places_save
import io.github.vandmollevej.photopack.resources.recycle_rules_note
import io.github.vandmollevej.photopack.resources.recycle_rules_older
import io.github.vandmollevej.photopack.resources.recycle_rules_size
import io.github.vandmollevej.photopack.resources.recycle_rules_count
import io.github.vandmollevej.photopack.resources.recycle_rules_days
import io.github.vandmollevej.photopack.resources.recycle_rules_photos
import io.github.vandmollevej.photopack.resources.recycle_rules_warning
import io.github.vandmollevej.photopack.resources.recycle_rules_not_saved
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import kotlinx.coroutines.delay
import io.github.vandmollevej.photopack.net.TagAdmin
import io.github.vandmollevej.photopack.net.tagAdmin
import io.github.vandmollevej.photopack.net.changeAllTags
import io.github.vandmollevej.photopack.net.undoTagRun
import io.github.vandmollevej.photopack.resources.settings_section_tags
import io.github.vandmollevej.photopack.resources.settings_manage_tags
import io.github.vandmollevej.photopack.resources.tag_admin_off
import io.github.vandmollevej.photopack.resources.tag_admin_none
import io.github.vandmollevej.photopack.resources.tag_admin_help
import io.github.vandmollevej.photopack.resources.tag_admin_new_name
import io.github.vandmollevej.photopack.resources.tag_admin_merge_question
import io.github.vandmollevej.photopack.resources.tag_admin_rename_question
import io.github.vandmollevej.photopack.resources.tag_admin_delete_question
import io.github.vandmollevej.photopack.resources.tag_admin_merge
import io.github.vandmollevej.photopack.resources.people_rename
import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.resources.tag_admin_log
import io.github.vandmollevej.photopack.resources.tag_admin_deleted
import io.github.vandmollevej.photopack.resources.tag_admin_running
import io.github.vandmollevej.photopack.resources.tag_admin_undoing
import io.github.vandmollevej.photopack.resources.tag_admin_undone
import io.github.vandmollevej.photopack.resources.tag_admin_stopped
import io.github.vandmollevej.photopack.resources.tag_admin_done
import io.github.vandmollevej.photopack.resources.tag_admin_changed
import io.github.vandmollevej.photopack.resources.tag_admin_failed
import io.github.vandmollevej.photopack.resources.tag_admin_undo_question
import io.github.vandmollevej.photopack.resources.geotags_undo
import io.github.vandmollevej.photopack.resources.tag_admin_yes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.library.CacheSettings
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.frontOnly
import io.github.vandmollevej.photopack.net.setFrontOnly
import io.github.vandmollevej.photopack.resources.people_cancel
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.mail_server
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.settings_clear
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_megabytes
import io.github.vandmollevej.photopack.resources.settings_newest
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.resources.settings_section_cache
import io.github.vandmollevej.photopack.resources.settings_section_files
import io.github.vandmollevej.photopack.resources.settings_section_notifications
import io.github.vandmollevej.photopack.resources.settings_section_remove
import io.github.vandmollevej.photopack.resources.settings_section_screenshots
import io.github.vandmollevej.photopack.resources.settings_section_upload
import io.github.vandmollevej.photopack.resources.settings_used
import io.github.vandmollevej.photopack.resources.sync_status
import io.github.vandmollevej.photopack.net.minPhotos
import io.github.vandmollevej.photopack.net.setMinPhotos
import io.github.vandmollevej.photopack.resources.settings_min_photos
import io.github.vandmollevej.photopack.resources.settings_front_only
import io.github.vandmollevej.photopack.resources.settings_section_language
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// The layout is the owner's: each group under a heading with a line out to each side, centred as in the setup at the first
// login (see docs/DESIGN.md).

/** Settings: the upload from the phone, how much room the pictures kept on the phone may take, and how many of the newest photos are kept ready. */
@Composable
internal fun SettingsScreen(services: AppServices, onBack: () -> Unit) {
    val cache = services.cache
    val settings by cache.settings.collectAsState()
    val used by cache.cache.used.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(cache) { cache.cache.open() }
    val sync = services.sync
    val chosen by sync.settings.collectAsState()
    val syncState by sync.engine.state.collectAsState()
    val library by services.library.state.collectAsState()
    val photos = rememberPhotoAccess(sync.library)
    val albums by services.albums.state.collectAsState()
    LaunchedEffect(services.albums) { services.albums.refresh() }
    DisposableEffect(sync) {
        sync.editing = true
        onDispose { sync.editing = false }
    }
    var tagsOpen by remember { mutableStateOf(false) }
    if (tagsOpen) {
        ManageTagsScreen(services) { tagsOpen = false }
        return
    }
    var mailOpen by remember { mutableStateOf(false) }
    if (mailOpen) {
        MailServerScreen(services) { mailOpen = false }
        return
    }
    ScreenFrame(Res.string.menu_settings, onBack) {
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(EdgePadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (albums.team.albums.isNotEmpty()) {
                    SectionHeading(Res.string.menu_sharing)
                    TeamAutoChoice(services)
                }
                SectionHeading(Res.string.settings_section_upload)
                Text(stringResource(Res.string.sync_status, syncState.uploaded, syncState.waiting), color = PhotoPackColors.Brown, modifier = TextSides)
                syncState.problem?.let { Text(syncState.message ?: stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                FolderChoice(library.folders, albums.albums, chosen, sync::choose)
                UploadChoice(photos.access, sync.library.accessDenied(), photos.ask, chosen, sync::choose)
                NetworkChoice(chosen, sync::choose)
                SectionHeading(Res.string.settings_section_screenshots)
                ScreenshotChoice(chosen, sync::choose)
                SectionHeading(Res.string.settings_section_files)
                if (sync.library.hasLivePhotos) LiveChoice(chosen, sync::choose)
                VideoChoice(chosen, sync::choose)
                NameChoice(chosen, sync::choose)
                ConflictRows(chosen, sync::choose)
                SectionHeading(Res.string.settings_section_remove)
                RemoveChoice(sync.library, chosen, sync::choose)
                ClearUploaded(sync)

                SectionHeading(Res.string.menu_recycle_bin)
                RecycleRulesChoice(services)

                SectionHeading(Res.string.settings_section_notifications)
                PushChoice(services)

                SectionHeading(Res.string.settings_section_cache)
                if (convertsHeic) Text(stringResource(Res.string.settings_converted_local), color = PhotoPackColors.Brown, modifier = TextSides)
                CacheSizeChoice(cache)
                FieldLabel(Res.string.settings_newest)
                TextPill(
                    if (settings.newest == 0) stringResource(Res.string.settings_off) else settings.newest.toString(),
                    onClick = { scope.launch { cache.choose(settings.copy(newest = CacheSettings.next(CacheSettings.NEWEST_CHOICES, settings.newest))) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(Res.string.settings_used, (used / (1024 * 1024)).toInt()), color = PhotoPackColors.Brown, modifier = TextSides)
                Text(
                    stringResource(Res.string.settings_clear),
                    color = PhotoPackColors.Brown,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.padding(horizontal = TextInset).align(Alignment.CenterHorizontally).clickable(role = Role.Button) {
                        scope.launch {
                            cache.clear()
                            services.thumbnails.forget()
                        }
                    }.padding(vertical = 12.dp),
                )

                FaceChoice(chosen, sync::choose, heading = true)

                SectionHeading(Res.string.settings_section_language)
                LanguagePicker()

                SectionHeading(Res.string.menu_people)
                MinPhotos(services)
                FrontOnly(services)

                // Only for those the administrator has given "Manage tags" (and the administrators themselves).
                if (library.me?.manageTags == true) {
                    SectionHeading(Res.string.settings_section_tags)
                    QuietPill(Res.string.settings_manage_tags, onClick = { tagsOpen = true }, modifier = Modifier.fillMaxWidth())
                }
                if (library.me?.isAdmin == true) {
                    SectionHeading(Res.string.mail_server)
                    QuietPill(Res.string.mail_server, onClick = { mailOpen = true }, modifier = Modifier.fillMaxWidth())
                }
            }
    }
}

// The same choices as the server takes and the web page shows; 0 is off.
private val RULE_DAYS = listOf(0, 30, 90, 180, 365)
private val RULE_GIGABYTES = listOf(0, 1, 5, 10, 50)
private val RULE_PHOTOS = listOf(0, 100, 500, 1000, 5000)

/**
 * The rules that empty the recycle bin, also in the setup at the first login. Every one is off until the user chooses it,
 * and nothing is sent before Save, because what a rule removes is gone for good.
 */
@Composable
internal fun RecycleRulesChoice(services: AppServices) {
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<RecycleRules?>(null) }
    var chosen by remember { mutableStateOf(RecycleRules()) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(services.api) {
        when (val result = services.api.recycleRules()) {
            is ApiResult.Ok -> {
                saved = result.value
                chosen = result.value
            }
            is ApiResult.Failed -> problem = result.problem
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.recycle_rules_note), color = PhotoPackColors.Brown, modifier = TextSides)
        problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
        val kept = saved ?: return@Column
        val off = stringResource(Res.string.settings_off)
        val days = RULE_DAYS.associateWith { if (it == 0) off else stringResource(Res.string.recycle_rules_days, it) }
        val sizes = RULE_GIGABYTES.associateWith { if (it == 0) off else stringResource(Res.string.settings_gigabytes, it) }
        val numbers = RULE_PHOTOS.associateWith { if (it == 0) off else stringResource(Res.string.recycle_rules_photos, it) }
        LimitChoice(Res.string.recycle_rules_older, RULE_DAYS, chosen.days, { days[it] ?: it.toString() }) { chosen = chosen.copy(days = it) }
        LimitChoice(Res.string.recycle_rules_size, RULE_GIGABYTES, chosen.gigabytes, { sizes[it] ?: it.toString() }) {
            chosen = chosen.copy(gigabytes = it)
        }
        LimitChoice(Res.string.recycle_rules_count, RULE_PHOTOS, chosen.photos, { numbers[it] ?: it.toString() }) {
            chosen = chosen.copy(photos = it)
        }
        if (failed) Text(stringResource(Res.string.recycle_rules_not_saved), color = PhotoPackColors.Brown, modifier = TextSides)
        if (chosen == kept) return@Column
        if (chosen.on) Text(stringResource(Res.string.recycle_rules_warning), color = PhotoPackColors.Brown, modifier = TextSides)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietPill(
                Res.string.people_cancel,
                {
                    chosen = kept
                    failed = false
                },
                Modifier.weight(1f),
            )
            PillButton(
                Res.string.places_save,
                {
                    val wanted = chosen
                    saving = true
                    scope.launch {
                        failed = !services.api.saveRecycleRules(wanted)
                        if (!failed) saved = wanted
                        saving = false
                    }
                },
                Modifier.weight(1f),
                saving = saving,
            )
        }
    }
}

/** Every tag with its number of photos: mark one to rename it, several to merge them, or delete; with the log and undo. */
@Composable
private fun ManageTagsScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<TagAdmin?>(null) }
    var marked by remember { mutableStateOf(emptyList<String>()) }
    var name by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<Problem?>(null) }
    var question by remember { mutableStateOf<Pair<String, suspend () -> String?>?>(null) }
    var version by remember { mutableStateOf(0) }
    LaunchedEffect(version) {
        while (true) {
            when (val result = services.api.tagAdmin()) {
                is ApiResult.Ok -> {
                    state = result.value
                    failed = null
                    marked = marked.filter { tag -> result.value.tags.any { it.name == tag } }
                }
                is ApiResult.Failed -> failed = result.problem
            }
            if (state?.runs?.any { it.working } != true) break
            delay(2000)
        }
    }
    Box(Modifier.fillMaxSize()) {
        ScreenFrame(Res.string.settings_section_tags, onBack) {
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(EdgePadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                failed?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                problem?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
                val now = state ?: return@Column
                val busy = now.runs.any { it.working }
                val may = now.writable && !busy
                if (!now.writable) Text(stringResource(Res.string.tag_admin_off), color = PhotoPackColors.Brown, modifier = TextSides)
                if (now.tags.isEmpty()) {
                    Text(stringResource(Res.string.tag_admin_none), color = PhotoPackColors.Brown, modifier = TextSides)
                } else {
                    Text(stringResource(Res.string.tag_admin_help), color = PhotoPackColors.Brown, modifier = TextSides)
                    now.tags.forEach { tag ->
                        val on = tag.name in marked
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = PillHeight).toggleable(value = on, role = Role.Checkbox) { checked ->
                                marked = if (checked) marked + tag.name else marked - tag.name
                                // The first marked tag is the name to begin from.
                                if (checked && marked.size == 1) name = tag.name
                                if (marked.isEmpty()) name = ""
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TickBox(on)
                            Text(tag.name, color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
                            Text(tag.count.toString(), color = PhotoPackColors.Brown)
                        }
                    }
                    val hint = stringResource(Res.string.tag_admin_new_name)
                    PillField(name, { name = it.take(64) }, hint)
                    val from = marked
                    val to = name.trim()
                    val merge = from.size > 1
                    val ask = if (merge) {
                        stringResource(Res.string.tag_admin_merge_question, from.joinToString(), to)
                    } else {
                        stringResource(Res.string.tag_admin_rename_question, from.firstOrNull().orEmpty(), to)
                    }
                    PillButton(
                        if (merge) Res.string.tag_admin_merge else Res.string.people_rename,
                        onClick = { question = ask to { services.api.changeAllTags(from, to) } },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = may && from.isNotEmpty() && to.isNotEmpty(),
                    )
                    val remove = stringResource(Res.string.tag_admin_delete_question, from.joinToString())
                    QuietPill(
                        Res.string.action_delete,
                        onClick = { question = remove to { services.api.changeAllTags(from, "") } },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = may && from.isNotEmpty(),
                    )
                }
                if (now.runs.isNotEmpty()) {
                    SectionHeading(Res.string.tag_admin_log)
                    now.runs.forEach { run ->
                        val what = if (run.to.isEmpty()) {
                            stringResource(Res.string.tag_admin_deleted, run.from.joinToString())
                        } else {
                            run.from.joinToString() + " → " + run.to
                        }
                        val word = stringResource(
                            when (run.state) {
                                "running" -> Res.string.tag_admin_running
                                "undoing" -> Res.string.tag_admin_undoing
                                "undone" -> Res.string.tag_admin_undone
                                "stopped" -> Res.string.tag_admin_stopped
                                else -> Res.string.tag_admin_done
                            },
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(run.date + "  " + run.user, color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold, modifier = TextSides)
                            Text(what, color = PhotoPackColors.Brown, modifier = TextSides)
                            Text(stringResource(Res.string.tag_admin_changed, word, run.changed, run.total), color = PhotoPackColors.Brown, modifier = TextSides)
                            if (run.failed > 0) Text(stringResource(Res.string.tag_admin_failed, run.failed), color = PhotoPackColors.Brown, modifier = TextSides)
                            if (run.canUndo && may) {
                                val undo = stringResource(Res.string.tag_admin_undo_question)
                                QuietPill(Res.string.geotags_undo, onClick = { question = undo to { services.api.undoTagRun(run.id) } }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        question?.let { (text, act) ->
            BoxOverlay(
                { question = null },
                bar = {
                    PillButton(Res.string.tag_admin_yes, {
                        question = null
                        scope.launch {
                            problem = act()
                            if (problem == null) {
                                marked = emptyList()
                                name = ""
                            }
                            version++
                        }
                    })
                },
            ) {
                Text(text, color = PhotoPackColors.Brown, modifier = TextSides)
            }
        }
    }
}

/** How many photos a person must be in before being shown under People and asked about in Face training. */
@Composable
internal fun MinPhotos(services: AppServices) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<Int?>(null) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    LaunchedEffect(services.api) {
        when (val result = services.api.minPhotos()) {
            is PeopleResult.Ok -> chosen = result.value
            is PeopleResult.Failed -> problem = result.problem
            else -> Unit
        }
    }
    chosen?.let { number ->
        Text(stringResource(Res.string.settings_min_photos, number), color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold, modifier = TextSides)
        Dropdown(number, MinPhotosChoices, { it.toString() }, { next ->
            scope.launch {
                when (val result = services.api.setMinPhotos(next)) {
                    is PeopleResult.Ok -> {
                        chosen = next
                        problem = null
                    }
                    is PeopleResult.Failed -> problem = result.problem
                    else -> Unit
                }
            }
        })
    }
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
}

private val MinPhotosChoices = listOf(1, 2, 3, 4, 5, 10, 20)

/** Whether profiles are left out of the faces that are suggested. */
@Composable
internal fun FrontOnly(services: AppServices) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    LaunchedEffect(services.api) {
        when (val result = services.api.frontOnly()) {
            is PeopleResult.Ok -> on = result.value
            is PeopleResult.Failed -> problem = result.problem
            else -> Unit
        }
    }
    on?.let { checked ->
        CheckRow(Res.string.settings_front_only, checked) { next ->
            scope.launch {
                when (val result = services.api.setFrontOnly(next)) {
                    is PeopleResult.Ok -> {
                        on = next
                        problem = null
                    }
                    is PeopleResult.Failed -> problem = result.problem
                    else -> Unit
                }
            }
        }
    }
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
}

/** The heading of a group: the name in bold between two lines, as "Albums" in the editor of the left column. */
@Composable
internal fun SectionHeading(title: StringResource) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).then(TextSides),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
        Text(stringResource(title), color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold)
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
    }
}
