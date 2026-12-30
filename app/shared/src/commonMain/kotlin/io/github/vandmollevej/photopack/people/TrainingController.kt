package io.github.vandmollevej.photopack.people

import io.github.vandmollevej.photopack.net.NameSuggestion
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.TrainingItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TrainingPhase {
    /** Asking the server. */
    Loading,

    /** A group of faces is shown, and the user is asked who it is. */
    Asking,

    /** There is nothing left to ask about. */
    Finished,

    /** An administrator has switched face recognition off. */
    Off,

    /** Face recognition is on, but the server is still getting it ready. */
    Preparing,

    /** Face recognition could not be started on the server. */
    NotSetUp,

    /** The server could not be asked: [TrainingState.problem] says why. */
    Failed,
}

data class TrainingState(
    val phase: TrainingPhase = TrainingPhase.Loading,
    /** The group of faces that is asked about. */
    val item: TrainingItem? = null,
    /** How many other groups are waiting after this one (at least this many; the server gives the next few). */
    val waiting: Int = 0,
    /** An answer is on its way to the server. */
    val busy: Boolean = false,
    /** The answer on its way is a name from the Save button. */
    val saving: Boolean = false,
    val problem: Problem? = null,
    /** What the server said was wrong with the last answer, in its own words. */
    val message: String? = null,
)

/**
 * Face training (requirements R24 and R47): the groups of faces that nobody has named are shown one at a time, and the user
 * says who it is. Every answer goes to the server, which learns from it (joins the groups that look like the person, and
 * remembers a "no"), and then the next group is asked for. Asking the server again after every answer is on purpose: the
 * answer may have joined some of the groups that were waiting, and those must not be asked about.
 */
