package io.github.vandmollevej.photopack.net

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * What the user has typed on the login screen. [remember] is the box "Remember me on this device": ticked, the login is
 * remembered; not ticked, nothing is (see [LoginController]).
 */
data class LoginForm(
    val server: String = "",
    val account: String = "",
    val password: String = "",
    val code: String = "",
    val remember: Boolean = true,
)

enum class LoginPhase {
    /** Reading what is remembered, and logging in with it. */
    Starting,

    /** The login screen. */
    Form,

    /** Looking for the server and logging in. */
    Working,

    /** Logged in: [LoginUiState.session] is set. */
    LoggedIn,
}

data class LoginUiState(
    val phase: LoginPhase = LoginPhase.Starting,
    val form: LoginForm = LoginForm(),
    /** DSM has asked for the code of two-step verification. */
    val needsCode: Boolean = false,
    val problem: Problem? = null,
    val session: Session? = null,
)

/** The names under which a login is remembered in the [SecureStore]. */
internal object LoginKeys {
    const val Server = "server"
    const val Account = "account"
    const val Password = "password"
    const val BaseUrl = "base_url"
    const val DeviceId = "device_id"
    const val DeviceAccount = "device_account"

    /** DSM's login from the last time, so that the next start can open the app at once. */
    const val SessionId = "session_id"
    const val SynoToken = "syno_token"

    /** The box "Remember me on this device": "yes" or "no", and nothing at all counts as "yes". The only thing kept when the box is not ticked. */
    const val Remember = "remember"

    /** Everything that is remembered about a login when the box is ticked, and so everything that is forgotten when it is not. */
    val Remembered = listOf(Server, Account, Password, BaseUrl, DeviceId, DeviceAccount, SessionId, SynoToken)
}

/**
 * The login of the app, from the first start to logging out.
 *
 * With the box "Remember me on this device" ticked (it is, to begin with) it remembers the login in the [SecureStore]
 * until the user logs out, as Synology Photos does: the server and the account as typed, the password, and DSM's id for
 * this phone, which lets DSM skip the code of two-step verification the next time. It also remembers DSM's login itself,
 * so that the next start opens the app at once, with no login screen and nothing to wait for. The password and the id of
 * the phone belong to that server and that account: for any other they are neither used nor sent, and the password has
 * to be typed. Only when DSM says that
 * the login has ended ([sessionEnded]) does it log in again, quietly, with what it remembers. A server that cannot be
 * reached just then (it is restarting) does not bring the login screen: the app stays and tries again until DSM has
 * answered, and only a refusal from DSM shows the screen. Behind the open app it
 * looks whether the server is still at the same address (at home or away), and moves the login to the one that answers.
 *
 * With the box not ticked it remembers nothing but the box itself: no password, no id of the phone, no login at the
 * start, and DSM is not asked to remember the phone, so the code is needed at every login. Unticking the box, and
 * logging out, forget everything that was remembered. The box is kept either way.
 */
