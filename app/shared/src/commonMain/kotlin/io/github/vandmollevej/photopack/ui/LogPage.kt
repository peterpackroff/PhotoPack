package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.net.ApiResult
import io.github.vandmollevej.photopack.net.OwnChange
import io.github.vandmollevej.photopack.net.OwnLog
import io.github.vandmollevej.photopack.net.Problem
import io.github.vandmollevej.photopack.net.clearLog
import io.github.vandmollevej.photopack.net.keepLog
import io.github.vandmollevej.photopack.net.ownLog
import io.github.vandmollevej.photopack.net.setLogSize
import io.github.vandmollevej.photopack.net.undoChange
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.action_delete
import io.github.vandmollevej.photopack.resources.geotags_undo
import io.github.vandmollevej.photopack.resources.log_and
import io.github.vandmollevej.photopack.resources.log_clear
import io.github.vandmollevej.photopack.resources.log_clear_question
import io.github.vandmollevej.photopack.resources.log_deleted
import io.github.vandmollevej.photopack.resources.log_deleted_one
import io.github.vandmollevej.photopack.resources.log_entries
import io.github.vandmollevej.photopack.resources.log_files
import io.github.vandmollevej.photopack.resources.log_files_one
import io.github.vandmollevej.photopack.resources.log_keep
import io.github.vandmollevej.photopack.resources.log_keep_help
import io.github.vandmollevej.photopack.resources.log_latest
import io.github.vandmollevej.photopack.resources.log_place
import io.github.vandmollevej.photopack.resources.log_place_one
import io.github.vandmollevej.photopack.resources.log_place_removed
import io.github.vandmollevej.photopack.resources.log_place_removed_one
import io.github.vandmollevej.photopack.resources.log_place_reset
import io.github.vandmollevej.photopack.resources.log_place_reset_one
import io.github.vandmollevej.photopack.resources.log_size
import io.github.vandmollevej.photopack.resources.log_size_help
import io.github.vandmollevej.photopack.resources.log_tag
import io.github.vandmollevej.photopack.resources.log_tag_deleted
import io.github.vandmollevej.photopack.resources.log_tag_deleted_one
import io.github.vandmollevej.photopack.resources.log_tag_one
import io.github.vandmollevej.photopack.resources.log_tags
import io.github.vandmollevej.photopack.resources.log_tags_deleted
import io.github.vandmollevej.photopack.resources.log_tags_deleted_one
import io.github.vandmollevej.photopack.resources.log_tags_one
import io.github.vandmollevej.photopack.resources.log_undo_deleted
import io.github.vandmollevej.photopack.resources.log_undo_names
import io.github.vandmollevej.photopack.resources.log_undo_place
import io.github.vandmollevej.photopack.resources.period_all
import io.github.vandmollevej.photopack.resources.recycle_warning
import io.github.vandmollevej.photopack.resources.tag_admin_failed
import io.github.vandmollevej.photopack.resources.tag_admin_log
import io.github.vandmollevej.photopack.resources.tag_admin_running
import io.github.vandmollevej.photopack.resources.tag_admin_stopped
import io.github.vandmollevej.photopack.resources.tag_admin_undo_question
import io.github.vandmollevej.photopack.resources.tag_admin_undoing
import io.github.vandmollevej.photopack.resources.tag_admin_undone
import io.github.vandmollevej.photopack.resources.tag_admin_yes
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** How many changes can be kept; 0 is all of them. */
private val LogSizes = listOf(100, 500, 1000, 0)

/**
 * Settings, Log (LS-3 of the owner's drawings, 2026-12-30): whether the user's own changes are kept, how many of them, the
 * latest ones with Undo, and Clear log. What is deleted from the log cannot be undone any more.
 */
