package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.notifications
import io.github.vandmollevej.photopack.net.setNotifications
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.push_bin
import io.github.vandmollevej.photopack.resources.push_bin_limit
import io.github.vandmollevej.photopack.resources.push_bin_percent
import io.github.vandmollevej.photopack.resources.push_day
import io.github.vandmollevej.photopack.resources.push_days
import io.github.vandmollevej.photopack.resources.push_failed
import io.github.vandmollevej.photopack.resources.push_month
import io.github.vandmollevej.photopack.resources.push_offline
import io.github.vandmollevej.photopack.resources.push_remind
import io.github.vandmollevej.photopack.resources.push_remind_note
import io.github.vandmollevej.photopack.resources.push_shared
import io.github.vandmollevej.photopack.resources.settings_gigabytes
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.sync.NoticeSettings
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val REMIND_DAYS = listOf(0, 1, 2, 3, 5, 7, 14, 30)
private val BIN_GIGABYTES = listOf(1, 5, 10, 50)
private val BIN_PERCENT = listOf(50, 70, 80, 90, 95)

/** The messages that the user wants from PhotoPack. */
@Composable
internal fun PushChoice(services: AppServices) {
    var chosen by remember { mutableStateOf(NoticeSettings.load(services.store)) }
    val scope = rememberCoroutineScope()
    val ask = rememberAskNotices()
    // Folders that were chosen before, such as on the web, keep the square ticked.
    LaunchedEffect(services) {
        if (!chosen.shared && !services.api.notifications()?.folders.isNullOrEmpty()) {
            chosen = chosen.copy(shared = true).also { it.save(services.store) }
        }
    }
    fun choose(next: NoticeSettings, on: Boolean = false) {
        chosen = next
        next.save(services.store)
        if (on) ask()
    }
    val off = stringResource(Res.string.settings_off)
    val day = stringResource(Res.string.push_day)
    val month = stringResource(Res.string.push_month)
    val days = REMIND_DAYS.associateWith { stringResource(Res.string.push_days, it) }
    val gigabytes = BIN_GIGABYTES.associateWith { stringResource(Res.string.settings_gigabytes, it) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldLabel(Res.string.push_remind)
            Dropdown(chosen.remindDays, REMIND_DAYS, {
                when (it) {
                    0 -> off
                    1 -> day
                    30 -> month
                    else -> days[it] ?: it.toString()
                }
            }, { choose(chosen.copy(remindDays = it), on = it > 0) })
            Text(stringResource(Res.string.push_remind_note), color = PhotoPackColors.Brown, modifier = TextSides)
        }
        CheckRow(Res.string.push_failed, chosen.failed) { choose(chosen.copy(failed = it), on = it) }
        CheckRow(Res.string.push_offline, chosen.offline) { choose(chosen.copy(offline = it), on = it) }
        CheckRow(Res.string.push_shared, chosen.shared) {
            choose(chosen.copy(shared = it), on = it)
            if (!it) scope.launch { services.api.setNotifications(emptyList()) }
        }
        if (chosen.shared) NotificationChoice(services)
        CheckRow(Res.string.push_bin, chosen.bin) { choose(chosen.copy(bin = it), on = it) }
        if (chosen.bin) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(Res.string.push_bin_limit)
                Dropdown(chosen.binGigabytes, BIN_GIGABYTES, { gigabytes[it] ?: it.toString() }, { choose(chosen.copy(binGigabytes = it)) }, Modifier.fillMaxWidth(0.5f))
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(Res.string.push_bin_percent)
                Dropdown(chosen.binPercent, BIN_PERCENT, { "$it %" }, { choose(chosen.copy(binPercent = it)) }, Modifier.fillMaxWidth(0.5f))
            }
        }
    }
}
