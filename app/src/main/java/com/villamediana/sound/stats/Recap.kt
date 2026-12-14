package com.villamediana.sound.stats

import com.villamediana.sound.data.db.OnlinePlay
import com.villamediana.sound.data.db.PlayEvent
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.online.RemoteTrack
import com.villamediana.sound.online.YouTubeLinks
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId


/** A song of the ranking: a library one ([track]) or one heard online ([remote]). */
data class RecapSong(
    val key: String,
    val title: String,
    val artist: String,
    val cover: String?,
    val plays: Int,
    val listenedMs: Long,
    val track: Track? = null,
    val remote: RemoteTrack? = null,
)

/** A cover on the opening's wall: [seed] draws the placeholder when there is no picture. */
data class RecapCover(val cover: String?, val seed: String)

data class RecapArtist(val name: String, val cover: String?, val plays: Int, val listenedMs: Long)

/** One side of the year's contradiction: a genre, its share of the plays whose genre is known, a song of it. */
data class RecapGenreSide(val genre: String, val share: Float, val song: RecapSong?)

/** The two genres heard that sit furthest apart. */
data class RecapContrast(val a: RecapGenreSide, val b: RecapGenreSide)

/** A country the year's music came from: its code ("BR"), the time heard, its most heard artists. */
data class RecapCountry(val code: String, val listenedMs: Long, val artists: List<String>)

/** The song played the most times in a single day (never the song of the year: that one is the finale). */
data class RecapHostage(val song: RecapSong, val dayPlays: Int, val day: LocalDate)

/** The listener as their year tells it. */
enum class RecapPersonaType { EXPLORER, LOYAL, NIGHT, EARLY, ENERGY, CALM, ECLECTIC, REPEAT }

/**
 * The personality: its [type], and where the listener sits on three scales, 0..1 — [explorer]
 * (always the same songs → always new ones), [night] (day → night), [energy] (calm → intense).
 * [percent], [count] and [name] are the numbers its line tells.
 */
data class RecapPersona(
    val type: RecapPersonaType,
    val explorer: Float,
    val night: Float,
    val energy: Float,
    val percent: Int = 0,
    val count: Int = 0,
    val name: String = "",
)

data class Recap(
    /** The year it sums up. */
    val year: Int,
    val listenedMs: Long = 0,
    /** Listens that were not skipped. */
    val plays: Int = 0,
    val songs: Int = 0,
    val artists: Int = 0,
    val topSongs: List<RecapSong> = emptyList(),
    val topArtists: List<RecapArtist> = emptyList(),
    /** Only library songs carry a genre. */
    val topGenre: String? = null,
    /** 0–23, the hour with the most listening. */
    val favoriteHour: Int? = null,
    val favoriteDay: DayOfWeek? = null,
    /** Listening per month, January first (12 values; December holds the music year's two ends). */
    val months: List<Long> = List(12) { 0L },
    /** Days with any listening. */
    val daysListened: Int = 0,
    /** The most days in a row with listening. */
    val longestStreak: Int = 0,
    /** The first song of the year (the first one not skipped) and when it played. */
    val firstSong: RecapSong? = null,
    val firstAt: Long? = null,
    /** The day with the most listening, how much, and that day hour by hour (24 values). */
    val topDay: LocalDate? = null,
    val topDayMs: Long = 0,
    val topDayHours: List<Long> = emptyList(),
    /** Covers of the year's most played songs (the opening's wall), most played first. */
    val covers: List<RecapCover> = emptyList(),
    /** The top artist's most played songs (up to two), most played first: their chapter's music. */
    val artistSongs: List<RecapSong> = emptyList(),
    /** The two genres furthest apart that both had a real place in the year. */
    val contrast: RecapContrast? = null,
    /** The countries the music came from, most heard first (only artists whose country is known). */
    val countries: List<RecapCountry> = emptyList(),
    /** The song repeated the most in one day. */
    val hostage: RecapHostage? = null,
    val persona: RecapPersona? = null,
) {
    val empty: Boolean get() = listenedMs <= 0L
}

