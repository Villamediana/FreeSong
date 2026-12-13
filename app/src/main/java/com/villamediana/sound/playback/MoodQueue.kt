package com.villamediana.sound.playback

import com.villamediana.sound.data.db.Track
import com.villamediana.sound.smart.MoodLean
import com.villamediana.sound.smart.QueueMood

/**
 * The queue after the listener edited it by hand, following the mood those edits show
 * ([QueueMood]). Only the app's own picks move: the songs it added to keep the queue going and, in
 * a radio, the radio's songs — never one the listener chose or placed. Among the picks, what the
 * mood rules out leaves, what is like the songs pulled up comes first, what is like the ones taken
 * out goes last, and new songs in the mood come in. Pure.
 */
internal object MoodQueue {
    /** New songs a re-made queue gets at most. */
    const val MAX_NEW = 10

    /** New songs that come with a song pulled up, besides one for each pick taken out. */
    const val FOR_A_RAISE = 3

    /** One song of what comes next. [pick] = the app chose it and the listener didn't touch it. */
    class Entry<T>(val value: T, val track: Track, val pick: Boolean)

    /**
     * True for a song the app may move: its own pick (every song of a live radio is one), not
     * placed by hand. A list the listener sees as a list — a playlist, an album, a Home mix, a
     * friend's top songs — never moves: only the suggestions after its end do.
     */
    fun isPick(track: Track, suggested: Boolean, source: PlaySource?, mood: QueueMood): Boolean =
        (suggested || isLiveRadio(source)) && QueueMood.keyOf(track) !in mood.placed

    /**
     * A radio started from a song (its id is the song's): it follows what is heard and edited. The
     * Home's lists, a genre's recommendations or a friend's top songs play as radios too, but
     * they were shown as lists ("discover:…", "genre-recs:…", "top:…"): those stay as they are.
     */
    fun isLiveRadio(source: PlaySource?): Boolean =
        source?.type == PlaySource.Type.RADIO && source.id?.contains(':') != true

    /** Where the listener's own moves end in [upcoming]: nothing up to there is re-made ([remake]'s keep). */
    fun <T> pinned(upcoming: List<Entry<T>>, mood: QueueMood): Int =
        upcoming.indexOfLast { QueueMood.keyOf(it.track) in mood.pins } + 1

    /** How many new songs to ask for: one for each pick taken out or ruled out, a few for a song pulled up. */
    fun wanted(mood: QueueMood, answered: Int, ruledOut: Int): Int {
        val raised = if (mood.raisedSince(answered) > 0) FOR_A_RAISE else 0
        return (mood.picksRemovedSince(answered) + ruledOut + raised).coerceAtMost(MAX_NEW)
    }

    /**
     * What comes next, re-made: the first [keep] songs (up to the furthest place the listener's hand
     * reached: a song taken out, moved or put in) stay exactly as they are; after them the listener's
     * songs stay where they are and the app's picks take the mood's order in the places picks had.
     * The [fresh] songs never come in between: only at the very end, in the mood's order.
     */
    fun <T> remake(upcoming: List<Entry<T>>, fresh: List<Entry<T>>, lean: MoodLean, keep: Int = 0): List<Entry<T>> {
        val head = upcoming.take(keep.coerceIn(0, upcoming.size))
        val rest = upcoming.drop(head.size)
        val picks = lean.arrange(rest.filter { it.pick }) { it.track }.iterator()
        val out = ArrayList<Entry<T>>(upcoming.size + fresh.size)
        out += head
        for (e in rest) {
            if (!e.pick) out += e else if (picks.hasNext()) out += picks.next()
        }
        picks.forEachRemaining { out += it }
        out += lean.arrange(fresh) { it.track }
        return out
    }

    /**
     * How many of [upcoming] stay exactly as they are: up to the furthest song pulled up by hand, and
     * up to [handAt] (index in [upcoming] of the furthest place the listener's edits reached; -1: none).
     */
    fun <T> kept(upcoming: List<Entry<T>>, mood: QueueMood, handAt: Int): Int =
        maxOf(pinned(upcoming, mood), if (handAt in upcoming.indices) handAt + 1 else 0)

    /** Where two lists stop being the same, or -1 when they are (by the identity of what they carry). */
    fun <T> firstChange(before: List<Entry<T>>, after: List<Entry<T>>): Int {
        val n = minOf(before.size, after.size)
        for (i in 0 until n) if (before[i].value !== after[i].value) return i
        return if (before.size == after.size) -1 else n
    }
}
