package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.Color
import io.github.vandmollevej.photopack.resources.saving
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.LaunchedEffect
import kotlin.time.TimeSource
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.vandmollevej.photopack.resources.Res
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
import kotlinx.coroutines.delay
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import androidx.compose.foundation.layout.Box
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// UNSPECIFIED: no look has been given for buttons yet (see docs/DESIGN.md). This is the pill of the footer buttons.
internal val PillHeight = 44.dp

/** Text and squares outside a pill start where the straight line of a pill begins, at both sides (the owner, 2026-12-29). */
internal val TextInset = 22.dp
internal val TextSides = Modifier.padding(horizontal = TextInset)

/** Tags and names, so that they are never taken for a button or a field. */
internal val NameHeight = 40.dp

/** The same pill as the footer buttons: blue with cream text. The caller sets its width. */
@Composable
internal fun PillButton(label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, saving: Boolean = false, kind: String = "save") {
    if (saving) {
        SavingPill(kind, modifier)
        return
    }
    val opening = triggering(onClick) { place, close -> PillButton(label, close, place) }
    Box(
        modifier
            .then(opening.place)
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(enabled = enabled, role = Role.Button, onClick = opening.click)
            .padding(horizontal = TextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = PhotoPackColors.Cream)
    }
}

/**
 * A Save button while the save is on its way: a blue frame with "Saving..." in brown, filled with blue from the left, the text
 * cream where the blue has come. The server does not say how far it is, so the fill follows how long this [kind] of save
 * has taken before (see [SaveTimes]; the owner, 2026-12-29). It cannot be pressed.
 */
@Composable
internal fun SavingPill(kind: String, modifier: Modifier = Modifier) {
    val expected = remember(kind) { SaveTimes.expected(kind) }
    val started = remember(kind) { TimeSource.Monotonic.markNow() }
    var fill by remember(kind) { mutableStateOf(0f) }
    LaunchedEffect(kind) {
        while (true) {
            withFrameMillis { }
            fill = SaveTimes.fill(started.elapsedNow().inWholeMilliseconds, expected)
        }
    }
    // The pill is shown exactly as long as the save takes.
    DisposableEffect(kind) { onDispose { SaveTimes.record(kind, started.elapsedNow().inWholeMilliseconds) } }
    FillPill(Res.string.saving, PhotoPackColors.Brown, fill, modifier.height(PillHeight))
}

/** The bar of a download: the same pill as [SavingPill], filled as far as [fraction] of the work is done. */
@Composable
internal fun ProgressPill(label: StringResource, fraction: Float, modifier: Modifier = Modifier) {
    val fill by animateFloatAsState(fraction.coerceIn(0f, 1f))
    FillPill(label, PhotoPackColors.Brown, fill, modifier.height(PillHeight))
}

/** A pill in a blue frame, filled with blue as far as [fraction]; [text] is in [ink] on cream and cream on the blue. */
@Composable
private fun FillPill(text: StringResource, ink: Color, fraction: Float, modifier: Modifier) {
    Box(
        modifier.clip(CircleShape).background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.RoyalBlue, CircleShape),
    ) {
        // This text gives the pill its width where the caller gives none.
        Text(stringResource(text), color = ink, modifier = Modifier.align(Alignment.Center).padding(horizontal = TextInset))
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

/** The blue pill with only an icon, for Delete and Share. [label] is only what a screen reader says. */
@Composable
internal fun IconPill(icon: ImageVector, label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val said = stringResource(label)
    val opening = triggering(onClick) { place, close -> IconPill(icon, label, close, place) }
    Box(
        modifier
            .then(opening.place)
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(role = Role.Button, onClick = opening.click)
            .semantics { contentDescription = said }
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(TopIconSize))
    }
}

/** A brown row across the page that does something at once: its icon at the left, then its words, where the words of a dropdown stand. */
@Composable
internal fun IconRowButton(icon: ImageVector, label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.Brown)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = TextInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(TopIconSize))
        Text(stringResource(label), color = PhotoPackColors.Cream)
    }
}

/**
 * The empty fields that stand where the content comes, with the gradient over them, while a list is fetched (the owner's
 * choice, 2026-12-29: no load bar). [round] is a face, [name] adds the line of a name under the field.
 */
@Composable
internal fun SkeletonGrid(
    columns: Int,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    name: Boolean = false,
    gap: Dp = 4.dp,
    padding: PaddingValues = PaddingValues(0.dp),
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize(),
        contentPadding = padding,
        userScrollEnabled = false,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        // More than the screen holds; only those on it are drawn.
        items(SkeletonCount) { SkeletonCell(round, name) }
    }
}

/** One empty field of a [SkeletonGrid]. */
@Composable
internal fun SkeletonCell(round: Boolean = false, name: Boolean = false, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(if (round) CircleShape else RectangleShape).loadingGradient(true))
        if (name) Box(Modifier.fillMaxWidth(0.7f).height(SkeletonLine).clip(CircleShape).loadingGradient(true))
    }
}

/** The empty lines of a list that is fetched. */
@Composable
internal fun SkeletonLines(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(EdgePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(8) { Box(Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape).loadingGradient(true)) }
    }
}

private const val SkeletonCount = 60
private val SkeletonLine = 12.dp

/** A picture that is fetched: [loading] until the answer is here, and then [image], or null when there is none. */
internal class Picture(val image: ImageBitmap?, val loading: Boolean)

@Composable
internal fun rememberPicture(vararg keys: Any?, load: suspend () -> ImageBitmap?): State<Picture> =
    produceState(Picture(null, true), *keys) { value = Picture(load(), false) }

/**
 * [rememberPicture] for the thumbnail of a cell. A request can fail while the server is busy, so it is asked again for as
 * long as the cell is on the screen: a cell that asked only once stayed blank. The gradient runs until there is an answer;
 * only a photo that has no thumbnail ([none]) is left empty. That is remembered by the loader, and asking again costs nothing.
 */
@Composable
internal fun rememberThumbnail(
    vararg keys: Any?,
    ready: () -> ImageBitmap? = { null },
    none: suspend () -> Boolean,
    load: suspend () -> ImageBitmap?,
): State<Picture> {
    // A picture that is in memory is there from the first frame, so that a list that is scrolled does not flicker.
    val picture = remember(*keys) { mutableStateOf(ready()?.let { Picture(it, false) } ?: Picture(null, true)) }
    LaunchedEffect(*keys) {
        if (picture.value.image != null) return@LaunchedEffect
        var wait = 2_000L
        while (true) {
            val image = load()
            picture.value = Picture(image, image == null && !none())
            if (image != null) break
            delay(wait)
            wait = minOf(wait * 2, 10_000L)
        }
    }
    return picture
}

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

/** A blue pill with its icon before its words: half as wide as where it stands, and wider when the words need it. */
@Composable
internal fun IconWordPill(icon: ImageVector, label: StringResource, onClick: () -> Unit, modifier: Modifier = Modifier, wide: Boolean = false) {
    Row(
        modifier
            .layout { measurable, constraints ->
                val placed = measurable.measure(constraints.copy(minWidth = if (wide) constraints.maxWidth else constraints.maxWidth / 2))
                layout(placed.width, placed.height) { placed.place(0, 0) }
            }
            .height(PillHeight)
            .clip(CircleShape)
            .background(PhotoPackColors.RoyalBlue)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(24.dp))
        Text(stringResource(label), color = PhotoPackColors.Cream, maxLines = 1)
    }
}
