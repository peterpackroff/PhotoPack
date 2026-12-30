package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.net.NotifyChoices
import io.github.vandmollevej.photopack.net.NotifyKind
import io.github.vandmollevej.photopack.net.notifications
import io.github.vandmollevej.photopack.net.setNotificationSettings
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.mail_address
import io.github.vandmollevej.photopack.resources.mail_login
import io.github.vandmollevej.photopack.resources.notify_denied
import io.github.vandmollevej.photopack.resources.push_at_once
import io.github.vandmollevej.photopack.resources.push_bin
import io.github.vandmollevej.photopack.resources.push_content
import io.github.vandmollevej.photopack.resources.push_day
import io.github.vandmollevej.photopack.resources.push_days
import io.github.vandmollevej.photopack.resources.push_failed
import io.github.vandmollevej.photopack.resources.push_month
import io.github.vandmollevej.photopack.resources.push_offline
import io.github.vandmollevej.photopack.resources.push_remind
import io.github.vandmollevej.photopack.resources.push_shared
import io.github.vandmollevej.photopack.resources.push_storage
import io.github.vandmollevej.photopack.resources.push_unshared
import io.github.vandmollevej.photopack.resources.push_unshared_over
import io.github.vandmollevej.photopack.resources.settings_off
import io.github.vandmollevej.photopack.resources.settings_section_notifications
import io.github.vandmollevej.photopack.sync.NoticeSettings
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val REMIND_DAYS = listOf(0, 1, 2, 3, 5, 7, 14, 30)
private val UNSHARED_OVER = listOf(10, 25, 50, 75, 100, 500)

private fun NotifyKind.label(): StringResource = when (this) {
    NotifyKind.Shared -> Res.string.push_content
    NotifyKind.Folders -> Res.string.push_shared
    NotifyKind.Unshared -> Res.string.push_unshared
    NotifyKind.Storage -> Res.string.push_storage
    NotifyKind.Bin -> Res.string.push_bin
    NotifyKind.Login -> Res.string.mail_login
}

/**
 * The messages that the user wants, as push and as e-mail, each with its own ticks; every change is kept at once. With
 * [reminders] also those that the phone shows by itself. The others come from the server, which has the mail server too:
 * without one there is nothing about e-mail.
 */
@Composable
internal fun MessageParts(services: AppServices, reminders: Boolean) {
    var saved by remember { mutableStateOf<NotifyChoices?>(null) }
    var address by remember { mutableStateOf("") }
    var denied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ask = rememberAskNotices()
    val tell = rememberTellPhone(services)
    val focus = LocalFocusManager.current
    val language = LocalLanguage.current.current.code
    LaunchedEffect(services) {
        val choices = services.api.notifications() ?: return@LaunchedEffect
        saved = choices
        address = choices.email
    }
    fun send(change: JsonObjectBuilder.() -> Unit) {
        scope.launch {
            services.api.setNotificationSettings(buildJsonObject {
                change()
                put("lang", language)
            })
        }
    }

    PageTitleLine(Res.string.settings_section_notifications)
    if (reminders) PhoneMessages(services, ask)
    val kept = saved ?: return

    // Which folders and how often is the same for both ways: it stands once, under the push row, or under the mail row when
    // only that is on.
    @Composable
    fun details(kind: NotifyKind) {
        val often = oftenLabels(stringResource(Res.string.push_at_once))
        when (kind) {
            NotifyKind.Folders -> {
                Dropdown(kept.folderDays, REMIND_DAYS, often, {
                    saved = kept.copy(folderDays = it)
                    send { put("folder_days", it) }
                }, Modifier.fillMaxWidth(0.5f))
                NotificationChoice(services)
            }
            NotifyKind.Unshared -> {
                val over = UNSHARED_OVER.associateWith { stringResource(Res.string.push_unshared_over, it) }
                Dropdown(kept.unsharedOver, UNSHARED_OVER, { over[it] ?: it.toString() }, {
                    saved = kept.copy(unsharedOver = it)
                    send { put("unshared_over", it) }
                })
                Dropdown(kept.unsharedDays, REMIND_DAYS, often, {
                    saved = kept.copy(unsharedDays = it)
                    send { put("unshared_days", it) }
                }, Modifier.fillMaxWidth(0.5f))
            }
            else -> Unit
        }
    }

    NotifyKind.entries.filter { it != NotifyKind.Login }.forEach { kind ->
        CheckRow(kind.label(), kind in kept.push) { on ->
            saved = kept.copy(push = if (on) kept.push + kind else kept.push - kind)
            send { putJsonObject("push") { put(kind.wire, on) } }
            if (on) {
                ask()
                tell(kept.android) { denied = it }
            }
        }
        if (kind in kept.push) details(kind)
    }
    if (denied) Text(stringResource(Res.string.notify_denied), color = PhotoPackColors.Brown, modifier = TextSides)
    if (!kept.mail) return

    PageTitleLine(Res.string.mail_address)
    fun keepAddress() {
        val typed = address.trim()
        val now = saved ?: return
        if (typed == now.email) return
        saved = now.copy(email = typed)
        send { put("email", typed) }
    }
    var focused by remember { mutableStateOf(false) }
    Stack(Modifier.headingPart()) {
        FieldLabel(Res.string.mail_address)
        PillField(
            value = address,
            onValueChange = { address = it },
            hint = stringResource(Res.string.mail_address),
            modifier = Modifier.onFocusChanged {
                if (focused && !it.hasFocus) keepAddress()
                focused = it.hasFocus
            },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        )
    }
    NotifyKind.entries.forEach { kind ->
        CheckRow(kind.label(), kind in kept.mailOn) { on ->
            saved = kept.copy(mailOn = if (on) kept.mailOn + kind else kept.mailOn - kind)
            send { putJsonObject("mail_on") { put(kind.wire, on) } }
        }
        if (kind in kept.mailOn && kind !in kept.push) details(kind)
    }
}

/** What the phone tells by itself, also when the server cannot be reached. */
@Composable
private fun PhoneMessages(services: AppServices, ask: () -> Unit) {
    var chosen by remember { mutableStateOf(NoticeSettings.load(services.store)) }
    fun choose(next: NoticeSettings, on: Boolean) {
        chosen = next
        next.save(services.store)
        if (on) ask()
    }
    val often = oftenLabels(stringResource(Res.string.settings_off))
    Stack(Modifier.headingPart()) {
        FieldLabel(Res.string.push_remind)
        Dropdown(chosen.remindDays, REMIND_DAYS, often, { choose(chosen.copy(remindDays = it), on = it > 0) }, Modifier.fillMaxWidth(0.5f))
    }
    CheckRow(Res.string.push_failed, chosen.failed) { choose(chosen.copy(failed = it), on = it) }
    CheckRow(Res.string.push_offline, chosen.offline) { choose(chosen.copy(offline = it), on = it) }
}

/** The words for a number of days between messages; [none] is what 0 is called. */
@Composable
private fun oftenLabels(none: String): (Int) -> String {
    val day = stringResource(Res.string.push_day)
    val month = stringResource(Res.string.push_month)
    val days = REMIND_DAYS.associateWith { stringResource(Res.string.push_days, it) }
    return {
        when (it) {
            0 -> none
            1 -> day
            30 -> month
            else -> days[it] ?: it.toString()
        }
    }
}
