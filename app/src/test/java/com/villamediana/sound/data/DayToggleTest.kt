package com.villamediana.sound.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chords and translation: on for a day after they are turned on, then back to off. */
class DayToggleTest {
    private val t0 = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun onForADayThenOff() {
        assertFalse("off by default", DayToggle.on(null, null, t0))
        assertTrue(DayToggle.on(true, t0, t0 + 23 * hour))
        assertFalse(DayToggle.on(true, t0, t0 + 24 * hour))
        assertFalse(DayToggle.on(false, t0, t0))
        // Turned on before the rule (no time kept): on, until it is stamped and its day passes.
        assertTrue(DayToggle.on(true, null, t0))
    }
}
