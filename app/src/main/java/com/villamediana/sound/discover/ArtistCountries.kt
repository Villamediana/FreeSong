package com.villamediana.sound.discover

import com.villamediana.sound.smart.normalizeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Where the artists the listener hears come from (the retrospective's passport): asked once per
 * artist of MusicBrainz, the open music encyclopedia, and kept on disk for [KEEP_MS]. One call a
 * second at most, as MusicBrainz asks; the most listened artists first.
 */
class ArtistCountries(
    private val http: OkHttpClient,
    private val file: File,
    private val baseUrl: String = "https://musicbrainz.org",
    private val clock: () -> Long = System::currentTimeMillis,
    private val gapMs: Long = GAP_MS,
) {
    /** country = "" when MusicBrainz had no such artist, or no country for them (not asked again until it expires). */
    @Serializable
    private data class Entry(val country: String = "", val at: Long = 0)

    @Serializable
    private data class Area(@SerialName("iso-3166-1-codes") val codes: List<String> = emptyList())

    @Serializable
    private data class Alias(val name: String? = null)

    @Serializable
    private data class MbArtist(
        val name: String? = null,
        val score: Int = 0,
        val country: String? = null,
        val area: Area? = null,
        val aliases: List<Alias> = emptyList(),
    )

    @Serializable
    private data class MbArtists(val artists: List<MbArtist> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val lock = Mutex()
    private var cache: MutableMap<String, Entry>? = null

    private suspend fun load(): MutableMap<String, Entry> = cache ?: withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<Map<String, Entry>>(file.readText()).toMutableMap() }.getOrDefault(mutableMapOf())
    }.also { cache = it }

    /** Artist key → country (ISO 3166 code, "BR"), for the artists already known. */
    suspend fun known(): Map<String, String> = lock.withLock {
        load().filterValues { it.country.isNotBlank() }.mapValues { it.value.country }
    }

    /** How many of [artists] (key → name) were never asked, or long ago. */
    suspend fun missing(artists: List<Pair<String, String>>): Int = lock.withLock {
        val now = clock()
        val map = load()
        artists.count { (key, _) -> map[key]?.let { now - it.at > KEEP_MS } ?: true }
    }

    /**
     * Looks up up to [max] of [artists] (key → name as written, most listened first) not known yet
     * or expired. False when MusicBrainz couldn't be asked (offline): the rest waits for next time.
     */
    suspend fun learn(artists: List<Pair<String, String>>, max: Int = 6): Boolean = lock.withLock {
        val now = clock()
        val map = load()
        val missing = artists.filter { (key, _) -> map[key]?.let { now - it.at > KEEP_MS } ?: true }.take(max)
        if (missing.isEmpty()) return@withLock true
        var reached = true
        for ((i, pair) in missing.withIndex()) {
            val (key, name) = pair
            if (i > 0) delay(gapMs)
            val country = try {
                lookup(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (country == null) {
                reached = false
                break
            }
            map[key] = Entry(country, now)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString<Map<String, Entry>>(map))
            }
        }
        reached
    }

    /** The artist's country ("" = unknown); null when MusicBrainz couldn't be asked. */
    private suspend fun lookup(name: String): String? {
        val quoted = name.replace("\\", "\\\\").replace("\"", "\\\"")
        val url = "$baseUrl/ws/2/artist/".toHttpUrl().newBuilder()
            .addQueryParameter("query", "artist:\"$quoted\"")
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "5")
            .build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { r -> if (!r.isSuccessful) null else pick(r.body.string(), name) }
        }
    }

    /**
     * The country of the best result named like [name] (accents and case aside, or one of its
     * aliases); "" when none is, or it has no country. Regions ("XW" worldwide, "XE" Europe) don't count.
     */
    internal fun pick(body: String, name: String): String {
        val want = normalizeText(name)
        val results = runCatching { json.decodeFromString(MbArtists.serializer(), body).artists }.getOrDefault(emptyList())
        val match = results.filter { it.score >= MIN_SCORE }.firstOrNull { a ->
            normalizeText(a.name) == want || a.aliases.any { normalizeText(it.name) == want }
        } ?: return ""
        val code = match.country?.takeIf { it.isNotBlank() } ?: match.area?.codes?.firstOrNull()
        return code?.uppercase()?.takeIf { it.length == 2 && it.all(Char::isLetter) && !it.startsWith("X") }.orEmpty()
    }

    companion object {
        const val KEEP_MS = 180L * 24 * 3_600_000L

        /** MusicBrainz asks for one call a second, and a name for whoever calls. */
        const val GAP_MS = 1_100L
        const val USER_AGENT = "FreeSong/1.0 ( https://github.com/Villamediana/FreeSong )"
        private const val MIN_SCORE = 85
    }
}
