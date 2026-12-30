package io.github.vandmollevej.photopack.net

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhotoPlaceTest {
    private val town = PlacePosition(54.9205, 9.5935)

    @Test
    fun theBoxHoldsTheCircleAndTheDistanceIsInMetres() {
        val area = areaAround(town, 100.0)
        assertEquals(100.0, metresBetween(town, PlacePosition(area.north, town.longitude)), 0.5)
        assertEquals(100.0, metresBetween(town, PlacePosition(town.latitude, area.east)), 0.5)
        // The corner of the box is outside the circle.
        assertTrue(metresBetween(town, PlacePosition(area.north, area.east)) > 140)
    }

    @Test
    fun anAddressIsSaidAsMuchAsIsWanted() {
        val address = parseAddress(
            Json.parseToJsonElement(
                """{"address":"Torvet 1, 6300 Gråsten","country":"DK","latitude":54.92,"longitude":9.59,"place":"Gråsten","street":"Torvet","country_name":"Denmark"}""",
            ),
        )!!
        assertEquals("Torvet, Gråsten", address.streetAndTown)
        assertEquals("Torvet 1, 6300 Gråsten, Denmark", address.full)
        assertEquals("Gråsten", address.kept)
    }

    @Test
    fun anAddressFromAnOlderServerIsShownAsItIs() {
        val address = Address("Torvet 1, 6300 Gråsten", "DK", town)
        assertEquals(address.text, address.streetAndTown)
        assertEquals(address.text, address.full)
        assertEquals(address.text, address.kept)
    }
}
