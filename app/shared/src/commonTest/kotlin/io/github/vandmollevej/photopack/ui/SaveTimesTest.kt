package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.net.MemorySecureStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SaveTimesTest {
    @Test
    fun theBarFollowsTheMeasuredTimeAndNeverStandsStill() {
        SaveTimes.use(MemorySecureStore())
        SaveTimes.record("test", 4000)
        SaveTimes.record("test", 2000)
        assertEquals(3000L, SaveTimes.expected("test"))
        assertEquals(0.475f, SaveTimes.fill(1500, 3000))
        assertTrue(SaveTimes.fill(6000, 3000) > SaveTimes.fill(4000, 3000))
        assertTrue(SaveTimes.fill(600_000, 3000) <= 0.99f)
    }
}
