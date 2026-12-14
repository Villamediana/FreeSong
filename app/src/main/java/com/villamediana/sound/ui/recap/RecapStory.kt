package com.villamediana.sound.ui.recap

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.CropPortrait
import androidx.compose.material.icons.rounded.VideoLibrary
import kotlin.math.roundToInt
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.villamediana.sound.R
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapChapter
import com.villamediana.sound.stats.RecapStoryPlan
import com.villamediana.sound.ui.components.SoundMark
import com.villamediana.sound.ui.theme.SoundColors

/** Where the story is: the chapter, how far into it, and whether a finger holds it still. */
@Stable
class StoryState(index: Int = 0, t: Float = 0f) {
    var index by mutableIntStateOf(index)
    /** Seconds into the chapter. */
    var t by mutableFloatStateOf(t)
    /** Seconds since the story opened (the backdrop's drift; keeps going while held). */
    var clock by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
    /**
     * A picture of the chapter is being taken: it is drawn finished, without the bar, with the
     * FreeSong stamp, and the story holds still meanwhile.
     */
    var shot by mutableStateOf(false)
    /**
     * The chapter is being filmed: it plays from its start (with the stamp, without the bar) and
     * stays on screen; taps and holds wait for the film to end.
     */
    var filming by mutableStateOf(false)
    /** The film is of the whole story, from the first chapter to the end (not only this one). */
    var whole by mutableStateOf(false)
    /** The share menu is open (this part or the whole story?): the story holds meanwhile. */
    var picking by mutableStateOf(false)

    fun go(to: Int) {
        index = to
        t = 0f
    }
}

/**
 * The retrospective as a story: one chapter per screen, each told by its own animation, moving on by
 * itself. Tap the right side for the next, the left for the one before, hold to pause. [auto] false
 * keeps the time where [state] says (tests and the film of the story drive it).
 */
