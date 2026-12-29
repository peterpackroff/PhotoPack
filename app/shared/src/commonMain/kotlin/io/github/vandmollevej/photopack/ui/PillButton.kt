package io.github.vandmollevej.photopack.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import io.github.vandmollevej.photopack.resources.saving
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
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

/** Tags and names, so that they are never taken for a button or a field. */
internal val NameHeight = 40.dp

/** The same pill as the footer buttons: blue with cream text. The caller sets its width. */
@Composable
internal fun PillButton(label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, saving: Boolean = false) {
    if (saving) {
        SavingPill(modifier)
        return
    }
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

/**
 * A Save button while the save is on its way: a blue frame with "Saving..." in brown, filled with blue from the left, the text
 * cream where the blue has come. The server does not say how far it is, so the fill stops at [SavingStop] and waits there
 * (the owner, 2026-12-29). It cannot be pressed.
 */
@Composable
internal fun SavingPill(modifier: Modifier = Modifier) {
    val fill = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fill.animateTo(SavingStop, tween(SavingMillis)) }
    FillPill(Res.string.saving, PhotoPackColors.Brown, fill.value, modifier.height(PillHeight))
}

private const val SavingStop = 0.9f
private const val SavingMillis = 1700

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

/**
 * The app, with the load bar in the middle of the screen while something is fetched, just under the middle so that the
 * text written there stays free. The screen under it does not move.
 */
@Composable
internal fun LoadFrame(content: @Composable () -> Unit) {
    val loads = remember { mutableStateMapOf<Any, Float?>() }
    CompositionLocalProvider(LocalLoads provides loads) {
        Box(Modifier.fillMaxSize().background(PhotoPackColors.Cream)) {
            content()
            if (loads.isNotEmpty()) {
                LoadBar(
                    loads.values.firstNotNullOfOrNull { it },
                    Modifier
                        .align(Alignment.Center)
                        // Under the middle of the screen, where "Loading photos…" is written.
                        .offset(y = CircleSize)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(horizontal = BottomPadding + CircleSize + EdgePadding),
                )
            }
        }
    }
}

/**
 * A thin round bar in a blue frame with "Loading content" across it. It fills with blue from the left as far as [fraction],
 * once, and never runs on its own: with no fraction it stays empty until what is fetched is here. The text is blue on cream
 * and cream on blue.
 */
@Composable
private fun LoadBar(fraction: Float?, modifier: Modifier) {
    FillPill(Res.string.loading_content, PhotoPackColors.RoyalBlue, fraction ?: 0f, modifier.fillMaxWidth().height(LoadBarHeight))
}

/** A pill in a blue frame, filled with blue as far as [fraction]; [text] is in [ink] on cream and cream on the blue. */
@Composable
private fun FillPill(text: StringResource, ink: Color, fraction: Float, modifier: Modifier) {
    Box(
        modifier.clip(CircleShape).background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.RoyalBlue, CircleShape),
    ) {
        // This text gives the pill its width where the caller gives none.
        Text(stringResource(text), color = ink, modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp))
        Box(
            Modifier.matchParentSize()
                .drawWithContent { clipRect(right = size.width * fraction) { this@drawWithContent.drawContent() } }
                .background(PhotoPackColors.RoyalBlue),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(text), color = PhotoPackColors.Cream)
        }
    }
}

/** A picture that is fetched: [loading] until the answer is here, and then [image], or null when there is none. */
internal class Picture(val image: ImageBitmap?, val loading: Boolean)

@Composable
internal fun rememberPicture(vararg keys: Any?, load: suspend () -> ImageBitmap?): State<Picture> =
    produceState(Picture(null, true), *keys) { value = Picture(load(), false) }

/**
 * The gradient that runs over the place of a picture while it is fetched: See You Cal's skeleton, in the app's two
 * colours. All of them on the screen go in step, as the clock of the frames sets where they are. Nothing is drawn until
 * the second frame, so a picture that is already on the phone does not blink.
 */
@Composable
internal fun Modifier.loadingGradient(loading: Boolean): Modifier {
    if (!loading) return this
    var time by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        withFrameMillis { }
        while (true) withFrameMillis { time = it }
    }
    return drawBehind {
        val now = time ?: return@drawBehind
        val start = -2 * size.width * (1f - (now % GradientMillis) / GradientMillis.toFloat())
        drawRect(
            Brush.horizontalGradient(
                0f to PhotoPackColors.Edge,
                0.38f to PhotoPackColors.Edge,
                0.5f to PhotoPackColors.Cream,
                0.62f to PhotoPackColors.Edge,
                1f to PhotoPackColors.Edge,
                startX = start,
                endX = start + 3 * size.width,
            ),
        )
    }
}

private const val GradientMillis = 1400L

// The owner's choice (2026-12-28), from a sketch.
private val LoadBarHeight = 26.dp
