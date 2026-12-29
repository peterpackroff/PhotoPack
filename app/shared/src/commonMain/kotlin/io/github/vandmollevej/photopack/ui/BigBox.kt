package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/**
 * The large box of a screen that lies over the app (the owner, 2026-12-28): the box of the menus, filling the safe area,
 * closed by the cross or by a touch outside it. The screen behind it is blurred by whoever shows it. The strip at the
 * bottom is only for buttons, at the right, so that the way on is always in the same place.
 */
@Composable
internal fun BigBox(
    title: String,
    onClose: () -> Unit,
    /** At the right of the title. */
    header: (@Composable () -> Unit)? = null,
    /** The button that goes on, at the bottom right. */
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    SystemBack(onClose)
    val close = stringResource(Res.string.menu_close)
    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(EdgePadding)
                .clip(BoxShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, BoxShape)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(EdgePadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircleButton(PeopleSymbols.Close, close, onClose)
                // A long title wraps and leaves the buttons at the right their room.
                Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.titleLarge, modifier = if (header != null) Modifier.weight(1f) else Modifier)
                header?.invoke()
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            Box(Modifier.fillMaxWidth().height(PillHeight + EdgePadding * 2).padding(EdgePadding), contentAlignment = Alignment.CenterEnd) {
                action?.invoke()
            }
        }
    }
}

/** The blue pill of a [BigBox], with an icon before its words when given one. */
@Composable
internal fun ActionPill(text: String, onClick: () -> Unit, enabled: Boolean = true, icon: (@Composable () -> Unit)? = null, saving: Boolean = false, kind: String = "save") {
    if (saving) {
        SavingPill(kind)
        return
    }
    Row(
        Modifier
            .height(PillHeight)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        icon?.invoke()
        Text(text, color = PhotoPackColors.Cream)
    }
}
