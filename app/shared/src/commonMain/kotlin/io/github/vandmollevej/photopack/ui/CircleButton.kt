package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.vandmollevej.photopack.theme.PhotoPackColors

// The owner's choice (2026-12-28): the proportions of the iPhone's own Photos app, measured on his picture of the Library
// (920 px for 402 pt). The bottom buttons stand 28 from the edges. Every round button is 58, as the flashlight and the
// camera on the iPhone's lock screen (the owner, 2026-12-29).
internal val CircleSize = 58.dp
internal val TopButtonSize = 58.dp
internal val EdgePadding = 16.dp
internal val BottomPadding = 28.dp
internal val IconSize = 30.dp
internal val TopIconSize = 26.dp

/** What the glass of a button blurs: set only for the buttons that lie over the photos. */
internal val LocalGlass = compositionLocalOf<HazeState?> { null }

/**
 * What is blurred is drawn at half the size first: a quarter of the pixels for each of the many glass buttons, in every
 * frame of a scroll, and behind a blur of [BackgroundBlur] the difference is not seen.
 */
@OptIn(ExperimentalHazeApi::class)
private val BlurScale = HazeInputScale.Fixed(0.5f)

/** The glass under a button: what is behind it blurred, with [color] 25 % see-through over it. */
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun Modifier.glass(color: Color): Modifier {
    val state = LocalGlass.current ?: return background(color.copy(alpha = ButtonAlpha))
    val style = HazeStyle(
        backgroundColor = PhotoPackColors.Cream,
        tint = HazeTint(color.copy(alpha = ButtonAlpha)),
        blurRadius = BackgroundBlur,
        noiseFactor = 0f,
    )
    return hazeEffect(state, style) { inputScale = BlurScale }
}

// The owner's choice (2026-12-29, "A · 40 %"): brown over the top of the photos as they scroll under the status bar. It
// ends as softly as the header of the iPhone's own Photos app does (the owner, 2026-12-29).
private const val TopFadeAlpha = 0.4f

// Measured on the owner's picture of the Library of Photos (1206 px for 402 pt, status bar 62 pt): how far below the status
// bar the fade has how much of its strength left. It is used for the colour and for the blur.
private val TopFadeCurve = listOf(
    -12 to 0.98f, -2 to 0.94f, 11 to 0.87f, 25 to 0.74f, 38 to 0.60f,
    51 to 0.42f, 65 to 0.27f, 71 to 0.17f, 78 to 0.11f, 85 to 0.05f, 98 to 0f,
)

/** The brown fade at the top of the screen, which also blurs the [state] under it. It takes no touches. */
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun TopFade(state: HazeState, statusTop: Dp, modifier: Modifier = Modifier) {
    val end = statusTop + TopFadeCurve.last().first.dp
    // From the very top down to the end; a low status bar puts the first measured points above the screen.
    val curve = listOf(0f to 1f) + TopFadeCurve
        .map { (below, strength) -> (statusTop + below.dp) / end to strength }
        .filter { it.first > 0f }
    fun fade(color: Color, alpha: Float) =
        Brush.verticalGradient(*curve.map { (at, strength) -> at to color.copy(alpha = alpha * strength) }.toTypedArray())
    val style = HazeStyle(
        backgroundColor = PhotoPackColors.Cream,
        tint = HazeTint(Color.Transparent),
        blurRadius = BackgroundBlur,
        noiseFactor = 0f,
    )
    Box(
        modifier.fillMaxWidth().height(end)
            .hazeEffect(state, style) {
                inputScale = BlurScale
                mask = fade(Color.Black, 1f)
                // Nothing can be read above the screen. Clamped there, the blur would smear the one top row of pixels down
                // over the whole header, and that row changes with every pixel scrolled: the header flickered.
                blurredEdgeTreatment = BlurredEdgeTreatment.Unbounded
            }
            .background(fade(PhotoPackColors.Brown, TopFadeAlpha)),
    )
}

// The owner's choice (2026-12-28): the background behind an icon is 25 % see-through; the icon itself is not.
internal const val ButtonAlpha = 0.75f

/**
 * The button that opened the overlay on the screen. The overlay draws it again behind its box, over the blur, so that it
 * stays sharp and blue: it is the chosen one (the owner, 2026-12-29).
 */
internal object OverlayTrigger {
    class Button(val at: Rect, val gone: State<Boolean>, val blue: @Composable (Modifier, () -> Unit) -> Unit) {
        /** The button of the box that this one lies in: it is shown again when this one has left the screen. */
        var under: Button? = null

        fun shown(): Button? = if (gone.value) under?.shown() else this
    }

    var pressed: Button? = null
    private var held: Button? = null
    private var open = 0

    /** A new touch: what was pressed before it did not open what may come now. */
    fun forget() {
        pressed = null
    }

    /** For an overlay as it appears. A box that takes the place of another keeps the button of the first. */
    @Composable
    fun hold(): Button? {
        val mine = remember { pressed?.also { if (it !== held) it.under = held } ?: held }
        DisposableEffect(Unit) {
            open++
            held = mine
            onDispose { if (--open == 0) held = null }
        }
        return mine
    }
}

/** What a button that can open an overlay is given: [place] on the button, and [click] instead of its own. */
internal class Triggering(val place: Modifier, val click: () -> Unit)

/** [blue] draws the button as the chosen one; its second argument closes the overlay, as a touch on it does. */
@Composable
internal fun triggering(onClick: () -> Unit, blue: @Composable (Modifier, () -> Unit) -> Unit): Triggering {
    val at = remember { arrayOf(Rect.Zero) }
    val gone = remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        gone.value = false
        onDispose { gone.value = true }
    }
    return Triggering(Modifier.onGloballyPositioned { at[0] = it.boundsInRoot() }) {
        OverlayTrigger.pressed = OverlayTrigger.Button(at[0], gone, blue)
        onClick()
    }
}

/**
 * A round button with only an icon, as the burger button and the footer buttons are (requirements R38 and R65). [selected]
 * is the blue circle with a cream icon; otherwise it is a ring in the edge colour with a brown icon. Nothing is written on
 * the button: [label] is only what a screen reader says.
 */
@Composable
internal fun CircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    size: Dp = TopButtonSize,
    iconSize: Dp = TopIconSize,
    // Drawn across [icon], in the colour of the icon, with [gap] in the colour of the button between them.
    mark: ImageVector? = null,
    gap: ImageVector? = null,
) {
    val look = if (selected) {
        Modifier.glass(PhotoPackColors.RoyalBlue)
    } else {
        Modifier.glass(PhotoPackColors.Cream).border(1.dp, PhotoPackColors.Edge, CircleShape)
    }
    val opening = triggering(onClick) { place, close ->
        CircleButton(icon, label, close, place, selected = true, size = size, iconSize = iconSize, mark = mark, gap = gap)
    }
    Box(
        modifier
            .then(opening.place)
            .size(size)
            .clip(CircleShape)
            .then(look)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .clickable(role = Role.Button, onClick = opening.click),
        contentAlignment = Alignment.Center,
    ) {
        val tint = if (selected) PhotoPackColors.Cream else PhotoPackColors.Brown
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
        if (gap != null) {
            val under = if (selected) PhotoPackColors.RoyalBlue else PhotoPackColors.Cream
            Icon(imageVector = gap, contentDescription = null, tint = under, modifier = Modifier.size(iconSize))
        }
        if (mark != null) Icon(imageVector = mark, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}
