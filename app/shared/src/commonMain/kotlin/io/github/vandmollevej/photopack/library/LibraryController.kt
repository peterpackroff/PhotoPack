package io.github.vandmollevej.photopack.library

import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.LibraryFolder
import io.github.vandmollevej.photopack.net.Me
import io.github.vandmollevej.photopack.net.MonthHash
import io.github.vandmollevej.photopack.net.PhotoFilter
import io.github.vandmollevej.photopack.net.PhotoPackApi
import kotlinx.serialization.json.JsonElement
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.problemForApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LibraryPhase {
    /** Asking the server. Nothing can be shown yet. */
    Loading,

    /** The first photos are here. [LibraryState.complete] says whether the rest has come. */
    Ready,

    /**
     * The library cannot be shown as it should: the server could not be asked, answered with an error, or is still
     * reading a folder for the first time and so has only a part of the photos. [LibraryState.problem] says which.
     */
    Failed,
}

data class LibraryState(
    val phase: LibraryPhase = LibraryPhase.Loading,
    /** Newest first. After a failure these are the photos that came before it. */
    val photos: List<Photo> = emptyList(),
    val folders: List<LibraryFolder> = emptyList(),
    val me: Me? = null,
    /** Every page of the photo list has come. */
    val complete: Boolean = false,
    val problem: Problem? = null,
)

/**
 * What the app knows about the library on the server: who is logged in, the folders, and the list of photos. It asks
 * the server when it starts and again after a failure, and it shows the photos as the pages come, so a big library
 * does not keep the person waiting for the last page.
 *
 * Every failure ends in [LibraryPhase.Failed] with the reason, and never in an empty list: an app that cannot reach the
 * server must say so, not look like a library without photos. The same goes for a library that is not whole yet because
 * PhotoPack is still reading a folder for the first time ([Problem.StillReading]): the photos that have come stay, and
 * the sentence is said with them, with "Try again" as the way to load the list again.
 */
