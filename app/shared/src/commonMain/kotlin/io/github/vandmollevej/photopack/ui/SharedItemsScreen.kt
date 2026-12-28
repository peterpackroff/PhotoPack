package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.domain.ViewMode
import io.github.vandmollevej.photopack.net.Share
import io.github.vandmollevej.photopack.net.SharingResult
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.ThumbnailResult
import io.github.vandmollevej.photopack.net.changeShare
import io.github.vandmollevej.photopack.net.endShare
import io.github.vandmollevej.photopack.net.parseRfc3339Millis
import io.github.vandmollevej.photopack.net.sharePhotoIds
import io.github.vandmollevej.photopack.net.shareThumbnail
import io.github.vandmollevej.photopack.net.shares
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** "2026-01-02 13:45" of an RFC 3339 time in UTC; "" when it cannot be read. */
internal fun shortUtc(time: String): String =
    if (parseRfc3339Millis(time) == null) "" else time.take(16).replace('T', ' ')

/**
 * Shared items (requirement R16), opened from the burger menu: what the user shares, live and dead, with the way to stop
 * or change it, and what others share with the user.
 */
@Composable
fun SharedItemsScreen(services: AppServices, onBack: () -> Unit) {
    var open by remember { mutableStateOf<Share?>(null) }
    ScreenFrame(title = Res.string.menu_shared_items, onBack = { if (open == null) onBack() else open = null }) {
        SharedItemsList(services, open, { open = it }, chooser = true)
    }
}

