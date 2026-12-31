package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.domain.Selection
import io.github.vandmollevej.photopack.net.favoriteFilters
import io.github.vandmollevej.photopack.people.ChosenFilters
import io.github.vandmollevej.photopack.people.FaceImageLoader
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.people.PersonFilters
import io.github.vandmollevej.photopack.resources.*
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import org.jetbrains.compose.resources.stringResource

/**
 * The page of the favorites, opened from the menu (the owner, 2026-12-31): their grid, with the filter of the page of a
 * person at the top right, so that they can be narrowed by persons, places, albums and tags and the rest.
 */
@Composable
internal fun FavouritesPage(
    services: AppServices,
    faces: FaceImageLoader<ImageBitmap>,
    /** The user's favorites. */
    photos: List<Photo>,
    /** More may come from the server. */
    loading: Boolean,
    /** Opens a photo large, among those that the page shows, in the order it shows them. */
    onOpen: (Photo, List<Photo>) -> Unit,
    onBack: () -> Unit,
) {
    val buttonsBelow = LocalPageButtons.current
    val selection = buttonsBelow?.selection ?: Selection()
    val mark: (Selection) -> Unit = { buttonsBelow?.mark?.invoke(it, photos) }
    // Nothing stays marked when the page is left.
    val unmark by rememberUpdatedState({ mark(Selection()) })
    DisposableEffect(Unit) { onDispose { unmark() } }

    var view by remember { mutableStateOf(LibraryView()) }
    var chosen by remember { mutableStateOf(ChosenFilters()) }
    var filterOpen by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(PersonFilters()) }
    val ids = remember(photos) { photos.map { it.id }.toSet() }
    LaunchedEffect(ids, buttonsBelow?.revision) {
        // An older server has none, and the box is then without these lines.
        (services.api.favoriteFilters() as? PeopleResult.Ok)?.let { filters = it.value }
    }
    val shown = remember(photos, view, filters, chosen) { chosen.apply(view.apply(photos), filters) }
    val places = remember(shown, filters, chosen) { chosen.byPlace(shown, filters) }?.map { (place, list) -> place.title() to list }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().veiled(filterOpen)) {
            ScreenFrame(
                title = Res.string.items_favourites,
                onBack = { if (selection.isSelecting) unmark() else onBack() },
                action = {
                    if (selection.isSelecting) buttonsBelow?.plus?.invoke()
                    PersonFilterButton(filterOpen, view, chosen) { filterOpen = true }
                },
            ) {
                if (shown.isEmpty()) {
                    if (loading) {
                        SkeletonGrid(3)
                    } else {
                        Text(stringResource(Res.string.search_nothing), color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset))
                    }
                } else {
                    PhotoOverview(
                        photos = shown,
                        mode = view.mode,
                        oldestFirst = view.oldestFirst,
                        order = listOf(view.byAdded, view.filter, view.team, view.screenshots, chosen),
                        groups = places,
                        selection = selection,
                        onSelectionChange = mark,
                        thumbnails = services.thumbnails,
                        // By date added the list has other times than the photos: the photo itself is opened.
                        onOpen = { tapped -> onOpen(photos.firstOrNull { it.id == tapped.id } ?: tapped, shown) },
                        bottomPadding = buttonsBelow?.height ?: EdgePadding,
                    )
                }
            }
        }
        if (filterOpen) {
            PersonFilterBox(
                view = view,
                onView = {
                    unmark()
                    view = it
                },
                teamAlbums = buttonsBelow?.teamAlbums.orEmpty(),
                filters = filters,
                chosen = chosen,
                onChosen = {
                    unmark()
                    chosen = it
                },
                faces = faces,
                onDismiss = { filterOpen = false },
                // Here they are not "Together with" anyone, and every photo is a favorite already.
                persons = Res.string.filter_persons,
                favourites = false,
            )
        }
    }
}
