package io.github.vandmollevej.photopack.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.vandmollevej.photopack.resources.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi

/**
 * Every Material Symbol (outlined), for the places that people make: one line each in files/symbols.txt with the name,
 * Google's subject of it and the path, the most used first. Made by Google, Apache License 2.0 (see docs/DESIGN.md).
 */
internal class IconSet(private val entries: Map<String, Pair<String, String>>) {
    val names: List<String> = entries.keys.toList()
    val subjects: List<String> = entries.values.map { it.first }.filter { it.isNotEmpty() }.distinct().sorted()
    private val drawn = mutableMapOf<String, ImageVector>()

    fun subject(name: String): String = entries[name]?.first.orEmpty()

    fun icon(name: String): ImageVector? =
        drawn[name] ?: entries[name]?.let { materialSymbol(name, it.second).also { icon -> drawn[name] = icon } }
}

private var loaded: IconSet? = null

/** The icons, or null while they are read. */
@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun rememberIconSet(): IconSet? {
    val set by produceState(loaded) {
        if (value == null) {
            val entries = LinkedHashMap<String, Pair<String, String>>()
            Res.readBytes("files/symbols.txt").decodeToString().lineSequence().forEach { line ->
                val parts = line.split('\t')
                if (parts.size == 3) entries[parts[0]] = parts[1] to parts[2]
            }
            loaded = IconSet(entries)
            value = loaded
        }
    }
    return set
}
