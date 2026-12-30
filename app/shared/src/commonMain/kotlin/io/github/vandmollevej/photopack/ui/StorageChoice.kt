package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.i18n.AppLanguage
import io.github.vandmollevej.photopack.i18n.LocalLanguage
import io.github.vandmollevej.photopack.net.Storage
import io.github.vandmollevej.photopack.net.StorageNotice
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.recycle_warning
import io.github.vandmollevej.photopack.resources.storage_full
import io.github.vandmollevej.photopack.resources.storage_gigabytes
import io.github.vandmollevej.photopack.resources.storage_megabytes
import io.github.vandmollevej.photopack.resources.storage_used
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

private const val MEGABYTE = 1024L * 1024
private const val GIGABYTE = 1024L * MEGABYTE

/** Tenths of a GB, without the ".0"; [mark] is the decimal mark of the language. */
internal fun gigabytes(bytes: Long, mark: String): String {
    val tenths = (bytes * 10 + GIGABYTE / 2) / GIGABYTE
    return if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}$mark${tenths % 10}"
}

@Composable
internal fun roomSize(bytes: Long): String =
    if (bytes < GIGABYTE) {
        stringResource(Res.string.storage_megabytes, (if (bytes > 0) maxOf(1, (bytes + MEGABYTE / 2) / MEGABYTE) else 0).toString())
    } else {
        stringResource(Res.string.storage_gigabytes, gigabytes(bytes, if (LocalLanguage.current.current == AppLanguage.English) "." else ","))
    }

/** Told once when the chosen part of the room is used, and once when a photo has no room. */
@Composable
internal fun StorageWarning(storage: Storage, notice: StorageNotice, onDismiss: () -> Unit) {
    SystemBack(onBack = onDismiss)
    BoxOverlay(onDismiss, tall = false) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(Res.string.recycle_warning),
                color = PhotoPackColors.Brown,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = TextSides,
            )
            Text(
                stringResource(if (notice == StorageNotice.Full) Res.string.storage_full else Res.string.storage_used, roomSize(storage.used ?: 0), roomSize(storage.limit)),
                color = PhotoPackColors.Brown,
                modifier = TextSides,
            )
        }
    }
}
