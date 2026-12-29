package io.github.vandmollevej.photopack.ui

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

/** A pill that shows the chosen one and opens the others under it. */
@Composable
internal fun <T> Dropdown(chosen: T, options: List<T>, label: (T) -> String, onChoose: (T) -> Unit, lead: (@Composable (T) -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().height(PillHeight).clip(CircleShape).border(1.dp, PhotoPackColors.Edge, CircleShape)
                .clickable(role = Role.DropdownList) { open = !open }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lead?.invoke(chosen)
            Text(label(chosen), color = PhotoPackColors.Brown)
            Spacer(Modifier.weight(1f))
            Text("▾", color = PhotoPackColors.Brown)
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().clip(ListShape).background(PhotoPackColors.Cream)
                    .border(1.dp, PhotoPackColors.Edge, ListShape).padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().height(PillHeight).clickable(role = Role.Button) {
                            open = false
                            onChoose(option)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        lead?.invoke(option)
                        Text(label(option), color = PhotoPackColors.Brown)
                    }
                }
            }
        }
    }
}

/** The language of the app, each with its flag before its name. */
@Composable
internal fun LanguagePicker() {
    val language = LocalLanguage.current
    Dropdown(language.current, AppLanguage.entries, { it.label }, language.choose) { Flag(it) }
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
