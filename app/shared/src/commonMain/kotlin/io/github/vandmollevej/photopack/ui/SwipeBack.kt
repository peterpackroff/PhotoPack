package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** How close to the left edge the finger must start, and how far it must go, for a swipe to mean back. */
private val SwipeEdge = 32.dp
private val SwipeDistance = 64.dp

/**
 * A swipe to the right from the left edge does what the back button does. The swipe is taken before the children see it,
 * so it is never read as a tap on what it started on. A finger that moves up or down first is left to the scrolling.
 */
internal fun Modifier.swipeBack(onBack: () -> Unit): Modifier = composed {
    val back by rememberUpdatedState(onBack)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x > SwipeEdge.toPx()) return@awaitEachGesture
            var sideways = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    ?: return@awaitEachGesture
                val moved = change.position - down.position
                if (!sideways && moved.getDistance() > viewConfiguration.touchSlop) {
                    if (moved.x <= abs(moved.y)) return@awaitEachGesture
                    sideways = true
                }
                if (sideways) change.consume()
                if (!change.pressed) {
                    if (sideways && moved.x >= SwipeDistance.toPx()) back()
                    return@awaitEachGesture
                }
            }
        }
    }
}

/** The phone's own way back (Android's back gesture and button). On iPhone there is none; [swipeBack] is it. */
@Composable
internal expect fun SystemBack(onBack: () -> Unit)
