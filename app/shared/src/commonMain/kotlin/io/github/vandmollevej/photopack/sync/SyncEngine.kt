package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.renamePhotos
import io.github.vandmollevej.photopack.net.ExistingFile
import io.github.vandmollevej.photopack.net.NameQuery
import io.github.vandmollevej.photopack.net.OnConflict
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.UploadResult
import io.github.vandmollevej.photopack.net.checkUploads
import io.github.vandmollevej.photopack.net.deletePhotos
import io.github.vandmollevej.photopack.net.moveScreenshots
import io.github.vandmollevej.photopack.net.upload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** A photo of the phone whose name is taken on the server by another file. The user chooses what to do. */
data class Conflict(val asset: LocalAsset, val name: String, val server: ExistingFile)

enum class ConflictChoice { KeepBoth, KeepNewest, Ignore }

data class SyncState(
    val running: Boolean = false,
    /** How many photos of the phone are confirmed on the server. */
    val uploaded: Int = 0,
    /** How many are waiting to be sent. */
    val waiting: Int = 0,
    val conflicts: List<Conflict> = emptyList(),
    val problem: Problem? = null,
    /** What the server said was wrong, such as that it may not write in the folder. */
    val message: String? = null,
)

private const val DAY = 24L * 60 * 60 * 1000
private const val GIGABYTE = 1024L * 1024 * 1024
private const val CHECK_AT_A_TIME = 100
private const val MOVE_AT_A_TIME = 500

/** Ends the form of a name that has the prefix of screenshots. */
private const val SHOT = "+shot"
private const val DELETE_AT_A_TIME = 500

/** One round at a time, in the app and in the background. */
private val lock = Mutex()

/**
 * Sends the photos of the phone to the server, and removes what the user has chosen. Nothing is removed
 * from either side without the user's choice, and nothing from the phone that the server has not confirmed.
 */
