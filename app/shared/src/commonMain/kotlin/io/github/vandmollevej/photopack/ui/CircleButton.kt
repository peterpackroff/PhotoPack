package io.github.vandmollevej.photopack.ui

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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** The glass under a button: what is behind it blurred, with [color] 25 % see-through over it. */
@Composable
internal fun Modifier.glass(color: Color): Modifier {
    val state = LocalGlass.current ?: return background(color.copy(alpha = ButtonAlpha))
    val style = HazeStyle(
        backgroundColor = PhotoPackColors.Cream,
        tint = HazeTint(color.copy(alpha = ButtonAlpha)),
        blurRadius = BackgroundBlur,
        noiseFactor = 0f,
    )
    return hazeEffect(state, style)
}

// The owner's choice (2026-12-29, "A · 40 %"): brown over the top of the photos as they scroll under the status bar, full
// down to three quarters of the top buttons and then fading out.
private const val TopFadeAlpha = 0.4f
private val TopFadeOut = 42.dp

/** The brown fade at the top of the screen, which also blurs the [state] under it. It takes no touches. */
@Composable
internal fun TopFade(state: HazeState, statusTop: Dp, modifier: Modifier = Modifier) {
    val full = statusTop + TopButtonSize * 0.75f
    val end = full + TopFadeOut
    val hold = full / end
    val brown = PhotoPackColors.Brown.copy(alpha = TopFadeAlpha)
    val style = HazeStyle(
        backgroundColor = PhotoPackColors.Cream,
        tint = HazeTint(Color.Transparent),
        blurRadius = BackgroundBlur,
        noiseFactor = 0f,
    )
    Box(
        modifier.fillMaxWidth().height(end)
            .hazeEffect(state, style) { mask = Brush.verticalGradient(hold to Color.Black, 1f to Color.Transparent) }
            .background(Brush.verticalGradient(0f to brown, hold to brown, 1f to PhotoPackColors.Brown.copy(alpha = 0f))),
    )
}

// The owner's choice (2026-12-28): the background behind an icon is 25 % see-through; the icon itself is not.
internal const val ButtonAlpha = 0.75f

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
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .then(look)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .clickable(role = Role.Button, onClick = onClick),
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
