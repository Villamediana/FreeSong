package com.villamediana.sound.smart

import com.villamediana.sound.data.asTransientTrack
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.online.RemoteTrack
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/**
 * "Feitos pra você": up to [MAX_MIXES] mixes, one per genre you are listening to now — what you
 * have heard these days (on the phone and streamed) and in this part of the day, not how many
 * songs of it the library holds. Each one takes your songs of that genre and new ones in the same
 * style: the YouTube Music radios of several of its songs are compared, and the songs (and
 * artists) they agree on are the style's core — a radio that goes off on its own counts less. Your
 * songs heard lately and the ones that fit this moment come first. Made again each 6-hour period
 * (the morning's mixes aren't the night's): the next ones bring other songs — of yours and new —
 * because what a mix showed in the last days counts less, the radios start from other songs of
 * yours and a little chance moves the rest. A heart is one sign among the others (what you really
 * listen to says more). Pure: the radios come in from outside.
 */
object MadeForYou {
    const val MAX_MIXES = 3
    /** Your songs in a mix: about one in four, the rest is new. */
    const val OWN = 14
    /** New songs in a mix. */
    const val NEW = 40
    /** Songs whose radios bring the new ones. */
    const val SEEDS = 5
    /** At most this many new songs by one artist. */
    const val PER_ARTIST = 3
    const val PREFIX = "foryou:"

    /** Your songs considered for a mix (best first); the ones closest to its style are kept. */
    private const val POOL = 60
    /** How far up a song of yours moves when its artist is in the mix's style. */
    private const val FIT_LIFT = 12
    /** What a heart adds to a song of yours (listening to it lately adds more). */
    private const val LIKED = 1.0
    /** How much chance moves your songs from one day to the next. */
    private const val CHANCE = 2.5
    /** How far down a song of yours goes for having been in a mix yesterday (less each day). */
    private const val SEEN = 3.0
    /** The radios start from [SEEDS] of this many of your best songs of the genre (one per artist), drawn each day. */
    private const val SEED_POOL = 12
    /** How much chance moves a new song (what the radios agree on still leads). */
    private const val CHANCE_NEW = 0.5
    /** How far up a song of yours heard in the last days moves (less the longer ago: [RECENT_HALF_LIFE_MS]). */
    private const val RECENT = 2.0
    private const val RECENT_HALF_LIFE_MS = 5L * DAY_MS
    /** How far a song of yours moves for fitting this moment (the part of the day, the place: [Taste.fit]). */
    private const val FIT = 3.0
    /** What decides the genres: how hot they are these days, the taste of the moment (streamed songs too), the plays of the month, the library. */
    private const val GENRE_HEAT = 0.4
    private const val GENRE_TASTE = 0.35
    private const val GENRE_PLAYS = 0.15
    private const val GENRE_SIZE = 0.10
    /** How much more a new song by an artist you like counts (a share of how close it is to the style). */
    private const val TASTE_NEW = 0.3

    /** What a mix is made of before its new songs arrive. */
    data class Plan(
        val id: String,
        /** The genre's name as the library writes it; null = the whole library (no genres known). */
        val genre: String?,
        /** Your songs of the genre, best first (up to [POOL]); [assemble] keeps [OWN] of them. */
        val own: List<Track>,
        /** Songs whose radio brings the new ones (they have a YouTube id), several artists. */
        val seeds: List<Track>,
    )

    data class Labels(val title: (String) -> String, val untitled: String, val subtitle: (String) -> String)

