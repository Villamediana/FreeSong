package com.villamediana.sound.ui.recap

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The story's films, made ahead: while the listener watches, a copy of the story nobody sees plays
 * faster than real time into the encoder, every chapter on its own and then the whole story, so the
 * share button hands a film over at once. The films of one retrospective (its numbers, the
 * language, the screen, this version of the app) stay in the cache for the next time it opens.
 *
 * [recap] is the retrospective as it was when the story opened: the numbers move while its songs
 * play, the films don't chase them.
 */
@Stable
internal class StoryReel(val recap: Recap, val chapters: List<RecapChapter>, val camera: Camera) {
    /** The films made, by job ([job]: a chapter, or [WHOLE]). */
    val ready = mutableStateMapOf<Int, File>()

    /** The film being made now (null: none). */
    var working by mutableStateOf<Int?>(null)
        private set

    /** How far the film being made is, 0..1. */
    var progress by mutableFloatStateOf(0f)
        private set

    /** The film the listener is waiting for: it goes next. */
    var wanted by mutableStateOf<Int?>(null)

    /** This phone can't film (no encoder, a frame that won't draw): pictures go instead. */
    var broken by mutableStateOf(false)
        private set

    /** The story nobody sees: drawn finished and stamped (see [StoryState.shot]), its time moved here. */
    val state = StoryState().apply { shot = true; filming = true }

    /** A fresh drawing for every film (no chapter fades in from the one filmed before). */
    var take by mutableIntStateOf(0)
        private set

    /** What goes next: the film waited for, else the chapters in order, then the whole story. */
    fun next(): Int? =
        wanted?.takeIf { it !in ready }
            ?: chapters.firstOrNull { it.ordinal !in ready }?.ordinal
            ?: WHOLE.takeIf { it !in ready }

    /** Picks up the films an earlier opening left in [dir]. */
    fun load(dir: File) {
        for (job in chapters.map { it.ordinal } + WHOLE) {
            val file = File(dir, name(job))
            if (file.length() > 0) ready[job] = file
        }
    }

    /**
     * Makes every film still missing, into [dir], one after the other. Returns when all are made or
     * this phone turns out unable to film ([broken]); cancelled (the story left), the film under way
     * is dropped and the next call starts it again.
     */
    suspend fun run(dir: File) {
        while (true) {
            val job = next() ?: return
            if (!film(job, dir)) {
                broken = true
                return
            }
        }
    }

    private suspend fun film(job: Int, dir: File): Boolean {
        // The copy is laid out with the story (a frame or two after it shows).
        while (camera.size.width <= 0 || camera.size.height <= 0) withFrameNanos { }
        val size = camera.size
        val whole = job == WHOLE
        val file = File(dir, name(job))
        val part = File(dir, name(job) + ".part")
        val film = withContext(Dispatchers.Default) { StoryFilm.start(part, size.width, size.height, long = whole, paced = true) } ?: return false
        val total = if (whole) chapters.sumOf { filmSeconds(it).toDouble() }.toFloat() else filmSeconds(RecapChapter.entries[job])
        val step = 1f / StoryFilm.FPS
        var done = false
        take++
        state.go(if (whole) 0 else chapters.indexOfFirst { it.ordinal == job }.coerceAtLeast(0))
        state.clock = 0f
        camera.drawn = 0
        progress = 0f
        working = job
        try {
            var filmed = 0f
            var seen = 0
            var waited = 0
            var last = 0L
            while (!film.failed) {
                val now = withFrameNanos { it }
                // At most one frame of the film a screen frame (and not over ~70 a second).
                if (now - last < MIN_FRAME_NANOS) continue
                // The new moment isn't drawn yet: a few frames, then what's there goes (it hadn't changed).
                if (camera.drawn == seen && waited++ < 3) continue
                waited = 0
                seen = camera.drawn
                last = now
                if (camera.drawn == 0) continue
                film.frame { canvas -> drawInto(canvas, camera) }
                if (filmed >= total) break
                filmed += step
                state.t += step
                state.clock += step
                if (whole) {
                    val c = chapters[state.index]
                    if (state.t >= filmSeconds(c) && state.index < chapters.lastIndex) state.go(state.index + 1)
                }
                progress = (filmed / total).coerceIn(0f, 1f)
            }
            if (film.failed) return false
            val out = withContext(Dispatchers.Default) { film.finish() } ?: return false
            done = true
            if (!out.renameTo(file)) return false
            ready[job] = file
            return true
        } finally {
            working = null
            if (!done) withContext(NonCancellable + Dispatchers.Default) { film.cancel() }
        }
    }

    /** The share file's name: the same as a picture's, as an MP4. */
    private fun name(job: Int): String =
        if (job == WHOLE) "freesong-retrospectiva-${recap.year}.mp4"
        else RecapChapter.entries[job].let { "freesong-retrospectiva-${recap.year}-${it.ordinal + 1}-${it.name.lowercase()}.mp4" }

    companion object {
        /** The whole story's film, as a job. */
        const val WHOLE = -1

        private const val MIN_FRAME_NANOS = 14_000_000L

        /**
         * Where the films of [recap] go, drawn at [width]×[height] in [language]: one folder per
         * version of them under the cache's share/ready/, those of other versions deleted.
         */
        fun folder(cacheDir: File, recap: Recap, width: Int, height: Int, language: String, version: Int): File {
            val key = "$recap|$width|$height|$language|$version".hashCode().toUInt().toString(16)
            val root = File(cacheDir, "share/ready")
            root.listFiles()?.filter { it.name != key }?.forEach { it.deleteRecursively() }
            return File(root, key).apply { mkdirs() }
        }
    }
}
