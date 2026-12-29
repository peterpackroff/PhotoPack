package io.github.vandmollevej.photopack.ui

import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import io.github.vandmollevej.photopack.theme.PhotoPackColors

@Composable
internal actual fun VideoPlayer(
    source: MediaSource,
    playing: Boolean,
    loop: Boolean,
    onStarted: () -> Unit,
    onEnded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier,
) {
    val wanted by rememberUpdatedState(playing)
    val looping by rememberUpdatedState(loop)
    val begun by rememberUpdatedState(onStarted)
    val ended by rememberUpdatedState(onEnded)
    val failed by rememberUpdatedState(onFailed)
    key(source) {
        AndroidView(
            factory = { context ->
                val video = VideoView(context)
                // Cream until the first picture of the video is there, so that no black is flashed.
                video.setBackgroundColor(PhotoPackColors.Cream.toArgb())
                video.setOnPreparedListener { player ->
                    player.setOnInfoListener { _, what, _ ->
                        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                            video.setBackgroundColor(Color.TRANSPARENT)
                            begun()
                        }
                        false
                    }
                    if (wanted) video.start()
                }
                video.setOnCompletionListener { if (looping) video.start() else ended() }
                video.setOnErrorListener { _, _, _ ->
                    failed()
                    true
                }
                if (source.url.startsWith("/")) {
                    video.setVideoPath(source.url)
                } else {
                    video.setVideoURI(Uri.parse(source.url), source.headers)
                }
                FrameLayout(context).apply {
                    addView(
                        video,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER,
                        ),
                    )
                }
            },
            modifier = modifier,
            update = { frame ->
                val video = frame.getChildAt(0) as VideoView
                if (playing) video.start() else video.pause()
            },
            onRelease = { frame -> (frame.getChildAt(0) as VideoView).stopPlayback() },
        )
    }
}
