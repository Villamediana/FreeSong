package com.villamediana.sound.smart

import kotlin.math.sqrt

/**
 * What a song is like, as far as it is known: its genre ([Genres.key]; empty when unknown — the
 * song's own tag or, failing that, its artist's) and where its sound sits for this listener
 * ([Spot], null until measured — the artist's usual one stands in).
 */
data class Vibe(val genre: String, val spot: Spot?) {
    val known: Boolean get() = genre.isNotEmpty() || spot != null
}

/**
 * How well songs go one after the other: Karol G and a calm anime piano don't, two reggaetons or
 * two calm piano pieces do. Pure.
 */
object Vibes {
    /** Closeness of two songs whose likeness is unknown: neither close nor far. */
    const val UNKNOWN = 0.5

    /**
     * 0..1, how close [a] and [b] are (1 = same genre and same sound). Only what both have is
     * compared; [UNKNOWN] when they share nothing to compare.
     */
    fun closeness(a: Vibe?, b: Vibe?): Double {
        if (a == null || b == null) return UNKNOWN
        var sum = 0.0
        var parts = 0.0
        if (a.genre.isNotEmpty() && b.genre.isNotEmpty()) {
            val fa = Genres.familyOfKey(a.genre)
            val fb = Genres.familyOfKey(b.genre)
            // Two tags nobody can place say nothing about each other (unless they are the same tag).
            if (a.genre == b.genre || (fa != null && fb != null)) {
                sum += GENRE * Genres.relationOfKeys(a.genre, fa, b.genre, fb)
                parts += GENRE
            }
        }
        val sa = a.spot
        val sb = b.spot
        if (sa != null && sb != null) {
            val de = (sa.energy - sb.energy).toDouble()
            val dm = (sa.motion - sb.motion).toDouble()
            sum += SOUND * (1.0 - sqrt(de * de + dm * dm) / SQRT2).coerceIn(0.0, 1.0)
            parts += SOUND
        }
        return if (parts == 0.0) UNKNOWN else sum / parts
    }

    /**
     * The part of [ranked] (best first) that makes one mood: the song closest to the others
     * (weighted by rank) is the centre, and the ones clearly far from it leave — always keeping
     * at least [keepAtLeast] (the best of the ones left out come back first). Order kept; the
     * songs nothing is known about stay.
     */
    fun <T> focus(ranked: List<T>, vibe: (T) -> Vibe?, keepAtLeast: Int, far: Double = FAR): List<T> {
        if (ranked.size <= keepAtLeast) return ranked
        val vibes = ranked.map(vibe)
        val known = ranked.indices.filter { vibes[it]?.known == true }
        if (known.size < 2) return ranked
        val n = ranked.size.toDouble()
        val weight = DoubleArray(ranked.size) { 1.0 - RANK_SPREAD * it / n }
        val center = known.maxBy { c -> known.sumOf { s -> if (s == c) weight[s] else weight[s] * closeness(vibes[c], vibes[s]) } }
        val close = ranked.indices.map { closeness(vibes[it], vibes[center]) }
        val keep = ranked.indices.filterTo(HashSet()) { it == center || close[it] >= far }
        if (keep.size < keepAtLeast) {
            ranked.indices.filter { it !in keep }.sortedByDescending { close[it] * weight[it] }
                .take(keepAtLeast - keep.size).forEach(keep::add)
        }
        return ranked.filterIndexed { i, _ -> i in keep }
    }

    /**
     * [items] in an order that flows: from the first, each next one the closest of the ones left
     * (ties keep the given order). For a short list (a mix), not a whole library.
     */
    fun <T> path(items: List<T>, vibe: (T) -> Vibe?): List<T> {
        if (items.size <= 2) return items
        val left = items.toMutableList()
        val out = ArrayList<T>(items.size)
        out += left.removeAt(0)
        while (left.isNotEmpty()) {
            val prev = vibe(out.last())
            var best = 0
            var bestScore = Double.NEGATIVE_INFINITY
            // A small lean to the given order, so equally close songs keep it.
            left.forEachIndexed { i, t ->
                val s = closeness(prev, vibe(t)) - ORDER_LEAN * i
                if (s > bestScore) { bestScore = s; best = i }
            }
            out += left.removeAt(best)
        }
        return out
    }

    /** Genre and sound, each this much of [closeness] (when both are known). */
    private const val GENRE = 0.5
    private const val SOUND = 0.5
    private val SQRT2 = sqrt(2.0)
    /** Below this closeness to the moment's centre, a song is another mood. */
    const val FAR = 0.35
    /** The last of a ranked list counts this much less than the first in finding the centre. */
    private const val RANK_SPREAD = 0.6
    private const val ORDER_LEAN = 0.02
}
