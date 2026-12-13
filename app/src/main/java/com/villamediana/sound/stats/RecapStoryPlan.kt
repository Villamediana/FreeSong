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
    ARTIST(10f),
    ARTISTS(8f),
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
    /** In the song of the year's chapter: the tease (silence) lasts this long, then the reveal. */
    const val REVEAL_SECONDS = 3.2f

    /** The #1 comes in past its opening, where it has already taken off (a long enough song). */
    const val CROWN_START_MS = 30_000L
    private const val CROWN_MIN_LENGTH_MS = 120_000L

    /** Where the song of the year starts at its reveal: 30 s in for a song of 2 minutes or more. */
    fun crownStartMs(song: RecapSong): Long {
        val length = song.track?.durationMs?.takeIf { it > 0 } ?: song.remote?.durationMs ?: 0L
        return if (length >= CROWN_MIN_LENGTH_MS) CROWN_START_MS else 0L
    }

    /** The YouTube video of [song] (its clip behind the reveal), when it has one. */
    fun clipOf(song: RecapSong): String? = song.track?.videoId ?: song.remote?.videoId

    fun chapters(r: Recap): List<RecapChapter> = buildList {
        add(RecapChapter.INTRO)
        if (r.firstSong != null) add(RecapChapter.FIRST)
        add(RecapChapter.TIME)
        if (r.months.count { it > 0 } >= 2) add(RecapChapter.MONTHS)
        if (r.favoriteHour != null) add(RecapChapter.RHYTHM)
        if (r.topGenre != null) add(RecapChapter.GENRE)
        if (r.topArtists.isNotEmpty()) add(RecapChapter.ARTIST)
        if (r.topArtists.size >= 2) add(RecapChapter.ARTISTS)
        // The countdown first (#5 to #2), the song of the year last: the climax.
        if (r.topSongs.size >= 2) add(RecapChapter.SONGS)
        if (r.topSongs.isNotEmpty()) add(RecapChapter.SONG)
        add(RecapChapter.OUTRO)
    }

    /**
     * The song behind the story at chapter [index], changing as it goes: the #2 opens (and keeps
     * playing through the first chapters), the top artist's chapter brings their most played song
     * (on through the countdown), and the #1 plays from its own chapter, the last one, to the end.
     * Never the #1 before its chapter. Null with no songs.
     */
    fun soundtrack(r: Recap, chapters: List<RecapChapter>, index: Int): RecapSong? {
        val top = r.topSongs
        if (top.isEmpty()) return null
        if (top.size == 1) return top[0]
        val crown = chapters.indexOf(RecapChapter.SONG)
        if (crown in 0..index) return top[0]
        val artist = chapters.indexOf(RecapChapter.ARTIST)
        if (artist in 0..index) r.artistSongs.firstOrNull { it.key != top[0].key }?.let { return it }
        return top[1]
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
