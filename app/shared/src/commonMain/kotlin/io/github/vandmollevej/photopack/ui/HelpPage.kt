package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.menu_help
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A subject of Help: its name, and the pairs of a heading and what stands under it. */
private class HelpTopic(val title: String, val parts: List<Pair<String, String>>)

private fun JsonElement.words() = jsonPrimitive.content

private fun helpTopics(text: String, code: String): List<HelpTopic> {
    val languages = Json.parseToJsonElement(text).jsonObject
    return (languages[code] ?: languages.getValue("en")).jsonArray.map { topic ->
        val fields = topic.jsonObject
        HelpTopic(
            fields.getValue("title").words(),
            fields.getValue("parts").jsonArray.map { it.jsonArray[0].words() to it.jsonArray[1].words() },
        )
    }
}

/**
 * Help for the whole app, one dropdown for each subject (the owner, 2027-01-02). The texts are in `files/help.json`,
 * of which the web page has a copy.
 */
@Composable
internal fun HelpPage(onBack: () -> Unit) {
    val code = LocalLanguage.current.current.code
    var topics by remember { mutableStateOf(emptyList<HelpTopic>()) }
    LaunchedEffect(code) { topics = helpTopics(Res.readBytes("files/help.json").decodeToString(), code) }
    ScreenFrame(Res.string.menu_help, onBack) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(EdgePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            topics.forEach { topic ->
                FoldRow(topic.title) {
                    topic.parts.forEach { (heading, words) ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = FrameTickInset)) {
                            Text(heading, color = PhotoPackColors.Brown, fontWeight = FontWeight.SemiBold)
                            Text(words, color = PhotoPackColors.Brown)
                        }
                    }
                }
            }
        }
    }
}
