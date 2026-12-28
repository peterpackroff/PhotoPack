package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.loading_content
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import androidx.compose.foundation.layout.Box
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for buttons yet (see docs/DESIGN.md). This is the pill of the footer buttons.
internal val PillHeight = 44.dp

/** The same pill as the footer buttons: blue with cream text. The caller sets its width. */
@Composable
internal fun PillButton(label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = PhotoPackColors.Cream)
    }
}

/** The blue pill with only an icon, for Delete and Share. [label] is only what a screen reader says. */
@Composable
internal fun IconPill(icon: ImageVector, label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val said = stringResource(label)
    Box(
        modifier
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = said }
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(TopIconSize))
    }
}

/** What is being fetched right now: one entry per part of the app that waits, with how far it is when that is known. */
private val LocalLoads = staticCompositionLocalOf<MutableMap<Any, Float?>> { mutableMapOf() }

/** Shows the load bar for as long as this is on the screen. [fraction] is how far it has come, or null when not known. */
@Composable
internal fun ShowLoading(fraction: Float? = null) {
    val loads = LocalLoads.current
    val key = remember { Any() }
    SideEffect { loads[key] = fraction }
    DisposableEffect(key) { onDispose { loads.remove(key) } }
}

/** The app, with the load bar below it while something is fetched: the screen moves up to make room for it. */
@Composable
internal fun LoadFrame(content: @Composable () -> Unit) {
    val loads = remember { mutableStateMapOf<Any, Float?>() }
    val loading = loads.isNotEmpty()
    CompositionLocalProvider(LocalLoads provides loads) {
        Column(Modifier.fillMaxSize().background(PhotoPackColors.Cream)) {
            // The bar stands in the safe area at the bottom, so the app above it must not leave room for that once more.
            val below = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
            // The very bottom: over the home indicator of an iPhone, but above the navigation buttons of an Android phone.
            val buttons = WindowInsets.tappableElement.only(WindowInsetsSides.Bottom)
            Box(Modifier.weight(1f).fillMaxWidth().then(if (loading) Modifier.consumeWindowInsets(below) else Modifier)) {
                content()
            }
            if (loading) {
                LoadBar(
                    loads.values.firstNotNullOfOrNull { it },
                    Modifier
                        .windowInsetsPadding(buttons)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * A round bar in a blue frame with "Loading content" across it. It fills with blue from the left as far as [fraction]; with
 * no fraction a blue piece runs across it again and again. The text is blue on cream and cream on blue.
 */
@Composable
private fun LoadBar(fraction: Float?, modifier: Modifier) {
    val run by rememberInfiniteTransition().animateFloat(
        initialValue = -LoadPiece,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)),
    )
    Box(modifier.fillMaxWidth().height(PillHeight).clip(CircleShape).border(1.dp, PhotoPackColors.RoyalBlue, CircleShape)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.loading_content), color = PhotoPackColors.RoyalBlue)
        }
        Box(
            Modifier.fillMaxSize()
                .drawWithContent {
                    val from = if (fraction == null) run else 0f
                    val to = if (fraction == null) run + LoadPiece else fraction
                    clipRect(left = size.width * from, right = size.width * to) { this@drawWithContent.drawContent() }
                }
                .background(PhotoPackColors.RoyalBlue),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(Res.string.loading_content), color = PhotoPackColors.Cream)
        }
    }
}

private const val LoadPiece = 0.4f
