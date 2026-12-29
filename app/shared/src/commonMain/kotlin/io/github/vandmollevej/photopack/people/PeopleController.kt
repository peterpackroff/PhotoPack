package io.github.vandmollevej.photopack.people

import io.github.vandmollevej.photopack.net.PeopleGroup
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.PeopleStatus
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.Problem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PeoplePhase {
    /** Asking the server. */
    Loading,

    /** An administrator has switched face recognition off. */
    Off,

    /** The server has no face models. */
    NotSetUp,

    /** The people are here (there may be none yet while the photos are being read). */
    Ready,

    /** The server could not be asked, or answered with an error: [PeopleState.problem] says which. */
    Failed,
}

data class PeopleState(
    val phase: PeoplePhase = PeoplePhase.Loading,
    val status: PeopleStatus? = null,
    /** The people with a name first, then the groups of faces that nobody has named. After a failure, those that came before it. */
    val people: List<Person> = emptyList(),
    val problem: Problem? = null,
)

/**
 * The people of the photos, for the People screen (requirement R47). It asks the server for the status and the people when
 * it starts, and goes on asking every [pollMillis] while the photos are still being read, so the people appear as the job
 * on the NAS finds them, and also while the server is getting face recognition ready. A failure when there is nothing to show
 * ends in [PeoplePhase.Failed] with the reason, and never in an empty list; what is already shown stays, and is asked for again.
 */
class PeopleController(
    private val source: PeopleSource,
    private val scope: CoroutineScope,
    private val pollMillis: Long = 10_000,
) {
    private val mutableState = MutableStateFlow(PeopleState())
    private var job: Job? = null

    val state: StateFlow<PeopleState> = mutableState.asStateFlow()

    /** Reads the people from the server, and keeps reading while the photos are being read. Does nothing if it already runs. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) delay(refresh() ?: break)
        }
    }

    /** Reads it all again, after a failure. */
    fun retry() {
        stop()
        start()
    }

    /** The screen is gone: stops reading. */
    fun stop() {
        job?.cancel()
        job = null
    }

    /**
     * Asks the server once. Returns how long to wait before asking again, or null when there is no need to ask again: not
     * while the photos are being read or face recognition gets ready, and not at all when something is wrong.
     */
    private suspend fun refresh(): Long? {
        val status = when (val result = source.status()) {
            is PeopleResult.Ok -> result.value
            PeopleResult.NotSetUp -> return notSetUp()
            is PeopleResult.Failed -> return missed(result.problem)
        }
        if (!status.enabled) {
            mutableState.value = PeopleState(phase = PeoplePhase.Off, status = status)
            return null
        }
        // The status is shown as soon as it is here: it does not wait for the pages of people.
        mutableState.update { it.copy(status = status) }
        val people = mutableListOf<Person>()
        // What was on the screen before this read. A later read shows each page as it comes, over the old list, so new names
        // are there at once (the server gives the named people first).
        val before = mutableState.value.takeIf { it.phase != PeoplePhase.Loading }?.people.orEmpty()
        var cursor: String? = null
        var pages = 0
        do {
            val page = when (val result = source.people(cursor)) {
                is PeopleResult.Ok -> result.value
                PeopleResult.NotSetUp -> return notSetUp()
                is PeopleResult.Failed -> return missed(result.problem)
            }
            people += page.people
            // Each page is shown as it comes, the first read too.
            if (page.nextCursor != null) {
                val come = people.mapTo(HashSet()) { it.id }
                val shown = people + before.filterNot { old -> old.id in come }
                mutableState.update { it.copy(people = shown) }
            }
            val next = page.nextCursor
            // A server that keeps handing out the same cursor must not keep the app asking for ever.
            if (next != null && (next == cursor || ++pages >= MAX_PAGES)) return fail(Problem.ServerFailed)
            cursor = next
        } while (cursor != null)
        mutableState.update { it.copy(phase = PeoplePhase.Ready, status = status, people = people, problem = null) }
        return when {
            status.state == "working" || status.state == "preparing" -> pollMillis
            else -> null
        }
    }

    private fun notSetUp(): Long? {
        mutableState.update { it.copy(phase = PeoplePhase.NotSetUp) }
        return null
    }

    /**
     * A read that did not come through. When something is already on the screen and the reason may pass by itself,
     * nothing is said: it stays, and is asked for again in a moment. Otherwise it is a failure.
     */
    private fun missed(problem: Problem): Long? {
        val shown = mutableState.value
        val passing = problem == Problem.Unreachable || problem == Problem.ServerFailed
        if (!passing || (shown.phase != PeoplePhase.Ready && shown.people.isEmpty())) return fail(problem)
        mutableState.value = shown.copy(phase = PeoplePhase.Ready, problem = null)
        return pollMillis
    }

    private fun fail(problem: Problem): Long? {
        mutableState.update { it.copy(phase = PeoplePhase.Failed, problem = problem) }
        return null
    }

    private companion object {
        const val MAX_PAGES = 200
    }
}

