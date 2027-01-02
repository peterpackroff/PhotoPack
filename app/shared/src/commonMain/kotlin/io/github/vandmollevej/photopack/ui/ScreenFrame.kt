package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vandmollevej.photopack.resources.back
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource

/**
 * The frame of every screen that the burger menu opens: the whole screen in cream, inside the safe area (clear of the status
 * bar and the home indicator), with a back button and the title side by side at the top, and [content] below them. Nothing
 * else: no bar colour, line or shadow, until the owner decides (see docs/DESIGN.md). The screen covers the app, so a touch
 * on it never reaches what is behind it.
 */
@Composable
internal fun ScreenFrame(
    title: StringResource,
    onBack: () -> Unit,
    action: (@Composable () -> Unit)? = null,
    // A name from the photos (a place, a tag) that is shown in place of [title].
    name: String? = null,
    // The keyboard lies over the page and moves nothing of it.
    underKeyboard: Boolean = false,
    // The title stands on a line of its own under the buttons, where there are too many to share a line with it.
    titleBelow: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    SystemBack(onBack)
    Column(
        Modifier
            .swipeBack(onBack)
            .fillMaxSize()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .then(
                if (underKeyboard) {
                    Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).consumeWindowInsets(WindowInsets.ime)
                } else {
                    Modifier.safeDrawingPadding()
                },
            ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(EdgePadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onBack)
            if (titleBelow) Spacer(Modifier.weight(1f)) else PageTitle(name ?: stringResource(title), Modifier.weight(1f))
            action?.invoke()
        }
        if (titleBelow) PageTitle(name ?: stringResource(title), Modifier.fillMaxWidth().padding(horizontal = EdgePadding))
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/**
 * The title of a page. It stands on one line; a long one goes on two, and one that is longer still is written smaller, as
 * small as it takes to show all of it without breaking a word (the owner, 2026-12-29).
 */
@Composable
internal fun PageTitle(text: String, modifier: Modifier = Modifier) {
    val full = MaterialTheme.typography.titleLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        fun sized(size: Float): TextStyle =
            full.copy(fontSize = size.sp, lineHeight = full.lineHeight * (size / full.fontSize.value))
        var size = full.fontSize.value
        while (size > 1f && !fitsTwoLines(text, measurer.measure(text, sized(size), constraints = Constraints(maxWidth = width)))) size -= 1f
        Text(text, color = PhotoPackColors.Brown, style = sized(size))
    }
}

private fun fitsTwoLines(text: String, result: TextLayoutResult): Boolean {
    if (result.lineCount > 2) return false
    if (result.lineCount < 2) return true
    val end = result.getLineEnd(0)
    if (end <= 0 || end >= text.length) return true
    return text[end - 1].isWhitespace() || text[end - 1] == '-' || text[end].isWhitespace()
}
