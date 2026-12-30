package io.github.vandmollevej.photopack.people

import io.github.vandmollevej.photopack.domain.Photo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersonFiltersTest {
    private val photos = listOf("a", "b", "c", "d").map { Photo(it, 0) }
    private val all = PersonFilters(
        people = listOf(FilterChoice("anna", "Anna", setOf("a", "b")), FilterChoice("mads", "Mads", setOf("b", "c"))),
        places = listOf(FilterChoice("DK/Aabenraa", "Aabenraa", setOf("a")), FilterChoice("DK/Kolding", "Kolding", setOf("b", "c")), FilterChoice("", "", setOf("d"))),
        tags = listOf(FilterChoice("ferie", "Ferie", setOf("a", "c"))),
    )

    private fun ids(chosen: ChosenFilters) = chosen.apply(photos, all).map { it.id }

    @Test
    fun nothingChosenShowsEverything() {
        assertEquals(listOf("a", "b", "c", "d"), ids(ChosenFilters()))
        assertNull(ChosenFilters().byPlace(photos, all))
    }

    @Test
    fun everybodyChosenIsInThePhoto() {
        assertEquals(listOf("a", "b"), ids(ChosenFilters(people = setOf("anna"))))
        assertEquals(listOf("b"), ids(ChosenFilters(people = setOf("anna", "mads"))))
    }

    @Test
    fun anyOfThePlacesIsEnoughAndTheKindsNarrowEachOther() {
        val places = ChosenFilters(places = setOf("DK/Aabenraa", "DK/Kolding"))
        assertEquals(listOf("a", "b", "c"), ids(places))
        assertEquals(listOf("a", "c"), ids(places.copy(tags = setOf("ferie"))))
        assertEquals(listOf("d"), ids(ChosenFilters(places = setOf(""))))
    }

    @Test
    fun thePhotosStandUnderTheirPlaces() {
        val chosen = ChosenFilters(places = setOf("DK/Kolding", "DK/Aabenraa"), tags = setOf("ferie"))
        val under = chosen.byPlace(chosen.apply(photos, all), all).orEmpty().map { (place, list) -> place.name to list.map { it.id } }
        assertEquals(listOf("Aabenraa" to listOf("a"), "Kolding" to listOf("c")), under)
    }

    @Test
    fun aTapTurnsAChoiceOnAndOff() {
        assertEquals(setOf("x"), emptySet<String>().toggled("x"))
        assertEquals(emptySet(), setOf("x").toggled("x"))
    }
}
