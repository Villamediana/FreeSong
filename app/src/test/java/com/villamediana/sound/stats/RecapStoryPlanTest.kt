package com.villamediana.sound.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The story's order, what enters it, and which song plays behind each chapter. */
class RecapStoryPlanTest {
    private fun song(n: Int) = RecapSong("v$n", "Song $n", "Artist $n", null, plays = 10 - n, listenedMs = 1_000)
    private fun artist(n: Int) = RecapArtist("Artist $n", null, plays = 10 - n, listenedMs = 1_000)

    private val full = Recap(
        year = 2026,
        listenedMs = 3_600_000,
        plays = 30,
        songs = 5,
        artists = 3,
        topSongs = (1..5).map(::song),
        topArtists = (1..3).map(::artist),
        topGenre = "MPB",
        favoriteHour = 22,
        months = List(12) { if (it in 3..7) 1_000L else 0L },
        daysListened = 40,
        longestStreak = 9,
        firstSong = song(4),
        firstAt = 1L,
        topDay = java.time.LocalDate.of(2026, 5, 2),
        topDayMs = 2 * 3_600_000L,
        contrast = RecapContrast(RecapGenreSide("MPB", 0.5f, song(3)), RecapGenreSide("Metal", 0.1f, song(4))),
        countries = listOf(RecapCountry("BR", 2_000, listOf("Artist 1")), RecapCountry("KR", 1_000, listOf("Artist 2"))),
        hostage = RecapHostage(song(5), 6, java.time.LocalDate.of(2026, 5, 2)),
    )

    @Test
    fun aFullYearTellsEveryChapterInOrder() {
        assertEquals(RecapChapter.entries.toList(), RecapStoryPlan.chapters(full))
    }

    @Test
    fun aChapterWithNothingToTellIsLeftOut() {
        val thin = full.copy(
            topGenre = null, favoriteHour = null, firstSong = null, months = List(12) { if (it == 2) 5L else 0L }, topSongs = listOf(song(1)), topArtists = listOf(artist(1)), topDay = null,
            contrast = null, countries = full.countries.take(1), hostage = null,
        )
        assertEquals(
            listOf(RecapChapter.INTRO, RecapChapter.TIME, RecapChapter.ARTIST, RecapChapter.SONG, RecapChapter.OUTRO),
            RecapStoryPlan.chapters(thin),
        )
        // Only the last screen waits; the others move on by themselves.
        assertEquals(listOf(RecapChapter.OUTRO), RecapChapter.entries.filter { !it.advances })
    }

    @Test
    fun theNumberOneWaitsForItsOwnChapter() {
        val chapters = RecapStoryPlan.chapters(full)
        val song = chapters.indexOf(RecapChapter.SONG)
        assertEquals(song(2), RecapStoryPlan.soundtrack(full, chapters, 0))
        assertEquals(song(5), RecapStoryPlan.soundtrack(full, chapters, song - 1))
        assertEquals(song(1), RecapStoryPlan.soundtrack(full, chapters, song))
        assertEquals(song(1), RecapStoryPlan.soundtrack(full, chapters, chapters.lastIndex))
        // The first song's chapter doesn't change the music: the #2 goes on.
        assertEquals(song(2), RecapStoryPlan.soundtrack(full, chapters, chapters.indexOf(RecapChapter.FIRST)))
        // One song: it plays from the start. None: silence.
        val one = full.copy(topSongs = listOf(song(1)))
        assertEquals(song(1), RecapStoryPlan.soundtrack(one, RecapStoryPlan.chapters(one), 0))
        assertNull(RecapStoryPlan.soundtrack(full.copy(topSongs = emptyList()), chapters, 0))
    }

    @Test
    fun theCountdownComesBeforeTheSongOfTheYearWhichIsTheLastBeforeTheEnd() {
        val chapters = RecapStoryPlan.chapters(full)
        assertEquals(listOf(RecapChapter.SONGS, RecapChapter.SONG, RecapChapter.OUTRO), chapters.takeLast(3))
        // The countdown still plays the song before it: the #1 waits for its reveal.
        assertEquals(song(5), RecapStoryPlan.soundtrack(full, chapters, chapters.indexOf(RecapChapter.SONGS)))
    }

    @Test
    fun theSongOfTheYearShowsItsClipWhenItHasOne() {
        val online = song(1).copy(remote = com.villamediana.sound.online.RemoteTrack("v1", "https://youtu.be/v1", "Song 1", "Artist 1"))
        assertEquals("v1", RecapStoryPlan.clipOf(online))
        assertNull(RecapStoryPlan.clipOf(song(1)))
    }

    @Test
    fun theTopArtistsChapterPlaysTheirSongThenTheNumberOneTakesOver() {
        val chapters = RecapStoryPlan.chapters(full)
        val artist = chapters.indexOf(RecapChapter.ARTIST)
        val crown = chapters.indexOf(RecapChapter.SONG)
        val theirs = RecapSong("a1", "Their Song", "Artist 1", null, plays = 7, listenedMs = 1_000)
        val r = full.copy(artistSongs = listOf(theirs), hostage = null)
        val chaptersR = RecapStoryPlan.chapters(r)
        assertEquals(song(4), RecapStoryPlan.soundtrack(r, chapters, artist - 1))
        assertEquals(theirs, RecapStoryPlan.soundtrack(r, chapters, artist))
        assertEquals(theirs, RecapStoryPlan.soundtrack(r, chaptersR, chaptersR.indexOf(RecapChapter.SONG) - 1))
        assertEquals(song(1), RecapStoryPlan.soundtrack(r, chapters, crown))
        // Their most played is the #1: it waits, their next one plays instead.
        val next = theirs.copy(key = "a2")
        assertEquals(next, RecapStoryPlan.soundtrack(full.copy(artistSongs = listOf(song(1), next)), chapters, artist))
        assertEquals(song(4), RecapStoryPlan.soundtrack(full.copy(artistSongs = listOf(song(1))), chapters, artist))
    }