class LoginController(
    private val store: SecureStore,
    private val scope: CoroutineScope,
    http: HttpClient,
    private val deviceName: String = "PhotoPack",
) {
    private val locator = ServerLocator(http, QuickConnectResolver(http))
    private val auth = DsmAuth(http)
    private val mutableState = MutableStateFlow(LoginUiState())
    private var running: Job? = null
    private var moving: Job? = null

    val state: StateFlow<LoginUiState> = mutableState.asStateFlow()

    /** Opens the app with the remembered login, logs in with what is remembered, or shows the login screen. */
    fun start() {
        if (running?.isActive == true) return
        // Resumed here and now, not in a coroutine: the very first frame is then the app, not the login.
        if (!resume()) launchOne { restore() }
    }

    /** DSM has ended the login: logs in again with what is remembered. The app stays on the screen while it does. */
    fun sessionEnded() = launchOne {
        moving?.cancel()
        var wait = FIRST_RETRY
        while (restore()) {
            delay(wait)
            wait = minOf(wait * 2, LAST_RETRY)
        }
    }

    /** The user typed something, or ticked or unticked the box. Unticking it forgets what was remembered at once. */
    fun update(form: LoginForm) {
        val current = mutableState.value
        if (current.phase != LoginPhase.Form) return
        if (form.remember != current.form.remember) {
            keepChoice(form.remember)
            if (!form.remember) forget()
        }
        mutableState.value = current.copy(form = form)
    }

    /** The user pressed the button. */
    fun submit() = launchOne { logIn(mutableState.value.form, mutableState.value.needsCode) }

    /** Ends the login at DSM and forgets everything that was remembered, the server and the account too. The box stays as it was. */
    fun logout() {
        // A login that is being tried again and again must not stand in the way.
        running?.cancel()
        launchOne { doLogout() }
    }

    // One thing at a time: a second tap while the first is working does nothing.
    private fun launchOne(block: suspend () -> Unit) {
        if (running?.isActive == true) return
        running = scope.launch { block() }
    }

    /** True when the last login is remembered: the app is then open at once, without asking the server anything. */
    private fun resume(): Boolean {
        if (!choice()) return false
        val server = read(LoginKeys.Server)?.takeIf { it.isNotBlank() } ?: return false
        val account = read(LoginKeys.Account)?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val baseUrl = read(LoginKeys.BaseUrl) ?: return false
        val sid = read(LoginKeys.SessionId) ?: return false
        val session = Session(baseUrl, account, sid, read(LoginKeys.SynoToken))
        mutableState.value = LoginUiState(
            phase = LoginPhase.LoggedIn,
            form = LoginForm(server = server, account = account),
            session = session,
        )
        moving = scope.launch { followServer(server, session) }
        return true
    }

    private suspend fun followServer(server: String, session: Session) {
        val target = (parseServerInput(server) as? ParsedServer.Ok)?.target ?: return
        val found = locator.locate(target, lastGood = session.baseUrl) as? LocateResult.Found ?: return
        if (found.baseUrl == session.baseUrl || mutableState.value.session != session) return
        write(LoginKeys.BaseUrl, found.baseUrl)
        mutableState.value = mutableState.value.copy(session = session.copy(baseUrl = found.baseUrl))
    }

    /** True when it should be tried again: the app is open, and DSM has not said that the login is over. */
    private suspend fun restore(): Boolean {
        if (!choice()) {
            // Remembers nothing, and so logs in with nothing: not even with what an earlier run left behind. When the
            // start is DSM ending the login while the app runs, the screen says so, and keeps what was typed in this run.
            forget()
            val before = mutableState.value
            mutableState.value = LoginUiState(
                phase = LoginPhase.Form,
                form = LoginForm(server = before.form.server, account = before.form.account, remember = false),
                problem = Problem.SessionEnded.takeIf { before.phase == LoginPhase.LoggedIn },
            )
            return false
        }
        val server = read(LoginKeys.Server).orEmpty()
        val account = read(LoginKeys.Account).orEmpty()
        val password = read(LoginKeys.Password).orEmpty()
        if (server.isBlank() || account.isBlank() || password.isBlank()) {
            mutableState.value = LoginUiState(phase = LoginPhase.Form, form = LoginForm(server = server, account = account))
            return false
        }
        return logIn(LoginForm(server, account, password, ""), needsCode = false, quiet = true)
    }

    /**
     * [quiet] is a login that nobody asked for: the screen stays as it is (starting, or the app) until it is done.
     * True when a quiet login in the open app did not get through, and nothing was changed.
     */
    private suspend fun logIn(form: LoginForm, needsCode: Boolean, quiet: Boolean = false): Boolean {
        val retries = quiet && mutableState.value.phase == LoginPhase.LoggedIn
        if (!quiet) mutableState.value = LoginUiState(phase = LoginPhase.Working, form = form, needsCode = needsCode)
        val remember = form.remember
        val account = form.account.trim()
        // What is remembered is used only for the server and the account it was remembered for, and only with the box
        // ticked. Looked up before anything is written.
        val remembered = remember && remembersLoginFor(form.server, account)
        // Nothing typed in the password field: the remembered password is used (a retry after a failed start). For
        // another server or account it is not, and the empty field asks for it.
        val password = form.password.ifEmpty { if (remembered) read(LoginKeys.Password).orEmpty() else "" }

        val target = when (val parsed = parseServerInput(form.server)) {
            is ParsedServer.Ok -> parsed.target
            is ParsedServer.Rejected -> return fail(form, needsCode, parsed.problem.toProblem())
        }
        if (account.isEmpty() || password.isEmpty()) {
            return fail(form, needsCode, Problem.WrongCredentials)
        }
        val lastGood = if (remember) read(LoginKeys.BaseUrl) else null
        val baseUrl = when (val found = locator.locate(target, lastGood = lastGood)) {
            is LocateResult.Found -> found.baseUrl
            is LocateResult.Failed -> {
                if (retries && !found.problem.endsTheLogin()) return true
                return fail(form, needsCode, found.problem)
            }
        }

        val deviceId = if (remembered) {
            read(LoginKeys.DeviceId)?.takeIf { read(LoginKeys.DeviceAccount).equals(account, ignoreCase = true) }
        } else {
            null
        }
        val code = form.code.trim().takeIf { needsCode && it.isNotEmpty() }
        when (val result = auth.login(baseUrl, account, password, code, deviceId, deviceName, rememberDevice = remember)) {
            is LoginResult.Success -> {
                keepChoice(remember)
                if (remember) {
                    keepLogin(form.server.trim(), account, password, result.session, result.deviceId ?: deviceId)
                } else {
                    forget()
                }
                mutableState.value = LoginUiState(
                    phase = LoginPhase.LoggedIn,
                    form = LoginForm(server = form.server.trim(), account = account, remember = remember),
                    session = result.session,
                )
            }
            is LoginResult.Failure -> {
                if (retries && !result.problem.endsTheLogin()) return true
                // DSM has said no: the next start must not open the app with the old login.
                if (quiet && result.problem.endsTheLogin()) delete(LoginKeys.SessionId)
                when (result.problem) {
                    // Not mistakes: DSM wants the code, or the code was wrong. The screen asks for it.
                    Problem.CodeRequired, Problem.WrongCode -> mutableState.value = LoginUiState(
                        phase = LoginPhase.Form,
                        // A quiet login's password is the remembered one: it never goes into the field, where it would
                        // stay if the server or the account were changed.
                        form = form.copy(password = if (quiet) "" else form.password, code = ""),
                        needsCode = true,
                        problem = result.problem,
                    )
                    else -> {
                        // A refusal from another server or account says nothing about the remembered password.
                        if (result.problem == Problem.WrongCredentials && remembered) delete(LoginKeys.Password)
                        fail(form, needsCode, result.problem)
                    }
                }
            }
        }
        return false
    }

    /** DSM's own refusals. Everything else may pass by itself: a server that restarts, a phone without a network. */
    private fun Problem.endsTheLogin(): Boolean = when (this) {
        Problem.WrongCredentials, Problem.AccountDisabled, Problem.NoPermission, Problem.CodeRequired,
        Problem.WrongCode, Problem.TwoStepEnforced, Problem.IpBlocked, Problem.PasswordExpired,
        Problem.PasswordMustChange,
        -> true
        else -> false
    }

    /** Shows the login screen with what went wrong. Returns false: there is nothing to try again. */
    private fun fail(form: LoginForm, needsCode: Boolean, problem: Problem): Boolean {
        // The password is not kept on the screen after a failure. A retry with the field empty uses the remembered one.
        mutableState.value = LoginUiState(
            phase = LoginPhase.Form,
            form = form.copy(password = "", code = ""),
            needsCode = needsCode,
            problem = problem,
        )
        return false
    }

    /** Whether what is remembered was remembered for the server [server] stands for, and for [account]. */
    private fun remembersLoginFor(server: String, account: String): Boolean {
        val identity = serverIdentity(server) ?: return false
        return identity == read(LoginKeys.Server)?.let(::serverIdentity) &&
            read(LoginKeys.Account)?.trim().equals(account, ignoreCase = true)
    }

    private fun keepLogin(server: String, account: String, password: String, session: Session, deviceId: String?) {
        // The old ones go first: a write that fails must not leave a password or an id of the phone next to another
        // server or account than its own.
        listOf(LoginKeys.Server, LoginKeys.Account, LoginKeys.Password, LoginKeys.DeviceId, LoginKeys.DeviceAccount)
            .forEach { delete(it) }
        write(LoginKeys.Server, server)
        write(LoginKeys.Account, account)
        write(LoginKeys.Password, password)
        write(LoginKeys.BaseUrl, session.baseUrl)
        write(LoginKeys.SessionId, session.sid)
        val token = session.synoToken
        if (token != null) write(LoginKeys.SynoToken, token) else delete(LoginKeys.SynoToken)
        if (deviceId != null) {
            write(LoginKeys.DeviceId, deviceId)
            write(LoginKeys.DeviceAccount, account)
        }
    }

    private suspend fun doLogout() {
        moving?.cancel()
        val session = mutableState.value.session
        if (session != null) auth.logout(session)
        forget()
        mutableState.value = LoginUiState(phase = LoginPhase.Form, form = LoginForm(remember = choice()))
    }

    /** The box as it was left, kept in the store whether it is ticked or not. */
    private fun keepChoice(remember: Boolean) = write(LoginKeys.Remember, if (remember) "yes" else "no")

    /** Whether the box is ticked: it is, unless the user has unticked it. */
    private fun choice(): Boolean = read(LoginKeys.Remember) != "no"

    /** Deletes everything that is remembered about a login. The box itself is not touched. */
    private fun forget() = LoginKeys.Remembered.forEach { delete(it) }

    private companion object {
        val FIRST_RETRY = 2.seconds
        val LAST_RETRY = 30.seconds
    }

    // A store that fails remembers nothing; it never stops the login.
    private fun read(key: String): String? = try {
        store.read(key)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun write(key: String, value: String) {
        try {
            store.write(key, value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // nothing to do
        }
    }

    private fun delete(key: String) {
        try {
            store.delete(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // nothing to do
        }
    }
}
