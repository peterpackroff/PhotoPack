package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitViewController
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.delay
import platform.AVFAudio.*
import platform.AVFoundation.*
import platform.AVKit.*
import platform.CoreMedia.CMTimeMake
import platform.Foundation.*
import platform.UIKit.*

@OptIn(ExperimentalForeignApi::class)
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
    val looping by rememberUpdatedState(loop)
    val begun by rememberUpdatedState(onStarted)
    val ended by rememberUpdatedState(onEnded)
    val failed by rememberUpdatedState(onFailed)
    key(source) {
        val item = remember { playerItem(source) }
        if (item == null) {
            LaunchedEffect(Unit) { failed() }
            return@key
        }
        val player = remember { AVPlayer(playerItem = item) }
        val controller = remember { AVPlayerViewController() }
        DisposableEffect(player) {
            // With sound, also when the switch on the side of the iPhone says silent, as in the Photos app.
            val audio = AVAudioSession.sharedInstance()
            audio.setCategory(AVAudioSessionCategoryPlayback, error = null)
            audio.setActive(true, error = null)
            val observer = NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemDidPlayToEndTimeNotification,
                `object` = item,
                queue = NSOperationQueue.mainQueue,
            ) { _ ->
                if (looping) {
                    player.seekToTime(CMTimeMake(value = 0, timescale = 1))
                    player.play()
                } else {
                    ended()
                }
            }
            onDispose {
                player.pause()
                NSNotificationCenter.defaultCenter.removeObserver(observer)
            }
        }
        LaunchedEffect(player, playing) {
            if (playing) player.play() else player.pause()
        }
        LaunchedEffect(controller) {
            while (!controller.readyForDisplay) delay(16)
            begun()
        }
        UIKitViewController(
            factory = {
                controller.player = player
                controller.showsPlaybackControls = false
                val cream = PhotoPackColors.Cream
                controller.view?.backgroundColor = UIColor(
                    red = cream.red.toDouble(),
                    green = cream.green.toDouble(),
                    blue = cream.blue.toDouble(),
                    alpha = 1.0,
                )
                controller
            },
            modifier = modifier,
            properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = false),
        )
    }
}

private fun playerItem(source: MediaSource): AVPlayerItem? {
    val url = if (source.url.startsWith("/")) NSURL.fileURLWithPath(source.url) else NSURL.URLWithString(source.url)
    if (url == null) return null
    // The session of DSM goes with the request as headers, never in the address.
    val options: Map<Any?, *>? = if (source.headers.isEmpty()) null else mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to source.headers)
    return AVPlayerItem(asset = AVURLAsset(uRL = url, options = options))
}
