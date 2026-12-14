package com.villamediana.sound.discover

import com.villamediana.sound.data.AudioQuality
import com.villamediana.sound.online.AudioStream
import com.villamediana.sound.online.CollectionDetail
import com.villamediana.sound.online.CollectionKind
import com.villamediana.sound.online.OnlineException
import com.villamediana.sound.online.RemoteCollection
import com.villamediana.sound.online.RemoteTrack
import com.villamediana.sound.online.ResolvedLink
import com.villamediana.sound.online.SearchFilter
import com.villamediana.sound.online.SearchPage
import com.villamediana.sound.online.YouTubeSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.Month
import java.time.ZoneOffset

class NewReleasesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun release(id: String, year: Int?, single: Boolean = true) =
        RemoteCollection(CollectionKind.ALBUM, "https://music.youtube.com/browse/MPREb_$id", "Release $id", "Artist", null, year = year, single = single)

    private fun artist(name: String) = RemoteCollection(CollectionKind.ARTIST, "https://music.youtube.com/channel/UC_${name.hashCode()}", name)

    /** Artist pages by url: what each artist has today (changed by the test between days). */
    private class FakeYouTube : YouTubeSource {
        val pages = HashMap<String, List<RemoteCollection>>()
        val asked = mutableListOf<String>()
        var offline = false

        override suspend fun artistReleases(url: String): List<RemoteCollection> {
            asked += url
            if (offline) throw OnlineException("offline", kind = OnlineException.Kind.NO_NETWORK)
            return pages[url].orEmpty()
        }
        override suspend fun search(query: String, filter: SearchFilter): SearchPage = throw UnsupportedOperationException()
        override suspend fun more(page: SearchPage) = page
        override suspend fun suggestions(query: String) = emptyList<String>()
        override suspend fun resolve(text: String) = ResolvedLink.Unsupported
        override suspend fun collection(url: String, kind: CollectionKind, limit: Int): CollectionDetail = throw UnsupportedOperationException()
        override suspend fun audioStream(videoId: String, quality: AudioQuality): AudioStream = throw UnsupportedOperationException()
        override suspend fun track(videoId: String): RemoteTrack = throw UnsupportedOperationException()
    }

    private val youTube = FakeYouTube()
    private var day = LocalDate.of(2026, 6, 10)
    private var favorites = listOf("anitta" to "Anitta", "djavan" to "Djavan")
    private val searched = mutableListOf<String>()
    private val artists = mapOf("Anitta" to artist("Anitta"), "Djavan" to artist("Djavan"), "Henrique & Juliano" to artist("Henrique e Juliano"))

    private fun store() = NewReleases(
        youTube = youTube,
        findArtist = { name -> searched += name; artists[name] ?: artist("$name Tribute Band") },
        favorites = { favorites },
        file = folder.root.resolve("new-releases.json"),
        clock = { day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() },
        zone = ZoneOffset.UTC,
        gapMs = 0,
    )

    @Test fun theFirstLookAnnouncesNothingThenWhatAppearsThisYearIs() = runBlocking {
        val anitta = artist("Anitta").url
        val djavan = artist("Djavan").url
        youTube.pages[anitta] = listOf(release("a1", 2026), release("a0", 2025, single = false))
        youTube.pages[djavan] = listOf(release("d0", 2024, single = false))
        // First look: what they already have is not news.
        assertEquals(emptyList<NewRelease>(), store().check())

        // Next day: Anitta has a new single, Djavan a new album; an old album surfaces too.
        day = day.plusDays(1)
        youTube.pages[anitta] = listOf(release("a2", 2026)) + youTube.pages[anitta]!!
        youTube.pages[djavan] = listOf(release("d1", 2026, single = false), release("old", 2019, single = false)) + youTube.pages[djavan]!!
        val found = store().check()
        assertEquals(listOf("Anitta" to "Release a2", "Djavan" to "Release d1"), found.map { it.artist to it.release.title })
        assertFalse(found[1].release.single)

        // The day after: nothing new, nothing told again; and the artist pages aren't searched again.
        day = day.plusDays(1)
        searched.clear()
        assertEquals(emptyList<NewRelease>(), store().check())
        assertEquals(emptyList<String>(), searched)
    }

    @Test fun onlyThePageOfTheSameArtistIsFollowed() = runBlocking {
        favorites = listOf("someone" to "Someone", "hj" to "Henrique & Juliano")
        youTube.pages[artist("Henrique e Juliano").url] = listOf(release("h1", 2026))
        store().check()
        // "Someone" only found "Someone Tribute Band": not followed (and not searched again for a month).
        assertEquals(listOf(artist("Henrique e Juliano").url), youTube.asked)
        day = day.plusDays(1)
        searched.clear()
        store().check()
        assertEquals(emptyList<String>(), searched)
        day = day.plusDays(31)
        store().check()
        assertEquals(listOf("Someone"), searched)
    }

    @Test fun offlineNothingIsLearnedAndNothingIsLost() = runBlocking {
        val anitta = artist("Anitta").url
        youTube.pages[anitta] = listOf(release("a1", 2026))
        store().check()
        day = day.plusDays(1)
        youTube.pages[anitta] = listOf(release("a2", 2026), release("a1", 2026))
        youTube.offline = true
        assertEquals(emptyList<NewRelease>(), store().check())
        // Back online: the release missed while offline is still news.
        youTube.offline = false
        assertEquals(listOf("Release a2"), store().check().map { it.release.title })
    }

    @Test fun anArtistComingBackDoesNotAnnounceTheirWholeDiscography() = runBlocking {
        val djavan = artist("Djavan").url
        youTube.pages[djavan] = listOf(release("d1", 2026, single = false))
        store().check()
        // Djavan leaves the favourites for a while, then comes back: what was seen is remembered.
        favorites = listOf("anitta" to "Anitta")
        day = day.plusDays(20)
        store().check()
        favorites = listOf("djavan" to "Djavan")
        day = day.plusDays(1)
        assertEquals(emptyList<NewRelease>(), store().check())
    }

    @Test fun freshIsUnseenAndFromThisYearInJanuaryLastYearToo() {
        val seen = listOf(release("old", 2026).url)
        val page = listOf(release("old", 2026), release("new", 2026), release("dec", 2025), release("noyear", null), release("new", 2026))
        assertEquals(listOf("Release new"), NewReleases.fresh(seen, page, 2026, Month.JUNE).map { it.title })
        assertEquals(listOf("Release new", "Release dec"), NewReleases.fresh(seen, page, 2026, Month.JANUARY).map { it.title })
        assertEquals(emptyList<RemoteCollection>(), NewReleases.fresh(null, page, 2026, Month.JUNE))
    }

    @Test fun theSameArtistAsideFromAccentsCaseAndConnectors() {
        assertTrue(NewReleases.sameArtist("Henrique e Juliano", "Henrique & Juliano"))
        assertTrue(NewReleases.sameArtist("MATUÊ", "Matue"))
        assertTrue(NewReleases.sameArtist("Simon y Garfunkel", "Simon & Garfunkel"))
        assertFalse(NewReleases.sameArtist("Anitta Tribute Band", "Anitta"))
        assertFalse(NewReleases.sameArtist("", ""))
    }
}