    /**
     * The period's plans: the genres you are into now ([genreTaste]: the taste of the moment, from
     * everything heard, streamed songs too — genre name → 0..1; and your songs of each heard these
     * days), in each the songs of yours you've been listening to and the ones of this moment first
     * — the ones a mix had in the last days ([seen]: [shownKey] → 0..1) further down, so they take
     * turns. [day] seeds the chance (the period the mixes are made for: a 6-hour slot).
     */
    fun plan(
        library: List<Track>,
        taste: Taste,
        day: Long,
        seen: Map<String, Double> = emptyMap(),
        genreTaste: (String) -> Double = { 0.0 },
    ): List<Plan> {
        val songs = library.distinctBy(::shownKey)
        if (songs.isEmpty()) return emptyList()
        fun plays(t: Track) = taste.recentPlays[t.id] ?: 0
        fun heat(t: Track) = t.lastPlayedAt?.let { 0.5.pow((taste.now - it).coerceAtLeast(0).toDouble() / RECENT_HALF_LIFE_MS) } ?: 0.0
        fun fit(t: Track) = ln((taste.fit[t.id] ?: 1.0).coerceAtLeast(0.05))
        fun score(t: Track, rnd: Random) =
            (if (t.liked) LIKED else 0.0) + 2.0 * ln(1.0 + plays(t)) + 0.5 * ln(1.0 + t.playCount) +
                RECENT * heat(t) + FIT * fit(t) +
                rnd.nextDouble() * CHANCE - SEEN * (seen[shownKey(t)] ?: 0.0)

        fun build(key: String, genre: String?, list: List<Track>): Plan {
            val rnd = Random(key.hashCode().toLong() * 1_000_003L + day)
            val ranked = list.map { it to score(it, rnd) }.sortedByDescending { it.second }.map { it.first }
            return Plan(PREFIX + key, genre, ranked.take(POOL), seedsOf(ranked, rnd))
        }

        val byGenre = songs.filter { !it.genre.isNullOrBlank() }.groupBy { it.genre!!.trim().lowercase() }
        // Not the genre with the most songs in the library: the ones being heard now lead.
        val heatOf = byGenre.mapValues { (_, v) -> v.sumOf(::heat) }
        val playsOf = byGenre.mapValues { (_, v) -> v.sumOf(::plays).toDouble() }
        val tasteOf = byGenre.mapValues { (key, v) -> genreTaste(v.firstOrNull()?.genre?.trim() ?: key).coerceIn(0.0, 1.0) }
        fun share(m: Map<String, Double>, key: String) = m.values.maxOrNull()?.takeIf { it > 0 }?.let { (m[key] ?: 0.0) / it } ?: 0.0
        val biggest = (byGenre.values.maxOfOrNull { it.size } ?: 1).toDouble()
        val genreScore = byGenre.mapValues { (key, v) ->
            GENRE_HEAT * share(heatOf, key) + GENRE_TASTE * share(tasteOf, key) + GENRE_PLAYS * share(playsOf, key) + GENRE_SIZE * v.size / biggest
        }
        val plans = byGenre.entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Track>>> { genreScore.getValue(it.key) }.thenBy { it.key })
            .take(MAX_MIXES)
            .map { (key, list) ->
                val name = list.groupingBy { it.genre!!.trim() }.eachCount().maxByOrNull { it.value }!!.key
                build(slug(key), name, list)
            }
            .filter { it.seeds.isNotEmpty() || it.own.size >= 2 }
        // No genres known (or none to start a radio from): one mix of the whole library.
        return plans.ifEmpty { listOf(build("all", null, songs)) }
    }

    /** How a song of yours is remembered as shown: by its YouTube id, or its own when it has none. */
    fun shownKey(t: Track): String = t.videoId ?: "t:${t.id}"

    /**
     * The songs to start radios from: [SEEDS] drawn from the best [SEED_POOL] (one per artist:
     * more of the style), then the rest — not the same five every day, so not the same radios.
     */
    private fun seedsOf(ranked: List<Track>, rnd: Random): List<Track> {
        val withId = ranked.filter { it.videoId != null }
        val first = withId.distinctBy { artistKey(it.artist) }.take(SEED_POOL).shuffled(rnd).take(SEEDS)
        return (first + withId.filterNot { it in first }).take(SEEDS)
    }

    /**
     * The new songs, in the mix's style: a song gets points from every radio it is in (more the
     * earlier it comes, i.e. the closer to that radio's song), and an artist several radios agree
     * on gets more. A radio whose artists the others don't share (a song off the style) weighs
     * less. None you have, no song twice (another upload of it either), at most [PER_ARTIST] per
     * artist, at most [count]; the best fits first. What was suggested in the last days ([seen]:
     * video id → 0..1) counts less, and a little chance ([rnd]) moves the rest.
     */
    fun pickNew(
        radios: List<List<RemoteTrack>>,
        inLibrary: Set<String>,
        count: Int = NEW,
        seen: Map<String, Double> = emptyMap(),
        rnd: Random? = null,
        /** The taste of the moment: artists you like count a little more ([TASTE_NEW]), what you avoid stays out. */
        taste: TasteProfile? = null,
    ): List<RemoteTrack> {
        val lists = radios.map { r -> r.distinctBy { it.videoId } }.filter { it.isNotEmpty() }
        if (lists.isEmpty() || count <= 0) return emptyList()
        val artistsOf = lists.map { r -> r.mapTo(HashSet()) { artistKey(it.artist) } }
        val weights = lists.indices.map { i ->
            if (lists.size == 1) return@map 1.0
            val others = HashSet<String>().apply { artistsOf.forEachIndexed { j, a -> if (j != i) addAll(a) } }
            val shared = artistsOf[i].count { it in others }.toDouble() / artistsOf[i].size.coerceAtLeast(1)
            0.35 + 0.65 * shared
        }
        val radiosWith = HashMap<String, Int>()
        artistsOf.forEach { set -> set.forEach { a -> radiosWith.merge(a, 1, Int::plus) } }

        val score = HashMap<String, Double>()
        val found = LinkedHashMap<String, RemoteTrack>()
        lists.forEachIndexed { i, r ->
            r.forEachIndexed { pos, t ->
                if (t.videoId in inLibrary || taste?.avoids(t.videoId, t.artist) == true) return@forEachIndexed
                found.putIfAbsent(t.videoId, t)
                score.merge(t.videoId, weights[i] * (1.5 - pos.toDouble() / r.size), Double::plus)
            }
        }
        val firstSeen = found.keys.withIndex().associate { (i, id) -> id to i }
        val total = found.values.associate { t ->
            val close = score.getValue(t.videoId) + 0.4 * ((radiosWith[artistKey(t.artist)] ?: 1) - 1)
            val liked = 1.0 + TASTE_NEW * (taste?.affinityOf(t.artist) ?: 0.0)
            t.videoId to close * liked * Picks.fresh(seen[t.videoId]) + (rnd?.nextDouble() ?: 0.0) * CHANCE_NEW
        }
        val ranked = found.values.sortedWith(compareByDescending<RemoteTrack> { total.getValue(it.videoId) }.thenBy { firstSeen.getValue(it.videoId) })

        val perArtist = HashMap<String, Int>()
        val songs = HashSet<String>()
        val out = ArrayList<RemoteTrack>(count)
        for (t in ranked) {
            if (out.size >= count) break
            val artist = artistKey(t.artist)
            if ((perArtist[artist] ?: 0) >= PER_ARTIST) continue
            if (!songs.add(artist + "|" + com.villamediana.sound.online.CoverMatch.key(t.title))) continue
            perArtist.merge(artist, 1, Int::plus)
            out += t
        }
        return out
    }

    /**
     * The mix: [OWN] of your songs — the ones whose artists are in the new songs' style move up —
     * woven with the new ones (yours lead), never the same artist twice in a row when avoidable.
     */
    fun assemble(plan: Plan, new: List<RemoteTrack>, labels: Labels): Mix {
        val style = new.mapTo(HashSet()) { artistKey(it.artist) }
        val own = if (style.isEmpty()) {
            plan.own.take(OWN)
        } else {
            plan.own.withIndex()
                .sortedBy { (i, t) -> if (artistKey(t.artist) in style) i - FIT_LIFT else i }
                .map { it.value }
                .take(OWN)
        }
        val order = apart(SmartMixes.interleave(own, new.map { it.asTransientTrack() }))
        val artists = order.map { com.villamediana.sound.stats.Recaps.mainArtist(it.artist) }.filter { it.isNotBlank() }.distinct().take(3)
        val covers = SmartMixes.coversOf(order)
        return Mix(
            id = plan.id,
            title = plan.genre?.let(labels.title) ?: labels.untitled,
            subtitle = labels.subtitle(artists.joinToString(", ")),
            kind = Mix.Kind.GENRE,
            tracks = order,
            covers = covers,
            tint = own.firstNotNullOfOrNull { it.accentColor },
        )
    }

    /** The "Pra agora" mix's id (a card of "Feitos pra você", first in the row). */
    const val MOMENT_ID = PREFIX + "moment"

    /** The words of the "Pra agora" mix: its title for the moment, and its subtitle from the artists. */
    data class MomentLabels(val title: (DnaMoment, List<String>) -> String, val subtitle: (String) -> String)

    /**
     * "Pra agora": your songs that fit this moment best (the part of the day, the weekday or the
     * weekend, the place, the friends along) with new ones in their style in between.
     */
    fun assembleMoment(plan: MomentPlan, labels: MomentLabels): Mix {
        val order = apart(SmartMixes.interleave(plan.own, plan.new.map { it.asTransientTrack() }))
        val artists = order.map { com.villamediana.sound.stats.Recaps.mainArtist(it.artist) }.filter { it.isNotBlank() }.distinct().take(3)
        return Mix(
            id = MOMENT_ID,
            title = labels.title(plan.moment, plan.people),
            subtitle = labels.subtitle(artists.joinToString(", ")),
            kind = Mix.Kind.MOMENT,
            tracks = order,
            covers = SmartMixes.coversOf(order),
            tint = plan.own.firstNotNullOfOrNull { it.accentColor },
        )
    }

    /** Keeps the order but moves a song down a little when its artist just played. */
    internal fun apart(order: List<Track>): List<Track> {
        val left = order.toMutableList()
        val out = ArrayList<Track>(order.size)
        while (left.isNotEmpty()) {
            val prev = out.lastOrNull()?.let { artistKey(it.artist) }
            val at = left.indices.take(4).firstOrNull { artistKey(left[it].artist) != prev } ?: 0
            out += left.removeAt(at)
        }
        return out
    }

    private fun artistKey(artist: String) = com.villamediana.sound.stats.Recaps.mainArtist(artist).lowercase()

    private fun slug(key: String) = key.replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "genre" }
}
