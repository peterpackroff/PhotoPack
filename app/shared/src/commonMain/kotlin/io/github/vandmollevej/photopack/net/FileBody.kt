package io.github.vandmollevej.photopack.net

import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readAtMostTo

private const val PIECE = 64 * 1024

/** A file as the body of a request. */
internal class FileBody(private val path: String, override val contentLength: Long) : OutgoingContent.WriteChannelContent() {
    override val contentType: ContentType get() = ContentType.Application.OctetStream

    override suspend fun writeTo(channel: ByteWriteChannel) {
        SystemFileSystem.source(Path(path)).buffered().use { source ->
            val piece = ByteArray(PIECE)
            while (true) {
                val read = source.readAtMostTo(piece)
                if (read < 0) break
                channel.writeFully(piece, 0, read)
            }
        }
    }
}
