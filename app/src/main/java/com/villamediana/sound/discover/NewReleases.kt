package com.villamediana.sound.discover

import com.villamediana.sound.online.OnlineException
import com.villamediana.sound.online.RemoteCollection
import com.villamediana.sound.online.YouTubeSource
import com.villamediana.sound.smart.normalizeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.Month
import java.time.ZoneId

/** A release that just came out from an artist the listener follows (by listening). */
data class NewRelease(val artist: String, val release: RemoteCollection)

/**
 * "Lançamentos": the listener never presses "seguir". The artists they listen to the most (the
 * taste profile's, [favorites]) are followed by themselves; once a day each one's artist page is
 * read and what wasn't there the day before, from this year, is a new song or album to tell about.
 * The first look at an artist only learns what they already have (nothing old is announced), and
 * an artist that leaves the favourites keeps what was seen, so coming back doesn't announce
 * their whole discography.
 */
class NewReleases(
    private val youTube: YouTubeSource,
    /** The artist page for a name (searched once, then kept: [DiscoverRepository.findArtist]). */
    private val findArtist: suspend (String) -> RemoteCollection?,
    /** The followed artists, most loved first: key → name as written. */
    private val favorites: suspend () -> List<Pair<String, String>>,
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val gapMs: Long = GAP_MS,
) {
    @Serializable
    private data class Followed(
        /** Their artist page; null when the search found nobody with that name (asked again after [RETRY_UNFOUND_MS]). */
        val url: String? = null,
        /** The releases already seen on it (their urls). */
        val seen: List<String> = emptyList(),
        val at: Long = 0,
    )

    @Serializable
    private data class State(val artists: Map<String, Followed> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val lock = Mutex()

    private suspend fun load(): State = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(State.serializer(), file.readText()) }.getOrDefault(State())
    }

    private suspend fun save(state: State) = withContext(Dispatchers.IO) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(State.serializer(), state))
            tmp.renameTo(file)
        }
    }

    /**
     * Reads the followed artists' pages and returns what came out since the last look, the most
     * loved artists first. Offline, it stops where it got (what was read is kept).
     */
    suspend fun check(): List<NewRelease> = lock.withLock {
        val now = clock()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val follow = favorites().distinctBy { it.first }.take(MAX_ARTISTS)
        val artists = load().artists.toMutableMap()
        val found = ArrayList<NewRelease>()
        for ((i, pair) in follow.withIndex()) {
            val (key, name) = pair
            if (i > 0) delay(gapMs)
            val was = artists[key]
            val url = when {
                was?.url != null -> was.url
                was != null && now - was.at < RETRY_UNFOUND_MS -> continue
                else -> try {
                    findArtist(name)?.takeIf { sameArtist(it.title, name) }?.url
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (offline(e)) break else continue
                }
            }
            if (url == null) {
                artists[key] = Followed(null, was?.seen.orEmpty(), now)
                continue
            }
            val releases = try {
                youTube.artistReleases(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (offline(e)) break else continue
            }
            if (releases.isEmpty()) continue
            fresh(was?.seen, releases, today.year, today.month).mapTo(found) { NewRelease(name, it) }
            artists[key] = Followed(url, (releases.map { it.url } + was?.seen.orEmpty()).distinct().take(MAX_SEEN), now)
        }
        // Artists not heard of for long go (their page is looked up again if they come back).
        val keep = follow.mapTo(HashSet()) { it.first }
        artists.entries.removeAll { (k, f) -> k !in keep && now - f.at > FORGET_MS }
        save(State(artists))
        found.distinctBy { it.release.url }
    }

    companion object {
        /** Songs heard to the end (or hearted) before an artist is followed: one lucky play is not a taste. */
        const val MIN_EVIDENCE = 3

        /** How many of the favourite artists are followed. */
        const val MAX_ARTISTS = 30

        /** Releases remembered per artist (an artist page shows ~20). */
        const val MAX_SEEN = 120

        /** Between two artist pages: one after the other, never a burst. */
        const val GAP_MS = 700L

        const val RETRY_UNFOUND_MS = 30L * 24 * 3_600_000
        const val FORGET_MS = 365L * 24 * 3_600_000

        /**
         * What is new on an artist's page: releases not [seen] before, from this year (in January,
         * last year's too: a December release seen in the first days of the year). Nothing on the
         * first look ([seen] null): what the artist already had is not news. A release without a
         * year doesn't count (an old one surfacing would be announced as new).
         */
        fun fresh(seen: List<String>?, releases: List<RemoteCollection>, year: Int, month: Month): List<RemoteCollection> {
            if (seen == null) return emptyList()
            val known = seen.toHashSet()
            val since = if (month == Month.JANUARY) year - 1 else year
            return releases.filter { it.url !in known && (it.year ?: 0) >= since }.distinctBy { it.url }
        }

        /** The page found is the artist listened to ("Henrique & Juliano" = "Henrique e Juliano"; accents and case aside). */
        fun sameArtist(found: String, wanted: String): Boolean {
            fun words(s: String) = normalizeText(s).split(' ').filter { it.isNotEmpty() && it !in CONNECTORS }
            val a = words(found)
            return a.isNotEmpty() && a == words(wanted)
        }

        private val CONNECTORS = setOf("and", "e", "y", "x")

        private fun offline(e: Exception): Boolean =
            (e as? OnlineException)?.kind.let { it == OnlineException.Kind.NO_NETWORK || it == OnlineException.Kind.RATE_LIMITED } ||
                e is java.io.IOException
    }
}