@Composable
fun RecapStory(
    recap: Recap,
    onClose: () -> Unit,
    clip: androidx.media3.common.Player? = null,
    modifier: Modifier = Modifier,
    state: StoryState = remember { StoryState() },
    auto: Boolean = true,
    soundOn: Boolean = true,
    canSound: Boolean = true,
    onSound: () -> Unit = {},
) {
    val chapters = remember(recap) { if (recap.empty) emptyList() else RecapStoryPlan.chapters(recap) }

    if (auto) {
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(state, chapters, lifecycle) {
            // Frames only while the story is on screen, moving and not held: nothing drawn for nothing.
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                var last = withFrameNanos { it }
                while (true) {
                    if ((state.held || state.shot || state.picking) && !state.filming) {
                        snapshotFlow { (state.held || state.shot || state.picking) && !state.filming }.first { !it }
                        last = withFrameNanos { it }
                    }
                    if (settled(chapters, state) && !state.filming) {
                        // The end is drawn: wait for "Ver de novo" or a tap back.
                        snapshotFlow { settled(chapters, state) && !state.filming }.first { !it }
                        last = withFrameNanos { it }
                    }
                    val now = withFrameNanos { it }
                    // A long gap (the app was away) moves nothing on.
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    last = now
                    state.clock += dt
                    if (chapters.isNotEmpty()) {
                        val c = chapters[state.index.coerceIn(0, chapters.lastIndex)]
                        state.t += dt
                        if (!state.filming && c.advances && state.t >= c.seconds && state.index < chapters.lastIndex) state.go(state.index + 1)
                    }
                }
            }
        }
    }

    val accent = SoundColors.Accent
    val artistColor = rememberStoryColor(recap.topArtists.firstOrNull()?.cover, hueShift(accent, 35f))
    val songColor = rememberStoryColor(recap.topSongs.firstOrNull()?.cover, hueShift(accent, -45f))
    val firstColor = rememberStoryColor(recap.firstSong?.cover, hueShift(accent, 160f))
    val current = chapters.getOrNull(state.index)
    val pictureLayer = rememberGraphicsLayer()
    val camera = remember(pictureLayer) { Camera(pictureLayer) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filmJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // The share button asks first: this part, or the whole story.
    val share: () -> Unit = { if (!state.shot && chapters.isNotEmpty()) state.picking = true }
    val shareThis: () -> Unit = {
        state.picking = false
        if (!state.shot && chapters.isNotEmpty()) {
            val chapter = chapters[state.index.coerceIn(0, chapters.lastIndex)]
            state.shot = true
            camera.drawn = 0
            // A film needs the story's own clock; held still (tests), a picture of the chapter.
            filmJob = scope.launch {
                if (auto) filmChapter(context, camera, recap.year, chapter, state) else shareChapter(context, camera, recap.year, chapter, state)
            }
        }
    }
    val shareWhole: () -> Unit = {
        state.picking = false
        if (!state.shot && chapters.isNotEmpty()) {
            state.shot = true
            camera.drawn = 0
            filmJob = scope.launch {
                if (auto) filmStory(context, camera, recap.year, chapters, state) else shareStory(context, camera, recap.year, chapters, state)
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = state.picking) { state.picking = false }
    val glow = remember(current, accent, artistColor, songColor, firstColor) { glowFor(current, accent, artistColor, songColor, firstColor) }

    BoxWithConstraints(modifier.fillMaxSize().background(StoryInk)) {
        ProvideStoryUnit(maxWidth) {
            // What a picture holds: the backdrop, the chapter and the stamp (the bar stays out).
            Box(
                Modifier.fillMaxSize().onSizeChanged { camera.size = it }.drawWithContent {
                    if (state.shot) {
                        camera.layer.record { this@drawWithContent.drawContent() }
                        drawLayer(camera.layer)
                        camera.drawn++
                    } else {
                        drawContent()
                    }
                },
            ) {
                Backdrop(glow, state)
                // Taps and holds land here, under the scenes (only the last scene's button sits above).
                Box(
                    Modifier.fillMaxSize().pointerInput(chapters) {
                        detectTapGestures(
                            onPress = {
                                if (state.filming) return@detectTapGestures
                                state.held = true
                                tryAwaitRelease()
                                state.held = false
                            },
                            onLongPress = {},
                            onTap = { at ->
                                if (chapters.isEmpty() || state.filming) return@detectTapGestures
                                if (at.x < size.width * 0.3f) {
                                    if (state.index > 0) state.go(state.index - 1) else state.t = 0f
                                } else if (state.index < chapters.lastIndex) {
                                    state.go(state.index + 1)
                                }
                            },
                        )
                    },
                )
                if (chapters.isEmpty()) {
                    EmptyScene(state.clock)
                } else {
                    AnimatedContent(
                        targetState = state.index,
                        transitionSpec = { (fadeIn(tween(420)) + scaleIn(tween(520), initialScale = 1.04f)) togetherWith (fadeOut(tween(260)) + scaleOut(tween(260), targetScale = 0.97f)) },
                        label = "chapter",
                    ) { i ->
                        val chapter = chapters[i]
                        // The chapter leaving stays as it ended (its clock no longer moves), and so does a picture.
                        val t = if (i == state.index && (!state.shot || state.filming)) state.t else finished(chapter)
                        Scene(chapter, recap, t, state.clock, glow, forPicture = state.shot, onAgain = { state.go(0) }, onShare = share, clip = clip.takeIf { !state.shot })
                    }
                }
                // The closing poster carries its own FreeSong mark.
                if (state.shot && current != RecapChapter.OUTRO) PictureStamp(recap.year)
            }
            if (!state.shot) StoryBar(chapters, state, recap.year, soundOn, canSound, onSound, onShare = share, onClose = onClose)
            ShareMenu(
                shown = state.picking && !state.shot,
                wholeSeconds = remember(chapters) { chapters.sumOf { filmSeconds(it).toDouble() }.toFloat() },
                onThis = shareThis,
                onWhole = shareWhole,
                onDismiss = { state.picking = false },
            )
            if (state.shot && auto) {
                val c = chapters.getOrNull(state.index)
                FilmProgress(
                    progress = when {
                        !state.filming || c == null -> 0f
                        state.whole -> filmed(chapters, state)
                        else -> (state.t / filmSeconds(c)).coerceIn(0f, 1f)
                    },
                    onCancel = { filmJob?.cancel() },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

/** Where a picture of the story is drawn, and how many times it was drawn since the button was pressed. */
private class Camera(val layer: GraphicsLayer) {
    var drawn = 0
    /** The story's size on screen, in pixels (the film's source). */
    var size = androidx.compose.ui.unit.IntSize.Zero
}

/** How long a chapter's film runs: all of it (the last chapter: until it has settled). */
internal fun filmSeconds(chapter: RecapChapter): Float = if (chapter.advances) chapter.seconds else SETTLE_SECONDS

/**
 * Films [chapter] from its start as the story plays it and hands the MP4 to the share sheet. A phone
 * that can't film (no encoder, a frame that won't draw) shares the picture instead. Leaving the
 * story or cancelling drops the film.
 */
private suspend fun filmChapter(context: android.content.Context, camera: Camera, year: Int, chapter: RecapChapter, state: StoryState) {
    val size = camera.size
    val target = RecapPictures.fresh(context.cacheDir, year, chapter, "mp4")
    val film = withContext(Dispatchers.Default) { StoryFilm.start(target, size.width, size.height) }
    if (film == null) return shareChapter(context, camera, year, chapter, state)
    val seconds = filmSeconds(chapter)
    var done = false
    try {
        state.go(state.index)
        camera.drawn = 0
        state.filming = true
        var lastFrame = 0L
        var lastTick = 0L
        while (state.t < seconds && !film.failed) {
            val gap = withFrameNanos { now ->
                val gap = if (lastTick == 0L) 0L else now - lastTick
                lastTick = now
                if (camera.drawn > 0 && now - lastFrame >= 1_000_000_000L / StoryFilm.FPS - 4_000_000L) {
                    film.frame { canvas -> drawInto(canvas, camera) }
                    lastFrame = now
                }
                gap
            }
            // The screen stopped drawing (the app went away): this film would freeze, so it's dropped.
            if (gap > 700_000_000L) throw kotlinx.coroutines.CancellationException("story left")
        }
        // The last moment, settled.
        if (!film.failed) film.frame { canvas -> drawInto(canvas, camera) }
        done = !film.failed
    } finally {
        state.filming = false
        state.shot = false
        // Back where the chapter ends, a moment before it moves on.
        if (chapter.advances) state.t = (chapter.seconds - 2f).coerceAtLeast(0f)
        if (!done) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Default) { film.cancel() }
    }
    if (!done) {
        // The encoder gave up mid-way: the picture still goes.
        state.shot = true
        camera.drawn = 0
        return shareChapter(context, camera, year, chapter, state)
    }
    val file = withContext(Dispatchers.Default) { film.finish() }
    if (file == null) {
        // The film didn't come out of the encoder: the picture still goes.
        state.shot = true
        camera.drawn = 0
        return shareChapter(context, camera, year, chapter, state)
    }
    com.villamediana.sound.ui.components.Share.media(context, file, context.getString(R.string.recap_share_text, year))
}

/** How much of the whole story's film is done, 0..1. */
private fun filmed(chapters: List<RecapChapter>, state: StoryState): Float {
    val total = chapters.sumOf { filmSeconds(it).toDouble() }.toFloat()
    if (total <= 0f) return 0f
    val before = chapters.take(state.index).sumOf { filmSeconds(it).toDouble() }.toFloat()
    val c = chapters.getOrNull(state.index) ?: return 1f
    return ((before + state.t.coerceAtMost(filmSeconds(c))) / total).coerceIn(0f, 1f)
}

/**
 * Films the whole story, every chapter from the first to the settled end, into one MP4 for the
 * share sheet (one after the other, as the story tells them). A phone that can't film shares a
 * picture of every chapter instead. Cancelled, the story goes back to where it was.
 */
private suspend fun filmStory(context: android.content.Context, camera: Camera, year: Int, chapters: List<RecapChapter>, state: StoryState) {
    val size = camera.size
    val target = RecapPictures.whole(context.cacheDir, year)
    val film = withContext(Dispatchers.Default) { StoryFilm.start(target, size.width, size.height, long = true) }
    if (film == null) return shareStory(context, camera, year, chapters, state)
    val backTo = state.index
    val backT = state.t
    var done = false
    try {
        state.go(0)
        camera.drawn = 0
        state.whole = true
        state.filming = true
        var lastFrame = 0L
        var lastTick = 0L
        while (!film.failed) {
            val c = chapters[state.index]
            if (state.t >= filmSeconds(c)) {
                if (state.index == chapters.lastIndex) break
                state.go(state.index + 1)
            }
            val gap = withFrameNanos { now ->
                val gap = if (lastTick == 0L) 0L else now - lastTick
                lastTick = now
                if (camera.drawn > 0 && now - lastFrame >= 1_000_000_000L / StoryFilm.FPS - 4_000_000L) {
                    film.frame { canvas -> drawInto(canvas, camera) }
                    lastFrame = now
                }
                gap
            }
            // The screen stopped drawing (the app went away): this film would freeze, so it's dropped.
            if (gap > 700_000_000L) throw kotlinx.coroutines.CancellationException("story left")
        }
        if (!film.failed) film.frame { canvas -> drawInto(canvas, camera) }
        done = !film.failed
    } finally {
        state.filming = false
        state.whole = false
        state.shot = false
        // Filmed, the story stays at its end; dropped, back where it was.
        if (!done) {
            state.index = backTo
            state.t = backT
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Default) { film.cancel() }
        }
    }
    val file = if (done) withContext(Dispatchers.Default) { film.finish() } else null
    if (file == null) {
        // The encoder gave up: the pictures still go.
        state.shot = true
        camera.drawn = 0
        return shareStory(context, camera, year, chapters, state)
    }
    com.villamediana.sound.ui.components.Share.media(context, file, context.getString(R.string.recap_share_text, year))
}

/**
 * A picture of every chapter, finished (see [StoryState.shot]), handed to the share sheet together.
 * The story comes back to the chapter it was on.
 */
private suspend fun shareStory(context: android.content.Context, camera: Camera, year: Int, chapters: List<RecapChapter>, state: StoryState) {
    val backTo = state.index
    val backT = state.t
    val files = mutableListOf<java.io.File>()
    try {
        withContext(Dispatchers.IO) { RecapPictures.clear(context.cacheDir) }
        for ((i, chapter) in chapters.withIndex()) {
            state.go(i)
            // The chapter before leaves in a fade: the picture waits for it to be gone.
            val start = withFrameNanos { it }
            while (withFrameNanos { it } - start < 700_000_000L) Unit
            camera.drawn = 0
            var frames = 0
            while (camera.drawn == 0 && frames++ < 120) withFrameNanos { }
            if (camera.drawn == 0) break
            val picture = runCatching { camera.layer.toImageBitmap().asAndroidBitmap() }.onFailure { android.util.Log.w("Recap", "picture failed", it) }.getOrNull() ?: break
            val file = withContext(Dispatchers.IO) {
                runCatching { RecapPictures.save(context.cacheDir, picture, year, chapter, clear = false) }.onFailure { e -> android.util.Log.w("Recap", "picture not saved", e) }.getOrNull()
            } ?: break
            files += file
        }
    } finally {
        state.shot = false
        state.index = backTo
        state.t = backT
    }
    if (files.size < chapters.size) {
        files.forEach { it.delete() }
        android.widget.Toast.makeText(context, R.string.recap_share_failed, android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    com.villamediana.sound.ui.components.Share.pictures(context, files, context.getString(R.string.recap_share_text, year))
}

/** The story's last drawing (the camera's layer) onto [canvas], at the story's own size. */
private fun drawInto(canvas: android.graphics.Canvas, camera: Camera) {
    val size = camera.size
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        androidx.compose.ui.unit.Density(1f),
        androidx.compose.ui.unit.LayoutDirection.Ltr,
        androidx.compose.ui.graphics.Canvas(canvas),
        androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()),
    ) { drawLayer(camera.layer) }
}

/** While a chapter is filmed: how far it got, and a way out (drawn outside the film). */
@Composable
private fun FilmProgress(progress: Float, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(bottom = 20.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.CircularProgressIndicator(
            progress = { progress },
            modifier = Modifier.size(18.dp),
            color = StoryText,
            trackColor = StoryText.copy(alpha = 0.25f),
            strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.recap_film_recording), style = MaterialTheme.typography.labelLarge, color = StoryText)
        Spacer(Modifier.width(4.dp))
        androidx.compose.material3.TextButton(onClick = onCancel) {
            Text(stringResource(R.string.recap_film_cancel), style = MaterialTheme.typography.labelLarge, color = StoryText)
        }
    }
}

/** The share button's question: this part (a film of the chapter) or the whole story (a film of all of it). */
@Composable
private fun ShareMenu(shown: Boolean, wholeSeconds: Float, onThis: () -> Unit, onWhole: () -> Unit, onDismiss: () -> Unit) {
    AnimatedVisibility(visible = shown, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).pointerInput(Unit) { detectTapGestures { onDismiss() } },
        ) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .animateEnterExit(enter = slideInVertically(tween(260)) { it / 3 }, exit = slideOutVertically(tween(160)) { it / 4 })
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF15161C))
                    // Taps on the card stay on it.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(vertical = 10.dp),
            ) {
                Text(
                    stringResource(R.string.recap_share_all),
                    style = MaterialTheme.typography.titleMedium,
                    color = StoryText,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                )
                ShareOption(Icons.Rounded.CropPortrait, stringResource(R.string.recap_share), stringResource(R.string.recap_share_this_hint), onThis)
                val whole = wholeSeconds.roundToInt()
                ShareOption(
                    Icons.Rounded.VideoLibrary,
                    stringResource(R.string.recap_share_whole),
                    stringResource(R.string.recap_share_whole_hint, "%d:%02d".format(whole / 60, whole % 60)),
                    onWhole,
                )
            }
        }
    }
}

