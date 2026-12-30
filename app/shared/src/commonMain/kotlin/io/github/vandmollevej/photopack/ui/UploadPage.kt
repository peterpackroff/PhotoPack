package io.github.vandmollevej.photopack.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.settings_section_screenshots
import io.github.vandmollevej.photopack.resources.settings_section_upload
import io.github.vandmollevej.photopack.resources.sync_status
import io.github.vandmollevej.photopack.resources.upload_deletion
import io.github.vandmollevej.photopack.resources.upload_names
import io.github.vandmollevej.photopack.resources.upload_photos
import io.github.vandmollevej.photopack.resources.upload_videos
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/** Settings, Upload: where the photos of the phone go, which of them and when, their names, and what is deleted. */
@Composable
internal fun UploadPage(services: AppServices, onBack: () -> Unit) {
    val sync = services.sync
    val chosen by sync.settings.collectAsState()
    val state by sync.engine.state.collectAsState()
    val library by services.library.state.collectAsState()
    val albums by services.albums.state.collectAsState()
    val photos = rememberPhotoAccess(sync.library)
    SettingsPage(Res.string.settings_section_upload, onBack) {
        Text(stringResource(Res.string.sync_status, state.uploaded, state.waiting), color = PhotoPackColors.Brown, modifier = TextSides)
        state.problem?.let { Text(state.message ?: stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
        FolderChoice(library.folders, albums.albums, chosen, sync::choose)
        UploadChoice(photos.access, sync.library.accessDenied(), photos.ask, sync.library::openSettings, chosen, sync::choose)
        PageTitleLine(Res.string.upload_photos)
        NetworkChoice(chosen, video = false, sync::choose)
        if (sync.library.hasLivePhotos) LiveChoice(chosen, sync::choose)
        PageTitleLine(Res.string.upload_videos)
        NetworkChoice(chosen, video = true, sync::choose)
        PageTitleLine(Res.string.settings_section_screenshots)
        ScreenshotChoice(chosen, sync::choose)
        ScreenshotNameChoice(chosen, sync::choose)
        PageTitleLine(Res.string.upload_names)
        NameChoice(chosen, sync::choose)
        ConflictRows(chosen, sync::choose)
        PageTitleLine(Res.string.upload_deletion)
        RemoveChoice(sync.library, chosen, sync::choose)
        ServerDeletionChoice(chosen, sync::choose)
    }
}
