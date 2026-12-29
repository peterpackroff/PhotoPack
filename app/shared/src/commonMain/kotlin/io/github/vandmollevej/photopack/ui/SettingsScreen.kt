package io.github.vandmollevej.photopack.ui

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
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.settings_cache_size
import io.github.vandmollevej.photopack.resources.settings_clear
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_megabytes
import io.github.vandmollevej.photopack.resources.settings_newest
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.resources.settings_section_cache
import io.github.vandmollevej.photopack.resources.settings_section_files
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
                Text(stringResource(Res.string.sync_status, syncState.uploaded, syncState.waiting), color = PhotoPackColors.Brown)
                syncState.problem?.let { Text(syncState.message ?: stringResource(it.sentence()), color = PhotoPackColors.Brown) }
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

                SectionHeading(Res.string.settings_section_cache)
                Text(stringResource(Res.string.settings_cache_size), color = PhotoPackColors.Brown)
                val size = settings.maxMegabytes
                TextPill(
                    if (size < 1024) stringResource(Res.string.settings_megabytes, size) else stringResource(Res.string.settings_gigabytes, size / 1024),
                    onClick = { scope.launch { cache.choose(settings.copy(maxMegabytes = CacheSettings.next(CacheSettings.MAX_CHOICES, size))) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(Res.string.settings_newest), color = PhotoPackColors.Brown)
                TextPill(
                    if (settings.newest == 0) stringResource(Res.string.settings_off) else settings.newest.toString(),
                    onClick = { scope.launch { cache.choose(settings.copy(newest = CacheSettings.next(CacheSettings.NEWEST_CHOICES, settings.newest))) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(Res.string.settings_used, (used / (1024 * 1024)).toInt()), color = PhotoPackColors.Brown)
                QuietPill(
                    Res.string.settings_clear,
                    onClick = {
                        scope.launch {
                            cache.clear()
                            services.thumbnails.forget()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                FaceChoice(chosen, sync::choose, heading = true)

                SectionHeading(Res.string.settings_section_language)
                LanguagePicker()

                SectionHeading(Res.string.menu_people)
                MinPhotos(services)
                FrontOnly(services)
            }
    }
}

/** How many photos a person must be in before being shown under People and asked about in Face training. */
@Composable
private fun MinPhotos(services: AppServices) {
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
        Text(stringResource(Res.string.settings_min_photos, number), color = PhotoPackColors.Brown)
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
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown) }
}

private val MinPhotosChoices = listOf(1, 2, 3, 4, 5, 10, 20)

/** Whether profiles are left out of the faces that are suggested. */
@Composable
private fun FrontOnly(services: AppServices) {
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
    problem?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown) }
}

/** The heading of a group: the name in bold between two lines, as "Albums" in the editor of the left column. */
@Composable
internal fun SectionHeading(title: StringResource) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
        Text(stringResource(title), color = PhotoPackColors.Brown, fontWeight = FontWeight.Bold)
        HorizontalDivider(Modifier.weight(1f), color = PhotoPackColors.Edge)
    }
}
