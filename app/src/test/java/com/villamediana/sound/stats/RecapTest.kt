package com.villamediana.sound.stats

import com.villamediana.sound.data.db.OnlinePlay
import com.villamediana.sound.data.db.PlayEvent
import com.villamediana.sound.data.db.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class RecapTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(y: Int, m: Int, d: Int, h: Int) = LocalDateTime.of(y, m, d, h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun track(id: Long, title: String, artist: String, videoId: String? = null, genre: String? = null) =
        Track(id = id, title = title, artist = artist, filePath = "/x/$id", videoId = videoId, genre = genre, coverPath = "/c/$id.jpg")

    private fun event(trackId: Long, at: Long, ms: Long = 200_000, skipped: Boolean = false) =
        PlayEvent(trackId = trackId, playedAt = at, listenedMs = ms, completed = !skipped, skipped = skipped)

    private fun online(videoId: String, title: String, artist: String, at: Long, ms: Long = 180_000, skipped: Boolean = false) =
        OnlinePlay(videoId = videoId, title = title, artist = artist, thumbnailUrl = "https://i/$videoId", playedAt = at, listenedMs = ms, completed = !skipped, skipped = skipped)

    @Test fun fromDecemberTenthToNewYearsDayForEveryone() {
        assertEquals(null, Recaps.yearShown(at(2026, 11, 30, 23), zone))
        assertEquals(null, Recaps.yearShown(at(2026, 12, 9, 23), zone))
        assertEquals(2026, Recaps.yearShown(at(2026, 12, 10, 0), zone))
        assertEquals(2026, Recaps.yearShown(at(2026, 12, 31, 23), zone))
        // New Year's Day still tells the year that just ended; the 2nd it is gone.
        assertEquals(2026, Recaps.yearShown(at(2027, 1, 1, 0), zone))
        assertEquals(2026, Recaps.yearShown(at(2027, 1, 1, 23), zone))
        assertEquals(null, Recaps.yearShown(at(2027, 1, 2, 0), zone))
        assertEquals(null, Recaps.yearShown(at(2027, 6, 15, 12), zone))
        // The phone's own day counts, not UTC's.
        val sp = ZoneId.of("America/Sao_Paulo")
        assertEquals(null, Recaps.yearShown(at(2026, 12, 10, 2), sp)) // 23:00 on the 9th in São Paulo
        assertEquals(2026, Recaps.yearShown(at(2026, 12, 10, 3), sp)) // midnight of the 10th
        assertEquals(at(2025, 12, 10, 0) until at(2026, 12, 10, 0), Recaps.span(2026, zone))
    }

    @Test fun onlyMoreThanFiveHoursMakeAStory() {
        val fiveHours = 5L * 60 * 60 * 1000
        assertEquals(false, Recaps.worthTelling(0))
        assertEquals(false, Recaps.worthTelling(fiveHours))
        assertEquals(true, Recaps.worthTelling(fiveHours + 60_000))
    }

    @Test fun theBiggestDay() {
        val online = buildList {
            // March 14th: 5 plays of A and 1 of B; it is the biggest day.
            repeat(5) { add(online("a", "A", "X", at(2026, 3, 14, 10 + it), ms = 200_000)) }
            add(online("b", "B", "Y", at(2026, 3, 14, 20), ms = 400_000))
            // June 1st: B six times, short ones: more plays, fewer minutes.
            repeat(6) { add(online("b", "B", "Y", at(2026, 6, 1, 9), ms = 60_000)) }
        }
        val r = Recaps.build(2026, emptyList(), emptyMap(), online, zone)
        assertEquals(java.time.LocalDate.of(2026, 3, 14), r.topDay)
        assertEquals(1_400_000L, r.topDayMs)
        assertEquals(24, r.topDayHours.size)
        assertEquals(400_000L, r.topDayHours[20])
        // The wall: most played first, one cover each.
        assertEquals(listOf("https://i/b", "https://i/a"), r.covers.map { it.cover })
    }


    @Test fun theHomeCardCountsTheYearAndRanksItsCovers() {
        val span = Recaps.span(2026, zone)
        val online = listOf(
            online("a", "A", "X", at(2026, 3, 1, 10)),
            online("b", "B", "Y", at(2026, 3, 1, 11)),
            online("b", "B", "Y", at(2026, 3, 2, 11)),
            online("c", "C", "Z", at(2026, 3, 2, 12), skipped = true),
            online("old", "Old", "Z", at(2025, 12, 9, 12)),
        )
        val t = com.villamediana.sound.ui.recap.RecapTeaser.of(2026, span, emptyList(), online, emptyMap())
        assertEquals(4 * 180_000L, t.listenedMs)
        assertEquals(listOf("https://i/b", "https://i/a"), t.covers.map { it.cover })
    }

    @Test fun theMusicYearRunsFromDecemberTenthToDecemberTenth() {
        val online = listOf(
            online("a", "A", "X", at(2025, 12, 9, 23)),
            // Heard after the 2025 retrospective arrived: it counts for 2026.
            online("b", "B", "Y", at(2025, 12, 10, 0)),
            online("c", "C", "Z", at(2026, 6, 1, 12)),
            online("d", "D", "W", at(2026, 12, 9, 23)),
            // From the 10th on, the 2027 one.
            online("e", "E", "V", at(2026, 12, 10, 0)),
        )
        assertEquals(setOf("B", "C", "D"), Recaps.build(2026, emptyList(), emptyMap(), online, zone).topSongs.map { it.title }.toSet())
        assertEquals(listOf("E"), Recaps.build(2027, emptyList(), emptyMap(), online, zone).topSongs.map { it.title })
    }

    @Test fun libraryAndOnlineListensAddUpAndTheSameSongCountsOnce() {
        val iris = track(1, "Iris", "Goo Goo Dolls", videoId = "iris", genre = "Rock")
        val slide = track(2, "Slide", "Goo Goo Dolls", genre = "Rock")
        val events = listOf(
            event(1, at(2026, 11, 3, 22)),
            event(1, at(2026, 11, 4, 22)),
            event(2, at(2026, 11, 4, 9), ms = 20_000, skipped = true),
        )
        val online = listOf(
            // Heard online before downloading it: the same song as the library's Iris.
            online("iris", "Iris", "Goo Goo Dolls", at(2026, 11, 2, 22)),
            online("bad", "Bad Guy", "Billie Eilish, Finneas", at(2026, 11, 6, 22)),
            online("bad", "Bad Guy", "Billie Eilish, Finneas", at(2026, 11, 6, 23)),
            online("bad", "Bad Guy", "Billie Eilish, Finneas", at(2026, 11, 7, 1), ms = 10_000, skipped = true),
        )
        val r = Recaps.build(2026, events, mapOf(1L to iris, 2L to slide), online, zone)

        assertEquals(200_000L * 2 + 20_000 + 180_000 * 3 + 10_000, r.listenedMs)
        assertEquals(5, r.plays)
        // Slide was only skipped past: it isn't a song heard.
        assertEquals(2, r.songs)
        assertEquals(2, r.artists)
        assertEquals(listOf("Iris", "Bad Guy"), r.topSongs.map { it.title })
        assertEquals(3, r.topSongs.first().plays)
        // The library copy plays offline: the ranking points at it.
        assertEquals(iris, r.topSongs.first().track)
        assertEquals("bad", r.topSongs[1].remote?.videoId)
        // Skipped listens don't rank (Slide), the main artist names the artist.
        assertEquals(listOf("Goo Goo Dolls", "Billie Eilish"), r.topArtists.map { it.name })
        assertEquals("Rock", r.topGenre)
        assertEquals(22, r.favoriteHour)
        assertNotNull(r.favoriteDay)
    }

    @Test fun nothingHeardIsEmpty() {
        val r = Recaps.build(2026, emptyList(), emptyMap(), emptyList(), zone)
        assertTrue(r.empty)
        assertNull(r.favoriteHour)
        assertTrue(r.topSongs.isEmpty())
    }

    @Test fun favoriteDayIsWhereMostTimeWent() {
        val friday = at(2026, 11, 6, 20) // a Friday
        val online = listOf(online("a", "A", "X", friday, ms = 600_000), online("b", "B", "Y", at(2026, 11, 3, 20), ms = 100_000))
        assertEquals(DayOfWeek.FRIDAY, Recaps.build(2026, emptyList(), emptyMap(), online, zone).favoriteDay)
    }

    @Test fun theStoryKnowsTheMonthsTheDaysTheRunAndTheFirstSong() {
        val lib = track(1, "Oceano", "Djavan", videoId = "oceano")
        val events = listOf(
            event(1, at(2026, 1, 1, 0) + 14 * 60_000L, skipped = true), // skipped: not the first song
            event(1, at(2026, 7, 10, 22), ms = 300_000),
            event(1, at(2026, 7, 11, 22), ms = 300_000),
        )
        val online = listOf(
            online("trem", "Trem-Bala", "Ana Vilela", at(2026, 1, 1, 9)),
            online("trem", "Trem-Bala", "Ana Vilela", at(2026, 7, 12, 8)),
            online("trem", "Trem-Bala", "Ana Vilela", at(2025, 12, 9, 23)), // before the music year opened
        )
        val r = Recaps.build(2026, events, mapOf(1L to lib), online, zone)
        assertEquals("Trem-Bala", r.firstSong!!.title)
        assertEquals(at(2026, 1, 1, 9), r.firstAt)
        assertEquals(200_000L + 180_000L, r.months[0])
        assertEquals(600_000L + 180_000L, r.months[6])
        assertEquals(12, r.months.size)
        assertEquals(4, r.daysListened) // Jan 1, Jul 10, 11, 12
        assertEquals(3, r.longestStreak)
    }

    @Test fun mainArtistDropsTheGuests() {
        assertEquals("Lady Gaga", Recaps.mainArtist("Lady Gaga, Bruno Mars"))
        assertEquals("Shakira", Recaps.mainArtist("Shakira feat. Wyclef Jean"))
        assertEquals("Ana", Recaps.mainArtist("Ana & Vitória"))
    }

    @Test fun theNumbersCreditDuosWhole() {
        assertEquals("Lady Gaga", Recaps.creditedArtist("Lady Gaga, Bruno Mars"))
        assertEquals("Shakira", Recaps.creditedArtist("Shakira feat. Wyclef Jean"))
        assertEquals("Pedro Sampaio", Recaps.creditedArtist("Pedro Sampaio x Anitta"))
        assertEquals("Henrique & Juliano", Recaps.creditedArtist("Henrique & Juliano"))
        assertEquals("Zé Neto e Cristiano", Recaps.creditedArtist("Zé Neto e Cristiano, Marília Mendonça"))
        assertEquals("Jesse y Joy", Recaps.creditedArtist("Jesse y Joy"))
    }

    @Test fun oneArtistHoweverItIsWritten() {
        assertEquals(Recaps.artistKey("Henrique & Juliano"), Recaps.artistKey("Henrique e Juliano"))
        assertEquals(Recaps.artistKey("Zé Neto & Cristiano"), Recaps.artistKey("ze neto  e cristiano"))
        assertEquals(Recaps.artistKey("Anavitória"), Recaps.artistKey("ANAVITORIA"))
    }

    @Test fun artistsRankByTheTimeTheyShowAndCountOnlyWhatWasHeard() {
        val day = at(2026, 11, 3, 10)
        val online = listOf(
            // Three short songs heard to the end…
            online("s1", "Curta 1", "Banda Curta", day, ms = 60_000),
            online("s2", "Curta 2", "Banda Curta", day + 1, ms = 60_000),
            online("s3", "Curta 3", "Banda Curta", day + 2, ms = 60_000),
            // …against a duo heard twice, written two ways: more time, fewer plays.
            online("l1", "Longa", "Henrique & Juliano", day + 3, ms = 400_000),
            online("l2", "Outra Longa", "Henrique e Juliano", day + 4, ms = 300_000),
            // Skipped past in seconds: neither a song nor an artist heard.
            online("k1", "Pulada", "Ninguém Ouviu", day + 5, ms = 3_000, skipped = true),
            online("k2", "Pulada 2", "Ninguém Ouviu Também", day + 6, ms = 2_000, skipped = true),
        )
        val r = Recaps.build(2026, emptyList(), emptyMap(), online, zone)

        // The duo is one artist, under the spelling heard the most, and its time puts it first.
        assertEquals(listOf("Henrique & Juliano", "Banda Curta"), r.topArtists.map { it.name })
        assertEquals(700_000L, r.topArtists.first().listenedMs)
        assertEquals(2, r.topArtists.first().plays)
        assertEquals(5, r.songs)
        assertEquals(2, r.artists)
        // The seconds skipped were still heard: the time keeps them.
        assertEquals(60_000L * 3 + 700_000L + 5_000L, r.listenedMs)
    }

    @Test fun theContradictionIsTheTwoGenresFurthestApartAndNeverPlaysTheSongOfTheYear() {
        val online = buildList {
            // MPB is the year (and its #1); metal and jazz a real part; pop right next to MPB.
            repeat(12) { add(online("mpb1", "Oceano", "Djavan", at(2026, 3, 1, 10))) }
            repeat(6) { add(online("mpb2", "Trem-Bala", "Ana Vilela", at(2026, 3, 2, 10))) }
            repeat(4) { add(online("metal", "Chop Suey!", "System of a Down", at(2026, 4, 2, 10))) }
            repeat(3) { add(online("pop", "Levitating", "Dua Lipa", at(2026, 5, 2, 10))) }
            // Too little to count.
            add(online("kids", "Galinha", "Galinha Pintadinha", at(2026, 5, 3, 10)))
        }
        val genres = mapOf("Djavan" to "MPB", "Ana Vilela" to "MPB", "System of a Down" to "Metal", "Dua Lipa" to "Pop", "Galinha Pintadinha" to "Infantil")
        val r = Recaps.build(2026, emptyList(), emptyMap(), online, zone, genreOf = { genres[it] })
        val c = r.contrast!!
        assertEquals("MPB", c.a.genre)
        assertEquals("Metal", c.b.genre)
        // MPB's song is the #2: the #1 waits for its own chapter.
        assertEquals("mpb2", c.a.song?.key)
        assertEquals("metal", c.b.song?.key)
        assertEquals(18f / 26f, c.a.share, 0.001f)
        // Neighbours only (MPB and pop): no contradiction.
        val near = Recaps.build(2026, emptyList(), emptyMap(), online.filter { it.videoId != "metal" }, zone, genreOf = { genres[it] })
        assertNull(near.contrast)
    }

    @Test fun thePassportCountsTheCountriesOfTheArtistsHeard() {
        val online = listOf(
            online("a", "A", "Djavan", at(2026, 3, 1, 10), ms = 600_000),
            online("b", "B", "Tribalistas", at(2026, 3, 1, 11), ms = 300_000),
            online("c", "C", "BTS", at(2026, 3, 1, 12), ms = 400_000),
            online("d", "D", "Unknown Band", at(2026, 3, 1, 13), ms = 900_000),
        )
        val where = mapOf("Djavan" to "BR", "Tribalistas" to "br", "BTS" to "KR")
        val r = Recaps.build(2026, emptyList(), emptyMap(), online, zone, countryOf = { where[it] })
        assertEquals(listOf("BR", "KR"), r.countries.map { it.code })
        assertEquals(900_000L, r.countries[0].listenedMs)
        assertEquals(listOf("Djavan", "Tribalistas"), r.countries[0].artists)
    }

    @Test fun theSongThatKidnappedYouIsTheMostRepeatedInOneDayButNeverTheSongOfTheYear() {
        val online = buildList {
            // The #1: many plays, but spread one a day.
            repeat(30) { add(online("top", "Top", "X", at(2026, 3, 1 + it % 28, 10))) }
            // Seven times on March 14th.
            repeat(7) { add(online("loop", "Loop", "Y", at(2026, 3, 14, 10 + it))) }
            // Four times on another day.
            repeat(4) { add(online("other", "Other", "Z", at(2026, 4, 2, 10 + it))) }
        }
        val r = Recaps.build(2026, emptyList(), emptyMap(), online, zone)
        assertEquals("top", r.topSongs.first().key)
        val h = r.hostage!!
        assertEquals("loop", h.song.key)
        assertEquals(7, h.dayPlays)
        assertEquals(java.time.LocalDate.of(2026, 3, 14), h.day)
        // Twice in a day kidnaps nobody.
        val calm = Recaps.build(2026, emptyList(), emptyMap(), online.filter { it.videoId == "top" } + listOf(online("x", "X", "W", at(2026, 5, 1, 10)), online("x", "X", "W", at(2026, 5, 1, 11))), zone)
        assertNull(calm.hostage)
    }

    @Test fun thePersonalityFollowsWhatTheYearShowsMost() {
        // Every play a new song, in the afternoon.
        val explorer = (0 until 40).map { online("s$it", "S$it", "Artist $it", at(2026, 3, 1 + it % 20, 15)) }
        val r = Recaps.build(2026, emptyList(), emptyMap(), explorer, zone)
        assertEquals(RecapPersonaType.EXPLORER, r.persona?.type)
        assertEquals(40, r.persona!!.count)
        assertEquals(0f, r.persona!!.night, 0.001f)
        // The same, late at night: the night says more.
        val night = (0 until 40).map { online("s$it", "S$it", "Artist $it", at(2026, 3, 1 + it % 20, 23)) }
        val n = Recaps.build(2026, emptyList(), emptyMap(), night, zone).persona!!
        assertEquals(RecapPersonaType.NIGHT, n.type)
        assertEquals(100, n.percent)
        assertEquals(1f, n.night, 0.001f)
        // One artist all day long, in the afternoon.
        val loyal = (0 until 40).map { online("l${it % 20}", "L", "Djavan", at(2026, 3, 1 + it % 20, 15)) }
        val p = Recaps.build(2026, emptyList(), emptyMap(), loyal, zone).persona!!
        assertEquals(RecapPersonaType.LOYAL, p.type)
        assertEquals(100, p.percent)
        assertEquals("Djavan", p.name)
        // Too little to say anything.
        assertNull(Recaps.build(2026, emptyList(), emptyMap(), night.take(5), zone).persona)
    }

    @Test fun allTimeTakesTheWholeHistory() {
        val online = listOf(
            online("old", "Antiga", "X", at(2019, 3, 1, 10)),
            online("new", "Nova", "Y", at(2026, 11, 1, 10)),
        )
        val r = Recaps.allTime(emptyList(), emptyMap(), online, zone)
        assertEquals(2, r.songs)
        assertEquals(360_000L, r.listenedMs)
    }
}
