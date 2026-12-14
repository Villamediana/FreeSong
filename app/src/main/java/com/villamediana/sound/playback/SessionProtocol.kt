package com.villamediana.sound.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/**
 * Custom commands and session extras shared by [PlaybackService] and [MediaPlayerConnection].
 * Anything the standard Player commands can't express exactly (shuffle-aware queue edits, the
 * sleep timer, where the queue came from) travels through here.
 */
internal object SessionProtocol {
    // ---------------------------------------------------------------- commands (all controllers)
    /** Toggles "liked" on the current song (heart button in notification, watch, car). */
    const val LIKE = "sound.LIKE"
    /** Toggles shuffle (notification button). */
    const val SHUFFLE = "sound.SHUFFLE"

    // ---------------------------------------------------------------- commands (Sound's own UI)
    /**
     * Replace the queue: [ARG_IDS], [ARG_START], [ARG_SHUFFLE], source args, [ARG_SMART]. Online
     * songs go in [ARG_IDS] by their transient (negative) id and are described in [ARG_ONLINE].
     */
    const val PLAY = "sound.PLAY"
    /** Insert [ARG_IDS] (+ [ARG_ONLINE]) after the current song ([ARG_WHERE] = [WHERE_NEXT]) or at the end. */
    const val QUEUE_ADD = "sound.QUEUE_ADD"
    /** Move play position [ARG_FROM] to [ARG_TO]. */
    const val QUEUE_MOVE = "sound.QUEUE_MOVE"
    /** Remove play position [ARG_INDEX]. */
    const val QUEUE_REMOVE = "sound.QUEUE_REMOVE"
    /** The listener is done editing the queue (its sheet closed): the app's own picks follow what the edits showed. */
    const val QUEUE_SETTLED = "sound.QUEUE_SETTLED"
    /** Sleep timer: [ARG_SLEEP_KIND], [ARG_SLEEP_ENDS_AT], [ARG_SLEEP_TOTAL]. */
    const val SLEEP = "sound.SLEEP"
    /** Loads the last saved queue, paused, if the player is empty. */
    const val RESTORE = "sound.RESTORE"
    /**
     * Shuffle on/off ([ARG_ENABLED]) in line with the queue commands: "play this list" followed right
     * away by "shuffle it" applies to the new list, never to the old one while the new one is computed.
     */
    const val SET_SHUFFLE = "sound.SET_SHUFFLE"

    val publicCommands = listOf(LIKE, SHUFFLE)
    /** Resolves the streams of these songs ([ARG_VIDEO_IDS]) ahead of a likely Play (a page just opened). */
    const val PREFETCH = "sound.PREFETCH"
    const val ARG_VIDEO_IDS = "video_ids"

    /**
     * Seek to [ARG_POSITION] with a quick crossfade from what is playing ([SeekBlend]): a tap on a
     * lyric line. Paused, a plain seek.
     */
    const val SEEK_BLEND = "sound.SEEK_BLEND"
    const val ARG_POSITION = "position"

    /**
     * The songs sound in the key their chords are transposed to ([ARG_ENABLED]): on while the lyrics
     * are open with the chords showing, off otherwise.
     */
    const val TRANSPOSE = "sound.TRANSPOSE"

    /** Fades what plays out over [ARG_FADE_MS] (the retrospective changing songs); the next Play brings the volume back. */
    const val FADE_OUT = "sound.FADE_OUT"

    /** The song playing becomes the start of a radio (the source in the args): what came after it leaves, songs like it come. */
    const val RADIO_HERE = "sound.RADIO_HERE"
    const val ARG_FADE_MS = "fade_ms"

    val appCommands = listOf(PLAY, QUEUE_ADD, QUEUE_MOVE, QUEUE_REMOVE, QUEUE_SETTLED, SLEEP, RESTORE, SET_SHUFFLE, PREFETCH, SEEK_BLEND, TRANSPOSE, FADE_OUT, RADIO_HERE)

    fun command(action: String) = SessionCommand(action, Bundle.EMPTY)

