package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.i18n.AppLanguage
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.net.SecurityAnswer
import io.github.vandmollevej.photopack.net.SecurityChoices
import io.github.vandmollevej.photopack.net.TrustDevice
import io.github.vandmollevej.photopack.net.parseRfc3339Millis
import io.github.vandmollevej.photopack.net.security
import io.github.vandmollevej.photopack.net.setTrusted
import io.github.vandmollevej.photopack.net.setTrustedOnly
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.face_heading
import io.github.vandmollevej.photopack.resources.library_retry
import io.github.vandmollevej.photopack.resources.menu_log_out
import io.github.vandmollevej.photopack.resources.problem_unexpected
import io.github.vandmollevej.photopack.resources.security_at
import io.github.vandmollevej.photopack.resources.security_date
import io.github.vandmollevej.photopack.resources.security_devices
import io.github.vandmollevej.photopack.resources.security_home
import io.github.vandmollevej.photopack.resources.security_last_trusted
import io.github.vandmollevej.photopack.resources.security_logins
import io.github.vandmollevej.photopack.resources.security_this_device
import io.github.vandmollevej.photopack.resources.security_today
import io.github.vandmollevej.photopack.resources.security_trusted
import io.github.vandmollevej.photopack.resources.security_trusted_only
import io.github.vandmollevej.photopack.resources.security_trusted_only_note
import io.github.vandmollevej.photopack.resources.security_yesterday
import io.github.vandmollevej.photopack.resources.settings_section_security
import io.github.vandmollevej.photopack.resources.untrusted_device
import io.github.vandmollevej.photopack.resources.untrusted_how
import io.github.vandmollevej.photopack.resources.viewer_months
import io.github.vandmollevej.photopack.sync.PhotoLibrary
import io.github.vandmollevej.photopack.sync.nowMillis
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/** Settings, Security: Face ID, the devices that may show the photos, and the latest log-ins. */
@Composable
internal fun SecurityPage(services: AppServices, onBack: () -> Unit) {
    val sync = services.sync
    val settings by sync.settings.collectAsState()
    val hasLock = rememberFaceLock(onLeave = {}).available
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf<SecurityChoices?>(null) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(services) { now = services.api.security() }
    // The ticks show what the server has, so one that it refuses goes back by itself.
    fun change(call: suspend () -> SecurityAnswer) {
        scope.launch {
            val answer = call()
            answer.now?.let { now = it }
            problem = when {
                answer.now != null -> null
                answer.lastTrusted -> Res.string.security_last_trusted
                else -> Res.string.problem_unexpected
            }
        }
    }
    SettingsPage(Res.string.settings_section_security, onBack) {
        if (hasLock) {
            PageTitleLine(Res.string.face_heading)
            FaceChoice(settings, sync::choose)
        }
        val shown = now ?: return@SettingsPage
        PageTitleLine(Res.string.security_devices)
        CheckRow(Res.string.security_trusted_only, shown.trustedOnly) { on -> change { services.api.setTrustedOnly(on) } }
        Text(stringResource(Res.string.security_trusted_only_note), color = PhotoPackColors.Brown, modifier = TextSides)
        problem?.let { Text(stringResource(it), color = PhotoPackColors.Brown, modifier = TextSides) }
        shown.devices.forEach { device ->
            DeviceRow(device, whenAndWhere(sync.library, device.at, device.home, device.place)) { on -> change { services.api.setTrusted(device.id, on) } }
        }
        if (shown.logins.isNotEmpty()) PageTitleLine(Res.string.security_logins)
        shown.logins.forEach { login ->
            val place = if (login.home) stringResource(Res.string.security_home) else login.place
            Text(
                saidTime(sync.library, login.at) + "\n" + listOf(login.device, place).filter { it.isNotEmpty() }.joinToString(", "),
                color = PhotoPackColors.Brown,
                modifier = TextSides,
            )
        }
        if (shown.hasPlaces) PlacesCredit()
    }
}

