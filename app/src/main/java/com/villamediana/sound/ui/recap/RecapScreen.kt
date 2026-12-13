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
import com.villamediana.sound.ui.nav.navigator
import com.villamediana.sound.ui.theme.Dimens
import com.villamediana.sound.ui.theme.SoundColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

class RecapViewModel(val year: Int) : ViewModel() {
    private companion object {
        /** Marks the queue the story put on. */
        const val SOURCE = "recap"
    }

    private val graph = SoundApplication.graph

    val recap: StateFlow<Recap?> = run {
        val since = Recaps.span(year).first
        combine(graph.library.playEventsSince(since), graph.library.tracks, graph.library.onlinePlaysSince(since)) { events, tracks, online ->
            Recaps.build(year, events, tracks.associateBy { it.id }, online)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The song the story put on, by key (null: none yet). */
    private var playing: String? = null

    /** What the player had before the story borrowed it (null: nothing), put back on the way out. */
    private var before: Before? = null

    private class Before(val queue: List<com.villamediana.sound.data.db.Track>, val index: Int, val source: PlaySource?, val positionMs: Long, val smart: Boolean, val playing: Boolean)

    /**
     * Leaving the story takes its songs along: what was on before comes back where it was (playing
     * if it was), or the player empties when nothing was. Untouched when the listener put something
     * else on meanwhile.
     */
    fun leave() {
        if (playing == null) return
        playing = null
        val player = graph.player
        if (player.shared || player.state.value.source?.id != SOURCE) return
        val b = before
        before = null
        if (b == null) player.stop() else player.cue(b.queue, b.index, b.source, b.positionMs, b.smart, b.playing)
    }

    override fun onCleared() = leave()

    /** A jam is on: the story stays silent (the queue is everyone's). */
    val canSound: Boolean get() = !graph.player.shared

    /**
     * The year's songs behind the story: [song] ([RecapStoryPlan.soundtrack]), then the top songs.
     * Sound off pauses what the story put on; on again picks it back up.
     */
    fun soundtrack(r: Recap, song: com.villamediana.sound.stats.RecapSong?, on: Boolean, title: String) {
        val player = graph.player
        if (player.shared) return
        if (!on) {
            if (playing != null && player.state.value.isPlaying) player.pauseHere()
            return
        }
        if (song == null) return
        val first = song.track ?: song.remote?.asTransientTrack() ?: return
        val songs = listOf(first) + r.topSongs.filter { it.key != song.key }.mapNotNull { it.track ?: it.remote?.asTransientTrack() }
        if (playing == song.key) {
            if (!player.state.value.isPlaying) player.togglePlayPause()
            return
        }
        if (playing == null) {
            val now = player.state.value
            before = now.takeIf { it.hasMedia && it.source?.id != SOURCE && it.queueIndex in it.queue.indices }?.let {
                Before(it.queue, it.queueIndex, it.source, player.positionNowMs(), it.smart, it.isPlaying)
            }
        }
        playing = song.key
        player.play(songs, 0, PlaySource(PlaySource.Type.SONGS, title, SOURCE))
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
    val recap by vm.recap.collectAsStateWithLifecycle()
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
    if (soundtrack && !r.empty) {
        val chapters = remember(r) { RecapStoryPlan.chapters(r) }
        val song = RecapStoryPlan.soundtrack(r, chapters, story.index)
        LaunchedEffect(song, soundOn) { vm.soundtrack(r, song, soundOn, title) }
    }
    RecapStory(
        recap = r,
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
    val a = remember(accent) { hueShift(accent, 0f) }
    val b = remember(accent) { hueShift(accent, 70f) }
    val c = remember(accent) { hueShift(accent, -80f, value = 0.6f) }
    val loop = androidx.compose.animation.core.rememberInfiniteTransition(label = "recap-entry")
    val drift by loop.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(16_000, easing = androidx.compose.animation.core.LinearEasing)), label = "drift")
    val glint by loop.animateFloat(
        -0.5f, 1.5f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1_600, delayMillis = 2_200, easing = androidx.compose.animation.core.FastOutSlowInEasing)),
        label = "glint",
    )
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
            .drawBehind {
                // The story's light, three soft blobs going round.
                val turn = drift * 2f * kotlin.math.PI.toFloat()
                fun blob(color: androidx.compose.ui.graphics.Color, x: Float, y: Float, r: Float) =
                    drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(color.copy(alpha = 0.85f), androidx.compose.ui.graphics.Color.Transparent), androidx.compose.ui.geometry.Offset(x, y), r), r, androidx.compose.ui.geometry.Offset(x, y))
                blob(a, size.width * (0.22f + 0.12f * kotlin.math.cos(turn)), size.height * (0.35f + 0.25f * kotlin.math.sin(turn)), size.width * 0.55f)
                blob(b, size.width * (0.75f + 0.1f * kotlin.math.sin(turn * 2f)), size.height * (0.7f + 0.2f * kotlin.math.cos(turn)), size.width * 0.5f)
                blob(c, size.width * (0.55f + 0.15f * kotlin.math.cos(turn + 2f)), size.height * (0.1f + 0.2f * kotlin.math.sin(turn + 1f)), size.width * 0.45f)
            }
            .clickable(onClick = onClick),
    ) {
        if (teaser.covers.isNotEmpty()) {
            CoverGlide(teaser.covers, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(170.dp))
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
                    .drawWithContent {
                        drawContent()
                        // A glint crossing the button now and then.
                        val x = size.width * glint
                        drawRect(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.75f), androidx.compose.ui.graphics.Color.Transparent),
                                start = androidx.compose.ui.geometry.Offset(x - size.height, 0f),
                                end = androidx.compose.ui.geometry.Offset(x + size.height, size.height),
                            ),
                        )
                    }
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