    const val ARG_IDS = "ids"
    /** JSON list of [OnlineItem] for the negative ids in [ARG_IDS]. */
    const val ARG_ONLINE = "online"
    const val ARG_START = "start"
    /** Where the start song begins (ms; a jam joined midway). */
    const val ARG_START_POSITION = "start_position"
    /** The start song begins silent and fades in over this many ms once it sounds (0: plays at full volume). */
    const val ARG_FADE_IN = "fade_in"
    /** False: the new queue is set up paused (a jam that is paused). Default true. */
    const val ARG_AUTOPLAY = "autoplay"
    /** The start song is the one playing: it keeps going and the new queue is put around it (a radio from it). */
    const val ARG_CONTINUE = "continue"
    const val ARG_SHUFFLE = "shuffle"
    const val ARG_SMART = "smart"
    const val ARG_WHERE = "where"
    const val ARG_FROM = "from"
    const val ARG_TO = "to"
    const val ARG_INDEX = "index"
    const val ARG_ENABLED = "enabled"
    const val WHERE_NEXT = "next"
    const val WHERE_END = "end"

    /** [ARG_SHUFFLE] values. */
    const val SHUFFLE_KEEP = 0
    const val SHUFFLE_ON = 1
    const val SHUFFLE_OFF = 2

    // ---------------------------------------------------------------- source / sleep (args and extras)
    private const val SOURCE_TYPE = "source_type"
    private const val SOURCE_TITLE = "source_title"
    private const val SOURCE_ID = "source_id"
    const val ARG_SLEEP_KIND = "sleep_kind"
    const val ARG_SLEEP_ENDS_AT = "sleep_ends_at"
    const val ARG_SLEEP_TOTAL = "sleep_total"
    private const val SLEEP_OFF = "off"
    private const val SLEEP_AT = "at"
    private const val SLEEP_END = "end"

    // ---------------------------------------------------------------- session extras
    const val EXTRA_SMART = "smart"
    const val EXTRA_OUTPUT = "output"

    /** Describes the online songs among [tracks] (transient tracks) in [ARG_ONLINE]. */
    fun putOnline(b: Bundle, tracks: List<com.villamediana.sound.data.db.Track>) {
        val online = tracks.mapNotNull(OnlineItem::of).distinctBy { it.videoId }
        if (online.isNotEmpty()) b.putString(ARG_ONLINE, OnlineItem.encodeList(online))
    }

    /** Online songs described in [ARG_ONLINE], by transient id. */
    fun getOnline(b: Bundle?): Map<Long, OnlineItem> =
        OnlineItem.decodeList(b?.getString(ARG_ONLINE)).associateBy { it.trackId }

    fun putSource(b: Bundle, source: PlaySource?) {
        if (source == null) {
            b.remove(SOURCE_TYPE); b.remove(SOURCE_TITLE); b.remove(SOURCE_ID)
            return
        }
        b.putString(SOURCE_TYPE, source.type.name)
        b.putString(SOURCE_TITLE, source.title)
        b.putString(SOURCE_ID, source.id)
    }

    fun getSource(b: Bundle?): PlaySource? {
        val type = b?.getString(SOURCE_TYPE) ?: return null
        val t = runCatching { PlaySource.Type.valueOf(type) }.getOrNull() ?: return null
        return PlaySource(t, b.getString(SOURCE_TITLE).orEmpty(), b.getString(SOURCE_ID))
    }

    fun putSleep(b: Bundle, timer: SleepTimer) {
        when (timer) {
            SleepTimer.Off -> b.putString(ARG_SLEEP_KIND, SLEEP_OFF)
            SleepTimer.EndOfTrack -> b.putString(ARG_SLEEP_KIND, SLEEP_END)
            is SleepTimer.At -> {
                b.putString(ARG_SLEEP_KIND, SLEEP_AT)
                b.putLong(ARG_SLEEP_ENDS_AT, timer.endsAtElapsedMs)
                b.putLong(ARG_SLEEP_TOTAL, timer.totalMs)
            }
        }
    }

    fun getSleep(b: Bundle?): SleepTimer = when (b?.getString(ARG_SLEEP_KIND)) {
        SLEEP_END -> SleepTimer.EndOfTrack
        SLEEP_AT -> SleepTimer.At(b.getLong(ARG_SLEEP_ENDS_AT), b.getLong(ARG_SLEEP_TOTAL))
        else -> SleepTimer.Off
    }
}
