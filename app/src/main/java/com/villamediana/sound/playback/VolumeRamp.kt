package com.villamediana.sound.playback

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Smooth volume changes of the main player, for songs that take turns on purpose (the
 * retrospective's): what plays fades out, and the next fades in once its sound actually starts
 * (an online song may take a moment to load). Any plain Play puts the volume back where it belongs.
 */
internal class VolumeRamp(
    private val scope: CoroutineScope,
    private val setVolume: (Float) -> Unit,
    private val volume: () -> Float,
) {
    private var job: Job? = null

    /** A fade in waiting for the sound to start (ms; 0: none). */
    private var armedIn = 0L

    /** Glides the volume to [target] in [ms] (smoothstep, so it neither jumps in nor stops short). */
    fun to(target: Float, ms: Long) {
        job?.cancel()
        val from = volume()
        if (ms <= 0) {
            setVolume(target)
            return
        }
        job = scope.launch {
            val start = SystemClock.uptimeMillis()
            while (true) {
                val p = ((SystemClock.uptimeMillis() - start) / ms.toFloat()).coerceIn(0f, 1f)
                setVolume(from + (target - from) * shape(p))
                if (p >= 1f) break
                delay(16)
            }
        }
    }

    /** The next song starts silent and rises over [ms] once it sounds ([started]). */
    fun armFadeIn(ms: Long) {
        job?.cancel()
        setVolume(0f)
        armedIn = ms
    }

    /** The player started sounding: an armed fade in begins now. */
    fun started() {
        if (armedIn <= 0) return
        val ms = armedIn
        armedIn = 0
        to(1f, ms)
    }

    /** A plain Play: no fade pending, full volume. */
    fun reset() {
        job?.cancel()
        job = null
        armedIn = 0
        if (volume() < 1f) setVolume(1f)
    }

    companion object {
        /** Ease in and out (0..1 → 0..1). */
        fun shape(p: Float): Float = p * p * (3f - 2f * p)
    }
}
