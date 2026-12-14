package com.villamediana.sound.ui.recap

import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.data.asTransientTrack
import com.villamediana.sound.playback.PlaySource
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapStoryPlan
import com.villamediana.sound.stats.Recaps
import com.villamediana.sound.ui.components.formatLongDuration
import com.villamediana.sound.ui.components.glint
import com.villamediana.sound.ui.components.livingLight
import com.villamediana.sound.ui.nav.navigator
import com.villamediana.sound.ui.theme.Dimens
import com.villamediana.sound.ui.theme.SoundColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.villamediana.sound.stats.RecapChapter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RecapViewModel(val year: Int) : ViewModel() {
    private companion object {
        /** Marks the queue the story put on. */
        const val SOURCE = "recap"

        /** The song going away fades out this long, the next one fades in this long. */
        const val SWITCH_FADE_MS = 900L
        const val FADE_IN_MS = 1_800L

        /** The story's first song rises slowly with the opening. */
        const val OPEN_FADE_MS = 2_500L

        /** Leaving the story: its song fades out before what was on comes back. */
        const val LEAVE_FADE_MS = 600L
    }

    private val graph = SoundApplication.graph

    /**
     * The year, with what is known of its artists (genres, countries: [com.villamediana.sound.stats.RecapFacts]).
     * Nothing until what was learned before is loaded: the story is told from its first version.
     */
    val recap: StateFlow<Recap?> = run {
        val since = Recaps.span(year).first
        val facts = graph.recapFacts
        facts.warm(year)
        val plays = combine(graph.library.playEventsSince(since), graph.library.tracks, graph.library.onlinePlaysSince(since)) { events, tracks, online ->
            Triple(events, tracks.associateBy { it.id }, online)
        }
        combine(plays, facts.genres, facts.countries, facts.loaded) { (events, tracks, online), genres, countries, loaded ->
            if (!loaded) return@combine null
            val key = com.villamediana.sound.stats.RecapFacts::key
            Recaps.build(year, events, tracks, online, genreOf = { genres[key(it)] }, countryOf = { countries[key(it)] })
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The song the story put on, by key (null: none yet). */
    private var playing: String? = null

    /** Where each of the story's songs was left, so one coming back goes on from there. */
    private val leftAt = HashMap<String, Long>()

    /** The change of song under way (a fade out, then the next one fading in). */
    private var switching: kotlinx.coroutines.Job? = null

    /** What the player had before the story borrowed it (null: nothing), put back on the way out. */
    private var before: Before? = null

    private class Before(val queue: List<com.villamediana.sound.data.db.Track>, val index: Int, val source: PlaySource?, val positionMs: Long, val smart: Boolean, val playing: Boolean)

    /**
     * Leaving the story: when nothing was playing before it, its song keeps playing and goes on as
     * that song's radio (the listener stops it if they want). When something was, the story's songs
     * fade out and that comes back where it was. Untouched when the listener put something else on
     * meanwhile.
     */
    fun leave() {
        if (playing == null) return
        playing = null
        val wasSwitching = switching?.isActive == true
        switching?.cancel()
        val player = graph.player
        if (player.shared) return
        val b = before
        before = null
        if (player.state.value.source?.id != SOURCE) {
            // Left during the very first fade: the music from before was going away; it comes back.
            if (wasSwitching && b != null) player.cue(b.queue, b.index, b.source, b.positionMs, b.smart, b.playing, fadeInMs = if (b.playing) FADE_IN_MS else 0L)
            return
        }
        val wasPlaying = player.state.value.isPlaying
        val song = player.state.value.current
        if (wasPlaying && !wasSwitching && (b == null || !b.playing) && song != null) {
            val title = graph.appContext.getString(R.string.playback_source_radio, song.title)
            player.radioHere(PlaySource(PlaySource.Type.RADIO, title, song.videoId ?: song.id.toString()))
            return
        }
        graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            if (wasPlaying) {
                player.fadeOut(LEAVE_FADE_MS)
                kotlinx.coroutines.delay(LEAVE_FADE_MS)
            }
            if (player.state.value.source?.id != SOURCE) return@launch
            if (b == null) player.stop() else player.cue(b.queue, b.index, b.source, b.positionMs, b.smart, b.playing, fadeInMs = if (b.playing) FADE_IN_MS else 0L)
        }
    }

    override fun onCleared() = leave()

    /** The moving backdrop the full player uses: here, the song of the year's clip. */
    internal val canvas: com.villamediana.sound.playback.video.PlayerCanvas get() = graph.canvas

    /** Clips are on in the settings (the same switch as the full player's). Read only when asked: tests build this view model without a sound. */
    val videoOn: kotlinx.coroutines.flow.Flow<Boolean> get() = graph.settings.settings.map { it.playerVideo }.distinctUntilChanged()

    /** A jam is on: the story stays silent (the queue is everyone's). */
    val canSound: Boolean get() = !graph.player.shared

    /**
     * The year's songs behind the story: [song] ([RecapStoryPlan.soundtrack]), then the top songs.
     * A change of song is soft: the one playing fades out, the next fades in (from where it was left,
     * when it comes back). Sound off pauses what the story put on; on again picks it back up.
     */
    fun soundtrack(r: Recap, song: com.villamediana.sound.stats.RecapSong?, on: Boolean, title: String) {
        val player = graph.player
        if (player.shared) return
        if (!on) {
            switching?.cancel()
            if (playing != null && player.state.value.isPlaying) player.pauseHere()
            return
        }
        if (song == null) return
        val first = song.track ?: song.remote?.asTransientTrack() ?: return
        val songs = listOf(first) + r.topSongs.filter { it.key != song.key }.mapNotNull { it.track ?: it.remote?.asTransientTrack() }
        if (playing == song.key) {
            if (switching?.isActive != true && !player.state.value.isPlaying) player.togglePlayPause()
            return
        }
        val now = player.state.value
        if (playing == null) {
            before = now.takeIf { it.hasMedia && it.source?.id != SOURCE && it.queueIndex in it.queue.indices }?.let {
                Before(it.queue, it.queueIndex, it.source, player.positionNowMs(), it.smart, it.isPlaying)
            }
        }
        val leaving = playing
        playing = song.key
        val opening = leaving == null
        switching?.cancel()
        switching = viewModelScope.launch {
            if (now.isPlaying) {
                if (leaving != null && now.source?.id == SOURCE) leftAt[leaving] = player.positionNowMs()
                player.fadeOut(SWITCH_FADE_MS)
                kotlinx.coroutines.delay(SWITCH_FADE_MS)
            }
            player.playFaded(songs, 0, PlaySource(PlaySource.Type.SONGS, title, SOURCE), leftAt[song.key] ?: 0L, if (opening) OPEN_FADE_MS else FADE_IN_MS)
        }
    }
}

/**
 * Your year in music, told as a story (full screen, chapter after chapter) with your top songs
 * playing behind it. [soundtrack] false keeps it silent and [auto] false holds the time where
 * [story] says (tests).
 */
@Composable
fun RecapScreen(year: Int, soundtrack: Boolean = true, auto: Boolean = true, story: StoryState = remember { StoryState() }) {
    val vm: RecapViewModel = viewModel(key = "recap:$year") { RecapViewModel(year) }
    val live by vm.recap.collectAsStateWithLifecycle()
    // Told as it was when it opened: the numbers move while its songs play, the chapters don't. Only
    // what is learned online about the artists (genre, contradiction, passport) still enters, when it
    // arrives before its chapter: a first opening doesn't miss the passport.
    var recap by remember { mutableStateOf<Recap?>(null) }
    if (recap == null && live != null) recap = live
    val shownNow = recap
    val liveNow = live
    if (shownNow != null && liveNow != null) {
        val late = RecapStoryPlan.withLate(shownNow, liveNow, story.index)
        if (late !== shownNow) recap = late
    }
    val nav = navigator()
    val title = stringResource(R.string.recap_title_year, year)
    var soundOn by rememberSaveable { mutableStateOf(true) }
    // Light icons on the story's night, whatever the theme (and back on the way out).
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        onDispose { bars?.isAppearanceLightStatusBars = SoundColors.isLight }
    }
    val r = recap
    if (r == null) {
        Box(Modifier.fillMaxSize().background(StoryInk))
        return
    }
    var clip: androidx.media3.common.Player? = null
    if (soundtrack && !r.empty) {
        val chapters = remember(r) { RecapStoryPlan.chapters(r) }
        // The contradiction changes song midway: only that moment is watched, not every frame.
        val second by remember(chapters) {
            androidx.compose.runtime.derivedStateOf { chapters.getOrNull(story.index) == RecapChapter.CONTRAST && story.t >= RecapStoryPlan.CONTRAST_SWITCH }
        }
        val song = RecapStoryPlan.soundtrack(r, chapters, story.index, if (second) RecapStoryPlan.CONTRAST_SWITCH else 0f)
        val crown = chapters.getOrNull(story.index) == RecapChapter.SONG
        LaunchedEffect(song, soundOn) { vm.soundtrack(r, song, soundOn, title) }
        // The song of the year's clip behind its reveal (silent, a loop), when it has one.
        val clipId = r.topSongs.firstOrNull()?.let { RecapStoryPlan.clipOf(it) }?.takeIf { crown && !story.shot }
        clip = rememberRecapClip(vm, clipId)
    }
    RecapStory(
        recap = r,
        clip = clip,
        onClose = nav::back,
        state = story,
        auto = auto,
        soundOn = soundOn,
        canSound = soundtrack && vm.canSound && r.topSongs.isNotEmpty(),
        onSound = { soundOn = !soundOn },
    )
}