class LibraryController(
    private val api: PhotoPackApi,
    private val scope: CoroutineScope,
    /** DSM has ended the login. The app logs in again, which gives a new session and so a new controller. */
    private val onSessionEnded: () -> Unit = {},
    /** The list from the last time, shown at once; null keeps none. */
    private val kept: KeptLibrary? = null,
) {
    private val mutableState = MutableStateFlow(LibraryState())
    private var job: Job? = null

    // Photos that have been changed since the list on the screen was read.
    private var changed: Set<String> = emptySet()

    val state: StateFlow<LibraryState> = mutableState.asStateFlow()

    /** Reads the library from the server. Does nothing while a read is already running. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { load() }
    }

    /** Reads it all again, after a failure. */
    fun retry() = start()

    /**
     * Reads it all again after photos have been changed, also when a read is running: that one may hold the old ids. The
     * list stays on the screen meanwhile, without the [photoIds] that were changed: those come back as they are now.
     */
    fun reload(photoIds: Collection<String> = emptyList()) {
        stop()
        changed = changed + photoIds
        start()
    }

    /** The screen is gone: stops reading. */
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun load() {
        mutableState.update { it.copy(phase = LibraryPhase.Loading, complete = false, problem = null) }

        // What was kept is shown before the server is asked at all.
        val saved = kept?.read()
        if (saved != null && mutableState.value.photos.isEmpty()) {
            val photos = saved.flatMap { it.photos }.distinctBy(Photo::id).filter { it.id !in changed }
            if (photos.isNotEmpty()) mutableState.update { it.copy(phase = LibraryPhase.Ready, photos = photos) }
        }

        when (val info = api.info()) {
            is ApiResult.Failed -> return fail(info.problem)
            is ApiResult.Ok -> {
                if (info.value.name != "PhotoPack") return fail(Problem.PhotoPackMissing)
                problemForApi(info.value.api)?.let { return fail(it) }
            }
        }
        val me = when (val result = api.me()) {
            is ApiResult.Failed -> return fail(result.problem)
            is ApiResult.Ok -> result.value
        }
        val folders = when (val result = api.folders()) {
            is ApiResult.Failed -> return fail(result.problem)
            is ApiResult.Ok -> result.value
        }
        mutableState.update { it.copy(me = me, folders = folders) }

        // What is on the screen from an earlier read stays below the pages that have come, so that the list does not shrink
        // to one page and grow again under the finger every time some photos have been uploaded.
        val old = mutableState.value.photos.filter { it.id !in changed }
        // A photo that the server has dated again between two pages comes twice, and the same id twice in the grid ends the
        // app when it is scrolled into view.
        val read = LinkedHashMap<String, Photo>()
        var shown = 0
        fun show() {
            if (read.size == shown) return
            shown = read.size
            val photos = read.values.toList()
            val end = photos.last().takenAtEpochMillis
            val rest = old.filter { it.takenAtEpochMillis < end && it.id !in read }
            mutableState.update { it.copy(phase = LibraryPhase.Ready, photos = photos + rest) }
        }

        // The months are asked before the photos: one that changes in between has another hash the next time.
        val months = if (kept == null) null else (api.photoMonths() as? ApiResult.Ok)?.value
        if (months != null && saved != null && !folders.any { it.reading } && readChanged(saved, months)) return

        val raw = mutableListOf<JsonElement>()
        var cursor: String? = null
        var pages = 0
        do {
            val page = when (val result = api.photos(cursor)) {
                is ApiResult.Failed -> {
                    show()
                    return fail(result.problem)
                }
                is ApiResult.Ok -> result.value
            }
            page.photos.forEach { if (it.id !in read) read[it.id] = it }
            if (months != null) raw += page.raw
            // Every new list is sorted and laid out again, which takes a moment of a big library. So the first page is shown
            // at once, and after that the list only when it has doubled, not a hundred times.
            if (read.size >= shown * 2) show()
            val next = page.nextCursor
            // A server that keeps handing out the same cursor must not keep the app asking for ever.
            if (next != null && (next == cursor || ++pages >= MAX_PAGES)) {
                show()
                return fail(Problem.ServerFailed)
            }
            cursor = next
        } while (cursor != null)
        changed = emptySet()
        mutableState.update { it.copy(photos = read.values.toList()) }

        // A folder that PhotoPack is still reading for the first time lists its photos as they are found, so what has come
        // is not the whole library, and with nothing yet it is not "no photos". The photos that have come stay.
        if (folders.any { it.reading }) return fail(Problem.StillReading)

        mutableState.update { it.copy(phase = LibraryPhase.Ready, complete = true, problem = null) }
        if (months != null) kept?.write(KeptLibrary.group(months, raw))
    }

    /**
     * Reads only the months that have changed since [saved], and shows the list. False when there are so many of them that
     * the whole list is quicker to read; true also after a failure, which is then said.
     */
    private suspend fun readChanged(saved: List<KeptMonth>, months: List<MonthHash>): Boolean {
        val had = saved.associateBy { it.month }
        val differing = months.filter { had[it.month]?.hash != it.hash }
        if (differing.size > MANY_MONTHS) return false
        val fresh = HashMap<String, KeptMonth>()
        for (month in differing) {
            val (from, to) = KeptLibrary.span(month.month)
            val raw = mutableListOf<JsonElement>()
            val photos = mutableListOf<Photo>()
            var cursor: String? = null
            var pages = 0
            do {
                val page = when (val result = api.photos(cursor, filter = PhotoFilter(from = from, to = to))) {
                    is ApiResult.Failed -> {
                        fail(result.problem)
                        return true
                    }
                    is ApiResult.Ok -> result.value
                }
                raw += page.raw
                photos += page.photos
                cursor = page.nextCursor?.takeIf { it != cursor }
            } while (cursor != null && ++pages < MAX_PAGES)
            fresh[month.month] = KeptMonth(month.month, month.hash, raw, photos)
        }
        val next = months.map { fresh[it.month] ?: had.getValue(it.month) }
        changed = emptySet()
        mutableState.update {
            it.copy(phase = LibraryPhase.Ready, photos = next.flatMap { month -> month.photos }.distinctBy(Photo::id), complete = true, problem = null)
        }
        kept?.write(next, unchanged = months.map { it.month }.toSet() - fresh.keys)
        return true
    }

    private fun fail(problem: Problem) {
        // A login that DSM has ended is not said: the app logs in again by itself, and until then it is still loading.
        val phase = if (problem == Problem.SessionEnded) LibraryPhase.Loading else LibraryPhase.Failed
        mutableState.update {
            // What came while the phone was trusted is not kept.
            if (problem == Problem.DeviceNotTrusted) LibraryState(phase = phase, problem = problem) else it.copy(phase = phase, problem = problem)
        }
        if (problem == Problem.SessionEnded) onSessionEnded()
    }

    private companion object {
        // 500 photos a page: this is a million photos, far more than a family library.
        const val MAX_PAGES = 2_000

        // With more months than this to read again, the whole list is quicker.
        const val MANY_MONTHS = 24
    }
}