/** What the user shares (and, with [chooser], what others share with the user), live and dead. The Sharing screen shows the same list. */
@Composable
internal fun SharedItemsList(services: AppServices, open: Share?, onOpen: (Share?) -> Unit, chooser: Boolean) {
    var withMe by remember { mutableStateOf(false) }
    // With the chooser the list starts on the shared folder of the NAS: every photo in it.
    var folder by remember { mutableStateOf(chooser) }
    var viewing by remember { mutableStateOf<Photo?>(null) }
    var list by remember { mutableStateOf<List<Share>?>(null) }
    var failure by remember { mutableStateOf<SharingResult.Failed?>(null) }
    var changing by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(withMe, round) {
        when (val result = services.api.shares(withMe)) {
            is SharingResult.Ok -> list = result.value
            is SharingResult.Failed -> failure = result
        }
    }
    fun act(request: suspend () -> SharingResult<*>) {
        failure = null
        scope.launch {
            val result = request()
            if (result is SharingResult.Failed) failure = result
            changing = null
            round++
        }
    }
    fun show(others: Boolean) {
        folder = false
        if (withMe != others) {
            withMe = others
            list = null
            failure = null
        }
    }

    run {
        val shown = open
        if (shown != null) {
            SharedPhotos(services, shown)
            return@run
        }
        val chosen: @Composable () -> Unit = {
            Choices {
                Choice(stringResource(Res.string.shared_folder), folder) { folder = true }
                Choice(stringResource(Res.string.shared_by_me), !folder && !withMe) { show(false) }
                Choice(stringResource(Res.string.shared_with_me), !folder && withMe) { show(true) }
            }
        }
        if (folder) {
            val library by services.library.state.collectAsState()
            val photos = remember(library.photos, library.folders) {
                val shared = library.folders.filter { it.kind == "shared" }.map { it.id }.toSet()
                library.photos.filter { it.folderId in shared && !it.hidden }
            }
            val one = viewing
            if (one != null) {
                FolderPicture(services, one.id) { viewing = null }
                return@run
            }
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    chosen()
                    if (photos.isEmpty()) Line(stringResource(Res.string.shared_folder_none))
                }
                Box(Modifier.weight(1f)) {
                    PhotoOverview(
                        photos = photos,
                        mode = ViewMode.Squares,
                        selection = Selection(),
                        onSelectionChange = {},
                        onOpen = { viewing = it },
                        thumbnails = services.thumbnails,
                    )
                }
            }
            return@run
        }
        Scrolling {
            if (chooser) chosen()
            failure?.let { Failure(it) }
            if (list?.isEmpty() == true) Line(stringResource(Res.string.shared_none))
            list.orEmpty().forEach { share ->
                key(share.id) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Line(share.title)
                        Line(stringResource(Res.string.shared_count, share.itemCount))
                        Line(state(share))
                        if (withMe) {
                            Line(stringResource(Res.string.shared_from, share.ownerName))
                            PillButton(Res.string.share_photos, { onOpen(share) }, Modifier.fillMaxWidth())
                        } else {
                            val who = share.recipients + share.userIds + share.groups
                            if (who.isNotEmpty()) Line(who.joinToString(", "))
                            if (share.passwordProtected) Line(stringResource(Res.string.shared_protected))
                            if (share.kind == "link") Line(stringResource(Res.string.shared_downloads, share.downloads))
                            if (share.live) {
                                Choices {
                                    Choice(stringResource(Res.string.shared_change), changing == share.id) {
                                        changing = if (changing == share.id) null else share.id
                                    }
                                }
                            }
                            if (changing == share.id) Change(services, share, ::act)
                            PillButton(
                                if (share.live) Res.string.shared_stop else Res.string.shared_remove,
                                { act { services.api.endShare(share.id) } },
                                Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun state(share: Share): String = when {
    share.live -> stringResource(Res.string.shared_expires, shortUtc(share.expiresAt))
    share.deadReason == "expired" -> stringResource(Res.string.shared_expired)
    share.deadReason == "used" -> stringResource(Res.string.shared_used)
    share.deadReason == "lost_access" -> stringResource(Res.string.shared_lost)
    else -> stringResource(Res.string.shared_stopped)
}

@Composable
private fun Change(services: AppServices, share: Share, act: (suspend () -> SharingResult<*>) -> Unit) {
    var password by remember { mutableStateOf("") }
    Line(stringResource(Res.string.share_expires_after))
    Choices {
        Lifetimes.forEach { (hours, label) ->
            Choice(stringResource(label), false) { act { services.api.changeShare(share.id, expiresInHours = hours) } }
        }
    }
    if (share.kind != "link") return
    ShareField(password, { password = it }, Res.string.shared_new_password, hidden = true)
    if (password.isNotEmpty()) {
        PillButton(
            Res.string.shared_set_password,
            { act { services.api.changeShare(share.id, password = password) } },
            Modifier.fillMaxWidth(),
        )
    }
    if (share.passwordProtected) {
        PillButton(
            Res.string.shared_remove_password,
            { act { services.api.changeShare(share.id, password = "") } },
            Modifier.fillMaxWidth(),
        )
    }
}

/** One photo of the shared folder, large. A tap goes back. */
@Composable
private fun FolderPicture(services: AppServices, photoId: String, onClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(initialValue = null, photoId) {
        val reply = services.api.thumbnail(photoId, ThumbSize.Large, ThumbFit.Original)
        value = (reply as? ThumbnailResult.Bytes)?.let { runCatching { decodeImage(it.bytes) }.getOrNull() }
    }
    Box(Modifier.fillMaxSize().clickable(onClick = onClick)) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
    }
}

/** The photos that somebody shares with the user, three in a row as in the overview. A tap shows one of them large. */
@Composable
private fun SharedPhotos(services: AppServices, share: Share) {
    var ids by remember { mutableStateOf<List<String>>(emptyList()) }
    var failure by remember { mutableStateOf<SharingResult.Failed?>(null) }
    var large by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(share.id) {
        when (val result = services.api.sharePhotoIds(share.id)) {
            is SharingResult.Ok -> ids = result.value
            is SharingResult.Failed -> failure = result
        }
    }
    val one = large
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        failure?.let { Failure(it) }
        if (one != null) {
            SharedPicture(services, share.id, one, ThumbSize.Large) { large = null }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(ids, key = { it }) { id -> SharedPicture(services, share.id, id, ThumbSize.Medium) { large = id } }
            }
        }
    }
}

@Composable
private fun SharedPicture(services: AppServices, shareId: String, photoId: String, size: ThumbSize, onClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(initialValue = null, shareId, photoId, size) {
        value = services.api.shareThumbnail(shareId, photoId, size)?.let { bytes -> runCatching { decodeImage(bytes) }.getOrNull() }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(PhotoPackColors.Edge).clickable(onClick = onClick)) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}
