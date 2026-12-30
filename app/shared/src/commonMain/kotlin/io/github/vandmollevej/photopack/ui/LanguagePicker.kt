package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.Icon
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.i18n.AppLanguage
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.theme.PhotoPackColors

private val ListShape = RoundedCornerShape(24.dp)

/**
 * A pill that shows the chosen one and opens the others under it. The list is narrower than the pill: its sides stand
 * where the straight line of the pill begins, and the chosen one has a blue line round it.
 */
@Composable
internal fun <T> Dropdown(chosen: T, options: List<T>, label: (T) -> String, onChoose: (T) -> Unit, modifier: Modifier = Modifier.fillMaxWidth(), lead: (@Composable (T) -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Room.List)) {
        Row(
            Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape).border(1.dp, PhotoPackColors.Edge, CircleShape)
                .clickable(role = Role.DropdownList) { open = !open }.padding(horizontal = TextInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lead?.invoke(chosen)
            Text(label(chosen), color = PhotoPackColors.Brown, modifier = Modifier.weight(1f))
            DropArrow(open)
        }
        if (open) {
            DropList(options, chosen, label, {
                open = false
                onChoose(it)
            }, lead)
        }
    }
}

/**
 * The open list of a dropdown: narrower than its field, with its sides where the straight line of the field begins, and
 * a blue line round the chosen one.
 */
@Composable
internal fun <T> DropList(options: List<T>, chosen: T, label: (T) -> String, onChoose: (T) -> Unit, lead: (@Composable (T) -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = TextInset).clip(ListShape).background(PhotoPackColors.Cream)
            .border(1.dp, PhotoPackColors.Edge, ListShape).padding(8.dp),
    ) {
        options.forEach { option ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = PillHeight).clip(CircleShape)
                    .then(if (option == chosen) Modifier.border(1.dp, PhotoPackColors.RoyalBlue, CircleShape) else Modifier)
                    .selectable(selected = option == chosen, role = Role.Button) { onChoose(option) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                lead?.invoke(option)
                Text(label(option), color = PhotoPackColors.Brown)
            }
        }
    }
}

/** The arrow of every dropdown: thin, down when closed and up when open (the owner, 2026-12-29). */
@Composable
internal fun DropArrow(open: Boolean) {
    val brown = PhotoPackColors.Brown
    Canvas(Modifier.size(width = 14.dp, height = 8.dp)) {
        val from = if (open) size.height else 0f
        val to = if (open) 0f else size.height
        val line = 1.dp.toPx()
        drawLine(brown, Offset(0f, from), Offset(size.width / 2, to), line, StrokeCap.Round)
        drawLine(brown, Offset(size.width / 2, to), Offset(size.width, from), line, StrokeCap.Round)
    }
}

/** The arrow of a row that opens a page of its own: [DropArrow] turned to the right, as thin as it. */
@Composable
internal fun PageArrow() {
    val brown = PhotoPackColors.Brown
    Canvas(Modifier.size(width = 8.dp, height = 14.dp)) {
        val line = 1.dp.toPx()
        drawLine(brown, Offset(0f, 0f), Offset(size.width, size.height / 2), line, StrokeCap.Round)
        drawLine(brown, Offset(size.width, size.height / 2), Offset(0f, size.height), line, StrokeCap.Round)
    }
}

/** The language of the app, each with its flag before its name. */
@Composable
internal fun LanguagePicker() {
    val language = LocalLanguage.current
    Dropdown(language.current, AppLanguage.entries, { it.label }, language.choose, lead = { Flag(it) })
}

/** The flags have their own colours, not the ones of the app. */
@Composable
private fun Flag(language: AppLanguage) {
    Canvas(Modifier.size(24.dp, 16.dp).clipToBounds()) {
        // Drawn on a grid of 24 by 16.
        val u = size.width / 24f
        fun box(x: Float, y: Float, w: Float, h: Float, color: Long) = drawRect(Color(color), Offset(x * u, y * u), Size(w * u, h * u))
        when (language) {
            AppLanguage.Danish -> {
                box(0f, 0f, 24f, 16f, 0xFFC8102E)
                box(7f, 0f, 3f, 16f, 0xFFFFFFFF)
                box(0f, 6.5f, 24f, 3f, 0xFFFFFFFF)
            }
            AppLanguage.English -> {
                box(0f, 0f, 24f, 16f, 0xFF012169)
                diagonals(u, 3f, Color(0xFFFFFFFF))
                diagonals(u, 1f, Color(0xFFC8102E))
                box(9.5f, 0f, 5f, 16f, 0xFFFFFFFF)
                box(0f, 5.5f, 24f, 5f, 0xFFFFFFFF)
                box(10.5f, 0f, 3f, 16f, 0xFFC8102E)
                box(0f, 6.5f, 24f, 3f, 0xFFC8102E)
            }
            AppLanguage.French -> {
                box(0f, 0f, 8f, 16f, 0xFF0055A4)
                box(8f, 0f, 8f, 16f, 0xFFFFFFFF)
                box(16f, 0f, 8f, 16f, 0xFFEF4135)
            }
            AppLanguage.Spanish -> {
                box(0f, 0f, 24f, 16f, 0xFFAA151B)
                box(0f, 4f, 24f, 8f, 0xFFF1BF00)
            }
            AppLanguage.German -> {
                box(0f, 0f, 24f, 5.3f, 0xFF000000)
                box(0f, 5.3f, 24f, 5.4f, 0xFFDD0000)
                box(0f, 10.7f, 24f, 5.3f, 0xFFFFCE00)
            }
        }
    }
}

private fun DrawScope.diagonals(u: Float, width: Float, color: Color) {
    drawLine(color, Offset(0f, 0f), Offset(24f * u, 16f * u), width * u)
    drawLine(color, Offset(24f * u, 0f), Offset(0f, 16f * u), width * u)
}
