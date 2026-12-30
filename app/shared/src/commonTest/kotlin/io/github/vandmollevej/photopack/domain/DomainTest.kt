package io.github.vandmollevej.photopack.domain

import io.github.vandmollevej.photopack.domain.dragScrollShare
import io.github.vandmollevej.photopack.domain.markedByDrag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DomainTest {
    @Test
    fun aFolderOfAMonthGoesByTheNameOfTheMonth() {
        fun album(path: String) = Album("f", path, path.substringAfterLast('/'))
        assertEquals("April", album("2026/04").title)
        assertEquals("May", album("05").title)
        assertEquals("04", album("Holiday/04").title)
        assertEquals("13", album("2026/13").title)
        val months = listOf(album("2026/05"), album("2026/04")).sortedFor(AlbumOrder(AlbumSort.Name))
        assertEquals(listOf("April", "May"), months.map { it.title })
    }

    @Test
    fun viewModeStepsThroughAllFiveAndStartsOver() {
        var mode = ViewMode.Filled
        val seen = mutableListOf(mode)
        repeat(ViewMode.entries.size) {
            mode = mode.next()
            seen += mode
        }
        assertEquals(
            listOf(ViewMode.Filled, ViewMode.Adapted, ViewMode.ActualSize, ViewMode.Squares, ViewMode.Detail, ViewMode.Filled),
            seen,
        )
    }

    @Test
    fun civilDateOfKnownMoments() {
        assertEquals(CivilDate(1970, 1, 1), civilFromEpochMillis(0L, 0))
        assertEquals(CivilDate(1969, 12, 31), civilFromEpochMillis(-86_400_000L, 0))
        assertEquals(CivilDate(2000, 2, 29), civilFromEpochMillis(951_782_400_000L, 0))
        assertEquals(CivilDate(2024, 12, 31), civilFromEpochMillis(1_735_689_599_000L, 0))
        // One hour ahead of UTC, the same moment is already New Year's Day.
        assertEquals(CivilDate(2025, 1, 1), civilFromEpochMillis(1_735_689_599_000L, 60))
    }

    @Test
    fun timelineGroupsNewestFirst() {
        val dec2025 = 1_766_620_800_000L // 2025-12-25T00:00:00Z
        val day = 86_400_000L
        val photos = listOf(
            Photo("a", dec2025),
            Photo("b", dec2025 + 3_600_000L),
            Photo("c", dec2025 - 2 * day),
            Photo("d", 951_782_400_000L),
        )
        val years = groupTimeline(photos, Zoom.Year)
        assertEquals(listOf("2025", "2000"), years.map { it.key })
        assertEquals(listOf("b", "a", "c"), years[0].photos.map { it.id })

        val days = groupTimeline(photos, Zoom.Day)
        assertEquals(listOf("2025-12-25", "2025-12-23", "2000-02-29"), days.map { it.key })
        assertEquals(listOf("b", "a"), days[0].photos.map { it.id })

        assertEquals(listOf("2025-12", "2000-02"), groupTimeline(photos, Zoom.Month).map { it.key })
    }

    @Test
    fun selectionTogglesAndSelectsRanges() {
        val ids = listOf("p0", "p1", "p2", "p3", "p4")
        var selection = Selection()
        assertFalse(selection.isSelecting)

        selection = selection.toggle("p1")
        assertTrue(selection.isSelecting)
        selection = selection.toggle("p1")
        assertFalse(selection.isSelecting)

        selection = selection.selectRange(ids, 3, 1)
        assertEquals(setOf("p1", "p2", "p3"), selection.ids)
        selection = selection.selectRange(ids, 4, 10)
        assertEquals(setOf("p1", "p2", "p3", "p4"), selection.ids)
        assertEquals(emptySet(), selection.clear().ids)
        assertEquals(Selection(), Selection().selectRange(emptyList(), 0, 5))

        assertEquals(setOf("p0", "p1", "p2", "p3"), markedByDrag(setOf("p0"), ids, 3, 1, add = true))
        assertEquals(setOf("p0"), markedByDrag(setOf("p0", "p1", "p2"), ids, 1, 3, add = false))
    }

    @Test
    fun aDraggedFingerScrollsOnlyAtTheEdges() {
        fun share(y: Float) = dragScrollShare(y, top = 100f, bottom = 900f, edge = 100f)
        assertEquals(0f, share(200f))
        assertEquals(0f, share(500f))
        assertEquals(0f, share(800f))
        assertEquals(0.25f, share(850f))
        assertEquals(1f, share(950f))
        assertEquals(-0.25f, share(150f))
        assertEquals(-1f, share(0f))
    }

    @Test
    fun twoFingersChangeHowManyPicturesStandSideBySide() {
        assertEquals(3, pinchedColumns(3, 1f))
        assertEquals(2, pinchedColumns(3, 1.5f))
        assertEquals(1, pinchedColumns(3, 4f))
        assertEquals(4, pinchedColumns(3, 0.75f))
        assertEquals(6, pinchedColumns(3, 0.1f))
        assertEquals(3, pinchedColumns(3, 0f))
    }
}
