package io.github.vandmollevej.photopack.sync

import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readAtMostTo

/** The SHA-256 of a file, in hex, or null when it cannot be read. */
internal suspend fun hashOf(path: String): String? = withContext(Dispatchers.Default) {
    runCatching {
    val sha = Sha256()
    val piece = ByteArray(64 * 1024)
    SystemFileSystem.source(Path(path)).buffered().use { source ->
        while (true) {
            val read = source.readAtMostTo(piece)
            if (read < 0) break
            sha.update(piece, read)
        }
    }
    sha.hex()
    }.getOrNull()
}

/** A time as the server reads it: 2026-12-27T14:05:09Z. */
internal fun rfc3339(millis: Long): String {
    val seconds = millis.floorDiv(1000)
    val days = seconds.floorDiv(86_400)
    val ofDay = seconds - days * 86_400
    // Howard Hinnant's civil_from_days.
    val z = days + 719_468
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val dayOfEra = z - era * 146_097
    val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36524 - dayOfEra / 146_096) / 365
    val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
    val mp = (5 * dayOfYear + 2) / 153
    val day = dayOfYear - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yearOfEra + era * 400 + (if (month <= 2) 1 else 0)
    fun two(n: Long) = n.toString().padStart(2, '0')
    return "${year.toString().padStart(4, '0')}-${two(month)}-${two(day)}T${two(ofDay / 3600)}:${two(ofDay / 60 % 60)}:${two(ofDay % 60)}Z"
}

fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