class TrainingController(
    private val source: PeopleSource,
    private val scope: CoroutineScope,
    private val pollMillis: Long = 10_000,
) {
    private val mutableState = MutableStateFlow(TrainingState())
    private var job: Job? = null

    val state: StateFlow<TrainingState> = mutableState.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { first() }
    }

    fun retry() {
        stop()
        mutableState.update { TrainingState() }
        start()
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun first() {
        while (true) {
            val status = when (val result = source.status()) {
                is PeopleResult.Ok -> result.value
                PeopleResult.NotSetUp -> {
                    mutableState.update { it.copy(phase = TrainingPhase.NotSetUp) }
                    return
                }
                is PeopleResult.Failed -> return fail(result.problem)
            }
            if (!status.enabled) {
                mutableState.update { it.copy(phase = TrainingPhase.Off) }
                return
            }
            if (status.state != "preparing") break
            // Nothing has been read, so there is nothing to ask about yet: the questions come when the server is ready.
            mutableState.update { it.copy(phase = TrainingPhase.Preparing) }
            delay(pollMillis)
        }
        reload()
    }

    /** Asks the server for the next groups, and shows the first. */
    private suspend fun reload() {
        when (val result = source.training(QUEUE)) {
            is PeopleResult.Ok -> {
                val first = result.value.firstOrNull()
                mutableState.update {
                    it.copy(
                        phase = if (first == null) TrainingPhase.Finished else TrainingPhase.Asking,
                        item = first,
                        waiting = (result.value.size - 1).coerceAtLeast(0),
                        busy = false,
                        problem = null,
                    )
                }
            }
            PeopleResult.NotSetUp -> mutableState.update { it.copy(phase = TrainingPhase.NotSetUp, busy = false) }
            is PeopleResult.Failed -> fail(result.problem)
        }
    }

    private fun fail(problem: Problem) {
        mutableState.update { it.copy(phase = TrainingPhase.Failed, problem = problem, busy = false) }
    }

    /**
     * Runs one answer for the group that is shown. Whatever the server says, the next group is asked for afterwards (the
     * group may be gone, joined with another by the answer of somebody else), unless the server could not be reached at
     * all: then the group stays, and the problem is said.
     */
    private fun answer(saving: Boolean = false, send: suspend (TrainingItem) -> PeopleResult<*>) {
        val current = mutableState.value
        val item = current.item ?: return
        if (current.busy || current.phase != TrainingPhase.Asking) return
        mutableState.update { it.copy(busy = true, saving = saving, message = null, problem = null) }
        scope.launch {
            when (val result = send(item)) {
                is PeopleResult.Ok -> reload()
                PeopleResult.NotSetUp -> mutableState.update { it.copy(phase = TrainingPhase.NotSetUp, busy = false) }
                is PeopleResult.Failed -> {
                    if (result.problem == Problem.Unreachable || result.problem == Problem.SessionEnded) {
                        mutableState.update { it.copy(busy = false, problem = result.problem) }
                    } else {
                        mutableState.update { it.copy(message = result.message, problem = if (result.message == null) result.problem else null) }
                        reload()
                    }
                }
            }
        }
    }

    /** "This is [text]": names the group. A name that exists joins the group with that person. */
    fun name(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        answer(saving = true) { item ->
            val result = source.name(item.personId, clean, item.faceIds)
            if (result is PeopleResult.Ok) {
                // Naming it something else than what was suggested says that it is not those people.
                item.suggestions.filter { it.personId != result.value.personId }.forEach { source.reject(item.personId, it.personId) }
            }
            result
        }
    }

    /** "Yes, this is [suggestion]": the group is joined with that person. */
    fun accept(suggestion: NameSuggestion) = answer { item -> source.merge(item.personId, suggestion.personId, item.faceIds) }

    /** "No, this is not [suggestion]": the suggestion goes, and the group is not suggested that person again. */
    fun refuse(suggestion: NameSuggestion) {
        val current = mutableState.value
        val item = current.item ?: return
        if (current.busy || item.suggestions.none { it.personId == suggestion.personId }) return
        mutableState.update { s ->
            s.copy(item = item.copy(suggestions = item.suggestions.filter { it.personId != suggestion.personId }), message = null)
        }
        scope.launch { source.reject(item.personId, suggestion.personId) }
    }

    /**
     * "This face is not the same person as the rest": it leaves the group. The faces that are left stay as they are shown;
     * no other face takes its place, so a name is given to what the user sees. With none left the next group is asked for.
     */
    fun takeOut(faceId: String) {
        val current = mutableState.value
        val item = current.item ?: return
        if (current.busy || current.phase != TrainingPhase.Asking) return
        val at = item.faceIds.indexOf(faceId)
        if (at < 0) return
        val left = item.faceIds.filter { it != faceId }
        if (left.isEmpty()) {
            answer { source.unassign(faceId) }
            return
        }
        mutableState.update { it.copy(busy = true, saving = false, message = null, problem = null) }
        scope.launch {
            when (val result = source.unassign(faceId)) {
                is PeopleResult.Ok -> {
                    val photos = item.photoIds.filterIndexed { i, _ -> i != at }
                    val next = item.copy(faceIds = left, photoIds = photos, photoId = photos.firstOrNull() ?: item.photoId, faces = item.faces - 1)
                    mutableState.update { it.copy(item = next, busy = false) }
                }
                PeopleResult.NotSetUp -> mutableState.update { it.copy(phase = TrainingPhase.NotSetUp, busy = false) }
                is PeopleResult.Failed -> mutableState.update {
                    it.copy(busy = false, message = result.message, problem = if (result.message == null) result.problem else null)
                }
            }
        }
    }

    /**
     * The user has pointed at a face on the whole photo and named it. When that was another face than the one that was
     * shown large, the shown one leaves the group.
     */
    fun framed(faceId: String, shown: String? = mutableState.value.item?.faceIds?.firstOrNull()) = answer {
        if (shown == null || shown == faceId) PeopleResult.Ok(Unit) else source.unassign(shown)
    }

    /** "I do not know": the group is left alone for a day. */
    fun skip() = answer { item -> source.skip(item.personId) }

    /** "Ignore person": the group is never asked about or shown again. */
    fun ignorePerson() = answer { item -> source.ignorePerson(item.personId) }

    /** "Not a person": every face of the group is ignored, and it is never asked about again. */
    fun notAPerson() = answer { item -> source.notAPerson(item.personId) }

    private companion object {
        /** How many groups are asked for at a time. */
        const val QUEUE = 5
    }
}
