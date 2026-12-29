package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.MailSetup
import io.github.vandmollevej.photopack.net.mailSetup
import io.github.vandmollevej.photopack.net.setMailSetup
import io.github.vandmollevej.photopack.net.testMail
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.mail_none
import io.github.vandmollevej.photopack.resources.mail_password
import io.github.vandmollevej.photopack.resources.mail_port
import io.github.vandmollevej.photopack.resources.mail_sender
import io.github.vandmollevej.photopack.resources.mail_server
import io.github.vandmollevej.photopack.resources.mail_server_host
import io.github.vandmollevej.photopack.resources.mail_test
import io.github.vandmollevej.photopack.resources.mail_test_failed
import io.github.vandmollevej.photopack.resources.mail_test_sent
import io.github.vandmollevej.photopack.resources.mail_user
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.compose.resources.stringResource

private val SECURITY = listOf("starttls", "tls", "none")

/** The mail server, for the administrator. Every field is kept as soon as it is left; the password never comes back. */
@Composable
internal fun MailServerScreen(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var kept by remember { mutableStateOf<MailSetup?>(null) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var saving by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(services) {
        val setup = services.api.mailSetup() ?: return@LaunchedEffect
        kept = setup
        host = setup.host
        port = setup.port.toString()
        user = setup.user
        sender = setup.sender
    }
    fun save(name: String, value: String, number: Int? = null) {
        val before = saving
        saving = scope.launch {
            before?.join()
            val answer = services.api.setMailSetup(buildJsonObject { if (number != null) put(name, number) else put(name, value) })
            if (answer != null) kept = answer
        }
    }

    ScreenFrame(Res.string.mail_server, onBack) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val setup = kept ?: return@Column
            MailField(host, { host = it }, stringResource(Res.string.mail_server_host)) { if (host != setup.host) save("host", host) }
            MailField(port, { port = it }, stringResource(Res.string.mail_port), KeyboardType.Number) {
                val number = port.toIntOrNull()
                if (number != null && number != setup.port) save("port", "", number)
            }
            val none = stringResource(Res.string.mail_none)
            Dropdown(setup.security, SECURITY, {
                when (it) {
                    "starttls" -> "STARTTLS"
                    "tls" -> "SSL/TLS"
                    else -> none
                }
            }, {
                kept = setup.copy(security = it)
                save("security", it)
            })
            MailField(user, { user = it }, stringResource(Res.string.mail_user)) { if (user != setup.user) save("user", user) }
            MailField(
                password,
                { password = it },
                if (setup.hasPassword) "••••••••" else stringResource(Res.string.mail_password),
                KeyboardType.Password,
                hidden = true,
            ) {
                if (password.isNotEmpty()) {
                    save("password", password)
                    password = ""
                }
            }
            MailField(sender, { sender = it }, stringResource(Res.string.mail_sender), KeyboardType.Email) { if (sender != setup.sender) save("sender", sender) }
            val focus = LocalFocusManager.current
            PillButton(Res.string.mail_test, {
                focus.clearFocus()
                result = null
                scope.launch {
                    saving?.join()
                    val answer = services.api.testMail()
                    if (answer != null) result = answer.ok to if (answer.ok) answer.to else answer.error
                }
            }, Modifier.fillMaxWidth())
            result?.let { (ok, text) ->
                Text(stringResource(if (ok) Res.string.mail_test_sent else Res.string.mail_test_failed, text), color = PhotoPackColors.Brown, modifier = TextSides)
            }
        }
    }
}

@Composable
private fun MailField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    keyboard: KeyboardType = KeyboardType.Text,
    hidden: Boolean = false,
    keep: () -> Unit,
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    PillField(
        value = value,
        onValueChange = onValueChange,
        hint = hint,
        modifier = Modifier.onFocusChanged {
            if (focused && !it.hasFocus) keep()
            focused = it.hasFocus
        },
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}
