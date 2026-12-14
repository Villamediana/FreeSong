package com.villamediana.sound.stats

import com.villamediana.sound.data.LibraryRepository
import com.villamediana.sound.discover.ArtistCountries
import com.villamediana.sound.discover.ArtistGenres
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the retrospective knows about the year's artists beyond the plays: their genre (iTunes, see
 * [ArtistGenres]) and their country (MusicBrainz, see [ArtistCountries]), by artist key. [warm]
 * learns the year's most heard artists in the background, from the Início's card on, so the story
 * finds them known when it opens.
 */
class RecapFacts(
    private val library: LibraryRepository,
    private val artistGenres: ArtistGenres,
    private val artistCountries: ArtistCountries,
    private val scope: CoroutineScope,
) {
    private val _genres = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _countries = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _loaded = MutableStateFlow(false)

    /** Artist key ([key]) → genre name. */
    val genres: StateFlow<Map<String, String>> = _genres

    /** Artist key ([key]) → country code ("BR"). */
    val countries: StateFlow<Map<String, String>> = _countries

    /** What was learned before (on disk) is in [genres] and [countries]. */
    val loaded: StateFlow<Boolean> = _loaded

    private var job: Job? = null

    /** Loads what is known and learns the rest of [year]'s most heard artists (once at a time). */
    fun warm(year: Int) {
        if (job?.isActive == true) return
        job = scope.launch {
            refresh()
            _loaded.value = true
            val artists = runCatching { topArtists(year) }.getOrDefault(emptyList())
            if (artists.isEmpty()) return@launch
            val pairs = artists.map { key(it) to it }
            // Genres first (quick, and the contradiction needs them), then the countries, a few at a time.
            repeat(LEARN_ROUNDS) {
                if (artistGenres.missing(pairs) == 0) return@repeat
                runCatching { artistGenres.learn(pairs, BATCH) }
                _genres.value = artistGenres.known()
            }
            repeat(LEARN_ROUNDS) {
                if (artistCountries.missing(pairs) == 0) return@launch
                val reached = runCatching { artistCountries.learn(pairs, BATCH) }.getOrDefault(false)
                _countries.value = artistCountries.known()
                if (!reached) return@launch
            }
        }
    }

    private suspend fun refresh() {
        _genres.value = runCatching { artistGenres.known() }.getOrDefault(emptyMap())
        _countries.value = runCatching { artistCountries.known() }.getOrDefault(emptyMap())
    }

    /** [year]'s artists by time heard, most first (up to [ARTISTS]), as credited. */
    private suspend fun topArtists(year: Int): List<String> {
        val span = Recaps.span(year)
        val tracks = library.tracks.first().associateBy { it.id }
        val heard = HashMap<String, Pair<String, Long>>()
        fun add(artist: String, ms: Long) {
            val name = Recaps.creditedArtist(artist)
            if (name.isEmpty()) return
            val k = Recaps.artistKey(name)
            val was = heard[k]
            heard[k] = (was?.first ?: name) to ((was?.second ?: 0L) + ms)
        }
        for (e in library.playEventsListSince(span.first)) {
            if (e.playedAt !in span) continue
            tracks[e.trackId]?.let { add(it.artist, e.listenedMs) }
        }
        for (p in library.onlinePlaysListSince(span.first)) {
            if (p.playedAt in span) add(p.artist, p.listenedMs)
        }
        return heard.values.sortedByDescending { it.second }.take(ARTISTS).map { it.first }
    }

    companion object {
        /** The artists learned for a retrospective: the passport's countries come from them. */
        const val ARTISTS = 60
        private const val BATCH = 6
        private const val LEARN_ROUNDS = ARTISTS / BATCH + 1

        /** The key both stores use for an artist (the genre store's own). */
        fun key(artist: String): String = com.villamediana.sound.smart.artistKey(artist)
    }
}