@Composable
private fun ShareOption(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, hint: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = StoryText)
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = StoryText)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = StoryMuted)
        }
    }
}

/** A chapter's time once everything in it has arrived. */
private fun finished(chapter: RecapChapter): Float = if (chapter.advances) chapter.seconds else 99f

/**
 * Takes the picture of [chapter] (already drawn finished, see [StoryState.shot]) and hands it to the
 * share sheet. The story moves on as soon as the picture is taken; the file is written meanwhile.
 */
private suspend fun shareChapter(context: android.content.Context, camera: Camera, year: Int, chapter: RecapChapter, state: StoryState) {
    val picture = try {
        // Until the finished chapter and the stamp have been drawn into the layer (a frame or two).
        var frames = 0
        while (camera.drawn == 0 && frames++ < 120) withFrameNanos { }
        if (camera.drawn == 0) null
        else runCatching { camera.layer.toImageBitmap().asAndroidBitmap() }.onFailure { android.util.Log.w("Recap", "picture failed", it) }.getOrNull()
    } finally {
        state.shot = false
    }
    val file = picture?.let {
        withContext(Dispatchers.IO) { runCatching { RecapPictures.save(context.cacheDir, it, year, chapter) }.onFailure { e -> android.util.Log.w("Recap", "picture not saved", e) }.getOrNull() }
    }
    if (file == null) {
        android.widget.Toast.makeText(context, R.string.recap_share_failed, android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    com.villamediana.sound.ui.components.Share.media(context, file, context.getString(R.string.recap_share_text, year))
}

/** The FreeSong stamp on top of a picture, where the bar sits in the story. */
@Composable
private fun PictureStamp(year: Int) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(top = 22.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoundMark(size = 26.dp)
        Spacer(Modifier.width(10.dp))
        Text("FreeSong", style = MaterialTheme.typography.titleMedium, color = StoryText)
        Text("  ·  " + stringResource(R.string.recap_story_label, year), style = MaterialTheme.typography.titleMedium, color = StoryText.copy(alpha = 0.72f))
    }
}

/** Nothing left to move: the last chapter has finished arriving (or there is nothing to tell). */
private fun settled(chapters: List<RecapChapter>, state: StoryState): Boolean {
    if (chapters.isEmpty()) return state.clock > SETTLE_SECONDS
    val c = chapters.getOrNull(state.index) ?: return true
    return !c.advances && state.t > SETTLE_SECONDS
}

/** How long the last screen (or the empty one) keeps moving before it holds still. */
private const val SETTLE_SECONDS = 4f

@Composable
private fun Scene(chapter: RecapChapter, r: Recap, t: Float, clock: Float, glow: Glow, forPicture: Boolean, onAgain: () -> Unit, onShare: () -> Unit, clip: androidx.media3.common.Player? = null) {
    when (chapter) {
        RecapChapter.INTRO -> IntroScene(r, t, clock, glow, forPicture)
        RecapChapter.FIRST -> FirstScene(r, t, clock)
        RecapChapter.TIME -> TimeScene(r, t, clock, glow)
        RecapChapter.MONTHS -> MonthsScene(r, t, clock, glow)
        RecapChapter.RHYTHM -> RhythmScene(r, t, clock)
        RecapChapter.GENRE -> GenreScene(r, t, clock)
        RecapChapter.ARTIST -> ArtistScene(r, t, clock, glow)
        RecapChapter.ARTISTS -> ArtistsScene(r, t)
        RecapChapter.SONG -> SongScene(r, t, clock, glow, clip)
        RecapChapter.SONGS -> SongsScene(r, t, clock, glow)
        RecapChapter.OUTRO -> OutroScene(r, t, clock, glow, forPicture, onAgain, onShare)
    }
}

/** Each chapter's light: the app's color turned around the wheel, the covers' own colors where they star. */
private fun glowFor(chapter: RecapChapter?, accent: Color, artist: Color, song: Color, first: Color): Glow = when (chapter) {
    null, RecapChapter.INTRO -> Glow(hueShift(accent, 0f), hueShift(accent, 45f), hueShift(accent, -55f, value = 0.6f))
    RecapChapter.FIRST -> Glow(first, hueShift(first, 50f), hueShift(accent, 0f, value = 0.6f))
    RecapChapter.TIME -> Glow(hueShift(accent, 200f), hueShift(accent, 150f), hueShift(accent, 0f, value = 0.6f))
    RecapChapter.MONTHS -> Glow(hueShift(accent, 110f), hueShift(accent, 160f), hueShift(accent, 60f, value = 0.6f))
    RecapChapter.RHYTHM -> Glow(Color(0xFF2B3A8F), Color(0xFF5B2C8F), Color(0xFF14204F))
    RecapChapter.GENRE -> Glow(hueShift(accent, -70f), hueShift(accent, 25f), hueShift(accent, -130f, value = 0.6f))
    RecapChapter.ARTIST -> Glow(artist, hueShift(artist, 40f), hueShift(artist, -40f, value = 0.55f))
    RecapChapter.ARTISTS -> Glow(hueShift(artist, 20f, value = 0.65f), hueShift(accent, 0f), hueShift(artist, -60f, value = 0.55f))
    RecapChapter.SONG -> Glow(song, hueShift(song, -40f), hueShift(song, 50f, value = 0.55f))
    RecapChapter.SONGS -> Glow(hueShift(accent, 140f), hueShift(accent, 90f), hueShift(accent, 200f, value = 0.55f))
    RecapChapter.OUTRO -> Glow(hueShift(accent, 0f), song, artist)
}

/** A cover's color (a file on the phone or a thumbnail online). */
@Composable
private fun rememberStoryColor(cover: String?, fallback: Color): Color {
    val online = cover?.startsWith("http") == true
    val picked = if (online) {
        com.villamediana.sound.ui.search.rememberRemoteCoverColor(cover, fallback)
    } else {
        com.villamediana.sound.ui.components.rememberCoverColor(cover, fallback = fallback)
    }
    return remember(picked) { hueShift(picked, 0f) }
}

@Composable
private fun StoryBar(
    chapters: List<RecapChapter>,
    state: StoryState,
    year: Int,
    soundOn: Boolean,
    canSound: Boolean,
    onSound: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp).padding(top = 8.dp)) {
        if (chapters.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                chapters.forEachIndexed { i, c ->
                    val fill = when {
                        i < state.index -> 1f
                        i > state.index -> 0f
                        !c.advances -> 1f
                        else -> (state.t / c.seconds).coerceIn(0f, 1f)
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Color.White.copy(alpha = 0.26f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fill).background(Color.White))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(4.dp))
            SoundMark(size = 24.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.recap_story_label, year), style = MaterialTheme.typography.labelLarge, color = StoryText.copy(alpha = 0.92f), modifier = Modifier.weight(1f))
            if (canSound) {
                IconButton(onClick = onSound) {
                    Icon(
                        if (soundOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                        stringResource(if (soundOn) R.string.recap_sound_off else R.string.recap_sound_on),
                        tint = StoryText,
                    )
                }
            }
            if (chapters.isNotEmpty()) {
                IconButton(onClick = onShare) {
                    Icon(Icons.Rounded.Share, stringResource(R.string.recap_share_all), tint = StoryText)
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, stringResource(R.string.recap_close), tint = StoryText)
            }
        }
    }
}
