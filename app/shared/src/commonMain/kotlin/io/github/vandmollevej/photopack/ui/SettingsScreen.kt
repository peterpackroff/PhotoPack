package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.library.CacheSettings
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.settings_cache_size
import io.github.vandmollevej.photopack.resources.settings_clear
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_megabytes
import io.github.vandmollevej.photopack.resources.settings_newest
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.resources.settings_used
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for Settings. It is the frame of the menu's screens, the framed pill that changes a
// value on each tap (as on Geotags) and the quiet pill (see docs/DESIGN.md).

/** Settings: how much room the pictures kept on the phone may take, and how many of the newest photos are kept ready. */
@Composable
internal fun SettingsScreen(services: AppServices, onBack: () -> Unit) {
    val cache = services.cache
    val settings by cache.settings.collectAsState()
    val used by cache.cache.used.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(cache) { cache.cache.open() }
    ScreenFrame(Res.string.menu_settings, onBack) {
        Column(Modifier.fillMaxWidth().padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.settings_cache_size), color = PhotoPackColors.Brown)
            val size = settings.maxMegabytes
            TextPill(
                if (size < 1024) stringResource(Res.string.settings_megabytes, size) else stringResource(Res.string.settings_gigabytes, size / 1024),
                onClick = { scope.launch { cache.choose(settings.copy(maxMegabytes = CacheSettings.next(CacheSettings.MAX_CHOICES, size))) } },
            )
            Text(stringResource(Res.string.settings_newest), color = PhotoPackColors.Brown)
            TextPill(
                if (settings.newest == 0) stringResource(Res.string.settings_off) else settings.newest.toString(),
                onClick = { scope.launch { cache.choose(settings.copy(newest = CacheSettings.next(CacheSettings.NEWEST_CHOICES, settings.newest))) } },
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
            )
        }
    }
}