/** What the Início's card needs: the year, how long it was heard, the covers of its most played songs. */
data class RecapTeaser(val year: Int, val listenedMs: Long, val covers: List<com.villamediana.sound.stats.RecapCover> = emptyList()) {
    companion object {
        /** How many covers glide on the card. */
        const val COVERS = 12

        /** Sums up [year] ([span]) from the listens: time, and the covers ranked by plays (not skipped). */
        fun of(
            year: Int,
            span: LongRange,
            local: List<com.villamediana.sound.data.db.PlayEvent>,
            online: List<com.villamediana.sound.data.db.OnlinePlay>,
            tracks: Map<Long, com.villamediana.sound.data.db.Track>,
        ): RecapTeaser {
            var ms = 0L
            val plays = HashMap<String, Int>()
            val covers = HashMap<String, String>()
            for (e in local) {
                if (e.playedAt !in span) continue
                ms += e.listenedMs
                val t = tracks[e.trackId] ?: continue
                val key = t.videoId ?: "t:${t.id}"
                t.coverPath?.let { covers[key] = it }
                if (!e.skipped) plays.merge(key, 1, Int::plus)
            }
            for (p in online) {
                if (p.playedAt !in span) continue
                ms += p.listenedMs
                if (p.videoId !in covers) p.thumbnailUrl?.let { covers[p.videoId] = it }
                if (!p.skipped) plays.merge(p.videoId, 1, Int::plus)
            }
            val ranked = plays.entries.sortedByDescending { it.value }
                .mapNotNull { e -> covers[e.key] }.distinct().take(COVERS)
                .map { com.villamediana.sound.stats.RecapCover(it, it) }
            return RecapTeaser(year, ms, ranked)
        }
    }
}

