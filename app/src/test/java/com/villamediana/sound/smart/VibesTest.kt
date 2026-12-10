package com.villamediana.sound.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VibesTest {
    private val reggaeton = Vibe("reggaeton", Spot(0.85f, 0.9f))
    private val latinPop = Vibe("pop latino", Spot(0.75f, 0.8f))
    private val piano = Vibe("trilha sonora", Spot(0.1f, 0.1f))

    @Test fun closeSongsAreCloseAndFarOnesFar() {
        assertTrue(Vibes.closeness(reggaeton, latinPop) > 0.7)
        assertTrue(Vibes.closeness(reggaeton, piano) < 0.2)
        assertEquals(Vibes.UNKNOWN, Vibes.closeness(reggaeton, null), 0.0)
        // Two tags nobody can place say nothing: only the sound counts.
        val a = Vibe("xyzcore", Spot(0.5f, 0.5f))
        val b = Vibe("abcwave", Spot(0.5f, 0.5f))
        assertEquals(1.0, Vibes.closeness(a, b), 1e-9)
    }

    @Test fun aMomentKeepsItsMainMoodAndLeavesTheOddSongOut() {
        // The morning: mostly reggaeton / latin pop, one calm anime piano heard once.
        val ranked = listOf("r1" to reggaeton, "p1" to latinPop, "anime" to piano, "r2" to reggaeton, "p2" to latinPop, "r3" to reggaeton, "x" to null)
        val kept = Vibes.focus(ranked, { it.second }, keepAtLeast = 3).map { it.first }
        assertEquals(listOf("r1", "p1", "r2", "p2", "r3", "x"), kept)
    }

    @Test fun aFocusNeverLeavesTooFew() {
        val ranked = listOf("anime" to piano, "r1" to reggaeton, "r2" to reggaeton, "anime2" to piano)
        assertEquals(4, Vibes.focus(ranked, { it.second }, keepAtLeast = 4).size)
        assertEquals(3, Vibes.focus(ranked, { it.second }, keepAtLeast = 3).size)
    }

    @Test fun aPathGoesFromSongToTheClosestNext() {
        val items = listOf("r1" to reggaeton, "anime" to piano, "p1" to latinPop, "r2" to reggaeton)
        val order = Vibes.path(items) { it.second }.map { it.first }
        assertEquals("r1", order.first())
        assertEquals("anime", order.last())
    }
}
