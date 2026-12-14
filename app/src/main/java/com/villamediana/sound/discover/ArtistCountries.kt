package com.villamediana.sound.discover

import com.villamediana.sound.smart.normalizeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Where the artists the listener hears come from (the retrospective's passport): asked of Wikidata,
 * the open data behind Wikipedia, and kept on disk for [KEEP_MS]. Each name is searched (one short
 * call each, one after the other), then one query brings the country of every candidate of the batch
 * at once. Only a candidate that is a music artist counts (it has a MusicBrainz, Spotify, Apple Music
 * or Discogs id), so a footballer or a first name with the same name is never taken.
 */
class ArtistCountries(
    private val http: OkHttpClient,
    private val file: File,
    private val apiUrl: String = "https://www.wikidata.org/w/api.php",
    private val sparqlUrl: String = "https://query.wikidata.org/sparql",
    private val clock: () -> Long = System::currentTimeMillis,
    private val gapMs: Long = GAP_MS,
    private val retryMs: Long = RETRY_MS,
) {
    /** country = "" when Wikidata had no such artist, or no country for them (not asked again until it expires). */
    @Serializable
    private data class Entry(val country: String = "", val at: Long = 0)

    @Serializable
    private data class Match(val text: String? = null)

    @Serializable
    private data class Hit(val id: String = "", val label: String? = null, val match: Match? = null)

    @Serializable
    private data class Search(val search: List<Hit> = emptyList())

    @Serializable
    private data class Value(val value: String = "")

    @Serializable
    private data class Bindings(val bindings: List<Map<String, Value>> = emptyList())

    @Serializable
    private data class SparqlResult(val results: Bindings = Bindings())

    /** What Wikidata says of one candidate: whether it is a music artist, and its countries (ISO codes). */
    internal data class Facts(
        val music: Boolean = false,
        val citizenship: List<String> = emptyList(),
        val born: List<String> = emptyList(),
        val origin: List<String> = emptyList(),
        val formed: List<String> = emptyList(),
    )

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
     * or expired. A refusal is tried again after a pause; false when Wikidata still couldn't be asked
     * (offline): what was learned is kept and the rest waits for next time.
     */
    suspend fun learn(artists: List<Pair<String, String>>, max: Int = 20): Boolean = lock.withLock {
        val now = clock()
        val map = load()
        val missing = artists.filter { (key, _) -> map[key]?.let { now - it.at > KEEP_MS } ?: true }.take(max)
        if (missing.isEmpty()) return@withLock true
        var reached = true
        // Each name's candidates (music or not: the query says which), most likely first.
        val searched = ArrayList<Pair<Pair<String, String>, List<String>>>()
        for ((i, pair) in missing.withIndex()) {
            if (i > 0) delay(gapMs)
            val ids = patiently { search(pair.second) }
            if (ids == null) {
                reached = false
                break
            }
            searched += pair to ids
        }
        val all = searched.flatMap { it.second }.distinct()
        val facts = if (all.isEmpty()) emptyMap() else patiently { facts(all) }
        if (facts == null) {
            reached = false
        } else {
            for ((pair, ids) in searched) map[pair.first] = Entry(choose(ids, facts), now)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString<Map<String, Entry>>(map))
            }
        }
        reached
    }

    /** [call], tried again after a pause when Wikidata says no or can't be reached; null if it still can't. */
    private suspend fun <T> patiently(call: suspend () -> T?): T? {
        repeat(TRIES) { attempt ->
            if (attempt > 0) delay(retryMs * attempt)
            val result = try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (result != null) return result
        }
        return null
    }

    /** The ids of the entries named [name] (label or alias); null when Wikidata couldn't be asked. */
    private suspend fun search(name: String): List<String>? {
        val url = apiUrl.toHttpUrl().newBuilder()
            .addQueryParameter("action", "wbsearchentities")
            .addQueryParameter("search", name)
            .addQueryParameter("language", "pt")
            .addQueryParameter("uselang", "pt")
            .addQueryParameter("type", "item")
            .addQueryParameter("limit", SEARCH_LIMIT.toString())
            .addQueryParameter("format", "json")
            .build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { r -> if (!r.isSuccessful) null else candidates(r.body.string(), name) }
        }
    }

    /** What Wikidata says of each of [ids], in one query; null when it couldn't be asked. */
    private suspend fun facts(ids: List<String>): Map<String, Facts>? {
        val values = ids.filter { ID.matches(it) }.joinToString(" ") { "wd:$it" }
        val query = """
            SELECT ?item ?music ?cit ?born ?origin ?formed WHERE {
              VALUES ?item { $values }
              BIND(EXISTS { ?item wdt:P434|wdt:P1902|wdt:P2850|wdt:P1953 [] } AS ?music)
              OPTIONAL { ?item wdt:P27/wdt:P297 ?cit }
              OPTIONAL { ?item wdt:P19/wdt:P17/wdt:P297 ?born }
              OPTIONAL { ?item wdt:P495/wdt:P297 ?origin }
              OPTIONAL { ?item wdt:P740/wdt:P17/wdt:P297 ?formed }
            }
        """.trimIndent()
        val request = Request.Builder().url(sparqlUrl)
            .post(FormBody.Builder().add("query", query).add("format", "json").build())
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/sparql-results+json")
            .build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { r -> if (!r.isSuccessful) null else parseFacts(r.body.string()) }
        }
    }

    /** The ids of the search's results named like [name] (accents and case aside), in the search's order. */
    internal fun candidates(body: String, name: String): List<String> {
        val want = normalizeText(name).ifEmpty { return emptyList() }
        val hits = runCatching { json.decodeFromString(Search.serializer(), body).search }.getOrNull() ?: return emptyList()
        return hits.filter { h -> ID.matches(h.id) && (normalizeText(h.match?.text) == want || normalizeText(h.label) == want) }.map { it.id }
    }

    /** The query's rows gathered by candidate. */
    internal fun parseFacts(body: String): Map<String, Facts>? {
        val rows = runCatching { json.decodeFromString(SparqlResult.serializer(), body).results.bindings }.getOrNull() ?: return null
        val out = LinkedHashMap<String, Facts>()
        for (row in rows) {
            val id = row["item"]?.value?.substringAfterLast('/')?.takeIf { ID.matches(it) } ?: continue
            val was = out[id] ?: Facts()
            fun plus(list: List<String>, column: String): List<String> {
                val code = row[column]?.value?.let(::code) ?: return list
                return if (code in list) list else list + code
            }
            out[id] = was.copy(
                music = was.music || row["music"]?.value == "true",
                citizenship = plus(was.citizenship, "cit"),
                born = plus(was.born, "born"),
                origin = plus(was.origin, "origin"),
                formed = plus(was.formed, "formed"),
            )
        }
        return out
    }

    /**
     * The country of the first music artist among [ids]: the citizenship of where they were born when
     * they have several (Colombia for a Colombian with a Spanish passport), else their citizenship, a
     * band's country of origin or where it was formed. "" when none of them is a music artist, or it
     * has no country.
     */
    internal fun choose(ids: List<String>, facts: Map<String, Facts>): String {
        val f = ids.firstNotNullOfOrNull { id -> facts[id]?.takeIf { it.music } } ?: return ""
        return f.born.firstOrNull { it in f.citizenship }
            ?: f.citizenship.firstOrNull()
            ?: f.origin.firstOrNull()
            ?: f.formed.firstOrNull()
            ?: f.born.firstOrNull()
            ?: ""
    }

    private fun code(raw: String): String? = raw.trim().uppercase().takeIf { it.length == 2 && it.all(Char::isLetter) }

    companion object {
        const val KEEP_MS = 180L * 24 * 3_600_000L

        /** Between two searches: one after the other, never a burst. */
        const val GAP_MS = 250L

        /** A refusal waits this long, then twice as long, before giving up for now. */
        const val RETRY_MS = 2_000L
        private const val TRIES = 3
        private const val SEARCH_LIMIT = 7
        private val ID = Regex("Q[0-9]+")

        /** Wikidata asks for a name for whoever calls. */
        const val USER_AGENT = "FreeSong/1.0 ( https://github.com/Villamediana/FreeSong )"
    }
}