/**
 * Three tilted columns of covers gliding past each other, up and down, without end: each column
 * repeats its own covers, so wrapping around after one whole round shows exactly the same picture
 * (nothing jumps, no cover pops in), and a running clock moves it instead of a looping tween.
 */
@Composable
private fun CoverGlide(covers: List<com.villamediana.sound.stats.RecapCover>, modifier: Modifier = Modifier) {
    val tile = 66.dp
    val gap = 8.dp
    val columns = remember(covers) {
        List(3) { col ->
            covers.filterIndexed { i, _ -> i % 3 == col }
                .ifEmpty { List(covers.size) { covers[(it + col) % covers.size] } }
        }
    }
    // Seconds since the card showed up, running smoothly for as long as it's on screen.
    val seconds = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var start = -1L
        while (true) {
            androidx.compose.animation.core.withInfiniteAnimationFrameNanos { now ->
                if (start < 0) start = now
                seconds.floatValue = ((now - start) / 1_000_000L) / 1000f
            }
        }
    }
    Box(modifier.graphicsLayer { rotationZ = -14f; scaleX = 1.25f; scaleY = 1.25f }, contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.wrapContentHeight(unbounded = true)) {
            for (col in 0 until 3) {
                val seq = columns[col]
                val down = col % 2 == 0
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    modifier = Modifier.wrapContentHeight(unbounded = true).graphicsLayer {
                        val stride = (tile + gap).toPx()
                        val round = seq.size * stride
                        // One tile every 10 s on the sides, twice that in the middle.
                        val travelled = seconds.floatValue * stride / 10f * (1f + col % 2) + col * stride / 3f
                        val d = travelled % round
                        translationY = if (down) d - round / 2f else round / 2f - d
                    },
                ) {
                    // One round of the column's covers plus enough to fill the card on either end.
                    for (row in 0 until seq.size + 5) {
                        val cover = seq[row % seq.size]
                        com.villamediana.sound.ui.components.Cover(cover.cover, Modifier.size(tile), seed = cover.seed, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
        }
    }
}
