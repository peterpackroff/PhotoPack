package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.net.NotifyChoices
import io.github.vandmollevej.photopack.net.notifications
import io.github.vandmollevej.photopack.net.setNotificationSettings
import io.github.vandmollevej.photopack.net.setNotifications
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.mail_address
import io.github.vandmollevej.photopack.resources.mail_also
import io.github.vandmollevej.photopack.resources.push_at_once
import io.github.vandmollevej.photopack.resources.push_day
import io.github.vandmollevej.photopack.resources.push_days
import io.github.vandmollevej.photopack.resources.push_month
import io.github.vandmollevej.photopack.resources.push_shared
import io.github.vandmollevej.photopack.resources.push_unshared
import io.github.vandmollevej.photopack.resources.push_unshared_over
import io.github.vandmollevej.photopack.sync.NoticeSettings
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.compose.resources.stringResource

private val NOTIFY_DAYS = listOf(0, 1, 2, 3, 5, 7, 14, 30)
private val UNSHARED_OVER = listOf(10, 25, 50, 75, 100, 500)

/** The messages that the server sends: new photos in shared albums, new photos that are not shared, and mail. */
@Composable
internal fun SharedMessages(services: AppServices) {
    var shared by remember { mutableStateOf(NoticeSettings.load(services.store).shared) }
    var saved by remember { mutableStateOf<NotifyChoices?>(null) }
    var address by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ask = rememberAskNotices()
    val tell = rememberTellPhone(services)
    val focus = LocalFocusManager.current
    val language = LocalLanguage.current.current.code

    fun keepShared(on: Boolean) {
        shared = on
        NoticeSettings.load(services.store).copy(shared = on).save(services.store)
    }
    LaunchedEffect(services) {
        val choices = services.api.notifications() ?: return@LaunchedEffect
        saved = choices
        address = choices.email
        // Folders that were chosen before, such as on the web, keep the square ticked.
        if (!shared && choices.folders.isNotEmpty()) keepShared(true)
    }
    fun send(change: JsonObjectBuilder.() -> Unit) {
        scope.launch {
            services.api.setNotificationSettings(buildJsonObject {
                change()
                put("lang", language)
            })
        }
    }

    val atOnce = stringResource(Res.string.push_at_once)
    val day = stringResource(Res.string.push_day)
    val month = stringResource(Res.string.push_month)
    val days = NOTIFY_DAYS.associateWith { stringResource(Res.string.push_days, it) }
    val over = UNSHARED_OVER.associateWith { stringResource(Res.string.push_unshared_over, it) }
    val often: (Int) -> String = {
        when (it) {
            0 -> atOnce
            1 -> day
            30 -> month
            else -> days[it] ?: it.toString()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CheckRow(Res.string.push_shared, shared) {
            keepShared(it)
            if (it) ask() else scope.launch { services.api.setNotifications(emptyList()) }
        }
        val kept = saved
        if (shared) {
            if (kept != null) Dropdown(kept.folderDays, NOTIFY_DAYS, often, {
                saved = kept.copy(folderDays = it)
                send { put("folder_days", it) }
            })
            NotificationChoice(services)
        }
        if (kept == null) return@Column
        CheckRow(Res.string.push_unshared, kept.unshared) {
            saved = kept.copy(unshared = it)
            send { put("unshared", it) }
            if (it) {
                ask()
                tell(kept.android) {}
            }
        }
        if (kept.unshared) {
            Dropdown(kept.unsharedOver, UNSHARED_OVER, { over[it] ?: it.toString() }, {
                saved = kept.copy(unsharedOver = it)
                send { put("unshared_over", it) }
            })
            Dropdown(kept.unsharedDays, NOTIFY_DAYS, often, {
                saved = kept.copy(unsharedDays = it)
                send { put("unshared_days", it) }
            })
        }
        // Only when the administrator has set up a mail server that works.
        if (!kept.mail) return@Column
        fun keepAddress() {
            val typed = address.trim()
            if (typed == kept.email) return
            saved = kept.copy(email = typed)
            send { put("email", typed) }
        }
        CheckRow(Res.string.mail_also, kept.emailOn) {
            saved = kept.copy(emailOn = it, email = address.trim())
            send {
                put("email_on", it)
                put("email", address.trim())
            }
        }
        if (kept.emailOn) {
            var focused by remember { mutableStateOf(false) }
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
    }
}
