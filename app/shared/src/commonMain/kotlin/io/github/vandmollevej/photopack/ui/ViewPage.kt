package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.settings_photo_strip
import io.github.vandmollevej.photopack.resources.settings_section_view
import io.github.vandmollevej.photopack.resources.view_default
import io.github.vandmollevej.photopack.resources.view_folders
import io.github.vandmollevej.photopack.resources.view_gallery
import io.github.vandmollevej.photopack.resources.view_intro_settings
import io.github.vandmollevej.photopack.resources.view_per_row
import io.github.vandmollevej.photopack.sync.SyncSettings
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/** Settings, View: what is shown, how the gallery opens, and the strip under an opened photo. */
@Composable
internal fun ViewPage(services: AppServices, onBack: () -> Unit) {
    val sync = services.sync
    val chosen by sync.settings.collectAsState()
    SettingsPage(Res.string.settings_section_view, onBack) {
        PageTitleLine(Res.string.view_folders)
        ViewChoice(services, Res.string.view_intro_settings, renames = true)
        PageTitleLine(Res.string.view_gallery)
        GalleryChoice(chosen, sync::choose)
        PageTitleLine(Res.string.settings_photo_strip)
        StripChoice(chosen.stripCropped) { sync.choose(chosen.copy(stripCropped = it)) }
        PlaceChoice(chosen.placeShown) { sync.choose(chosen.copy(placeShown = it)) }
        MapChoice(services, chosen.mapStyle) { sync.choose(chosen.copy(mapStyle = it)) }
        NearChoice(services, chosen.mapStrip) { sync.choose(chosen.copy(mapStrip = it)) }
    }
}

/** What the gallery opens with: the view, and how many photos stand in a row, with a sample of it. */
@Composable
private fun GalleryChoice(settings: SyncSettings, choose: (SyncSettings) -> Unit) {
    Stack(Modifier.headingPart()) {
        FieldLabel(Res.string.view_default)
        Row(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            ViewMode.entries.forEach { mode ->
                val on = mode == settings.galleryMode
                val said = stringResource(viewLabel(mode))
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        Modifier.size(TopButtonSize).clip(CircleShape)
                            .background(if (on) PhotoPackColors.Brown else PhotoPackColors.Edge)
                            .semantics {
                                contentDescription = said
                                selected = on
                            }
                            .clickable(role = Role.RadioButton) { choose(settings.copy(galleryMode = mode)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(mode.icon(), contentDescription = null, tint = if (on) PhotoPackColors.Cream else PhotoPackColors.Brown, modifier = Modifier.size(TopIconSize))
                    }
                    Text(said, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Stack(Modifier.headingPart()) {
        FieldLabel(Res.string.view_per_row)
        Dropdown(settings.galleryColumns, SyncSettings.COLUMNS, { it.toString() }, { choose(settings.copy(galleryColumns = it)) }, Modifier.fillMaxWidth(0.5f))
    }
    Column(TextSides.widthIn(max = 300.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(settings.galleryColumns) { Box(Modifier.weight(1f).aspectRatio(1f).background(PhotoPackColors.Edge)) }
            }
        }
    }
}