data class PersonPhotosState(
    val loading: Boolean = true,
    /** Newest first. After a failure these are the photos that came before it. */
    val photos: List<Photo> = emptyList(),
    val problem: Problem? = null,
)

/** The photos that one person is in, for the page of a person: read page by page, and shown as the pages come. */
class PersonPhotosController(
    private val source: PeopleSource,
    private val personId: String,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(PersonPhotosState())
    private var job: Job? = null

    val state: StateFlow<PersonPhotosState> = mutableState.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { load() }
    }

    fun retry() {
        stop()
        start()
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun load() {
        mutableState.update { it.copy(loading = true, problem = null) }
        var cursor: String? = null
        var first = true
        var pages = 0
        do {
            val page = when (val result = source.personPhotos(personId, cursor)) {
                is PeopleResult.Ok -> result.value
                PeopleResult.NotSetUp -> return failed(Problem.PhotoPackMissing)
                is PeopleResult.Failed -> return failed(result.problem)
            }
            mutableState.update { it.copy(photos = if (first) page.photos else it.photos + page.photos) }
            first = false
            val next = page.nextCursor
            if (next != null && (next == cursor || ++pages >= MAX_PAGES)) return failed(Problem.ServerFailed)
            cursor = next
        } while (cursor != null)
        mutableState.update { it.copy(loading = false, problem = null) }
    }

    private fun failed(problem: Problem) {
        mutableState.update { it.copy(loading = false, problem = problem) }
    }

    private companion object {
        const val MAX_PAGES = 200
    }
}

data class GroupsState(
    val groups: List<PeopleGroup> = emptyList(),
    /** Why the last change or reading did not work. */
    val problem: Problem? = null,
)

/**
 * The groups of people. Every change is saved on the server at once, one after the other, and the groups are read again
 * after it. A server without groups (an older one) simply has none.
 */
class GroupsController(
    private val source: PeopleSource,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(GroupsState())
    private val order = Mutex()

    val state: StateFlow<GroupsState> = mutableState.asStateFlow()

    fun load() {
        scope.launch { order.withLock { read(null) } }
    }

    /** Makes a group, puts [member] into it when given, and hands the new id to [made]. */
    fun create(name: String, member: String? = null, made: (String) -> Unit = {}) {
        if (name.isBlank()) return
        scope.launch {
            order.withLock {
                when (val result = source.createGroup(name.trim())) {
                    is PeopleResult.Ok -> {
                        val added = member?.let { source.setGroupMember(result.value, it, true) }
                        read((added as? PeopleResult.Failed)?.problem)
                        made(result.value)
                    }
                    is PeopleResult.Failed -> read(result.problem)
                    PeopleResult.NotSetUp -> read(Problem.ServerVersion)
                }
            }
        }
    }

    fun rename(groupId: String, name: String) {
        if (name.isNotBlank()) change { source.renameGroup(groupId, name.trim()) }
    }

    fun delete(groupId: String) = change { source.deleteGroup(groupId) }

    fun setMember(groupId: String, personId: String, member: Boolean) = change { source.setGroupMember(groupId, personId, member) }

    private fun change(call: suspend () -> PeopleResult<Unit>) {
        scope.launch { order.withLock { read((call() as? PeopleResult.Failed)?.problem) } }
    }

    private suspend fun read(problem: Problem?) {
        when (val result = source.groups()) {
            is PeopleResult.Ok -> mutableState.value = GroupsState(result.value, problem)
            is PeopleResult.Failed -> mutableState.update { it.copy(problem = problem ?: result.problem.takeIf { p -> p != Problem.ServerVersion && it.groups.isEmpty() }) }
            PeopleResult.NotSetUp -> {}
        }
    }
}
