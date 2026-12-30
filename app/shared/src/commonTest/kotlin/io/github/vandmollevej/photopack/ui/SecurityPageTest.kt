package io.github.vandmollevej.photopack.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class SecurityPageTest {
    @Test
    fun timesAreShownByTheClock() {
        assertEquals("9.40", clockOf("2026-12-27_09.40.05"))
        assertEquals("0.05", clockOf("2026-12-27_00.05.59"))
        assertEquals(null, clockOf(""))
    }

    @Test
    fun todayAndYesterdayAreKnownByTheirDates() {
        fun ago(stamp: String) = daysAgo(stamp, "2027-01-01_08.00.00", "2026-12-31_08.00.00")
        assertEquals(0, ago("2027-01-01_00.00.01"))
        assertEquals(1, ago("2026-12-31_23.59.59"))
        assertEquals(null, ago("2026-12-30_12.00.00"))
    }
}
