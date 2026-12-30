package io.github.vandmollevej.photopack.people

import io.github.vandmollevej.photopack.domain.Photo

/** One line of a filter on the page of a person, and the ids of the photos that have it. */
data class FilterChoice(val id: String, val name: String, val photos: Set<String>, val coverFaceId: String? = null, val path: String? = null)

/**
 * What the photos of a person can be narrowed to: who is in them too, and their places, albums and tags. Only what those
 * photos have is in it. The place without a name is the photos that have none.
 */
data class PersonFilters(
    val people: List<FilterChoice> = emptyList(),
    val places: List<FilterChoice> = emptyList(),
    val albums: List<FilterChoice> = emptyList(),
    val tags: List<FilterChoice> = emptyList(),
)

/** The lines that are chosen, by their ids. */
data class ChosenFilters(
    val people: Set<String> = emptySet(),
    val places: Set<String> = emptySet(),
    val albums: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
) {
    val any: Boolean get() = people.isNotEmpty() || places.isNotEmpty() || albums.isNotEmpty() || tags.isNotEmpty()

    /** Everybody who is chosen must be in a photo; of the places, albums and tags it is enough to have one of each. */
    fun apply(photos: List<Photo>, all: PersonFilters): List<Photo> {
        if (!any) return photos
        val everybody = all.people.filter { it.id in people }.map { it.photos }
        val oneOf = listOf(all.places to places, all.albums to albums, all.tags to tags)
            .filter { (_, chosen) -> chosen.isNotEmpty() }
            .map { (choices, chosen) -> choices.filter { it.id in chosen }.flatMap { it.photos }.toSet() }
        return photos.filter { photo -> everybody.all { photo.id in it } && oneOf.all { photo.id in it } }
    }

    /** The photos under each chosen place, or null when no place is chosen. */
    fun byPlace(photos: List<Photo>, all: PersonFilters): List<Pair<FilterChoice, List<Photo>>>? {
        if (places.isEmpty()) return null
        return all.places.filter { it.id in places }
            .map { place -> place to photos.filter { it.id in place.photos } }
            .filter { it.second.isNotEmpty() }
    }
}

/** With [id] when it was not there, else without it. */
fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id