    @Test
    fun theContradictionPlaysABitOfEachSideThenTheKidnapperTakesOver() {
        val chapters = RecapStoryPlan.chapters(full)
        val contrast = chapters.indexOf(RecapChapter.CONTRAST)
        assertEquals(listOf(RecapChapter.GENRE, RecapChapter.CONTRAST, RecapChapter.PASSPORT, RecapChapter.ARTIST), chapters.subList(contrast - 1, contrast + 3))
        assertEquals(song(2), RecapStoryPlan.soundtrack(full, chapters, contrast - 1))
        assertEquals(song(3), RecapStoryPlan.soundtrack(full, chapters, contrast, 1f))
        assertEquals(song(4), RecapStoryPlan.soundtrack(full, chapters, contrast, RecapStoryPlan.CONTRAST_SWITCH))
        // The second side stays on through the passport.
        assertEquals(song(4), RecapStoryPlan.soundtrack(full, chapters, contrast + 1))
        val hostage = chapters.indexOf(RecapChapter.HOSTAGE)
        assertEquals(listOf(RecapChapter.ARTISTS, RecapChapter.HOSTAGE, RecapChapter.SONGS), chapters.subList(hostage - 1, hostage + 2))
        assertEquals(song(5), RecapStoryPlan.soundtrack(full, chapters, hostage))
        assertEquals(song(5), RecapStoryPlan.soundtrack(full, chapters, hostage + 1))
        // One country alone is no trip.
        assertEquals(false, RecapChapter.PASSPORT in RecapStoryPlan.chapters(full.copy(countries = full.countries.take(1))))
    }

    @Test
    fun theHourSaysWhoYouAreAndThePeakMonthIsTheLoudest() {
        assertEquals(PartOfDay.DAWN, RecapStoryPlan.partOfDay(3))
        assertEquals(PartOfDay.MORNING, RecapStoryPlan.partOfDay(5))
        assertEquals(PartOfDay.AFTERNOON, RecapStoryPlan.partOfDay(17))
        assertEquals(PartOfDay.NIGHT, RecapStoryPlan.partOfDay(18))
        assertEquals(PartOfDay.NIGHT, RecapStoryPlan.partOfDay(23))
        assertEquals(6, RecapStoryPlan.peakMonth(full.copy(months = List(12) { if (it == 6) 9L else 1L })))
        assertNull(RecapStoryPlan.peakMonth(full.copy(months = List(12) { 0L })))
    }

    @Test
    fun thePassportLearnedWhileTheStoryPlaysStillEntersIfItsChapterIsAhead() {
        val opened = full.copy(topGenre = null, contrast = null, countries = emptyList())
        val before = RecapStoryPlan.chapters(opened)
        // Learned online while the intro played: the genre, the contradiction and the passport all come in.
        val late = RecapStoryPlan.withLate(opened, full, index = 0)
        assertEquals(RecapStoryPlan.chapters(full), RecapStoryPlan.chapters(late))
        // Everything else stays as it opened (the numbers don't move under the listener).
        val moved = full.copy(plays = 999, topSongs = full.topSongs.reversed())
        assertEquals(opened.plays, RecapStoryPlan.withLate(opened, moved, index = 0).plays)
        assertEquals(opened.topSongs, RecapStoryPlan.withLate(opened, moved, index = 0).topSongs)
        // The chapter on screen keeps its place: what enters goes after it.
        val at = before.indexOf(RecapChapter.ARTIST) - 1
        val now = RecapStoryPlan.chapters(RecapStoryPlan.withLate(opened, full, at))
        assertEquals(before[at], now[at])
    }

    @Test
    fun aChapterThatArrivesAfterItsPlaceWasPassedDoesNotAppearBehindTheListener() {
        val opened = full.copy(countries = emptyList())
        val chapters = RecapStoryPlan.chapters(opened)
        // Already on the top artist (the passport would come before it): the story stays as it is.
        val atArtist = chapters.indexOf(RecapChapter.ARTIST)
        assertSame(opened, RecapStoryPlan.withLate(opened, full, atArtist))
        // Still on the contradiction (the passport comes right after it): it enters.
        val atContrast = chapters.indexOf(RecapChapter.CONTRAST)
        val late = RecapStoryPlan.chapters(RecapStoryPlan.withLate(opened, full, atContrast))
        assertEquals(RecapChapter.PASSPORT, late[atContrast + 1])
        // One country alone is no trip, learned late or not.
        val one = full.copy(countries = full.countries.take(1))
        assertSame(opened, RecapStoryPlan.withLate(opened, one, 0))
        // Nothing new: the very same story.
        assertSame(full, RecapStoryPlan.withLate(full, full, 0))
    }
}
