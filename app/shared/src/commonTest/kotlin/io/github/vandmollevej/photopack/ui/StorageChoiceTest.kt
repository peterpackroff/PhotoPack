package io.github.vandmollevej.photopack.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class StorageChoiceTest {
    @Test
    fun gigabytesHaveOneDecimalAtMost() {
        val gigabyte = 1024L * 1024 * 1024
        assertEquals("0", gigabytes(0, "."))
        assertEquals("100", gigabytes(100 * gigabyte, "."))
        assertEquals("45,3", gigabytes(45 * gigabyte + gigabyte * 3 / 10, ","))
        assertEquals("46", gigabytes(46 * gigabyte - 1, "."))
    }
}
