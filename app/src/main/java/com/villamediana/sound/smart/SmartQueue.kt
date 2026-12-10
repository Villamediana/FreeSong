package com.villamediana.sound.smart

import com.villamediana.sound.data.db.Track
import kotlin.random.Random

/**
 * Offline queue intelligence. Everything here is pure and deterministic for the same input and
 * seed (the input order does not matter), so the player can recompute a queue and the tests can
 * pin the behaviour.
 */
object SmartQueue {
    /**
     * Shuffle that feels random to humans: every track exactly once, favourites (liked, often
     * finished) a bit earlier, often-skipped and just-played ones later, no same artist back to back
     * when avoidable and songs of one album spread apart.
     */
    fun smartShuffle(tracks: List<Track>, taste: Taste, seed: Long, after: Track? = null): List<Track> {
        if (tracks.size <= 1) return tracks
        val rnd = Random(seed)
        val base = weightedOrder(tracks.feats(), taste, rnd)
        val previous = after?.let(::Feat)
        return spread(flow(base, taste, rnd, previous), previous).map { it.track }
    }

    /**
     * [ranked] (the taste's draw) in an order that flows: each next song is chosen among the next
     * few of the draw, the one that goes best after the song before (same genre or a related one,
     * a close sound, the same circle of artists): calm songs together, the dance ones together,
     * moving from one to the other little by little. Still every song once and still about the
     * draw's order (the window keeps it), with a little chance. As it was when nothing is known
     * about how the songs sound or what genre they are.
     */
    private fun flow(ranked: List<Feat>, taste: Taste, rnd: Random, previous: Feat?): List<Feat> {
        if (ranked.size <= 2) return ranked
        fun vibe(f: Feat): Vibe? = taste.vibes[f.id] ?: f.genre.takeIf { it.isNotEmpty() }?.let { Vibe(it, null) }
        if (ranked.count { vibe(it) != null } < 2) return ranked
        val left = ranked.toMutableList()
        val out = ArrayList<Feat>(ranked.size)
        var prev = previous
        while (left.isNotEmpty()) {
            val p = prev
            val window = minOf(FLOW_WINDOW, left.size)
            var best = 0
            if (p != null) {
                var bestScore = Double.NEGATIVE_INFINITY
                for (i in 0 until window) {
                    val c = left[i]
                    val close = when {
                        c.artist.isNotEmpty() && c.artist == p.artist -> Vibes.UNKNOWN // spread keeps them apart anyway
                        affinity(p, c) >= 1.0 && c.genre.isEmpty() -> maxOf(FLOW_CIRCLE, Vibes.closeness(vibe(p), vibe(c)))
                        else -> Vibes.closeness(vibe(p), vibe(c))
                    }
                    val score = close * (1.0 - FLOW_RANK * i / window) * (1.0 - FLOW_CHANCE + FLOW_CHANCE * rnd.nextDouble())
                    if (score > bestScore) { bestScore = score; best = i }
                }
            }
            val f = left.removeAt(best)
            out += f
            prev = f
        }
        return out
    }

    /** How many of the draw's next songs the flow chooses among. */
    private const val FLOW_WINDOW = 8
    /** The last of the window counts this much less than the first (the draw's order still matters). */
    private const val FLOW_RANK = 0.35
    /** How much chance there is in each choice. */
    private const val FLOW_CHANCE = 0.3
    /** Closeness of two songs of the same circle of artists (album artist, a feat). */
    private const val FLOW_CIRCLE = 0.7

    /**
     * Radio from a seed track: the seed first (once), then what sounds alike in the library — same
     * artist, same album artist, featured artists, same genre or a related one, close in time —
     * favouring what the listener likes, varied, never the same song twice. Only what is alike:
     * a short radio rather than one filled with songs that have nothing to do with the seed (the
     * queue goes on by itself when it ends).
     */
    fun radio(seed: Track, library: List<Track>, taste: Taste, limit: Int = 50, seedValue: Long = 0): List<Track> {
        if (limit <= 0) return emptyList()
        val anchor = Feat(seed)
        val pool = library.asSequence().filter { it.id != seed.id }.distinctBy { it.id }.toList().feats()
            .sortedBy { it.id }
            .distinctSongs(exclude = setOf(anchor.song))
        val rnd = Random(seedValue * 31 + seed.id)
        val picked = pickSimilar(pool, { similarity(anchor, it) }, taste, limit - 1, rnd, previous = anchor, fill = false)
        return listOf(seed) + picked.map { it.track }
    }

    /**
     * Genre session: the songs of [genre] smart-shuffled; when they run out it flows into the same
     * family ("rock" → "indie", "alternativo") and then into neighbouring families.
     */
    fun genre(genre: String, library: List<Track>, taste: Taste, limit: Int = 80, seedValue: Long = 0): List<Track> {
        if (limit <= 0) return emptyList()
        val key = Genres.key(genre)
        if (key.isEmpty()) return emptyList()
        val family = Genres.familyOfKey(key)
        val near = family?.let(Genres::neighboursOf).orEmpty()
        val feats = library.distinctBy { it.id }.feats().sortedBy { it.id }.distinctSongs()
        val exact = feats.filter { it.genre == key }
        val sameFamily = if (family == null) emptyList() else feats.filter { it.genre != key && it.family == family }
        val neighbours = if (family == null) emptyList() else feats.filter { it.family != null && it.family in near }
        val base = Random(seedValue * 17 + key.hashCode())
        // Each tier is spread on its own: the genre stays together even when one artist dominates it.
        val ordered = ArrayList<Feat>(minOf(limit, exact.size + sameFamily.size + neighbours.size))
        for (tier in listOf(exact, sameFamily, neighbours)) {
            if (ordered.size >= limit) break
            val rnd = Random(base.nextLong())
            ordered += spread(weightedOrder(tier, taste, rnd).take(limit - ordered.size), previous = ordered.lastOrNull())
        }
        return ordered.take(limit).map { it.track }
    }

    /**
     * Songs to append when the queue ends and "autoplay similar" is on: what fits the last few songs
     * (the latest weighs most), excluding everything already in the queue. With [fill] off, only
     * the songs that have something to do with them (for a queue that also gets new songs from
     * outside: yours come in when they fit, never just to make up the number).
     */
    fun continuation(queue: List<Track>, library: List<Track>, taste: Taste, limit: Int = 20, seedValue: Long = 0, fill: Boolean = true): List<Track> {
        if (limit <= 0 || library.isEmpty()) return emptyList()
        val inQueue = queue.mapTo(HashSet()) { it.id }
        val queueFeats = queue.feats()
        val pool = library.asSequence().filter { it.id !in inQueue }.distinctBy { it.id }.toList().feats()
            .sortedBy { it.id }
            .distinctSongs(exclude = queueFeats.mapTo(HashSet()) { it.song })
        if (pool.isEmpty()) return emptyList()
        val rnd = Random(seedValue * 13 + queue.size)
        if (queueFeats.isEmpty()) return spread(weightedOrder(pool, taste, rnd)).take(limit).map { it.track }

        val tail = queueFeats.takeLast(TAIL_WEIGHTS.size).reversed()
        val weights = TAIL_WEIGHTS.take(tail.size)
        val total = weights.sum()
        val score: (Feat) -> Double = { c -> tail.indices.sumOf { i -> weights[i] * similarity(tail[i], c) } / total }
        return pickSimilar(pool, score, taste, limit, rnd, previous = queueFeats.last(), fill = fill).map { it.track }
    }

    private val TAIL_WEIGHTS = listOf(1.0, 0.7, 0.5, 0.35, 0.25)
}
