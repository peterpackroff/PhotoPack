package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.folderTitle
import io.github.vandmollevej.photopack.net.TeamAlbum
import io.github.vandmollevej.photopack.people.ChosenFilters
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.people.FilterChoice
import io.github.vandmollevej.photopack.people.PersonFilters
import io.github.vandmollevej.photopack.people.toggled
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.filter_together
import io.github.vandmollevej.photopack.resources.geotags_no_place
import io.github.vandmollevej.photopack.resources.search_filter
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The filter button of the page of a person, blue while its box is open or something is left out. */
@Composable
internal fun PersonFilterButton(open: Boolean, view: LibraryView, chosen: ChosenFilters, onClick: () -> Unit) {
    CircleButton(
        SearchSymbols.FilterList,
        stringResource(Res.string.search_filter),
        onClick,
        selected = open || view.filter != ItemFilter.All || chosen.any,
    )
}

/** The box of [PersonFilterButton]: that of the gallery, with who is in the photos too, the places, the albums and the tags. */
@Composable
internal fun PersonFilterBox(
    view: LibraryView,
    onView: (LibraryView) -> Unit,
    teamAlbums: List<TeamAlbum>,
    filters: PersonFilters,
    chosen: ChosenFilters,
    onChosen: (ChosenFilters) -> Unit,
    faces: FaceImageLoader<ImageBitmap>,
    onDismiss: () -> Unit,
    /** What the persons in the photos are called here. */
    persons: StringResource = Res.string.filter_together,
    /** See [SortMenu]. */
    favourites: Boolean = true,
) {
    SystemBack(onDismiss)
    SortMenu(
        view = view,
        onView = onView,
        onDismiss = onDismiss,
        teamAlbums = teamAlbums,
        favourites = favourites,
        views = { ViewIcons(view.mode) { onView(view.copy(mode = it)) } },
        // The button stands where the one that opened the box stands, so that the box hangs right under it.
        header = {
            Row(
                Modifier.fillMaxWidth().padding(start = EdgePadding, top = EdgePadding, end = EdgePadding, bottom = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                PersonFilterButton(true, view, chosen, onDismiss)
            }
        },
        persons = {
            Choices(persons, Symbols.Person, filters.people, chosen.people, faces) { onChosen(chosen.copy(people = it)) }
            Choices(SearchKind.Places.title, Symbols.LocationOn, filters.places, chosen.places) { onChosen(chosen.copy(places = it)) }
            Choices(SearchKind.Albums.title, Symbols.Folder, filters.albums, chosen.albums) { onChosen(chosen.copy(albums = it)) }
            Choices(SearchKind.Tags.title, SearchSymbols.Tag, filters.tags, chosen.tags) { onChosen(chosen.copy(tags = it)) }
        },
    )
}

/** What a choice is called: the month for a folder of a month, and "No place" for the photos without one. */
@Composable
internal fun FilterChoice.title(): String = path?.let(::folderTitle) ?: name.ifEmpty { stringResource(Res.string.geotags_no_place) }

/**
 * A line that opens to its choices, each with a tick; more than one can be chosen, and the names of the chosen ones are blue
 * (the owner, 2026-12-30). It stands open while something in it is chosen. A kind that no photo has is left out.
 */
@Composable
private fun Choices(
    title: StringResource,
    icon: ImageVector,
    choices: List<FilterChoice>,
    chosen: Set<String>,
    faces: FaceImageLoader<ImageBitmap>? = null,
    onChosen: (Set<String>) -> Unit,
) {
    if (choices.isEmpty()) return
    var open by remember { mutableStateOf(chosen.isNotEmpty()) }
    MenuRow(stringResource(title), icon = icon, more = true, open = open) { open = !open }
    if (!open) return
    choices.forEach { choice ->
        val on = choice.id in chosen
        Row(
            Modifier.rowPart().fillMaxWidth().height(PillHeight).clip(RoundedCornerShape(2.dp))
                .clickable(role = Role.Checkbox) { onChosen(chosen.toggled(choice.id)) }
                .semantics { selected = on },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterTick(on)
            if (faces != null) FaceCircle(choice.coverFaceId, faces, Modifier.size(32.dp))
            Text(
                choice.title(),
                color = if (on) PhotoPackColors.RoyalBlue else PhotoPackColors.Brown,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