class SyncEngine(
    private val api: PhotoPackApi,
    private val library: PhotoLibrary,
    private val ledger: Ledger,
    private val settings: () -> SyncSettings,
    private val now: () -> Long,
    /** Called when the server has new or fewer photos, so that the overview reads them. */
    private val onChanged: () -> Unit = {},
) {
    private val mutableState = MutableStateFlow(SyncState(uploaded = ledger.uploaded))
    val state: StateFlow<SyncState> = mutableState.asStateFlow()

    /** A choice that the user made for every conflict. */
    private var forAll: ConflictChoice? = null

    /** The phone would not delete: it is not asked again until the app is opened anew. */
    private var removalRefused = false

    /**
     * One round: finds what has been deleted on the phone, sends what is new, and with [mayRemove] (the app is open, so
     * the phone can ask the user) removes what the limits say. With [holdScreenshots] (the name of their folder may be half
     * typed) screenshots wait.
     */
    suspend fun run(mayRemove: Boolean, holdScreenshots: Boolean = false) = lock.withLock {
        val chosen = settings()
        // What the own camera has taken goes also when the upload of the phone's photos is off.
        sendCamera(chosen)
        // Nothing moves before the setup is done with: its answers decide how.
        if (!chosen.setupSeen || !chosen.enabled || chosen.folderId.isEmpty()) return@withLock
        val access = library.access()
        if (access == PhotoAccess.None) return@withLock
        mutableState.update { it.copy(running = true, problem = null, message = null) }
        try {
            val assets = library.assets()
            if (ledger.old == null) ledger.old = assets.mapTo(HashSet()) { it.id }
            findDeleted(assets, access, chosen)
            if (!chosen.mobileData && !library.onWifi()) return@withLock
            val held = holdScreenshots && chosen.screenshotsApart
            if (!held) moveScreenshots(assets, chosen)
            renameUploaded(assets, chosen)
            send(if (held) assets.filterNot { it.isScreenshot } else assets, chosen)
            if (mayRemove && chosen.remove) removeFromPhone(assets, chosen)
        } finally {
            ledger.save()
            mutableState.update { it.copy(running = false, uploaded = ledger.uploaded) }
        }
    }

    /**
     * Sends what PhotoPack's own camera has taken to the folder that the phone uploads to. A file is removed from the app only
     * when the NAS has it byte for byte; until then it is tried again at every round.
     */
    private suspend fun sendCamera(chosen: SyncSettings) {
        if (!chosen.setupSeen || chosen.folderId.isEmpty()) return
        val folder = library.cameraFolder() ?: return
        if (!chosen.mobileData && !library.onWifi()) return
        val shots = runCatching { SystemFileSystem.list(Path(folder)) }.getOrNull().orEmpty()
            .filter { it.name.startsWith("photo-") || it.name.startsWith("video-") }
        var sent = false
        for (shot in shots) {
            if (shot.name.startsWith("video-") && chosen.videosOnlyWifi && !library.onWifi()) continue
            val millis = shot.name.substringAfter('-').substringBeforeLast('.').toLongOrNull() ?: continue
            val path = shot.toString()
            val size = SystemFileSystem.metadataOrNull(shot)?.size ?: continue
            if (size <= 0) continue
            val hash = hashOf(path) ?: continue
            val asset = LocalAsset(shot.name, shot.name, millis, size, library.stampOf(millis))
            val name = nameWith(asset, shot.name, chosen.nameFormat.takeIf { chosen.dateInName }, shot = false)
            val there = api.checkUploads(chosen.folderId, listOf(NameQuery(name, null, null, chosen.folderPath)))
                ?.get(chosen.folderPath to name)
            if (there?.sha256 != hash) {
                val result = api.upload(chosen.folderId, name, rfc3339(millis), OnConflict.KeepBoth, path, size, chosen.folderPath)
                if (result is UploadResult.Failed) {
                    fail(result.problem, result.message)
                    break
                }
                if (result !is UploadResult.Ok || result.file.sha256 != hash || result.file.size != size) continue
            }
            SystemFileSystem.delete(shot, mustExist = false)
            sent = true
        }
        if (sent) onChanged()
    }

    /**
     * A photo that was uploaded and is not on the phone any more has been deleted there, and is deleted on the server
     * too when the user has said so. With only part of the photos visible (iPhone's limited access) a missing photo says
     * nothing, and neither does a library that looks empty, or one where nothing known is left (a new or restored
     * phone gives every photo a new id).
     */
    private suspend fun findDeleted(assets: List<LocalAsset>, access: PhotoAccess, chosen: SyncSettings) {
        if (access != PhotoAccess.Full || assets.isEmpty()) return
        val present = assets.mapTo(HashSet()) { it.id }
        val all = ledger.all()
        val old = ledger.old.orEmpty()
        if (old.none { it in present } && all.keys.none { it in present }) return
        val missing = all.filter { (id, e) -> e.confirmed && !e.gone && id !in present }
        val doomed = if (chosen.deleteOnServer) missing.filter { it.value.photoId.isNotEmpty() } else emptyMap()
        // The others stay on the server; they are only noted as gone.
        (missing.keys - doomed.keys).forEach { id -> ledger[id]?.let { ledger[id] = it.copy(gone = true) } }
        for (group in doomed.entries.chunked(DELETE_AT_A_TIME)) {
            val result = api.deletePhotos(group.map { it.value.photoId }) ?: return fail(Problem.Unreachable, null)
            group.filter { it.value.photoId in result.deleted }.forEach { ledger.remove(it.key) }
            // What could not be deleted is not tried again.
            group.forEach { (id, _) -> ledger[id]?.let { ledger[id] = it.copy(gone = true) } }
            ledger.save()
            if (result.reason != null) fail(Problem.Unexpected, result.reason)
            onChanged()
        }
    }

    /** The folder below the chosen one that the asset belongs in, or "". */
    private fun albumOf(asset: LocalAsset, chosen: SyncSettings): String =
        if (asset.isScreenshot && chosen.screenshotsApart) chosen.screenshotAlbum else chosen.folderPath

    /** True when the asset goes to the folder of the screenshots. */
    private fun isApart(asset: LocalAsset, chosen: SyncSettings): Boolean = asset.isScreenshot && chosen.screenshotsApart

    /** Moves the screenshots that are on the server already into their folder, when the user has chosen that. */
    private suspend fun moveScreenshots(assets: List<LocalAsset>, chosen: SyncSettings) {
        if (!chosen.screenshotsApart || !chosen.moveScreenshots) return
        val waiting = assets.filter { it.isScreenshot }
            .mapNotNull { a -> ledger[a.id]?.takeIf { !it.apart && it.photoId.isNotEmpty() }?.let { a.id to it } }
        for (group in waiting.chunked(MOVE_AT_A_TIME)) {
            val result = api.moveScreenshots(chosen.folderId, chosen.screenshotAlbum, group.map { it.second.photoId })
                ?: return fail(Problem.Unreachable, null)
            group.forEach { (id, e) ->
                val newId = result.ids[e.photoId]
                // What could not be written now is tried again at the next round.
                if (e.photoId !in result.again) ledger[id] = e.copy(photoId = newId ?: e.photoId, apart = true)
            }
            ledger.save()
            if (result.ids.isNotEmpty()) onChanged()
        }
    }

    /** Gives the photos that are on the server already the name that the user has chosen, when that is wanted. */
    private suspend fun renameUploaded(assets: List<LocalAsset>, chosen: SyncSettings) {
        val dates = chosen.dateInName && chosen.renameUploaded
        val shots = chosen.screenshotPrefix && chosen.renameScreenshots
        if (!dates && !shots) return
        val waiting = assets.mapNotNull { a ->
            val e = ledger[a.id]?.takeIf { it.photoId.isNotEmpty() } ?: return@mapNotNull null
            // What a name has already is never taken away again.
            val date = if (dates) chosen.nameFormat.name else e.named.removeSuffix(SHOT)
            val shot = e.named.endsWith(SHOT) || (shots && a.isScreenshot)
            val form = if (shot) date + SHOT else date
            if (form == e.named) null else Triple(a, e, form)
        }
        for (group in waiting.chunked(MOVE_AT_A_TIME)) {
            // The name without its ending: the server keeps the ending that the file has.
            val names = group.map { (a, e, form) ->
                val date = NameFormat.entries.firstOrNull { it.name == form.removeSuffix(SHOT) }
                e.photoId to nameWith(a, a.name, date, form.endsWith(SHOT)).substringBeforeLast('.')
            }
            val result = api.renamePhotos(names) ?: return fail(Problem.Unreachable, null)
            // What could not be written now is tried again at the next round.
            group.forEach { (a, e, form) -> if (e.photoId !in result.again) ledger[a.id] = e.copy(named = form) }
            ledger.save()
            if (result.renamed > 0) onChanged()
        }
    }

    private suspend fun send(assets: List<LocalAsset>, chosen: SyncSettings) {
        val conflicting = state.value.conflicts.mapTo(HashSet()) { it.asset.id }
        val todo = assets
            .filter { ledger[it.id] == null && it.id !in conflicting && (!chosen.onlyNew || it.id !in ledger.old.orEmpty()) }
            .filter { !it.isVideo || (chosen.videos && (!chosen.videosOnlyWifi || library.onWifi())) }
            .sortedByDescending { it.takenAtEpochMillis }
        mutableState.update { it.copy(waiting = todo.size + conflicting.size) }
        var sent = 0
        val before = ledger.uploaded
        try {
            for (group in todo.chunked(CHECK_AT_A_TIME)) {
                if (!chosen.mobileData && !library.onWifi()) return
                val names = group.associateWith { nameFor(it, it.name, chosen) }
                val existing = api.checkUploads(chosen.folderId, group.map { NameQuery(names.getValue(it), library.location(it.id)?.first, library.location(it.id)?.second, albumOf(it, chosen)) })
                    ?: return fail(Problem.Unreachable, null)
                for (asset in group) {
                    val name = names.getValue(asset)
                    val there = existing[albumOf(asset, chosen) to name]
                    val ok = sendOne(asset, name, there, chosen)
                    if (!ok) return
                    sent++
                    mutableState.update { it.copy(waiting = todo.size - sent + conflicting.size, uploaded = ledger.uploaded) }
                }
                ledger.save()
            }
        } finally {
            // Once, at the end: the overview reads the whole list again.
            if (ledger.uploaded != before) onChanged()
        }
    }

    /** False when the round has to stop. */
    private suspend fun sendOne(asset: LocalAsset, name: String, there: ExistingFile?, chosen: SyncSettings): Boolean {
        val file = library.export(asset.id) ?: return true // gone, or in the cloud and not to be had now
        try {
            val fullName = withExtension(name, file.extension)
            val hash = hashOf(file.path) ?: return true
            if (there != null && there.sha256 == hash) {
                confirm(asset, there.photo?.id ?: "", fullName, chosen)
                return true
            }
            if (there != null) {
                val choice = forAll ?: when (chosen.onConflict) {
                    ConflictPolicy.Ask -> null
                    ConflictPolicy.KeepBoth -> ConflictChoice.KeepBoth
                    ConflictPolicy.KeepNewest -> ConflictChoice.KeepNewest
                    ConflictPolicy.Ignore -> ConflictChoice.Ignore
                }
                if (choice == null) {
                    mutableState.update { it.copy(conflicts = it.conflicts + Conflict(asset, fullName, there)) }
                    return true
                }
                return resolve(asset, fullName, there, choice, chosen)
            }
            return put(asset, fullName, file, hash, OnConflict.Fail, chosen)
        } finally {
            library.release(file)
        }
    }

    private suspend fun put(
        asset: LocalAsset,
        name: String,
        file: ExportedFile,
        hash: String,
        onConflict: OnConflict,
        chosen: SyncSettings,
    ): Boolean {
        when (val result = api.upload(chosen.folderId, name, rfc3339(asset.takenAtEpochMillis), onConflict, file.path, file.size, albumOf(asset, chosen))) {
            is UploadResult.Ok -> {
                // Only a file that is on the NAS byte for byte counts as uploaded.
                if (result.file.sha256 != hash || result.file.size != file.size) {
                    fail(Problem.Unexpected, null)
                    return false
                }
                if (asset.isLive && chosen.keepLive && !sendLivePart(asset, result.file.name, chosen)) return false
                ledger[asset.id] = LedgerEntry(result.file.photoId, apart = isApart(asset, chosen), named = formOf(asset, chosen))
            }
            // The name was taken since the check: the user is asked at the next round.
            UploadResult.Conflict -> Unit
            is UploadResult.Failed -> {
                fail(result.problem, result.message)
                return false
            }
        }
        return true
    }

    /** The video of a Live Photo, under the name of the picture, which is how the server pairs the two. */
    private suspend fun sendLivePart(asset: LocalAsset, pictureName: String, chosen: SyncSettings): Boolean {
        val video = library.export(asset.id, livePart = true) ?: return false
        try {
            val name = withExtension(pictureName, video.extension)
            val result = api.upload(chosen.folderId, name, rfc3339(asset.takenAtEpochMillis), OnConflict.Fail, video.path, video.size, albumOf(asset, chosen))
            if (result is UploadResult.Failed) {
                fail(result.problem, result.message)
                return false
            }
            // Another video of that name is left as it is: the picture then goes without its video, and stays on the phone.
            return result is UploadResult.Ok && result.file.sha256 == hashOf(video.path)
        } finally {
            library.release(video)
        }
    }

    /** The photo is on the server already, byte for byte: the video of a Live Photo is sent if it is missing. */
    private suspend fun confirm(asset: LocalAsset, photoId: String, name: String, chosen: SyncSettings) {
        if (asset.isLive && chosen.keepLive && !sendLivePart(asset, name, chosen)) return
        ledger[asset.id] = LedgerEntry(photoId, apart = isApart(asset, chosen), named = formOf(asset, chosen))
    }

    private fun formOf(asset: LocalAsset, chosen: SyncSettings): String {
        val date = if (chosen.dateInName) chosen.nameFormat.name else ""
        return if (asset.isScreenshot && chosen.screenshotPrefix) date + SHOT else date
    }

    private suspend fun resolve(asset: LocalAsset, name: String, server: ExistingFile, choice: ConflictChoice, chosen: SyncSettings): Boolean {
        // The newest of the two stays. Without the date of the one on the server nothing is replaced: both are kept.
        val there = server.photo
        val older = choice == ConflictChoice.KeepNewest && there != null && asset.takenAtEpochMillis <= there.takenAtEpochMillis
        if (choice == ConflictChoice.Ignore || older) {
            ledger[asset.id] = LedgerEntry("", skipped = true)
            return true
        }
        val file = library.export(asset.id) ?: return true
        try {
            val hash = hashOf(file.path) ?: return true
            val mode = if (choice == ConflictChoice.KeepNewest && there != null) OnConflict.Replace else OnConflict.KeepBoth
            return put(asset, name, file, hash, mode, chosen)
        } finally {
            library.release(file)
        }
    }

    /** The user's choice for one conflict, or with [all] for every one, now and in the rounds to come. */
    suspend fun choose(conflict: Conflict, choice: ConflictChoice, all: Boolean) = lock.withLock {
        if (all) forAll = choice
        val chosen = settings()
        val these = if (all) state.value.conflicts else listOf(conflict)
        mutableState.update { it.copy(running = true, conflicts = it.conflicts - these.toSet(), problem = null, message = null) }
        try {
            for (c in these) if (!resolve(c.asset, c.name, c.server, choice, chosen)) break
        } finally {
            ledger.save()
            mutableState.update {
                it.copy(running = false, uploaded = ledger.uploaded, waiting = maxOf(0, it.waiting - these.size))
            }
            onChanged()
        }
    }

    private suspend fun removeFromPhone(assets: List<LocalAsset>, chosen: SyncSettings) {
        if (removalRefused) return
        val old = ledger.old.orEmpty()
        val ids = removable(assets, chosen, now(), isNew = { it !in old }) { ledger[it]?.confirmed == true }
        if (ids.isEmpty()) return
        // Marked before the phone deletes, so that they are not taken for photos the user deleted.
        val before = ids.mapNotNull { id -> ledger[id]?.let { id to it } }
        before.forEach { (id, e) -> ledger[id] = e.copy(gone = true) }
        ledger.save()
        if (!library.delete(ids)) {
            removalRefused = true
            before.forEach { (id, e) -> ledger[id] = e }
        }
    }

    /** The photos that are on the phone and confirmed on the server. */
    suspend fun uploadedOnPhone(): List<String> =
        library.assets().map { it.id }.filter { id -> ledger[id]?.let { it.confirmed && it.photoId.isNotEmpty() } == true }

    /** The phone's copies of these photos of the server. */
    suspend fun onPhone(photoIds: Collection<String>): List<String> =
        library.assets().map { it.id }.filter { ledger[it]?.photoId in photoIds }

    /** Removes uploaded photos from the phone, because the user has asked for it now. They stay on the server. */
    suspend fun clear(ids: List<String>): Boolean = lock.withLock {
        // Marked before the phone deletes, so that they are not taken for photos the user deleted.
        val before = ids.mapNotNull { id -> ledger[id]?.let { id to it } }
        before.forEach { (id, e) -> ledger[id] = e.copy(gone = true) }
        ledger.save()
        val deleted = library.delete(ids)
        if (!deleted) before.forEach { (id, e) -> ledger[id] = e }
        ledger.save()
        deleted
    }

    /** Notes photos that the app has downloaded to the phone, so that they are not uploaded as new ones. */
    suspend fun skip(ids: List<String>) = lock.withLock {
        ids.forEach { ledger[it] = LedgerEntry("", skipped = true) }
        ledger.save()
    }

    private fun fail(problem: Problem, message: String?) {
        mutableState.update { it.copy(problem = problem, message = message) }
    }

    private fun nameFor(asset: LocalAsset, name: String, chosen: SyncSettings): String =
        nameWith(asset, name, chosen.nameFormat.takeIf { chosen.dateInName }, asset.isScreenshot && chosen.screenshotPrefix)

    private fun nameWith(asset: LocalAsset, name: String, date: NameFormat?, shot: Boolean): String {
        val clean = name.map { if (it in "/\\:*?\"<>|" || it.code < 32) '_' else it }.joinToString("").trimStart('.', '@', '#').trim()
        val dated = date?.apply(asset.stamp, clean) ?: clean
        val prefix = SyncSettings.SCREENSHOT_PREFIX
        return if (shot && !dated.startsWith(prefix)) prefix + dated else dated
    }
}

