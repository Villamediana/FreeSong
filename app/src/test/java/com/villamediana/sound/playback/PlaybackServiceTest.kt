package com.villamediana.sound.playback

import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.ListenableFuture
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.data.Settings
import com.villamediana.sound.data.asTransientTrack
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.online.OnlineException
import com.villamediana.sound.playback.stream.StreamErrors
import com.villamediana.sound.playback.stream.wav
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.concurrent.ExecutionException

/**
 * The real [PlaybackService] (ExoPlayer, session, Room library of short WAV files) driven the way
 * the app drives it: queue commands from a [MediaController], resumption the way Media3 asks for
 * it. The app's controller must see the queue too (the mini player reads it).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackServiceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<SoundApplication>()
    private val graph get() = SoundApplication.graph
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var session: MediaLibrarySession
    private lateinit var controller: MediaController
    private lateinit var tracks: List<Track>
    private val appController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
        "com.villamediana.sound", 0, 0, 0, 0, false, Bundle.EMPTY, false,
    )

    @Before fun setUp() {
        com.villamediana.sound.testing.blockMediaSessionBinding()
        resetFileProviderPaths()
        val audio = wav(20)
        tracks = runBlocking {
            graph.settings.setLastQueueJson(null)
            (1..6).map { i ->
                val f = File(tmp.root, "$i.wav").apply { writeBytes(audio) }
                val t = Track(title = "Song $i", artist = "Artist", genre = "MPB", filePath = f.absolutePath, durationMs = 20_000)
                t.copy(id = graph.db.tracks().insert(t))
            }
        }
    }

    private fun start() {
        service = Robolectric.buildService(PlaybackService::class.java).create()
        session = service.get().onGetSession(appController)
        val future = MediaController.Builder(app, session.token).buildAsync()
        idleUntil { future.isDone }
        controller = future.get()
        val expected = runBlocking { graph.settings.current() }.copy(lastQueueJson = null)
        idleUntil { serviceSettings().copy(lastQueueJson = null) == expected }
    }

    private fun serviceSettings(): Settings =
        PlaybackService::class.java.getDeclaredField("settings").apply { isAccessible = true }.get(service.get()) as Settings

    /** Autoplay of similar songs (on by default), applied before the service starts. */
    private fun autoplay(on: Boolean) = runBlocking { graph.settings.setAutoplaySimilar(on) }

    @After fun tearDown() {
        if (::controller.isInitialized) controller.release()
        if (::service.isInitialized) {
            service.destroy()
            // The queue saved on the way out must land now, not in the next test's settings.
            val persist = PlaybackService::class.java.getDeclaredField("persistJob").apply { isAccessible = true }
            (persist.get(service.get()) as Job?)?.let { runBlocking { withTimeout(5_000) { it.join() } } }
        }
        autoplay(true) // the settings store outlives the test
        idle(50)
    }

    // ------------------------------------------------------------------ harness

    private val player: ExoPlayer
        get() = PlaybackService::class.java.getDeclaredField("player").apply { isAccessible = true }.get(service.get()) as ExoPlayer

    /** The service's session callback, as Media3 calls it. */
    private val callback: MediaLibrarySession.Callback
        get() = Class.forName("${PlaybackService::class.java.name}\$SessionCallback")
            .getDeclaredConstructor(PlaybackService::class.java)
            .apply { isAccessible = true }
            .newInstance(service.get()) as MediaLibrarySession.Callback

    private fun idle(ms: Long) {
        repeat((ms / 10).toInt()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    private fun idleUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }

    private fun <T> await(future: ListenableFuture<T>): T {
        idleUntil { future.isDone }
        return future.get()
    }

    private fun send(action: String, args: Bundle = Bundle.EMPTY) {
        await(controller.sendCustomCommand(SessionProtocol.command(action), args))
    }

    private fun play(ids: List<Long>, start: Int, shuffle: Int = SessionProtocol.SHUFFLE_KEEP) = send(
        SessionProtocol.PLAY,
        Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, ids.toLongArray())
            putInt(SessionProtocol.ARG_START, start)
            putInt(SessionProtocol.ARG_SHUFFLE, shuffle)
        },
    )

    private fun savedJson(): String? = runBlocking { graph.settings.current().lastQueueJson }

    private fun currentId(): Long? = player.currentMediaItem?.mediaId?.toLongOrNull()

    /** Timeline indexes in play order. */
    private fun playOrderIds(): List<Long> =
        PlayOrder.of(player.currentTimeline, player.shuffleModeEnabled).toList().map { player.getMediaItemAt(it).mediaId.toLong() }

    // ------------------------------------------------------------------ starting a list

    @Test fun tappingTheFirstRowWhileShuffledPlaysThatRow() {
        start()
        repeat(5) {
            play(tracks.map { it.id }, 0, SessionProtocol.SHUFFLE_ON)
            assertTrue(player.shuffleModeEnabled)
            assertEquals(tracks[0].id, playOrderIds().first())
        }
    }

    private fun add(ids: List<Long>, where: String) = send(
        SessionProtocol.QUEUE_ADD,
        Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, ids.toLongArray())
            putString(SessionProtocol.ARG_WHERE, where)
        },
    )

    /** Plays [ids] to their very end (autoplay off: nothing gets appended). */
    private fun playToTheEnd(ids: List<Long>) {
        play(ids, 0)
        player.seekTo(ids.lastIndex, 20_000)
        idleUntil { player.playbackState == Player.STATE_ENDED }
    }

    // ------------------------------------------------------------------ a song turned into a radio

    @Test fun theSongPlayingGoesOnAsARadioWithoutStopping() {
        start()
        play(tracks.take(5).map { it.id }, 1)
        idleUntil { player.playbackState == Player.STATE_READY }
        player.seekTo(1, 5_000)
        idle(50)
        send(
            SessionProtocol.RADIO_HERE,
            Bundle().apply { SessionProtocol.putSource(this, PlaySource(PlaySource.Type.RADIO, "Rádio de ${tracks[1].title}", tracks[1].id.toString())) },
        )
        // The same song, where it was; the rest of the list is gone, only the app's picks may follow.
        assertEquals(tracks[1].id, currentId())
        assertTrue(player.currentPosition >= 5_000)
        assertTrue(player.playWhenReady)
        assertEquals(tracks[0].id, player.getMediaItemAt(0).mediaId.toLong())
        (player.currentMediaItemIndex + 1 until player.mediaItemCount).forEach { assertTrue(MediaItems.isSuggested(player.getMediaItemAt(it))) }
        val source = PlaybackService::class.java.getDeclaredField("source").apply { isAccessible = true }.get(service.get()) as PlaySource?
        assertEquals(PlaySource.Type.RADIO, source?.type)
        assertTrue(MoodQueue.isLiveRadio(source))
        assertEquals(true, PlaybackService::class.java.getDeclaredField("smart").apply { isAccessible = true }.get(service.get()))
    }

    // ------------------------------------------------------------------ after the end

    @Test fun songsAddedAfterTheQueueEndedAreWhatPlayGoesTo() {
        autoplay(false)
        start()
        playToTheEnd(tracks.take(2).map { it.id })
        add(listOf(tracks[4].id), SessionProtocol.WHERE_END)
        assertEquals(tracks[4].id, currentId())
        assertFalse(player.playWhenReady) // waits for Play
        idleUntil { player.playbackState == Player.STATE_READY }

        playToTheEnd(tracks.take(2).map { it.id })
        add(listOf(tracks[5].id), SessionProtocol.WHERE_NEXT)
        assertEquals(tracks[5].id, currentId())
        assertEquals(listOf(tracks[0].id, tracks[1].id, tracks[5].id), playOrderIds())
    }

    @Test fun aQueueSavedAfterItEndedComesBackAtTheStartOfItsLastSong() {
        autoplay(false)
        start()
        playToTheEnd(tracks.take(3).map { it.id })
        idleUntil { QueueSnapshot.decode(savedJson())?.let { it.index == 2 && it.positionMs == 0L } == true }
    }

    // ------------------------------------------------------------------ offline with online songs queued

    private fun onlineSong(videoId: String) = OnlineItem(videoId, "Online $videoId", "Artist").toTrack()

    private fun playMixed(queue: List<Track>, start: Int = 0) = send(
        SessionProtocol.PLAY,
        Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, queue.map { it.id }.toLongArray())
            putInt(SessionProtocol.ARG_START, start)
            SessionProtocol.putOnline(this, queue)
        },
    )

    private fun goOffline() {
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
    }

    @Test fun offlineTheQueueSkipsStraightToTheSongsOnThePhone() {
        autoplay(false)
        goOffline()
        start()
        val queue = listOf(onlineSong("a"), tracks[1], onlineSong("b"), onlineSong("c"), onlineSong("d"), onlineSong("e"), onlineSong("f"), tracks[4])
        playMixed(queue)
        idleUntil { currentId() == tracks[1].id }
        assertTrue(player.playWhenReady)

        // Six online songs in a row: none of them stops the music.
        player.seekTo(1, 19_900)
        idleUntil { currentId() == tracks[4].id && player.playerError == null }
        assertTrue(player.playWhenReady)
    }

    private fun playOrderKeys(): List<String> =
        PlayOrder.of(player.currentTimeline, player.shuffleModeEnabled).toList().map { player.getMediaItemAt(it).mediaId }

    @Test fun offlineWithNoSongOnThePhoneAheadYourOwnSongsTakeOver() {
        // The metro: an online list, the connection gone, nothing downloaded ahead in it.
        autoplay(false)
        goOffline()
        start()
        playMixed(listOf(tracks[0], onlineSong("a"), onlineSong("b")))
        player.seekTo(0, 19_900)
        // Songs of yours come right after the one that couldn't play, and the music goes on.
        idleUntil { currentId() != null && currentId() != tracks[0].id && player.playerError == null }
        assertTrue(player.playWhenReady)
        val order = playOrderKeys()
        assertEquals(listOf(tracks[0].id.toString(), "yt:a"), order.take(2))
        val yours = order.drop(2).dropLast(1)
        assertEquals(tracks.drop(1).map { it.id.toString() }.toSet(), yours.toSet())
        assertEquals(yours.first(), player.currentMediaItem!!.mediaId)
        // The online songs wait after them, for when the connection is back.
        assertEquals("yt:b", order.last())
    }

    /** The phone's network back, working (what Android tells the service). */
    private fun internetBack() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val net = org.robolectric.shadows.ShadowNetwork.newInstance(77)
        shadowOf(cm).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(net, caps) }
        idle(100)
    }

    /** Offline in an online list with nothing downloaded ahead: songs of yours took over. */
    private fun bridged(): String {
        autoplay(false)
        goOffline()
        start()
        playMixed(listOf(tracks[0], onlineSong("a"), onlineSong("b")))
        player.seekTo(0, 19_900)
        idleUntil { currentId() != null && currentId() != tracks[0].id && player.playerError == null }
        return player.currentMediaItem!!.mediaId
    }

    @Test fun theConnectionBackTheListThatWasPlayingComesBackAfterThisSong() {
        val playing = bridged()
        internetBack()
        // The song of yours playing goes on; then the cut song, then the list as it was.
        assertEquals(playing, player.currentMediaItem!!.mediaId)
        assertTrue(player.playWhenReady)
        assertEquals(listOf(tracks[0].id.toString(), "yt:a", playing, "yt:a", "yt:b"), playOrderKeys())
    }

    @Test fun theConnectionBackAfterTheListenerChangedTheQueueNothingMoves() {
        bridged()
        add(listOf(tracks[0].id), SessionProtocol.WHERE_END)
        val before = playOrderKeys()
        internetBack()
        assertEquals(before, playOrderKeys())
    }

    @Test fun offlineWithNothingOnThePhoneItStopsSayingWhy() {
        autoplay(false)
        runBlocking { tracks.forEach { graph.db.tracks().delete(it) } }
        goOffline()
        start()
        playMixed(listOf(onlineSong("a"), onlineSong("b")))
        idleUntil { player.playerError != null }
        idle(300)
        assertEquals(StreamErrors.code(OnlineException.Kind.NO_NETWORK), player.playerError!!.errorCode)
        assertEquals(listOf("yt:a", "yt:b"), playOrderKeys())
    }

    @Test fun aSongChosenAfterAnErrorPlays() {
        autoplay(false)
        val broken = runBlocking {
            val t = Track(title = "Gone", artist = "Artist", filePath = File(tmp.root, "gone.wav").absolutePath, durationMs = 20_000)
            t.copy(id = graph.db.tracks().insert(t))
        }
        start()
        play(listOf(tracks[0].id, broken.id), 0)
        player.seekTo(0, 19_900)
        // The last song can't be read: the player stops on it.
        idleUntil { player.playerError != null && currentId() == broken.id }
        assertEquals(Player.STATE_IDLE, player.playbackState)
        // "Previous" from there (the app, the notification, the earphones): that song plays.
        controller.seekToPreviousMediaItem()
        idleUntil { currentId() == tracks[0].id && player.isPlaying }
        assertNull(player.playerError)
    }

    // ------------------------------------------------------------------ covers for other apps

    private fun withCover(track: Track): Track {
        val cover = File(graph.storage.coversDir, "${track.id}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val updated = track.copy(coverPath = cover.absolutePath)
        runBlocking { graph.db.tracks().update(updated) }
        return updated
    }

    @Test fun theQueueCarriesCoversOtherAppsCanOpen() {
        val covered = withCover(tracks[0])
        start()
        play(listOf(covered.id, tracks[1].id), 0)
        val art = player.getMediaItemAt(0).mediaMetadata.artworkUri!!
        assertEquals("content", art.scheme)
        assertEquals("${app.packageName}.files", art.authority)
        app.contentResolver.openInputStream(art)!!.use { assertEquals(3, it.readBytes().size) }

        // Library updates (a like, a play count) don't make the queue look out of date because of it.
        val item = player.getMediaItemAt(0)
        runBlocking { graph.library.setLiked(tracks[1].id, true) }
        idle(300)
        assertSame(item, player.getMediaItemAt(0))
    }

    @Test fun theSystemResumeCardGetsAReadableCover() {
        val covered = withCover(tracks[2])
        runBlocking {
            graph.settings.setLastQueueJson(QueueSnapshot(ids = listOf(tracks[1].id, covered.id), index = 1).encode())
        }
        start()
        val result = await(callback.onPlaybackResumption(session, appController, false))
        assertEquals("content", result.mediaItems[result.startIndex].mediaMetadata.artworkUri!!.scheme)
    }

    // ------------------------------------------------------------------ listening stats

    @Test fun swipingTheAppAwayWhilePausedHandsTheListenToTheStats() {
        start()
        play(tracks.map { it.id }, 0)
        idleUntil { player.isPlaying }
        player.pause()
        idle(50)
        val listen = PlaybackService::class.java.getDeclaredField("listen").apply { isAccessible = true }.get(service.get()) as ListenTracker
        assertEquals(currentId(), listen.currentTrackId)
        // The app's controller keeps the service bound: no onDestroy follows, so the listen can't wait for it.
        service.get().onTaskRemoved(null)
        assertNull(listen.currentTrackId)
    }

    @Test fun swipingTheAppAwayWhilePlayingStopsTheMusic() {
        start()
        play(tracks.map { it.id }, 0)
        idleUntil { player.isPlaying }
        service.get().onTaskRemoved(null)
        idle(50)
        assertFalse(player.isPlaying)
    }

    // ------------------------------------------------------------------ resuming the saved queue

    /** What Media3 does with a resumption result for a play press (not started: Robolectric plays through songs in no time). */
    private fun resumeLikeMedia3(): MediaSession.MediaItemsWithStartPosition {
        val result = await(callback.onPlaybackResumption(session, appController, true))
        player.setMediaItems(result.mediaItems, result.startIndex, result.startPositionMs)
        player.prepare()
        idle(300) // room for a (wrong) reshuffle to land
        return result
    }

    @Test fun headsetResumeKeepsTheSavedShuffleOrder() {
        val ids = tracks.map { it.id }
        val order = listOf(3, 0, 5, 1, 4, 2)
        runBlocking {
            graph.settings.setLastQueueJson(
                QueueSnapshot(ids = ids, index = 3, positionMs = 1_000, shuffle = true, order = order, repeat = RepeatMode.ALL).encode(),
            )
        }
        start()
        resumeLikeMedia3()
        assertTrue(player.shuffleModeEnabled)
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
        assertEquals(ids[3], currentId())
        assertEquals(order.map { ids[it] }, playOrderIds())
    }

    @Test fun theSystemResumeCardDoesNotTouchThePlayer() {
        runBlocking {
            graph.settings.setLastQueueJson(
                QueueSnapshot(ids = tracks.map { it.id }, index = 2, shuffle = true, order = listOf(2, 0, 1, 3, 4, 5), repeat = RepeatMode.ONE).encode(),
            )
        }
        start()
        val result = await(callback.onPlaybackResumption(session, appController, false))
        assertEquals(tracks[2].id.toString(), result.mediaItems[result.startIndex].mediaId)
        assertFalse(player.shuffleModeEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, player.repeatMode)
    }

    // ------------------------------------------------------------------ shuffle right after play

    private fun shuffleCommand(enabled: Boolean) =
        controller.sendCustomCommand(SessionProtocol.command(SessionProtocol.SET_SHUFFLE), Bundle().apply { putBoolean(SessionProtocol.ARG_ENABLED, enabled) })

    private fun playCommand(ids: List<Long>, start: Int) = controller.sendCustomCommand(
        SessionProtocol.command(SessionProtocol.PLAY),
        Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, ids.toLongArray())
            putInt(SessionProtocol.ARG_START, start)
            putInt(SessionProtocol.ARG_SHUFFLE, SessionProtocol.SHUFFLE_KEEP)
        },
    )

    @Test fun shuffleOnRightAfterPlayKeepsTheStartSongFirst() {
        start()
        val ids = tracks.map { it.id }
        playCommand(ids, 2)
        await(shuffleCommand(true))
        assertTrue(player.shuffleModeEnabled)
        idleUntil { playOrderIds().first() == ids[2] && playOrderIds().toSet() == ids.toSet() }
    }

    @Test fun theQueueGetsMoreOnlyAfterTheShuffledOrderIsMade() {
        start()
        val ids = tracks.map { it.id }
        // The player's own random order puts the playing song anywhere, near the end at times; the
        // songs that keep the queue going must not come in before the playing song goes first.
        repeat(8) {
            playCommand(ids, 0)
            idleUntil { player.mediaItemCount == ids.size && player.currentMediaItemIndex == 0 }
            await(shuffleCommand(true))
            idleUntil { playOrderIds().let { it.first() == ids[0] && it.size == ids.size && it.toSet() == ids.toSet() } }
            await(shuffleCommand(false))
        }
    }

    @Test fun shuffleOffRightAfterPlayWinsOverTheShuffleBeingComputed() {
        start()
        val ids = tracks.map { it.id }
        play(ids.take(3), 0)
        await(shuffleCommand(true))
        // The new queue is shuffled (shuffle was on) while "off" is already on its way.
        playCommand(ids, 3)
        await(shuffleCommand(false))
        assertFalse(player.shuffleModeEnabled)
        assertEquals(ids, playOrderIds())
    }

    // ------------------------------------------------------------------ resuming with nothing saved

    @Test fun emptyingTheQueueForgetsTheSavedOne() {
        start()
        play(tracks.map { it.id }, 0)
        player.pause()
        idleUntil { savedJson() != null }

        player.clearMediaItems()
        idleUntil { savedJson() == null }
    }

    /**
     * Closing FreeSong closes the music for good: no media button receiver, so Media3 refuses the
     * system's "recent" root and Android shows no resume card that could start it again.
     */
    @Test fun closedAppLeavesNothingForTheSystemToResume() {
        val receivers = app.packageManager.queryBroadcastReceivers(
            android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).setPackage(app.packageName),
            0,
        )
        assertTrue(receivers.isEmpty())
    }

    @Test fun headsetPlayWithNothingSavedPlaysTheLibraryInsteadOfFailing() {
        start()
        val result = await(callback.onPlaybackResumption(session, appController, true))
        assertEquals(tracks.map { it.id }.toSet(), result.mediaItems.map { it.mediaId.toLong() }.toSet())
        assertEquals(0, result.startIndex)
    }

    @Test fun savedQueueWhoseSongsWereAllDeletedFallsBackToTheLibraryAndIsForgotten() {
        runBlocking {
            graph.settings.setLastQueueJson(QueueSnapshot(ids = listOf(9_999L, 9_998L), index = 0).encode())
        }
        start()
        val result = await(callback.onPlaybackResumption(session, appController, true))
        assertEquals(6, result.mediaItems.size)
        idleUntil { savedJson() == null }
    }

    @Test fun nothingToResumeForTheSystemCardIsAnError() {
        start()
        val error = runCatching { await(callback.onPlaybackResumption(session, appController, false)) }.exceptionOrNull()
        assertTrue(error is ExecutionException)
        assertNull(currentId())
    }

    @Test fun anOnlineQueueIsVisibleToTheAppController() {
        start()
        val remote = listOf(
            com.villamediana.sound.online.RemoteTrack("dQw4w9WgXcQ", "https://music.youtube.com/watch?v=dQw4w9WgXcQ", "Song A", "Artist A", durationMs = 200_000, thumbnailUrl = "https://i.ytimg.com/vi/x/hqdefault.jpg", fromMusicCatalog = true),
            com.villamediana.sound.online.RemoteTrack("9bZkp7q19f0", "https://music.youtube.com/watch?v=9bZkp7q19f0", "Song B", "Artist B", durationMs = 180_000, fromMusicCatalog = true),
        )
        val transient = remote.map { it.asTransientTrack() }
        val args = Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, transient.map { it.id }.toLongArray())
            putInt(SessionProtocol.ARG_START, 0)
            putInt(SessionProtocol.ARG_SHUFFLE, SessionProtocol.SHUFFLE_KEEP)
            SessionProtocol.putSource(this, PlaySource(PlaySource.Type.SEARCH, "q"))
            SessionProtocol.putOnline(this, transient)
        }
        send(SessionProtocol.PLAY, args)
        idleUntil { player.mediaItemCount == 2 }
        // What MediaPlayerConnection reads to fill PlaybackState.current (the mini player needs it).
        idleUntil { controller.mediaItemCount == 2 }
        val item = controller.currentMediaItem
        val track = MediaItems.onlineTrack(item)
        assertTrue("controller sees no current online track (mini player stays hidden)", track != null)
        assertEquals("Song A", track!!.title)
    }

    @Test fun theAppControllerSeesTheQueueAndCanControlIt() {
        start()
        play(tracks.map { it.id }, 0)
        idleUntil { controller.mediaItemCount == tracks.size }
        assertTrue(controller.availableCommands.contains(Player.COMMAND_GET_TIMELINE))
        assertTrue(controller.availableCommands.contains(Player.COMMAND_PLAY_PAUSE))
        assertEquals(tracks.first().id.toString(), controller.currentMediaItem?.mediaId)
    }

    // ------------------------------------------------------------------ the queue never ends

    private fun suggestedIds(): List<Long> {
        val order = PlayOrder.of(player.currentTimeline, player.shuffleModeEnabled)
        return order.toList().map { player.getMediaItemAt(it) }.filter(MediaItems::isSuggested).map { it.mediaId.toLong() }
    }

    @Test fun theQueueKeepsGettingSongsMarkedAsTheAppsAndNeverRunsOut() {
        start()
        val list = tracks.take(2).map { it.id }
        play(list, 0)
        // One song left after the playing one: more of yours come after the list, marked as the app's.
        idleUntil { player.mediaItemCount > 2 }
        assertEquals(list, playOrderIds().take(2))
        assertEquals(playOrderIds().drop(2), suggestedIds())
        assertTrue(suggestedIds().none { it in list })

        // Near the end again (every song of the library is in the queue now): it still goes on.
        val before = player.mediaItemCount
        player.seekTo(before - 2, 0)
        idleUntil { player.mediaItemCount > before }
        assertEquals(playOrderIds().drop(2), suggestedIds())
    }

    @Test fun addToQueueGoesAfterYourSongsAndBeforeTheAppsOnes() {
        start()
        play(tracks.take(2).map { it.id }, 0)
        idleUntil { player.mediaItemCount > 2 }
        val suggested = suggestedIds()
        add(listOf(tracks[5].id), SessionProtocol.WHERE_END)
        assertEquals(listOf(tracks[0].id, tracks[1].id, tracks[5].id) + suggested, playOrderIds())
        assertEquals(suggested, suggestedIds())
    }

    // ------------------------------------------------------------------ the queue follows what was done to it

    private fun insertSongs(artist: String, genre: String, count: Int): List<Track> = runBlocking {
        val audio = wav(20)
        (1..count).map { i ->
            val f = File(tmp.root, "$artist-$i.wav").apply { writeBytes(audio) }
            val t = Track(title = "$artist $i", artist = artist, genre = genre, filePath = f.absolutePath, durationMs = 20_000)
            t.copy(id = graph.db.tracks().insert(t))
        }
    }

    private fun remove(id: Long) = send(SessionProtocol.QUEUE_REMOVE, Bundle().apply { putInt(SessionProtocol.ARG_INDEX, playOrderIds().indexOf(id)) })

    private fun move(id: Long, to: Int) = send(
        SessionProtocol.QUEUE_MOVE,
        Bundle().apply {
            putInt(SessionProtocol.ARG_FROM, playOrderIds().indexOf(id))
            putInt(SessionProtocol.ARG_TO, to)
        },
    )

    @Test fun whatWasTakenOutAndPulledUpShapesTheAppsPicksAndNothingElse() {
        val loud = insertSongs("Loud", "Rock", 4).map { it.id }
        val quiet = insertSongs("Quiet", "MPB", 3).map { it.id }
        start()
        val mine = tracks.take(2).map { it.id }
        play(mine, 0)
        // Paused: the test's clock runs fast, and this is about the queue, not about songs ending.
        player.pause()
        // The app keeps the queue going with the rest of the library, marked as its own picks.
        idleUntil { player.mediaItemCount == tracks.size + loud.size + quiet.size }
        assertTrue(suggestedIds().containsAll(loud + quiet))

        // Two songs of one artist taken out of what comes next, one of another pulled up to play next.
        remove(loud[0])
        remove(loud[1])
        move(quiet[1], 1)
        val before = playOrderIds()
        assertEquals(listOf(mine[0], quiet[1], mine[1]), before.take(3))
        assertTrue("nothing moves by itself while the queue is being edited", before.containsAll(listOf(loud[2], loud[3])))

        // The queue's sheet closes: up to the furthest place the edits reached, the queue stays exactly
        // as left; only after it do the picks follow (the artist taken out twice leaves).
        val reach = handMarkPos()
        assertTrue(reach >= 2)
        send(SessionProtocol.QUEUE_SETTLED)
        idle(500)
        val after = playOrderIds()
        assertEquals(before.take(reach + 1), after.take(reach + 1))
        assertEquals(mine[0], currentId())
        assertTrue(after.drop(reach + 1).none { it in loud })
        // Nothing new came into the middle: whatever is new sits after everything that was there.
        val kept = after.filter { it in before }
        assertEquals(kept, after.take(kept.size))

        // Settled again with nothing new: nothing changes.
        send(SessionProtocol.QUEUE_SETTLED)
        idle(300)
        assertEquals(after, playOrderIds())
    }

    @Test fun aListOfTheListenersOwnIsNeverTouchedByTheMood() {
        autoplay(false)
        val loud = insertSongs("Loud", "Rock", 3).map { it.id }
        start()
        val list = tracks.map { it.id } + loud
        play(list, 0)
        player.pause()
        remove(loud[0])
        remove(loud[1])
        move(tracks[4].id, 1)
        val before = playOrderIds()
        send(SessionProtocol.QUEUE_SETTLED)
        idle(500)
        assertEquals(before, playOrderIds())
        assertTrue(loud[2] in playOrderIds())
    }

    private fun playAs(ids: List<Long>, source: PlaySource) = send(
        SessionProtocol.PLAY,
        Bundle().apply {
            putLongArray(SessionProtocol.ARG_IDS, ids.toLongArray())
            putInt(SessionProtocol.ARG_START, 0)
            SessionProtocol.putSource(this, source)
        },
    )

    @Test fun whatFollowsTheListShowsAsSoonAsItStarts() {
        start()
        val list = tracks.take(4).map { it.id }
        play(list, 0)
        player.pause()
        // Three songs still to go: the suggestions after the list are already there to see and edit.
        idleUntil { suggestedIds().isNotEmpty() }
        assertEquals(list, playOrderIds().take(4))
        assertEquals(playOrderIds().drop(4), suggestedIds())
        assertEquals(tracks.drop(4).map { it.id }.toSet(), suggestedIds().toSet())
        // Settled with them showing: nothing more comes until few songs are left.
        val count = player.mediaItemCount
        idle(300)
        assertEquals(count, player.mediaItemCount)
    }

    @Test fun aHomeListPlayedAsARadioKeepsItsSongsWhereTheyAre() {
        val loud = insertSongs("Loud", "Rock", 3).map { it.id }
        start()
        val list = tracks.take(3).map { it.id } + loud
        playAs(list, PlaySource(PlaySource.Type.RADIO, "Feitos pra você", "discover:foryou"))
        player.pause()
        idleUntil { suggestedIds().isNotEmpty() }
        remove(loud[0])
        remove(loud[1])
        move(tracks[2].id, 1)
        val mine = listOf(tracks[0].id, tracks[2].id, tracks[1].id, loud[2])
        assertEquals(mine, playOrderIds().take(4))
        send(SessionProtocol.QUEUE_SETTLED)
        idle(500)
        // Nothing came into the middle of the list, nothing of it left: only what follows it may change.
        assertEquals(mine, playOrderIds().take(4))
        assertTrue(playOrderIds().drop(4).all { it in suggestedIds() })
    }

    @Test fun aRadioAdaptsOnlyAfterTheSongTheListenerMovedUp() {
        val loud = insertSongs("Loud", "Rock", 3).map { it.id }
        val quiet = insertSongs("Quiet", "MPB", 2).map { it.id }
        start()
        val t = tracks.map { it.id }
        val list = listOf(t[0], loud[0], t[1], loud[1], t[2], quiet[0], loud[2], quiet[1])
        playAs(list, PlaySource(PlaySource.Type.RADIO, "Rádio", "1234"))
        player.pause()
        idleUntil { suggestedIds().isNotEmpty() }
        // A quiet one pulled up to the fourth place, from far down: the edit reached that far.
        move(quiet[1], 3)
        val head = listOf(t[0], loud[0], t[1], quiet[1])
        assertEquals(head, playOrderIds().take(4))
        val edited = playOrderIds()
        send(SessionProtocol.QUEUE_SETTLED)
        idle(500)
        // Up to where it was taken from (the radio's last song), everything stays as the listener left it.
        assertEquals(edited.take(list.size), playOrderIds().take(list.size))
    }

    @Test fun aRadioAdaptsOnlyAfterTheSongTheListenerMovedUpNearby() {
        val loud = insertSongs("Loud", "Rock", 3).map { it.id }
        val quiet = insertSongs("Quiet", "MPB", 2).map { it.id }
        start()
        val t = tracks.map { it.id }
        val list = listOf(t[0], loud[0], t[1], quiet[1], loud[1], t[2], quiet[0], loud[2])
        playAs(list, PlaySource(PlaySource.Type.RADIO, "Rádio", "1234"))
        player.pause()
        idleUntil { suggestedIds().isNotEmpty() }
        // A quiet one pulled up one place, to the third: the edit reached only the fourth place.
        move(quiet[1], 2)
        val head = listOf(t[0], loud[0], quiet[1], t[1])
        assertEquals(head, playOrderIds().take(4))
        send(SessionProtocol.QUEUE_SETTLED)
        idleUntil { playOrderIds()[4] == quiet[0] }
        // Up to the song moved by hand nothing changed — not even the loud song before it.
        assertEquals(head, playOrderIds().take(4))
        // After it the radio follows the mood: the quiet song first, the loud one last.
        assertEquals(quiet[0], playOrderIds()[4])
    }

    /** Play position (unshuffled) of the furthest song the listener's edits reached; -1: none. */
    private fun handMarkPos(): Int {
        val id = PlaybackService::class.java.getDeclaredField("handMark").apply { isAccessible = true }.get(service.get()) as String?
        return (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == id } ?: -1
    }

    @Test fun turningAutoplayOffTakesTheSuggestionsShowingAway() {
        start()
        // Long enough not to be ending (a list ending becomes a smart queue, which goes on regardless).
        val list = tracks.take(5).map { it.id }
        play(list, 0)
        player.pause()
        idleUntil { suggestedIds().isNotEmpty() }
        autoplay(false)
        idleUntil { suggestedIds().isEmpty() }
        assertEquals(list, playOrderIds())
    }

    private fun moodEdits(): List<com.villamediana.sound.smart.QueueMood.Edit> =
        (PlaybackService::class.java.getDeclaredField("mood").apply { isAccessible = true }.get(service.get()) as com.villamediana.sound.smart.QueueMood).edits

    @Test fun aRadioSongSkippedRightAwayTellsTheQueueNotNow() {
        autoplay(false)
        start()
        val list = tracks.map { it.id }
        playAs(list, PlaySource(PlaySource.Type.RADIO, "Rádio", "1234"))
        idleUntil { player.playbackState == Player.STATE_READY }
        // Paused: the test's clock runs fast and the song must not end by itself first.
        player.pause()
        player.seekToNextMediaItem()
        idleUntil { currentId() == list[1] }
        assertEquals(listOf("id:${list[0]}"), moodEdits().filter { it.kind == com.villamediana.sound.smart.QueueMood.Kind.SKIPPED }.map { it.key })
        // A song picked further down says nothing against the one left.
        player.seekTo(4, 0)
        idleUntil { currentId() == list[4] }
        assertEquals(1, moodEdits().count { it.kind == com.villamediana.sound.smart.QueueMood.Kind.SKIPPED })
    }

    @Test fun aSongUnlikedWhilePlayingKeepsPlayingAndLeavesThePhoneAfter() {
        runBlocking { graph.settings.setLikeDownloads(true) }
        try {
            val f = File(tmp.root, "liked.wav").apply { writeBytes(wav(20)) }
            val liked = runBlocking {
                val t = Track(title = "Liked", artist = "Artist", filePath = f.absolutePath, durationMs = 20_000, videoId = "likedVid01", liked = true)
                t.copy(id = graph.db.tracks().insert(t))
            }
            autoplay(false)
            start()
            play(listOf(liked.id, tracks[0].id), 0)
            player.pause()
            idleUntil { PlaybackPulse.current.value == "likedVid01" }
            graph.likeTrack(liked.id, false)
            idleUntil { runBlocking { graph.db.tracks().getMany(listOf(liked.id)) }.singleOrNull()?.liked == false }
            idle(500)
            // Still playing, still in the queue, still on the phone.
            assertEquals(liked.id, currentId())
            assertEquals(listOf(liked.id, tracks[0].id), playOrderIds())
            assertTrue(runBlocking { graph.db.tracks().getMany(listOf(liked.id)) }.isNotEmpty())
            // The player moves on: now it leaves the phone (and the queue).
            player.seekToNextMediaItem()
            idleUntil { runBlocking { graph.db.tracks().getMany(listOf(liked.id)) }.isEmpty() }
            idleUntil { liked.id !in playOrderIds() }
            assertEquals(tracks[0].id, currentId())
        } finally {
            runBlocking { graph.settings.setLikeDownloads(false) }
        }
    }

    // ------------------------------------------------------------------ the song playing stays put

    /** "Tocar a seguir" / "Adicionar à fila" never move the song playing (no seek, no other song). */
    private fun addKeepsThePlayingSong(shuffle: Int, where: String) {
        autoplay(false)
        start()
        play(tracks.take(3).map { it.id }, 0, shuffle)
        idleUntil { player.playbackState == Player.STATE_READY }
        // Paused mid-song: here the clock doesn't run the songs out, so any move shows.
        player.pause()
        player.seekTo(player.currentMediaItemIndex, 12_000)
        idle(100)
        val playing = currentId()
        val moves = ArrayList<String>()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                moves += "${o.mediaItemIndex}@${o.positionMs} -> ${n.mediaItemIndex}@${n.positionMs} ($reason)"
            }
        })
        add(listOf(tracks[5].id), where)
        idle(200)
        assertEquals(emptyList<String>(), moves)
        assertEquals(playing, currentId())
        assertEquals(12_000L, player.currentPosition)
        assertTrue(tracks[5].id in playOrderIds())
    }

    /** How far the service says a song sounds from its own key (the players' audio asks as it flows). */
    private fun transposeOf(mediaId: String?): Int =
        PlaybackService::class.java.getDeclaredMethod("transposeOf", String::class.java).apply { isAccessible = true }.invoke(service.get(), mediaId) as Int

    @Test fun aSongSoundsInItsChordsKeyOnlyWhileTheyShow() {
        start()
        val mine = com.villamediana.sound.chords.ChordSubject.of(tracks[0])!!.key
        val streamed = com.villamediana.sound.chords.ChordSubject.keyOfVideo("abcdefghijk")
        runBlocking {
            graph.chordShifts.set(mine, 2)
            graph.chordShifts.set(streamed, -3)
        }
        try {
            // The lyrics closed, or the chords off: every song as recorded.
            assertEquals(0, transposeOf(tracks[0].id.toString()))
            send(SessionProtocol.TRANSPOSE, Bundle().apply { putBoolean(SessionProtocol.ARG_ENABLED, true) })
            idleUntil { transposeOf(tracks[0].id.toString()) == 2 }
            assertEquals(-3, transposeOf("yt:abcdefghijk"))
            // A song nobody transposed, one that isn't there, audio of no song.
            assertEquals(0, transposeOf(tracks[1].id.toString()))
            assertEquals(0, transposeOf("999999"))
            assertEquals(0, transposeOf(null))
            // The "+" by the chords, while it plays.
            runBlocking { graph.chordShifts.set(mine, 3) }
            assertEquals(3, transposeOf(tracks[0].id.toString()))
            send(SessionProtocol.TRANSPOSE, Bundle().apply { putBoolean(SessionProtocol.ARG_ENABLED, false) })
            assertEquals(0, transposeOf(tracks[0].id.toString()))
            assertEquals(0, transposeOf("yt:abcdefghijk"))
        } finally {
            runBlocking {
                graph.chordShifts.set(mine, 0)
                graph.chordShifts.set(streamed, 0)
            }
        }
    }

    @Test fun addingToTheEndKeepsTheSongWhereItIs() = addKeepsThePlayingSong(SessionProtocol.SHUFFLE_OFF, SessionProtocol.WHERE_END)
    @Test fun playNextKeepsTheSongWhereItIs() = addKeepsThePlayingSong(SessionProtocol.SHUFFLE_OFF, SessionProtocol.WHERE_NEXT)
    @Test fun addingWhileShuffledKeepsTheSongWhereItIs() = addKeepsThePlayingSong(SessionProtocol.SHUFFLE_ON, SessionProtocol.WHERE_END)
    @Test fun playNextWhileShuffledKeepsTheSongWhereItIs() = addKeepsThePlayingSong(SessionProtocol.SHUFFLE_ON, SessionProtocol.WHERE_NEXT)
}