/** A device with when and where it was used last, and at the right whether it is trusted. */
@Composable
private fun DeviceRow(device: TrustDevice, used: String, onTrust: (Boolean) -> Unit) {
    Row(TextSides.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Text(
            (if (device.current) stringResource(Res.string.security_this_device, device.name) else device.name) + "\n" + used,
            color = PhotoPackColors.Brown,
            modifier = Modifier.weight(1f),
        )
        Row(
            Modifier.heightIn(min = PillHeight).toggleable(device.trusted, role = Role.Checkbox, onValueChange = onTrust),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.padding(top = 3.dp)) { TickBox(device.trusted) }
            Text(stringResource(Res.string.security_trusted), color = PhotoPackColors.Brown)
        }
    }
}

/** The list of places is free when it is named where it is used. */
@Composable
private fun PlacesCredit() {
    val links = LocalUriHandler.current
    Text(
        "IP Geolocation by DB-IP",
        color = PhotoPackColors.Brown,
        style = MaterialTheme.typography.bodySmall,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.clickable(role = Role.Button) { runCatching { links.openUri("https://db-ip.com") } }.then(TextSides),
    )
}

@Composable
private fun whenAndWhere(library: PhotoLibrary, at: String, home: Boolean, place: String): String =
    listOf(saidTime(library, at), if (home) stringResource(Res.string.security_home) else place).filter { it.isNotEmpty() }.joinToString(", ")

/** "Today at 14.02", by the clock of the phone. */
@Composable
private fun saidTime(library: PhotoLibrary, at: String): String {
    val millis = parseRfc3339Millis(at) ?: return ""
    val now = remember { nowMillis() }
    val stamp = library.stampOf(millis)
    val clock = clockOf(stamp) ?: return ""
    return when (daysAgo(stamp, library.stampOf(now), library.stampOf(now - DAY_MILLIS))) {
        0 -> stringResource(Res.string.security_today, clock)
        1 -> stringResource(Res.string.security_yesterday, clock)
        else -> {
            val said = monthsInDate().getOrNull(stamp.substring(5, 7).toInt() - 1).orEmpty()
            val date = stringResource(Res.string.security_date, stamp.substring(8, 10).toInt(), said)
            val year = stamp.take(4)
            stringResource(Res.string.security_at, if (library.stampOf(now).startsWith(year)) date else "$date $year", clock)
        }
    }
}

private const val DAY_MILLIS = 86_400_000L

/** "9.40" of the stamp "2026-12-27_09.40.05", or null when it is not such a stamp. */
internal fun clockOf(stamp: String): String? {
    if (stamp.length < 16) return null
    return "${stamp.substring(11, 13).toIntOrNull() ?: return null}.${stamp.substring(14, 16)}"
}

/** 0 when [stamp] is of the day of [today], 1 when it is of that of [yesterday], and null when it is older. */
internal fun daysAgo(stamp: String, today: String, yesterday: String): Int? = when (stamp.take(10)) {
    today.take(10) -> 0
    yesterday.take(10) -> 1
    else -> null
}

/** All that a phone that is not trusted shows: why, and what to do about it on another one. */
@Composable
internal fun UntrustedScreen(onRetry: suspend () -> Unit, onLogOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(PhotoPackColors.Cream).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(EdgePadding).heightIn(min = TopButtonSize).then(TextSides), verticalAlignment = Alignment.CenterVertically) {
            PageTitle("PhotoPack")
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(Res.string.untrusted_device), color = PhotoPackColors.Brown, modifier = TextSides)
            Text(stringResource(Res.string.untrusted_how), color = PhotoPackColors.Brown, modifier = TextSides)
        }
        Row(Modifier.fillMaxWidth().padding(EdgePadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietPill(Res.string.menu_log_out, onLogOut, Modifier.weight(1f))
            PillButton(Res.string.library_retry, {
                asking = true
                scope.launch {
                    onRetry()
                    asking = false
                }
            }, Modifier.weight(1f), enabled = !asking)
        }
    }
}

/** The names of the months as they stand inside a date: only English and German write them with a capital letter. */
@Composable
internal fun monthsInDate(): List<String> {
    val months = stringArrayResource(Res.array.viewer_months)
    val language = LocalLanguage.current.current
    return if (language == AppLanguage.English || language == AppLanguage.German) months else months.map { it.lowercase() }
}
