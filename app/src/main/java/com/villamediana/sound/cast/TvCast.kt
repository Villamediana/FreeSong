package com.villamediana.sound.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueData
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.villamediana.sound.data.AudioQuality
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.data.isOnline
import com.villamediana.sound.online.AudioStream
import com.villamediana.sound.online.YouTubeSource
import com.villamediana.sound.playback.FollowingPlayer
import com.villamediana.sound.playback.MediaPlayerConnection
import com.villamediana.sound.playback.PlaybackGate
import com.villamediana.sound.playback.stream.ChunkedHttpDataSource
import com.villamediana.sound.playback.stream.StreamDataSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** A TV (Chromecast, Google TV…) on the home network. */
data class TvRoute(val id: String, val name: String)

/**
 * Sending to a TV. The TV plays with Google's own receiver (nothing of FreeSong's on it): the phone
 * hands it the queue from the song playing, and serves the songs to it on the home network
 * ([LanServer]): the files on the phone, and the streamed ones fetched the way the phone always
 * fetches them (a googlevideo address only works for whoever asked for it).
 *
 * While the TV plays, this phone's player waits paused on the same song and the app's buttons (play,
 * next, a song in the queue…) move the TV instead; a new list played goes to the TV, and so do the
 * songs added to the queue. "This phone" brings it back where the TV was.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(FlowPreview::class)
class TvCast(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: () -> MediaPlayerConnection,
    private val youTube: () -> YouTubeSource,
) {
    private val main = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate)
    private var cast: CastContext? = null
    private var router: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private var server: LanServer? = null
    private var session: CastSession? = null
    private var watching: Job? = null
    private var discovering = 0

    private val _routes = MutableStateFlow<List<TvRoute>>(emptyList())
    /** The TVs found while looking ([discover]). */
    val routes: StateFlow<List<TvRoute>> = _routes.asStateFlow()

    private val _connected = MutableStateFlow<String?>(null)
    /** The TV playing now (its name), or null. */
    val connected: StateFlow<String?> = _connected.asStateFlow()

    private val _volume = MutableStateFlow<Double?>(null)
    /** The TV's own volume (0..1) while it plays: the volume bar moves it, not the phone's. */
    val volume: StateFlow<Double?> = _volume.asStateFlow()

    fun setVolume(level: Double) {
        val s = session ?: return
        val v = level.coerceIn(0.0, 1.0)
        _volume.value = v
        main.launch { runCatching { s.setVolume(v) } }
    }

    private val volumeListener = object : Cast.Listener() {
        override fun onVolumeChanged() {
            session?.let { s -> runCatching { s.volume }.getOrNull()?.let { _volume.value = it } }
        }
    }

    private val _connecting = MutableStateFlow<String?>(null)
    /** The TV being connected to (its route id). */
    val connecting: StateFlow<String?> = _connecting.asStateFlow()

    /** Google's Cast on this phone (a phone without Google Play services has no TVs). */
    private fun withCast(block: (CastContext) -> Unit) {
        cast?.let { return block(it) }
        runCatching {
            CastContext.getSharedInstance(context, Executors.newSingleThreadExecutor())
                .addOnSuccessListener { c ->
                    if (cast == null) {
                        cast = c
                        c.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
                        // The app was closed with the TV playing: it carries on with it.
                        c.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let { attach(it, load = false) }
                    }
                    block(c)
                }
        }
    }

    /** Called once at start: picks up a TV already playing. */
    fun start() {
        if (android.os.Build.FINGERPRINT == "robolectric") return
        main.launch { withCast { } }
    }

    // ---------------------------------------------------------------- finding TVs

    /** Looking for TVs while [on] (the output sheet is open): it costs battery, so only then. */
    fun discover(on: Boolean) = main.launch {
        if (on) {
            discovering++
            if (discovering == 1) withCast { c ->
                val r = MediaRouter.getInstance(context)
                val s = c.mergedSelector ?: MediaRouteSelector.Builder()
                    .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
                    .build()
                router = r
                selector = s
                r.addCallback(s, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
                publishRoutes()
            }
        } else if (discovering > 0) {
            discovering--
            if (discovering == 0) router?.removeCallback(routerCallback)
        }
    }

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = publishRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = publishRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = publishRoutes()
    }

    private fun publishRoutes() {
        val r = router ?: return
        val s = selector ?: return
        _routes.value = r.routes
            .filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(s) }
            .map { TvRoute(it.id, it.name) }
            .distinctBy { it.id }
    }

    // ---------------------------------------------------------------- sending

    /** Sends what plays to [routeId] (no TV while in a jam: the jam already says what plays). */
    fun connect(routeId: String) = main.launch {
        if (player().gate != null && player().gate !== gate) return@launch
        val route = router?.routes?.firstOrNull { it.id == routeId } ?: return@launch
        _connecting.value = routeId
        route.select()
    }

    /** Back to this phone: it plays on from where the TV was. */
    fun backToPhone() = main.launch {
        val c = cast ?: return@launch
        val client = session?.remoteMediaClient
        val key = client?.mediaStatus?.let { st -> st.getQueueItemById(st.currentItemId)?.customData?.optString(KEY) }
        val position = client?.approximateStreamPosition ?: 0L
        detach()
        c.sessionManager.endCurrentSession(true)
        val p = player()
        val index = key?.let { k -> p.state.value.queue.indexOfFirst { keyOf(it) == k } } ?: -1
        if (index >= 0) p.followSkip(index, position, play = true)
        else p.resume()
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session, load = true)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session, load = false)
        override fun onSessionEnded(session: CastSession, error: Int) = detach()
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _connecting.value = null
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = detach()
    }

    private fun attach(s: CastSession, load: Boolean) {
        val client = s.remoteMediaClient ?: return
        val address = homeAddress() ?: return s.let { cast?.sessionManager?.endCurrentSession(true); Unit }
        session = s
        _connecting.value = null
        _connected.value = s.castDevice?.friendlyName ?: "TV"
        s.addCastListener(volumeListener)
        _volume.value = runCatching { s.volume }.getOrNull()
        server?.stop()
        server = LanServer(address, ::serve).start()
        client.registerCallback(statusCallback)
        client.addProgressListener(progress, PROGRESS_MS)
        player().gate = gate
        if (load) {
            val p = player()
            main.launch {
                val pos = p.livePositionMs()
                p.pauseHere()
                loadFromPhone(pos)
            }
        }
        watchQueue()
        show()
    }

    private fun detach() {
        session?.let { runCatching { it.removeCastListener(volumeListener) } }
        _volume.value = null
        session?.remoteMediaClient?.let {
            it.unregisterCallback(statusCallback)
            it.removeProgressListener(progress)
        }
        session = null
        watching?.cancel()
        server?.stop()
        server = null
        if (player().gate === gate) player().gate = null
        player().showRemote(null)
        _connected.value = null
        _connecting.value = null
        streams.clear()
    }

    /** The phone's queue from the song playing, onto the TV, at [positionMs]. */
    private fun loadFromPhone(positionMs: Long) {
        val client = session?.remoteMediaClient ?: return
        val st = player().state.value
        val from = st.queueIndex.coerceAtLeast(0)
        val items = st.queue.drop(from).take(MAX_ITEMS).mapNotNull { item(it) }
        if (items.isEmpty()) return
        val queue = MediaQueueData.Builder().setItems(items).setStartIndex(0).setRepeatMode(MediaStatus.REPEAT_MODE_REPEAT_OFF).build()
        client.load(MediaLoadRequestData.Builder().setQueueData(queue).setAutoplay(true).setCurrentTime(positionMs.coerceAtLeast(0)).build())
    }

    /** The phone's queue changed (a new list, songs added, moved, the radio going on): the TV follows. */
    private fun watchQueue() {
        watching?.cancel()
        watching = main.launch {
            player().state
                .map { st -> st.queue.map(::keyOf) to st.queueIndex }
                .distinctUntilChanged()
                .debounce(QUEUE_SETTLE_MS)
                .collect { (keys, index) ->
                    val client = session?.remoteMediaClient ?: return@collect
                    val status = client.mediaStatus ?: return@collect
                    val onTv = status.queueItems.mapNotNull { it.customData?.optString(KEY) }
                    val currentOnTv = status.getQueueItemById(status.currentItemId)?.customData?.optString(KEY)
                    val here = keys.getOrNull(index)
                    val upcomingHere = keys.drop(index + 1).take(MAX_ITEMS)
                    when {
                        here == null -> Unit
                        // A new list on the phone (or a song picked that the TV doesn't have): it starts on the TV.
                        currentOnTv != here && here !in onTv -> loadFromPhone(0)
                        currentOnTv != here -> jumpTo(client, status, here)
                        else -> {
                            val afterOnTv = onTv.dropWhile { it != currentOnTv }.drop(1)
                            if (afterOnTv != upcomingHere) replaceUpcoming(client, status)
                        }
                    }
                }
        }
    }

    /** The songs after the one the TV plays become the phone's. */
    private fun replaceUpcoming(client: RemoteMediaClient, status: MediaStatus) {
        val st = player().state.value
        val items = status.queueItems
        val at = items.indexOfFirst { it.itemId == status.currentItemId }
        if (at < 0) return
        val remove = items.drop(at + 1).map { it.itemId }.toIntArray()
        val add = st.queue.drop(st.queueIndex + 1).take(MAX_ITEMS).mapNotNull { item(it) }
        if (remove.isNotEmpty()) client.queueRemoveItems(remove, null)
        if (add.isNotEmpty()) client.queueInsertItems(add.toTypedArray(), MediaQueueItem.INVALID_ITEM_ID, null)
    }

    private fun jumpTo(client: RemoteMediaClient, status: MediaStatus, key: String) {
        val item = status.queueItems.firstOrNull { it.customData?.optString(KEY) == key } ?: return
        client.queueJumpToItem(item.itemId, null)
    }

    // ---------------------------------------------------------------- the TV says

    private val statusCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            show()
            follow()
        }

        override fun onQueueStatusUpdated() = follow()
    }

    private val progress = RemoteMediaClient.ProgressListener { _, _ -> show() }

    private fun show() {
        val client = session?.remoteMediaClient ?: return
        val name = _connected.value ?: return
        player().showRemote(
            MediaPlayerConnection.Remote(
                name = name,
                playing = client.isPlaying || client.isBuffering,
                positionMs = client.approximateStreamPosition.coerceAtLeast(0),
                durationMs = client.streamDuration.coerceAtLeast(0),
            ),
        )
    }

    /** The TV went to another song: the phone's player waits on that one (paused). */
    private fun follow() {
        val status = session?.remoteMediaClient?.mediaStatus ?: return
        val key = status.getQueueItemById(status.currentItemId)?.customData?.optString(KEY) ?: return
        val p = player()
        val st = p.state.value
        if (st.queue.getOrNull(st.queueIndex)?.let(::keyOf) == key) return
        val index = st.queue.indices.firstOrNull { it > st.queueIndex && keyOf(st.queue[it]) == key }
            ?: st.queue.indexOfFirst { keyOf(it) == key }
        if (index >= 0) (p as FollowingPlayer).followSkip(index, 0, play = false)
    }

    /** The app's buttons move the TV while it plays. */
    private val gate = object : PlaybackGate {
        private fun client() = session?.remoteMediaClient
        private fun on(block: (RemoteMediaClient) -> Unit): Boolean {
            val c = client() ?: return false
            main.launch { block(c) }
            return true
        }

        override fun togglePlayPause() = on { if (it.isPlaying || it.isBuffering) it.pause() else it.play() }
        override fun resume() = on { it.play() }
        override fun pause() = on { it.pause() }
        override fun next() = on { it.queueNext(null) }
        override fun previous() = on {
            if (it.approximateStreamPosition > RESTART_MS) it.seek(MediaSeekOptions.Builder().setPosition(0).build())
            else it.queuePrev(null)
        }
        override fun seekTo(positionMs: Long) = on { it.seek(MediaSeekOptions.Builder().setPosition(positionMs).build()) }
        override fun skipTo(queueIndex: Int): Boolean {
            val c = client() ?: return false
            val key = player().state.value.queue.getOrNull(queueIndex)?.let(::keyOf) ?: return true
            main.launch {
                val st = c.mediaStatus
                if (st != null && st.queueItems.any { it.customData?.optString(KEY) == key }) jumpTo(c, st, key)
                else (player() as FollowingPlayer).followSkip(queueIndex, 0, play = false)
            }
            return true
        }

        // A new list, songs added or moved: the phone's queue changes (paused) and the TV follows it.
        override fun play(tracks: List<Track>, startIndex: Int) = false
        override fun enqueue(tracks: List<Track>, next: Boolean) = false
        override fun removeAt(queueIndex: Int) = false
        override fun move(from: Int, to: Int) = false
        override fun setShuffle(enabled: Boolean) = false
        override fun cycleRepeat() = false
    }

    // ---------------------------------------------------------------- the songs, served

    private fun keyOf(t: Track): String = t.videoId?.takeIf { t.isOnline && it.isNotBlank() }?.let { "s/$it" } ?: "f/${t.id}"

    private val tracksByKey = ConcurrentHashMap<String, Track>()

    private fun item(t: Track): MediaQueueItem? {
        val s = server ?: return null
        val key = keyOf(t)
        if (!t.isOnline && !File(t.filePath).isFile) return null
        tracksByKey[key] = t
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
            putString(MediaMetadata.KEY_TITLE, t.title)
            putString(MediaMetadata.KEY_ARTIST, t.artist)
            t.album?.let { putString(MediaMetadata.KEY_ALBUM_TITLE, it) }
            coverUrl(t)?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val url = s.url(key)
        val info = MediaInfo.Builder(url)
            .setContentUrl(url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(if (t.isOnline) "audio/mp4" else t.mimeType)
            .setMetadata(meta)
            .apply { if (t.durationMs > 0) setStreamDuration(t.durationMs) }
            .build()
        return MediaQueueItem.Builder(info).setAutoplay(true).setCustomData(JSONObject().put(KEY, key)).build()
    }

    private fun coverUrl(t: Track): String? {
        val cover = t.coverPath
        return when {
            cover != null && cover.startsWith("https://") -> cover
            cover != null && File(cover).isFile -> server?.url("c/${t.id}")
            t.isOnline && !t.videoId.isNullOrBlank() -> "https://i.ytimg.com/vi/${t.videoId}/hqdefault.jpg"
            else -> null
        }
    }

    /** Streams found for the TV, by video (AAC: every TV plays it). */
    private val streams = ConcurrentHashMap<String, AudioStream>()

    private fun serve(path: List<String>): LanBody? {
        if (path.size != 2) return null
        val (kind, id) = path
        return when (kind) {
            "f" -> tracksByKey["f/$id"]?.let { t -> fileBody(File(t.filePath), t.mimeType) }
            "c" -> tracksByKey["f/$id"]?.coverPath?.let { File(it) }?.takeIf { it.isFile }?.let { fileBody(it, "image/jpeg") }
            "s" -> if (tracksByKey.containsKey("s/$id")) streamBody(id) else null
            else -> null
        }
    }

    private fun fileBody(file: File, mime: String) = LanBody(mime) { from ->
        val input = FileInputStream(file)
        var skipped = 0L
        while (skipped < from) {
            val n = input.skip(from - skipped)
            if (n <= 0) break
            skipped += n
        }
        LanBody.Opened(input, (file.length() - from).coerceAtLeast(0))
    }

    private fun stream(videoId: String, fresh: Boolean): AudioStream {
        if (!fresh) streams[videoId]?.let { return it }
        return runBlocking { youTube().audioStream(videoId, AudioQuality.COMPATIBLE) }.also { streams[videoId] = it }
    }

    private fun streamBody(videoId: String): LanBody {
        val first = stream(videoId, fresh = false)
        return LanBody(first.mimeType) { from ->
            val source = ChunkedHttpDataSource.Factory(StreamDataSources.http(), resolver = { uri, refresh ->
                if (refresh) Uri.parse(stream(videoId, fresh = true).url) else uri
            }).createDataSource()
            val length = source.open(DataSpec.Builder().setUri(Uri.parse(first.url)).setPosition(from).build())
            LanBody.Opened(DataSourceStream(source), length.takeIf { it != C.LENGTH_UNSET.toLong() && it >= 0 })
        }
    }

    private class DataSourceStream(private val source: androidx.media3.datasource.DataSource) : InputStream() {
        private val one = ByteArray(1)
        override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = source.read(b, off, len)
            return if (n == C.RESULT_END_OF_INPUT) -1 else n
        }
        override fun close() = runCatching { source.close() }.let { }
    }

    /** This phone's address on the home network (Wi-Fi or cable), where the TV can reach it. */
    private fun homeAddress(): InetAddress? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val local = cm?.allNetworks.orEmpty().firstNotNullOfOrNull { n ->
            val caps = cm?.getNetworkCapabilities(n) ?: return@firstNotNullOfOrNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return@firstNotNullOfOrNull null
            cm.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }
        return local ?: runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("eth")) }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }.getOrNull()
    }

    companion object {
        private const val KEY = "k"
        private const val MAX_ITEMS = 100
        private const val PROGRESS_MS = 1_000L
        private const val QUEUE_SETTLE_MS = 700L
        private const val RESTART_MS = 3_000L
    }
}
