package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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

// The owner's choice (2026-12-27): every round button is as big as the camera button (64 dp, with a 28 dp icon).
internal val CircleSize = 64.dp
internal val EdgePadding = 16.dp
internal val IconSize = 28.dp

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
    size: Dp = CircleSize,
    iconSize: Dp = IconSize,
) {
    val look = if (selected) {
        Modifier.background(PhotoPackColors.RoyalBlue.copy(alpha = ButtonAlpha))
    } else {
        Modifier.background(PhotoPackColors.Cream.copy(alpha = ButtonAlpha)).border(1.dp, PhotoPackColors.Edge, CircleShape)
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) PhotoPackColors.Cream else PhotoPackColors.Brown,
            modifier = Modifier.size(iconSize),
        )
    }
}
