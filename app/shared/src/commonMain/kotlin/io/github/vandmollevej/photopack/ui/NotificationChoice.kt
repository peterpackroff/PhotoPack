package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.domain.inside
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.net.AndroidPushApp
import io.github.vandmollevej.photopack.net.NotifyFolder
import io.github.vandmollevej.photopack.net.PushTokenKey
import io.github.vandmollevej.photopack.net.addPushDevice
import io.github.vandmollevej.photopack.net.notifications
import io.github.vandmollevej.photopack.net.setNotifications
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.notify_denied
import io.github.vandmollevej.photopack.resources.notify_intro
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Gives the server the address of this phone. */
@Composable
internal fun rememberTellPhone(services: AppServices): (AndroidPushApp?, (denied: Boolean) -> Unit) -> Unit {
    val push = rememberPushRegistration()
    val scope = rememberCoroutineScope()
    val language = LocalLanguage.current.current.code
    return { android, done ->
        push.register(android) { result ->
            done(result.denied)
            val token = result.token
            if (token != null) scope.launch {
                if (services.api.addPushDevice(token.kind, token.token, token.sandbox, language)) services.store.write(PushTokenKey, token.token)
            }
        }
    }
}

private fun covered(chosen: Set<NotifyFolder>, folderId: String, path: String): Boolean {
    if (path.isEmpty()) return false
    val parts = path.split('/')
    return (0 until parts.size).any { NotifyFolder(folderId, parts.take(it).joinToString("/")) in chosen }
}

/**
 * The folders that the user is told about when new photos come: any number, as on the web. A ticked folder takes what is
 * below it with it.
 */
@Composable
internal fun NotificationChoice(services: AppServices) {
    val library by services.library.state.collectAsState()
    val albums by services.albums.state.collectAsState()
    val scope = rememberCoroutineScope()
    val tell = rememberTellPhone(services)
    var chosen by remember { mutableStateOf<Set<NotifyFolder>?>(null) }
    var android by remember { mutableStateOf<AndroidPushApp?>(null) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(services) {
        services.albums.refresh()
        val saved = services.api.notifications() ?: return@LaunchedEffect
        android = saved.android
        chosen = saved.folders.toSet()
        open = saved.folders.flatMapTo(HashSet()) { f ->
            if (f.path.isEmpty()) emptyList() else {
                val parts = f.path.split('/')
                (0 until parts.size).map { "${f.folderId}/${parts.take(it).joinToString("/")}" }
            }
        }
    }

    Text(stringResource(Res.string.notify_intro), color = PhotoPackColors.Brown)
    val ticked = chosen ?: return

    fun toggle(folderId: String, path: String) {
        if (covered(ticked, folderId, path)) return
        val folder = NotifyFolder(folderId, path)
        val next = if (folder in ticked) {
            ticked - folder
        } else {
            ticked.filterTo(HashSet()) { !(it.folderId == folderId && (path.isEmpty() || it.path.startsWith("$path/"))) } + folder
        }
        chosen = next
        scope.launch { services.api.setNotifications(next.toList()) }
        if (folder in next) tell(android) { denied = it }
    }

    @Composable
    fun folder(folderId: String, path: String, name: String, depth: Int) {
        val key = "$folderId/$path"
        val inside = albums.albums.inside(folderId, path).sortedBy { it.name.lowercase() }
        val isOpen = key in open
        FolderRow(
            name,
            depth,
            chosen = NotifyFolder(folderId, path) in ticked || covered(ticked, folderId, path),
            more = inside.isNotEmpty(),
            open = isOpen,
            onChoose = { toggle(folderId, path) },
        ) { open = if (isOpen) open - key else open + key }
        if (isOpen) inside.forEach { folder(folderId, it.path, it.name, depth + 1) }
    }
    Column {
        library.folders.forEach { folder(it.id, "", it.name, 0) }
    }
    if (denied) Text(stringResource(Res.string.notify_denied), color = PhotoPackColors.Brown)
}
