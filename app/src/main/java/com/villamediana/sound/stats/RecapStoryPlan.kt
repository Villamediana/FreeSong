package com.villamediana.sound.stats

/**
 * The retrospective told as a story: chapters one after another, each a full screen with its own
 * animation and [seconds] on screen (the last one stays). A chapter only enters when there is
 * something to tell (no genre, no chapter of genre).
 */
enum class RecapChapter(val seconds: Float) {
    INTRO(6.5f),
    FIRST(8f),
    TIME(9.5f),
    MONTHS(8.5f),
    RHYTHM(9f),
    GENRE(6.5f),
    CONTRAST(11f),
    PASSPORT(18f),
    ARTIST(10f),
    ARTISTS(8f),
    HOSTAGE(10f),
    SONGS(8.5f),
    SONG(12f),
    OUTRO(0f),
    ;

    /** Moves on by itself when its time is up (the last chapter waits). */
    val advances: Boolean get() = seconds > 0f
}

/** The time of day the listening peaked. */
enum class PartOfDay { DAWN, MORNING, AFTERNOON, NIGHT }

object RecapStoryPlan {
    /** In the song of the year's chapter: the tease lasts this long, then the reveal. */
    const val REVEAL_SECONDS = 3.2f

    /** In the contradiction: the first genre's song plays until here, then the other one's. */
    const val CONTRAST_SWITCH = 5.4f

    /** The passport needs this many countries: one alone is no trip. */
    const val PASSPORT_MIN = 2

    /** The YouTube video of [song] (its clip behind the reveal), when it has one. */
    fun clipOf(song: RecapSong): String? = song.track?.videoId ?: song.remote?.videoId

    fun chapters(r: Recap): List<RecapChapter> = buildList {
        add(RecapChapter.INTRO)
        if (r.firstSong != null) add(RecapChapter.FIRST)
        add(RecapChapter.TIME)
        if (r.months.count { it > 0 } >= 2) add(RecapChapter.MONTHS)
        if (r.favoriteHour != null) add(RecapChapter.RHYTHM)
        if (r.topGenre != null) add(RecapChapter.GENRE)
        // The genre, then how far apart the genres go, then where in the world the music came from.
        if (r.contrast != null) add(RecapChapter.CONTRAST)
        if (r.countries.size >= PASSPORT_MIN) add(RecapChapter.PASSPORT)
        if (r.topArtists.isNotEmpty()) add(RecapChapter.ARTIST)
        if (r.topArtists.size >= 2) add(RecapChapter.ARTISTS)
        // The song that wouldn't let go, then the countdown.
        if (r.hostage != null) add(RecapChapter.HOSTAGE)
        // The countdown first (#5 to #2), the song of the year last: the climax.
        if (r.topSongs.size >= 2) add(RecapChapter.SONGS)
        if (r.topSongs.isNotEmpty()) add(RecapChapter.SONG)
        add(RecapChapter.OUTRO)
    }

    /**
     * The story as it opened ([shown]) with what was learned while it played ([live]): the genre, the
     * contradiction and the passport come from what is asked online about the artists and can arrive
     * after the story opened. Each enters only if its chapter still lies ahead of the one on screen
     * ([index]): nothing appears behind the listener, and the chapter on screen stays where it is.
     * Everything else stays as it opened. [shown] itself when nothing new can enter.
     */
    fun withLate(shown: Recap, live: Recap, index: Int): Recap {
        var r = shown
        fun ahead(next: Recap, chapter: RecapChapter) = chapters(next).indexOf(chapter) > index
        if (r.topGenre == null && live.topGenre != null) {
            r.copy(topGenre = live.topGenre).takeIf { ahead(it, RecapChapter.GENRE) }?.let { r = it }
        }
        if (r.contrast == null && live.contrast != null) {
            r.copy(contrast = live.contrast).takeIf { ahead(it, RecapChapter.CONTRAST) }?.let { r = it }
        }
        if (r.countries.size < PASSPORT_MIN && live.countries.size >= PASSPORT_MIN) {
            r.copy(countries = live.countries).takeIf { ahead(it, RecapChapter.PASSPORT) }?.let { r = it }
        }
        return r
    }

    /**
     * The song behind the story at chapter [index], [t] seconds in, changing as it goes: the #2 opens
     * (and keeps playing through the first chapters); the contradiction plays a bit of each side's
     * song (the second one stays on through the passport); the top artist's chapter brings their
     * most played song; the song that kidnapped the listener plays from its chapter on; and the #1
     * from its own chapter, the last one, to the end. Never the #1 before its chapter. Null with no songs.
     */
    fun soundtrack(r: Recap, chapters: List<RecapChapter>, index: Int, t: Float = 0f): RecapSong? {
        val top = r.topSongs
        if (top.isEmpty()) return null
        if (top.size == 1) return top[0]
        var current = top[1]
        for (i in 0..index.coerceAtMost(chapters.lastIndex)) {
            when (chapters[i]) {
                RecapChapter.CONTRAST -> r.contrast?.let { c ->
                    val first = c.a.song
                    val second = c.b.song
                    current = if (i == index && t < CONTRAST_SWITCH) first ?: current else second ?: first ?: current
                }
                RecapChapter.ARTIST -> r.artistSongs.firstOrNull { it.key != top[0].key }?.let { current = it }
                RecapChapter.HOSTAGE -> r.hostage?.song?.let { current = it }
                RecapChapter.SONG -> current = top[0]
                else -> Unit
            }
        }
        return current
    }

    fun partOfDay(hour: Int): PartOfDay = when (hour) {
        in 0..4 -> PartOfDay.DAWN
        in 5..11 -> PartOfDay.MORNING
        in 12..17 -> PartOfDay.AFTERNOON
        else -> PartOfDay.NIGHT
    }

    /** The month that listened the most (0 = January), null when nothing was heard. */
    fun peakMonth(r: Recap): Int? = r.months.indices.maxByOrNull { r.months[it] }?.takeIf { r.months[it] > 0 }
}
