package io.github.vandmollevej.photopack.domain

import io.github.vandmollevej.photopack.net.MapArea
import io.github.vandmollevej.photopack.net.MapPoint
import io.github.vandmollevej.photopack.net.PlacePosition
import kotlin.test.Test
import kotlin.test.assertEquals

class MapTest {
    private fun point(lat: Double, lon: Double, count: Int) =
        MapPoint(count, PlacePosition(lat, lon), MapArea(lat, lon, lat, lon))

    @Test
    fun pointsCloseTogetherAreOnePinAndFarApartAreTwo() {
        val points = listOf(point(55.67, 12.56, 3), point(55.68, 12.57, 2), point(-33.9, 151.2, 1))
        val pins = clusters(points, 10f).sortedByDescending { it.count }
        assertEquals(listOf(5, 1), pins.map { it.count })
        assertEquals(MapArea(55.67, 12.56, 55.68, 12.57), pins.first().area)
    }

    @Test
    fun theWorldFillsTheSquare() {
        assertEquals(0f, worldX(-180.0))
        assertEquals(WORLD_SIZE, worldX(180.0))
        assertEquals(500f, worldY(0.0), 0.01f)
    }

    @Test
    fun ringsAreRead() {
        val data = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 0, 100, -1, -100)
        assertEquals(listOf(1f, -1f), worldRings(data).single().toList())
    }
}