@Composable
internal fun LogPage(services: AppServices, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<OwnLog?>(null) }
    var failed by remember { mutableStateOf<Problem?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf<OwnChange?>(null) }
    LaunchedEffect(version) {
        while (true) {
            when (val result = services.api.ownLog()) {
                is ApiResult.Ok -> {
                    state = result.value
                    failed = null
                }
                is ApiResult.Failed -> failed = result.problem
            }
            if (state?.items?.any { it.working } != true) break
            delay(2000)
        }
    }
    // Shown at once; what the server has is read again after it.
    fun keep(next: OwnLog, send: suspend () -> Boolean) {
        state = next
        scope.launch {
            send()
            version++
        }
    }
    val now = state
    val entries = LogSizes.associateWith { if (it == 0) stringResource(Res.string.period_all) else stringResource(Res.string.log_entries, it) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().veiled(clearing || undoing != null)) {
            ScreenFrame(Res.string.tag_admin_log, onBack) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    failed?.let { Text(stringResource(it.sentence()), color = PhotoPackColors.Brown, modifier = TextSides) }
                    problem?.takeIf { it.isNotEmpty() }?.let { Text(it, color = PhotoPackColors.Brown, modifier = TextSides) }
                    if (now != null) {
                        CompositionLocalProvider(LocalTickInset provides TextInset) {
                            CheckRow(Res.string.log_keep, now.on) { on -> keep(now.copy(on = on)) { services.api.keepLog(on) } }
                        }
                        Text(stringResource(Res.string.log_keep_help), color = PhotoPackColors.Brown, modifier = TextSides)
                        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FieldLabel(Res.string.log_size)
                            Dropdown(now.size, LogSizes, { entries[it].orEmpty() }, { size -> keep(now.copy(size = size)) { services.api.setLogSize(size) } }, Modifier.fillMaxWidth(0.5f))
                        }
                        Text(stringResource(Res.string.log_size_help), color = PhotoPackColors.Brown, modifier = TextSides)
                        if (now.items.isNotEmpty()) {
                            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FieldLabel(Res.string.log_latest)
                                Column(
                                    Modifier.fillMaxWidth().border(1.dp, PhotoPackColors.Brown, RoundedCornerShape(22.dp)).padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(24.dp),
                                ) {
                                    now.items.forEach { change -> LogEntry(change) { undoing = change } }
                                }
                            }
                            IconWordPill(SearchSymbols.Delete, Res.string.log_clear, { clearing = true }, Modifier.padding(top = 12.dp))
                        }
                    }
                }
            }
        }
        if (clearing) {
            BoxOverlay(
                { clearing = false },
                bar = {
                    IconPill(SearchSymbols.Delete, Res.string.action_delete, {
                        clearing = false
                        scope.launch {
                            services.api.clearLog()
                            version++
                        }
                    })
                },
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(Res.string.recycle_warning),
                        color = PhotoPackColors.Brown,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = TextSides,
                    )
                    Text(stringResource(Res.string.log_clear_question), color = PhotoPackColors.Brown, modifier = TextSides)
                }
            }
        }
        undoing?.let { change ->
            BoxOverlay(
                { undoing = null },
                bar = {
                    PillButton(Res.string.tag_admin_yes, {
                        undoing = null
                        scope.launch {
                            problem = change.undo?.let { services.api.undoChange(it) }
                            version++
                        }
                    })
                },
            ) {
                Text(
                    stringResource(
                        when (change.kind) {
                            "names" -> Res.string.log_undo_names
                            "places" -> Res.string.log_undo_place
                            "deleted" -> Res.string.log_undo_deleted
                            else -> Res.string.tag_admin_undo_question
                        },
                    ),
                    color = PhotoPackColors.Brown,
                    modifier = TextSides,
                )
            }
        }
    }
}

@Composable
private fun LogEntry(change: OwnChange, undo: () -> Unit) {
    val words = Modifier.padding(horizontal = FrameTickInset)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(change.date + "  " + change.user, color = PhotoPackColors.Brown, modifier = words)
        Text(
            changeText(change),
            color = PhotoPackColors.Brown,
            modifier = words,
        )
        ChangeState(change.state, change.failed, words)
        if (change.undo != null) QuietPill(Res.string.geotags_undo, onClick = undo, modifier = Modifier.fillMaxWidth())
    }
}

/** What a change did, as a sentence. */
@Composable
private fun changeText(change: OwnChange): String {
    val number = change.changed
    val one = number == 1
    return when (change.kind) {
        "names" -> stringResource(if (one) Res.string.log_files_one else Res.string.log_files, number, change.folder)
        "deleted" -> stringResource(if (one) Res.string.log_deleted_one else Res.string.log_deleted, number)
        "places" -> when (change.action) {
            "set" -> stringResource(if (one) Res.string.log_place_one else Res.string.log_place, change.to, number)
            "clear" -> stringResource(if (one) Res.string.log_place_removed_one else Res.string.log_place_removed, number)
            else -> stringResource(if (one) Res.string.log_place_reset_one else Res.string.log_place_reset, number)
        }
        else -> tagChangeText(change.from, change.to, number)
    }
}

/** What a change of tags did, as a sentence. */
@Composable
internal fun tagChangeText(from: List<String>, to: String, changed: Int): String {
    val one = changed == 1
    if (from.size == 1) {
        val name = from.first()
        return if (to.isEmpty()) {
            stringResource(if (one) Res.string.log_tag_deleted_one else Res.string.log_tag_deleted, name, changed)
        } else {
            stringResource(if (one) Res.string.log_tag_one else Res.string.log_tag, name, to, changed)
        }
    }
    val names = if (from.isEmpty()) "" else stringResource(Res.string.log_and, from.dropLast(1).joinToString(), from.last())
    return if (to.isEmpty()) {
        stringResource(if (one) Res.string.log_tags_deleted_one else Res.string.log_tags_deleted, names, changed)
    } else {
        stringResource(if (one) Res.string.log_tags_one else Res.string.log_tags, names, to, changed)
    }
}

/** Said only when there is something to say: that a change is going on, was stopped or taken back, or that files failed. */
@Composable
internal fun ChangeState(state: String, failed: Int, modifier: Modifier) {
    val word = when (state) {
        "running" -> Res.string.tag_admin_running
        "undoing" -> Res.string.tag_admin_undoing
        "undone" -> Res.string.tag_admin_undone
        "stopped" -> Res.string.tag_admin_stopped
        else -> null
    }
    if (word != null) Text(stringResource(word).replaceFirstChar { it.uppercase() }, color = PhotoPackColors.Brown, modifier = modifier)
    if (failed > 0) Text(stringResource(Res.string.tag_admin_failed, failed), color = PhotoPackColors.Brown, modifier = modifier)
}