/**
 * The photos to remove from the phone: confirmed on the server, in the scope the user chose, and past a limit. A photo
 * goes when one limit is passed: it is older than the days, or it is not among the newest ones, counted in number or in
 * room. With no limit, every confirmed photo goes.
 */
fun removable(
    assets: List<LocalAsset>,
    chosen: SyncSettings,
    now: Long,
    isNew: (String) -> Boolean = { true },
    confirmed: (String) -> Boolean,
): List<String> {
    var room = 0L
    var pictures = 0
    var videos = 0
    return assets.sortedByDescending { it.takenAtEpochMillis }.mapNotNull { asset ->
        room += asset.size
        // Pictures and videos are counted each by themselves.
        val index = if (asset.isVideo) videos++ else pictures++
        val most = if (asset.isVideo) chosen.maxVideos else chosen.maxCount
        val past = !(chosen.useLimits && chosen.hasLimit) ||
            (chosen.maxDays > 0 && asset.takenAtEpochMillis < now - chosen.maxDays * DAY) ||
            (most > 0 && index >= most) ||
            (chosen.maxGigabytes > 0 && room > chosen.maxGigabytes * GIGABYTE)
        val inScope = !chosen.removeOnlyNew || isNew(asset.id)
        asset.id.takeIf { past && inScope && confirmed(asset.id) }
    }
}

/** The name with the extension of the file that is really sent, in case the phone gave another one. */
internal fun withExtension(name: String, extension: String): String {
    val stem = name.substringBeforeLast('.', name)
    val old = name.substringAfterLast('.', "")
    return if (extension.isEmpty() || old.equals(extension, ignoreCase = true)) name else "$stem.$extension"
}
