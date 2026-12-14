package com.villamediana.sound.playback

import com.villamediana.sound.data.db.Track
import com.villamediana.sound.online.RemoteTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class RepeatMode { OFF, ALL, ONE }

/** Where the current queue came from — shown as "Tocando de …" in the player. */
data class PlaySource(val type: Type, val title: String, val id: String? = null) {
    enum class Type { SONGS, ALBUM, ARTIST, PLAYLIST, GENRE, LIKED, MIX, SEARCH, RADIO, SMART_SHUFFLE, QUEUE, JAM, COMPUTER }
}

/** Seeds for the "smart" playback modes (offline, computed from the library). */
sealed interface SmartSeed {
    /** Whole library, weighted by taste: liked and often-finished songs come more, skipped ones less. */
    data object Library : SmartSeed
    /** Songs of one genre, smart-shuffled, then flowing into neighbouring genres. */
    data class Genre(val name: String) : SmartSeed
    /** Starts from [track] and keeps going with what sounds alike (same artist/genre/era, your favourites). */
    data class Radio(val track: Track) : SmartSeed
    /** A mix built by [com.villamediana.sound.smart.SmartMixes] (Home cards). */
    data class Mix(val id: String) : SmartSeed
}

sealed interface SleepTimer {
    data object Off : SleepTimer
    data class At(val endsAtElapsedMs: Long, val totalMs: Long) : SleepTimer
    data object EndOfTrack : SleepTimer
}

data class PlaybackState(
    val current: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    /** The queue in play order (already shuffled when shuffle is on). */
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val source: PlaySource? = null,
    /** True when the queue is extended automatically with similar songs (radio / smart modes). */
    val smart: Boolean = false,
    /** Indexes in [queue] of the songs the app added to keep it going (shown apart, after yours). */
    val suggested: Set<Int> = emptySet(),
    /** Name of the output device when known ("Fones Bluetooth", "Alto-falante"…). */
    val outputName: String? = null,
    val error: String? = null,
) {
    val hasMedia: Boolean get() = current != null
    val upNext: List<Track> get() = if (queueIndex in queue.indices) queue.drop(queueIndex + 1) else emptyList()
}

/**
 * The app's handle on the player (which lives in [PlaybackService]). Safe to call from the UI
 * thread; commands issued before the service is connected are queued.
 */
interface PlayerConnection {
    val state: StateFlow<PlaybackState>
    /** Current position, ticking ~4×/s while playing (and once on every seek/track change). */
    val positionMs: Flow<Long>
    val sleepTimer: StateFlow<SleepTimer>

    fun play(tracks: List<Track>, startIndex: Int = 0, source: PlaySource, shuffle: Boolean = false)

    /**
     * Streams songs straight from YouTube without downloading them (the default when tapping a
     * search result). Each item becomes a transient Track (see data/OnlineTrack.kt, mediaId
     * "yt:<videoId>"); when a song is already in the library the local file is used instead.
     */
    /** Gets these online songs ready to start at once (their streams resolved in the background). */
    fun prefetch(videoIds: List<String>) {}

    fun playOnline(tracks: List<RemoteTrack>, startIndex: Int = 0, source: PlaySource) {}

    fun playSmart(seed: SmartSeed)
    fun togglePlayPause()
    fun pause()

    /**
     * A pause of this phone only, asked by the app itself (the video opening, the microphone
     * listening to the room): in a jam it doesn't pause the others.
     */
    fun pauseHere() = pause()

    /** In a jam: the queue, the song and its place are everyone's (a seek here would move them all). */
    val shared: Boolean get() = false
    fun next()
    /** Restarts the track if more than ~3 s in, otherwise goes to the previous one. */
    fun previous()
    fun seekTo(positionMs: Long)
    /** A tap on a lyric line: seeks with a quick crossfade from what was playing ([SeekBlend]). */
    fun seekBlended(positionMs: Long) = seekTo(positionMs)
    /**
     * The songs sound in the key their chords are transposed to (the lyrics open with the chords
     * on), or as recorded again.
     */
    fun setTransposing(on: Boolean) = Unit
    fun skipTo(queueIndex: Int)
    fun setShuffle(enabled: Boolean)
    fun cycleRepeat()
    fun playNext(tracks: List<Track>)
    fun enqueue(tracks: List<Track>)
    fun removeAt(queueIndex: Int)
    fun move(from: Int, to: Int)
    /**
     * The listener closed the queue after editing it by hand: the songs the app picked for it now
     * follow what the edits showed (what was taken out, what was pulled up).
     */
    fun queueSettled() {}
    fun setSleepTimer(timer: SleepTimer)

    /** Where the current song is right now (ms). */
    fun positionNowMs(): Long = 0L

    /**
     * Puts [tracks] back as the queue at [index], [positionMs] in, playing only when [play] (what
     * was on before a screen borrowed the player, e.g. the retrospective's songs).
     */
    fun cue(tracks: List<Track>, index: Int, source: PlaySource?, positionMs: Long, smart: Boolean, play: Boolean, fadeInMs: Long = 0L) {}

    /** Stops and empties the queue: nothing left in the mini player. */
    fun stop() {}

    /**
     * Plays [tracks] from [index], [positionMs] in, starting silent and rising over [fadeInMs] once
     * it sounds (songs that take turns, like the retrospective's).
     */
    fun playFaded(tracks: List<Track>, index: Int, source: PlaySource, positionMs: Long, fadeInMs: Long) = play(tracks, index, source)

    /** Fades what plays out over [ms] (the next Play brings the volume back). */
    fun fadeOut(ms: Long) {}

    /** The song playing goes on as the start of a radio ([source]): what came after it leaves, songs like it come. */
    fun radioHere(source: PlaySource) {}
}
