package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.MenuItem
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.menu_face_training
import io.github.vandmollevej.photopack.resources.menu_geotags
import io.github.vandmollevej.photopack.resources.menu_log_out
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.menu_shared_items
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no sizes have been given yet (see docs/DESIGN.md). These are numbers that were already in the app: 24 dp round
// the buttons (the padding of the old menu window) and 12 dp between them (as in the footer).
private val BoxPadding = 24.dp
private val ButtonGap = 12.dp
private const val ButtonsPerRow = 2

// The owner's choice (2026-12-27): twice as big as before, both the circle (64 dp) and the icon (28 dp), with small text below.
private val MenuButtonSize = 128.dp
private val MenuIconSize = 56.dp

// The owner asked for rounded corners and a blurred background. 28 dp is the corner of the dialog of Material 3.
internal val BoxShape = RoundedCornerShape(28.dp)

/** How much the screen behind an open box is blurred (see docs/DESIGN.md). */
internal val BackgroundBlur = 20.dp

/**
 * The burger menu (requirement R65): a box in the middle of the screen with the six items as round icon buttons, two in
 * each of three rows, each with its name below.
 */
@Composable
internal fun MenuOverlay(onDismiss: () -> Unit, onChoose: (MenuItem) -> Unit) {
    BoxOverlay(onDismiss) {
        MenuItem.entries.filter { it != MenuItem.Settings }.chunked(ButtonsPerRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGap)) {
                row.forEach { item ->
                    IconCell(item.icon(), stringResource(item.title()), onClick = { onChoose(item) })
                }
            }
        }
        // Settings always sits at the bottom right of the box (requirement R65).
        Row(Modifier.width(MenuButtonSize * ButtonsPerRow + ButtonGap), horizontalArrangement = Arrangement.End) {
            val settings = MenuItem.Settings
            IconCell(settings.icon(), stringResource(settings.title()), onClick = { onChoose(settings) })
        }
    }
}

/**
 * A box with rounded corners in the middle of the screen, inside the safe area. The screen behind it is blurred by whoever
 * shows the box (see [BackgroundBlur]). A touch anywhere outside the box calls [onDismiss]; the layer that catches it is
 * invisible, because no colour for a dimmed one has been given.
 */
@Composable
internal fun BoxOverlay(onDismiss: () -> Unit, scrolls: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val close = stringResource(Res.string.menu_close)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = close }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onDismiss,
                ),
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .padding(EdgePadding)
                    .clip(BoxShape)
                    .background(PhotoPackColors.Cream)
                    .border(1.dp, PhotoPackColors.Edge, BoxShape)
                    // A touch in the box, between the buttons, must not reach the layer behind it that closes the box.
                    .pointerInput(Unit) { detectTapGestures { } }
                    // Not so wide that nothing is left to close it on.
                    .widthIn(max = 420.dp)
                    // A box with a list of its own scrolls that list instead.
                    .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(BoxPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(ButtonGap),
                content = content,
            )
        }
    }
}

/** The symbol of a menu item. */
private fun MenuItem.icon(): ImageVector = when (this) {
    MenuItem.Sharing -> Symbols.Share
    MenuItem.SharedItems -> Symbols.FolderShared
    MenuItem.Geotags -> Symbols.LocationOn
    MenuItem.People -> Symbols.Person
    MenuItem.FaceTraining -> Symbols.Face
    MenuItem.LogOut -> Symbols.Logout
    MenuItem.Settings -> Symbols.Settings
}

/** The words of a menu item. They are not written on the button, only said by a screen reader. */
private fun MenuItem.title(): StringResource = when (this) {
    MenuItem.Sharing -> Res.string.menu_sharing
    MenuItem.SharedItems -> Res.string.menu_shared_items
    MenuItem.Geotags -> Res.string.menu_geotags
    MenuItem.People -> Res.string.menu_people
    MenuItem.FaceTraining -> Res.string.menu_face_training
    MenuItem.LogOut -> Res.string.menu_log_out
    MenuItem.Settings -> Res.string.menu_settings
}

/** A round icon button with its name in small brown text below it, no background. */
@Composable
internal fun IconCell(icon: ImageVector, title: String, onClick: () -> Unit) {
    Column(
        Modifier.width(MenuButtonSize).clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CircleButton(icon, title, onClick = onClick, size = MenuButtonSize, iconSize = MenuIconSize)
        Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}
