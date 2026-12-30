package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class RoomTest {
    @Test
    fun wordsStandCloseToTheirOwnFieldAndFarFromWhatIsBefore() {
        assertEquals(8.dp, roomBetween(Kind.Label, Kind.Box))
        listOf(Kind.Box, Kind.Line, Kind.Heading, Kind.Group).forEach { assertEquals(24.dp, roomBetween(it, Kind.Label)) }
    }

    @Test
    fun wordsWithTheirFieldHaveTheSameRoomOverAndUnder() {
        assertEquals(24.dp, roomBetween(Kind.Box, Kind.Group))
        assertEquals(24.dp, roomBetween(Kind.Group, Kind.Group))
        assertEquals(24.dp, roomBetween(Kind.Group, Kind.Box))
        assertEquals(12.dp, roomBetween(Kind.Box, Kind.Box))
    }

    @Test
    fun theRoomInALineOfAListIsTakenOff() {
        assertEquals(12.dp, roomBetween(Kind.Row, Kind.Group))
        assertEquals(0.dp, roomBetween(Kind.Row, Kind.Row))
        assertEquals(0.dp, roomBetween(Kind.Label, Kind.Row))
    }

    @Test
    fun aPageOfSettingsHasEvenRoom() {
        assertEquals(28.dp, roomBetween(Kind.Box, Kind.Title, even = true))
        assertEquals(16.dp, roomBetween(Kind.Title, Kind.Group, even = true))
        assertEquals(16.dp, roomBetween(Kind.Group, Kind.Group, even = true))
        assertEquals(16.dp, roomBetween(Kind.Block, Kind.Box, even = true))
        assertEquals(8.dp, roomBetween(Kind.Label, Kind.Box, even = true))
        assertEquals(0.dp, roomBetween(Kind.Row, Kind.Row, even = true))
        assertEquals(8.dp, roomBetween(Kind.Row, Kind.Group, even = true))
    }
}
