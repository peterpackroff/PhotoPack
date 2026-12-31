package io.github.vandmollevej.photopack.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FacePileTest {
    @Test
    fun noFaceStandsAloneInTheAir() {
        for (rows in 1..PileRows) {
            val height = IntArray(PileColumns)
            for (place in pile(rows)) {
                assertEquals(height[place.column], place.row, "a face lies on the one below it")
                height[place.column]++
                for (column in 1 until PileColumns) {
                    assertTrue(height[column - 1] - height[column] in 0..1, "the pile slopes from the side, one step at a time")
                }
            }
            assertTrue(height.all { it == rows })
        }
    }
}