/**
 * Your year in music, once a year and the same days for everyone: from December 10th through
 * January 1st (gone on the 2nd). The music year closes when it arrives: [year]'s retrospective
 * counts from December 10th of the year before up to December 9th, and what plays from the 10th on
 * already counts for the next one (so it stays the same all the time it is shown). Library listens
 * (play_events) and online ones (online_plays) together; a song heard online and later downloaded
 * counts as one (same YouTube id).
 */
object Recaps {
    const val TOP = 5

    /** How many covers the opening's wall gets. */
    const val WALL = 30

    /** The day the retrospective arrives, every December. */
    const val OPENS_ON_DECEMBER = 10

    /** It only shows with more than this much heard in the year: a story needs something to tell. */
    const val MIN_LISTENED_MS = 5L * 60 * 60 * 1000

    /**
     * The year the retrospective shows at [now]: this year from December 10th to the 31st, last year
     * on January 1st, none the rest of the year.
     */
    fun yearShown(now: Long, zone: ZoneId = ZoneId.systemDefault()): Int? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            today.month == Month.DECEMBER && today.dayOfMonth >= OPENS_ON_DECEMBER -> today.year
            today.month == Month.JANUARY && today.dayOfMonth == 1 -> today.year - 1
            else -> null
        }
    }

    /** Enough of the year was heard for its retrospective (more than [MIN_LISTENED_MS]). */
    fun worthTelling(listenedMs: Long): Boolean = listenedMs > MIN_LISTENED_MS

    /**
     * [year]'s music year in local time: December 10th of the year before (inclusive) to December
     * 10th of [year] (exclusive), the day its retrospective arrives.
     */
    fun span(year: Int, zone: ZoneId = ZoneId.systemDefault()): LongRange {
        val start = LocalDate.of(year - 1, 12, OPENS_ON_DECEMBER).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.of(year, 12, OPENS_ON_DECEMBER).atStartOfDay(zone).toInstant().toEpochMilli()
        return start until end
    }

    /** All the history at once: the profile's hours (yours and what friends see). */
    fun allTime(events: List<PlayEvent>, tracksById: Map<Long, Track>, online: List<OnlinePlay>, zone: ZoneId = ZoneId.systemDefault()): Recap =
        build(0, events, tracksById, online, zone, span = Long.MIN_VALUE until Long.MAX_VALUE)

    /** "A, B & C feat. D" → "A": the artist a tap opens (a shared credit opens the main artist). */
    fun mainArtist(artist: String): String =
        artist.split(",", " & ", " feat.", " feat ", " ft.", " x ", " e ", " y ").first().trim().ifEmpty { artist.trim() }

    /**
     * "A, B feat. C" → "A": the artist the numbers credit. "&", "e" and "y" stay — they name duos
     * ("Henrique & Juliano", "Jesse y Joy"), whose time would otherwise go to "Henrique".
     */
    fun creditedArtist(artist: String): String =
        artist.split(",", " feat.", " feat ", " ft.", " ft ", " x ").first().trim().ifEmpty { artist.trim() }

    /** The same artist however the source writes it: "Henrique & Juliano" = "Henrique e Juliano" = "henrique and juliano". */
    fun artistKey(name: String): String =
        java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(MARKS, "")
            .replace(JOINS, " & ")
            .replace(SPACES, " ")
            .trim()

    private val MARKS = Regex("\\p{Mn}+")
    private val JOINS = Regex("\\s+(?:&|e|and|y|\\+)\\s+")
    private val SPACES = Regex("\\s+")

    private class Acc(var title: String, var artist: String, var cover: String?, var track: Track?, var remote: RemoteTrack?) {
        var plays = 0
        var listened = 0L
        /** Plays (not skipped) per day. */
        val days = HashMap<LocalDate, Int>()
    }

    private class ArtistAcc {
        var plays = 0
        var listened = 0L
        var cover: String? = null
        var coverPlays = -1
        /** How each spelling was heard: the artist is named by the most heard one. */
        val names = HashMap<String, Long>()
        val name: String get() = names.maxByOrNull { it.value }!!.key
    }

    fun build(
        year: Int,
        events: List<PlayEvent>,
        tracksById: Map<Long, Track>,
        online: List<OnlinePlay>,
        zone: ZoneId = ZoneId.systemDefault(),
        /** The time it sums up: [year] by default (the profile's stats sum up all time). */
        span: LongRange = span(year, zone),
        /** The genre of an artist streamed (the library's songs carry their own), when known. */
        genreOf: (artist: String) -> String? = { null },
        /** The country of an artist ("BR"), when known. */
        countryOf: (artist: String) -> String? = { null },
    ): Recap {
        val songs = LinkedHashMap<String, Acc>()
        val hours = LongArray(24)
        val days = HashMap<DayOfWeek, Long>()
        val months = LongArray(12)
        val heardOn = HashSet<LocalDate>()
        val perDay = HashMap<LocalDate, Long>()
        val dayHours = HashMap<LocalDate, LongArray>()

        var first: Pair<Long, String>? = null
        var total = 0L
        var plays = 0

        fun moment(at: Long, listened: Long) {
            val t = Instant.ofEpochMilli(at).atZone(zone)
            val day = t.toLocalDate()
            hours[t.hour] += listened
            days.merge(t.dayOfWeek, listened, Long::plus)
            months[t.monthValue - 1] += listened
            if (listened > 0) {
                heardOn += day
                perDay.merge(day, listened, Long::plus)
                dayHours.getOrPut(day) { LongArray(24) }[t.hour] += listened
            }
        }

        fun firstCandidate(at: Long, key: String, skipped: Boolean) {
            if (!skipped && (first == null || at < first!!.first)) first = at to key
        }

        for (e in events) {
            if (e.playedAt !in span) continue
            val t = tracksById[e.trackId] ?: continue
            val key = t.videoId ?: "t:${t.id}"
            val acc = songs.getOrPut(key) { Acc(t.title, t.artist, t.coverPath, t, null) }
            // The library copy wins: it plays offline and has the cover on the phone.
            acc.track = t
            acc.title = t.title
            acc.artist = t.artist
            acc.cover = t.coverPath ?: acc.cover
            acc.listened += e.listenedMs
            total += e.listenedMs
            moment(e.playedAt, e.listenedMs)
            firstCandidate(e.playedAt, key, e.skipped)
            if (!e.skipped) {
                acc.plays++
                plays++
                acc.days.merge(Instant.ofEpochMilli(e.playedAt).atZone(zone).toLocalDate(), 1, Int::plus)
            }
        }
        for (p in online) {
            if (p.playedAt !in span) continue
            val acc = songs.getOrPut(p.videoId) {
                Acc(p.title, p.artist, p.thumbnailUrl, null, null)
            }
            if (acc.track == null && acc.remote == null) {
                acc.remote = RemoteTrack(
                    videoId = p.videoId,
                    url = p.url?.takeIf { it.startsWith("http") } ?: YouTubeLinks.watchUrl(p.videoId, music = true),
                    title = p.title,
                    artist = p.artist,
                    album = p.album,
                    durationMs = p.durationMs.takeIf { it > 0 },
                    thumbnailUrl = p.thumbnailUrl,
                    fromMusicCatalog = p.url?.contains("music.youtube.com") == true,
                )
            }
            if (acc.cover == null) acc.cover = p.thumbnailUrl
            acc.listened += p.listenedMs
            total += p.listenedMs
            moment(p.playedAt, p.listenedMs)
            firstCandidate(p.playedAt, p.videoId, p.skipped)
            if (!p.skipped) {
                acc.plays++
                plays++
                acc.days.merge(Instant.ofEpochMilli(p.playedAt).atZone(zone).toLocalDate(), 1, Int::plus)
            }
        }

        val artists = HashMap<String, ArtistAcc>()
        for (a in songs.values) {
            val name = creditedArtist(a.artist)
            if (name.isEmpty()) continue
            val acc = artists.getOrPut(artistKey(name)) { ArtistAcc() }
            acc.plays += a.plays
            acc.listened += a.listened
            acc.names.merge(name, a.listened, Long::plus)
            // The artist's face: the cover of their most played song.
            if (a.cover != null && a.plays > acc.coverPlays) {
                acc.cover = a.cover
                acc.coverPlays = a.plays
            }
        }

        val byPlays = songs.entries
            .filter { it.value.plays > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, Acc>> { it.value.plays }.thenByDescending { it.value.listened })
        fun song(key: String, a: Acc) = RecapSong(key, a.title, a.artist, a.cover, a.plays, a.listened, a.track, a.remote)
        val ranked = byPlays.take(TOP).map { (key, a) -> song(key, a) }
        // The same album cover once on the wall.
        val covers = byPlays.asSequence()
            .map { (_, a) -> RecapCover(a.cover, a.title) }
            .distinctBy { it.cover ?: "seed:${it.seed}" }
            .take(WALL)
            .toList()
        val topDay = perDay.entries.maxWithOrNull(compareBy<Map.Entry<LocalDate, Long>> { it.value }.thenByDescending { it.key })
        // Artists show their time, so time ranks them; songs show how many times, so plays rank them.
        val topArtists = artists.values
            .filter { it.plays > 0 }
            .sortedWith(compareByDescending<ArtistAcc> { it.listened }.thenByDescending { it.plays })
            .take(TOP)
            .map { RecapArtist(it.name, it.cover, it.plays, it.listened) }
        // A song's genre: its own (library songs), else its artist's. Counted by plays.
        val genreOfSong = HashMap<String, String>()
        val genres = HashMap<String, Int>()
        for ((key, a) in songs) {
            if (a.plays <= 0) continue
            val g = a.track?.genre?.trim()?.takeIf { it.isNotEmpty() } ?: genreOf(a.artist)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            genreOfSong[key] = g
            genres.merge(g, a.plays, Int::plus)
        }
        val crowned = topArtists.firstOrNull()?.let { artistKey(it.name) }
        val artistSongs = if (crowned == null) emptyList() else byPlays.asSequence()
            .filter { artistKey(creditedArtist(it.value.artist)) == crowned }
            .take(2)
            .map { (key, a) -> song(key, a) }
            .toList()

        val crownKey = ranked.firstOrNull()?.key
        // Never the song of the year as a side's song: it is kept for the end.
        val contrast = contrast(byPlays.map { it.key to it.value.plays }, genreOfSong) { key -> if (key == crownKey) null else songs[key]?.let { song(key, it) } }
        val countries = artists.values.filter { it.plays > 0 }
            .mapNotNull { a -> countryOf(a.name)?.takeIf { it.length == 2 }?.let { it.uppercase() to a } }
            .groupBy({ it.first }, { it.second })
            .map { (code, list) -> RecapCountry(code, list.sumOf { it.listened }, list.sortedByDescending { it.listened }.take(2).map { it.name }) }
            .sortedByDescending { it.listenedMs }
        val hostage = songs.entries.asSequence()
            .filter { it.key != crownKey && it.value.days.isNotEmpty() }
            .map { (key, a) -> Triple(key, a, a.days.entries.maxWith(compareBy<Map.Entry<LocalDate, Int>> { it.value }.thenBy { it.key })) }
            .filter { it.third.value >= HOSTAGE_MIN }
            .maxWithOrNull(compareBy<Triple<String, Acc, Map.Entry<LocalDate, Int>>> { it.third.value }.thenBy { it.second.plays })
            ?.let { (key, a, day) -> RecapHostage(song(key, a), day.value, day.key) }
        val persona = persona(
            plays = plays,
            songs = songs.values.count { it.plays > 0 },
            artists = artists.values.count { it.plays > 0 },
            total = total,
            hours = hours,
            top = topArtists.firstOrNull(),
            topSongPlays = ranked.firstOrNull()?.plays ?: 0,
            hostagePlays = hostage?.dayPlays ?: 0,
            families = genres.entries.mapNotNull { (g, n) -> com.villamediana.sound.smart.Genres.family(g)?.let { it to n } },
        )

        return Recap(
            year = year,
            listenedMs = total,
            plays = plays,
            // Heard, not skipped past: a song (or an artist) counts once it was listened to for real.
            songs = songs.values.count { it.plays > 0 },
            artists = artists.values.count { it.plays > 0 },
            topSongs = ranked,
            topArtists = topArtists,
            topGenre = genres.maxByOrNull { it.value }?.key,
            favoriteHour = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 },
            favoriteDay = days.maxByOrNull { it.value }?.key,
            months = months.toList(),
            daysListened = heardOn.size,
            longestStreak = longestRun(heardOn),
            firstSong = first?.let { (_, key) -> songs[key]?.let { a -> song(key, a) } },
            firstAt = first?.first,
            topDay = topDay?.key,
            topDayMs = topDay?.value ?: 0L,
            topDayHours = topDay?.let { dayHours[it.key]?.toList() } ?: emptyList(),
            covers = covers,
            artistSongs = artistSongs,
            contrast = contrast,
            countries = countries,
            hostage = hostage,
            persona = persona,
        )
    }

    /** A song must have played this many times in one day to have "kidnapped" the listener. */
    const val HOSTAGE_MIN = 3

    /** A genre family needs this share of the plays (and [CONTRAST_MIN_PLAYS]) to stand in the contradiction. */
    const val CONTRAST_MIN_SHARE = 0.06f
    const val CONTRAST_MIN_PLAYS = 3

    /**
     * The two genre families furthest apart ([familyDistance], at least two steps: never neighbours)
     * that both had a real place in the year ([songs]: key → plays, most played first), each told by
     * its most played genre and song. Ties go to the pair both sides of which were heard most.
     */
    internal fun contrast(songs: List<Pair<String, Int>>, genreOf: Map<String, String>, song: (String) -> RecapSong?): RecapContrast? {
        val families = HashMap<com.villamediana.sound.smart.GenreFamily, MutableMap<String, Int>>()
        val firstSong = HashMap<com.villamediana.sound.smart.GenreFamily, MutableList<String>>()
        var known = 0
        for ((key, plays) in songs) {
            val g = genreOf[key] ?: continue
            val f = com.villamediana.sound.smart.Genres.family(g) ?: continue
            families.getOrPut(f) { HashMap() }.merge(g, plays, Int::plus)
            firstSong.getOrPut(f) { mutableListOf() } += key
            known += plays
        }
        if (known == 0) return null
        val playsOf = families.mapValues { it.value.values.sum() }
        val strong = playsOf.filter { (_, n) -> n >= CONTRAST_MIN_PLAYS && n.toFloat() / known >= CONTRAST_MIN_SHARE }.keys.toList()
        var best: Triple<com.villamediana.sound.smart.GenreFamily, com.villamediana.sound.smart.GenreFamily, Int>? = null
        var bestScore = Int.MIN_VALUE to Int.MIN_VALUE
        for (i in strong.indices) for (j in i + 1 until strong.size) {
            val d = familyDistance(strong[i], strong[j])
            if (d < 2) continue
            val score = d to minOf(playsOf.getValue(strong[i]), playsOf.getValue(strong[j]))
            if (score.first > bestScore.first || (score.first == bestScore.first && score.second > bestScore.second)) {
                bestScore = score
                best = Triple(strong[i], strong[j], d)
            }
        }
        val (fa, fb) = best ?: return null
        fun side(f: com.villamediana.sound.smart.GenreFamily): RecapGenreSide {
            val genre = families.getValue(f).maxBy { it.value }.key
            // Its own song: the most played one of the family (several, in case the first is kept for later).
            val keys = firstSong.getValue(f)
            return RecapGenreSide(genre, playsOf.getValue(f).toFloat() / known, keys.firstNotNullOfOrNull { k -> song(k)?.takeIf { genreOf[k] != null } })
        }
        // The most heard one first.
        val (a, b) = if (playsOf.getValue(fa) >= playsOf.getValue(fb)) fa to fb else fb to fa
        val sa = side(a)
        val sb = side(b)
        return RecapContrast(sa, sb)
    }

    /** Steps between two families across their neighbourhoods ([com.villamediana.sound.smart.Genres.neighboursOf]); 6 when unconnected. */
    internal fun familyDistance(a: com.villamediana.sound.smart.GenreFamily, b: com.villamediana.sound.smart.GenreFamily): Int {
        if (a == b) return 0
        val seen = hashSetOf(a)
        var frontier = listOf(a)
        var steps = 0
        while (frontier.isNotEmpty()) {
            steps++
            val next = ArrayList<com.villamediana.sound.smart.GenreFamily>()
            for (f in frontier) for (n in com.villamediana.sound.smart.Genres.neighboursOf(f)) {
                if (n == b) return steps
                if (seen.add(n)) next += n
            }
            frontier = next
        }
        return 6
    }

    private val ENERGETIC = setOf(
        com.villamediana.sound.smart.GenreFamily.ROCK, com.villamediana.sound.smart.GenreFamily.ELECTRONIC,
        com.villamediana.sound.smart.GenreFamily.HIPHOP, com.villamediana.sound.smart.GenreFamily.LATIN,
        com.villamediana.sound.smart.GenreFamily.POP,
    )

    /** It takes this many plays for a personality to say anything. */
    const val PERSONA_MIN_PLAYS = 20

    /**
     * The listener's personality: the trait the year shows the most, each scored 0..1 from the plays
     * — new songs over repeats, one artist's share, the night's or the morning's share, intense or
     * calm genres, how many genre families, one song over and over.
     */
    internal fun persona(
        plays: Int,
        songs: Int,
        artists: Int,
        total: Long,
        hours: LongArray,
        top: RecapArtist?,
        topSongPlays: Int,
        hostagePlays: Int,
        families: List<Pair<com.villamediana.sound.smart.GenreFamily, Int>>,
    ): RecapPersona? {
        if (plays < PERSONA_MIN_PLAYS || total <= 0L) return null
        val explorer = clamp01((songs.toFloat() / plays - 0.12f) / 0.5f)
        val night = (hours.slice(20..23).sum() + hours.slice(0..4).sum()).toFloat() / total
        val morning = hours.slice(5..11).sum().toFloat() / total
        val knownPlays = families.sumOf { it.second }
        val energy = if (knownPlays < 5) 0.5f else families.filter { it.first in ENERGETIC }.sumOf { it.second }.toFloat() / knownPlays
        val loyal = (top?.listenedMs ?: 0L).toFloat() / total
        val spread = if (knownPlays == 0) 0 else families.groupBy({ it.first }, { it.second }).count { (_, n) -> n.sum().toFloat() / knownPlays >= 0.05f }
        val repeat = maxOf(topSongPlays.toFloat() / plays * 7f, (hostagePlays - 2) / 10f)
        val scores = linkedMapOf(
            RecapPersonaType.EXPLORER to explorer * 0.95f,
            RecapPersonaType.LOYAL to loyal * 2.2f,
            RecapPersonaType.NIGHT to night * 1.6f,
            RecapPersonaType.EARLY to morning * 1.7f,
            RecapPersonaType.ENERGY to (if (knownPlays < 5) 0f else (energy - 0.5f) * 1.9f),
            RecapPersonaType.CALM to (if (knownPlays < 5) 0f else (0.5f - energy) * 1.9f),
            RecapPersonaType.ECLECTIC to (spread - 2) / 4f,
            RecapPersonaType.REPEAT to repeat,
        )
        val type = scores.maxBy { it.value }.key
        val pct = when (type) {
            RecapPersonaType.LOYAL -> (loyal * 100).toInt()
            RecapPersonaType.NIGHT -> (night * 100).toInt()
            RecapPersonaType.EARLY -> (morning * 100).toInt()
            else -> 0
        }
        val count = when (type) {
            RecapPersonaType.EXPLORER -> artists
            RecapPersonaType.ECLECTIC -> spread
            else -> 0
        }
        return RecapPersona(type, explorer, clamp01(night * 1.8f), clamp01(energy), pct, count, if (type == RecapPersonaType.LOYAL) top?.name.orEmpty() else "")
    }

    private fun clamp01(x: Float) = x.coerceIn(0f, 1f)

    /** The most consecutive days in [days]. */
    internal fun longestRun(days: Set<LocalDate>): Int {
        var best = 0
        for (d in days) {
            if (d.minusDays(1) in days) continue // not the start of a run
            var n = 1
            while (d.plusDays(n.toLong()) in days) n++
            best = maxOf(best, n)
        }
        return best
    }
}
