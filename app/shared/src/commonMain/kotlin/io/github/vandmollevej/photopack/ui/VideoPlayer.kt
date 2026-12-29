package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Where a video is: an https address with the headers of the DSM session, or a file on the phone (a path starting with "/"). */
internal data class MediaSource(val url: String, val headers: Map<String, String> = emptyMap())

/**
 * The phone's own video player without controls of its own, with sound. It plays while [playing] is true and stands still
 * otherwise; [onStarted] is called when its first picture is there to be seen, [onEnded] when the video has run to its end
 * (never while [loop] is true: it then starts over) and [onFailed] when it cannot be played. It takes no touches: the
 * screen around it does that.
 */
@Composable
internal expect fun VideoPlayer(
    source: MediaSource,
    playing: Boolean,
    loop: Boolean,
    onStarted: () -> Unit,
    onEnded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier,
)