/**
 * The Início's way in, from December 10th to January 1st: a living card — the story's light
 * drifting, the year's covers gliding by, a glint running over "Ver agora".
 */
@Composable
fun RecapEntry(teaser: RecapTeaser, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = SoundColors.Accent
    val light = remember(accent) { com.villamediana.sound.ui.components.LightTrio(hueShift(accent, 0f), hueShift(accent, 70f), hueShift(accent, -80f, value = 0.6f)) }
    val a = light.a
    val clock = com.villamediana.sound.ui.components.rememberFrameSeconds()
    val loop = androidx.compose.animation.core.rememberInfiniteTransition(label = "recap-entry")
    val breathe by loop.animateFloat(
        1f, 1.045f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1_200), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "breathe",
    )
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.Gutter)
            .height(184.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(StoryInk)
            // The story's light, three soft blobs going round.
            .livingLight(clock, light)
            .clickable(onClick = onClick),
    ) {
        if (teaser.covers.isNotEmpty()) {
            com.villamediana.sound.ui.components.CoverGlide(teaser.covers, clock, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(170.dp))
        }
        // The words stay readable over the covers.
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.horizontalGradient(
                    0f to StoryInk.copy(alpha = 0.78f), 0.5f to StoryInk.copy(alpha = 0.45f), 1f to androidx.compose.ui.graphics.Color.Transparent,
                ),
            ),
        )
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.villamediana.sound.ui.components.SoundMark(size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.recap_entry_kicker), style = MaterialTheme.typography.labelLarge, color = StoryText.copy(alpha = 0.88f))
            }
            Text(
                teaser.year.toString(),
                style = androidx.compose.ui.text.TextStyle(
                    fontFamily = com.villamediana.sound.ui.theme.Outfit,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                    fontSize = 56.sp,
                    lineHeight = 58.sp,
                    letterSpacing = (-0.04).em,
                    brush = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(StoryText, androidx.compose.ui.graphics.lerp(StoryText, a, 0.55f))),
                ),
            )
            Text(
                stringResource(R.string.recap_entry_sub, formatLongDuration(teaser.listenedMs)),
                style = MaterialTheme.typography.bodyMedium,
                color = StoryText.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .graphicsLayer { scaleX = breathe; scaleY = breathe; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
                    .clip(CircleShape)
                    .background(StoryText)
                    // A glint crossing the button now and then.
                    .glint(clock)
                    .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = StoryInk, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.recap_entry_cta), style = MaterialTheme.typography.labelLarge, color = StoryInk)
            }
        }
    }
}

