package io.github.vandmollevej.photopack.domain

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class VectorTileTest {
    private fun field(number: Int, content: ByteArray) = byteArrayOf((number shl 3 or 2).toByte(), content.size.toByte()) + content

    @Test
    fun readsALineWithItsTags() {
        // Move to (2, 3), line to (7, 3).
        val geometry = byteArrayOf(9, 4, 6, 10, 10, 0)
        val feature = field(2, byteArrayOf(0, 0)) + byteArrayOf(24, 2) + field(4, geometry)
        val layer = field(1, "transportation".encodeToByteArray()) + field(2, feature) +
            field(3, "class".encodeToByteArray()) + field(4, field(1, "primary".encodeToByteArray()))
        val read = parseTile(field(3, layer), setOf("transportation")).single()
        val line = read.features.single()
        assertEquals(2, line.type)
        assertEquals("primary", line.tags["class"])
        assertContentEquals(intArrayOf(2, 3, 7, 3), line.parts.single())
    }
}
