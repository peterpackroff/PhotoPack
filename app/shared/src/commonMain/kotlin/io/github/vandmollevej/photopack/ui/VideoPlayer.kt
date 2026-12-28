package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Where a video is: an https address with the headers of the DSM session, or a file on the phone (a path starting with "/"). */
internal data class MediaSource(val url: String, val headers: Map<String, String> = emptyMap())

/**
 * The phone's own video player without controls of its own, with sound. It plays while [playing] is true and stands still
 * otherwise; [onEnded] is called when the video has run to its end and [onFailed] when it cannot be played. It takes no
 * touches: the screen around it does that.
 */
@Composable
internal expect fun VideoPlayer(
    source: MediaSource,
    playing: Boolean,
    onEnded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier,
)
