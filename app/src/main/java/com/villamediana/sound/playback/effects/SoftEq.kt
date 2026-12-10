package com.villamediana.sound.playback.effects

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Sound's own equalizer: ten bands (31 Hz … 16 kHz, one per octave) worked out inside the player's
 * audio, the same on every phone — the phone's own equalizer has five broad bands on most phones
 * and does little. The curve is set from [DeviceAudioEffects]; every player of the app (the song
 * and the end of the one going out in a crossfade) runs a [SoftEqProcessor] reading it.
 *
 * A boost would clip: the audio is first brought down by part of the curve's highest point
 * ([HEADROOM]) and what still goes over the top is rounded off softly ([SoftEqDsp.soft]), never cut.
 */
class SoftEq {
    /** What the processors apply; replaced whole, read from the playback threads. */
    class Setting internal constructor(val version: Int, val enabled: Boolean, val gainsDb: DoubleArray) {
        /** Anything to do: on, with a band away from 0 dB. */
        val active: Boolean get() = enabled && gainsDb.any { abs(it) >= MIN_DB }
    }

    @Volatile var setting: Setting = Setting(0, false, DoubleArray(CENTERS_HZ.size))
        private set

    /** The curve to apply: one level per band of [CENTERS_HZ], in mB. */
    @Synchronized
    fun set(enabled: Boolean, levelsMb: List<Int>) {
        val gains = DoubleArray(CENTERS_HZ.size) { i -> (levelsMb.getOrElse(i) { 0 } / 100.0).coerceIn(MIN_MB / 100.0, MAX_MB / 100.0) }
        val now = setting
        if (now.enabled == enabled && now.gainsDb.contentEquals(gains)) return
        setting = Setting(now.version + 1, enabled, gains)
    }

    companion object {
        /** Centre of each band, Hz (what the screen shows). */
        val CENTERS_HZ: List<Int> = listOf(31, 63, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
        const val MIN_MB = -1200
        const val MAX_MB = 1200

        /** Width of each band: about an octave, so neighbours meet without a dip. */
        internal const val Q = 1.2
        /** Share of the curve's highest point the audio is brought down by before it (the rest is rounded off at the top). */
        internal const val HEADROOM = 0.6
        internal const val MIN_DB = 0.05
    }
}

/** One band's filter (RBJ peaking biquad), normalised: y = b0·x + b1·x1 + b2·x2 − a1·y1 − a2·y2. */
internal class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** Gain (dB) at [hz] for [sampleRate]. */
    fun responseDb(hz: Double, sampleRate: Int): Double {
        val w = 2 * PI * hz / sampleRate
        val c1 = cos(w)
        val s1 = sin(w)
        val c2 = cos(2 * w)
        val s2 = sin(2 * w)
        val num = hypot(b0 + b1 * c1 + b2 * c2, -(b1 * s1 + b2 * s2))
        val den = hypot(1 + a1 * c1 + a2 * c2, -(a1 * s1 + a2 * s2))
        return 20 * log10(num / den)
    }

    companion object {
        fun peaking(hz: Double, gainDb: Double, q: Double, sampleRate: Int): Biquad {
            val a = 10.0.pow(gainDb / 40)
            val w0 = 2 * PI * hz / sampleRate
            val alpha = sin(w0) / (2 * q)
            val cw = cos(w0)
            val a0 = 1 + alpha / a
            return Biquad(
                b0 = (1 + alpha * a) / a0,
                b1 = -2 * cw / a0,
                b2 = (1 - alpha * a) / a0,
                a1 = -2 * cw / a0,
                a2 = (1 - alpha / a) / a0,
            )
        }
    }
}

/**
 * The equalizer's arithmetic on interleaved float samples (−1..1), kept apart from the player so
 * it can be heard in tests. Not thread-safe: one per player.
 */
internal class SoftEqDsp(val sampleRate: Int, val channels: Int) {
    private var filters: Array<Biquad> = emptyArray()
    private var preGain = 1.0
    /** z1/z2 of each filter for each channel: [(filter * channels + channel) * 2]. */
    private var state = DoubleArray(0)
    private var version = -1

    /** Takes [setting] when it is not the one in use. */
    fun use(setting: SoftEq.Setting) {
        if (setting.version == version) return
        version = setting.version
        val design = design(setting.gainsDb, sampleRate)
        val keep = design.first.size == filters.size
        filters = design.first
        preGain = design.second
        if (!keep) state = DoubleArray(filters.size * channels * 2)
    }

    fun reset() {
        state.fill(0.0)
    }

    /** [samples] in place, [frames] frames of [channels]. */
    fun process(samples: FloatArray, frames: Int) {
        val n = filters.size
        var i = 0
        for (f in 0 until frames) {
            for (ch in 0 until channels) {
                var y = samples[i] * preGain
                for (k in 0 until n) {
                    val b = filters[k]
                    val s = (k * channels + ch) * 2
                    val x = y
                    y = b.b0 * x + state[s]
                    state[s] = b.b1 * x - b.a1 * y + state[s + 1]
                    state[s + 1] = b.b2 * x - b.a2 * y
                }
                samples[i] = soft(y).toFloat()
                i++
            }
        }
    }

    companion object {
        /** From here up a sample is rounded off instead of growing (−1 dBFS). */
        private const val KNEE = 0.891

        /** Rounds of [bandGains]' correction (it settles in well under ten). */
        private const val SOLVE_ROUNDS = 12
        private const val SOLVE_STEP = 0.8
        private const val MAX_BAND_DB = 18.0

        /**
         * The gain to give each band's filter so the curve heard is the curve asked: neighbouring
         * bands overlap and add up (a +9 dB at 31 and 63 Hz alone gave +13 dB), so each band is
         * corrected until the response at every centre is its target. Bands [sampleRate] can't
         * carry stay at 0.
         */
        fun bandGains(targetDb: DoubleArray, sampleRate: Int): DoubleArray {
            val centers = SoftEq.CENTERS_HZ
            val usable = BooleanArray(centers.size) { centers[it] < sampleRate * 0.45 }
            val gains = DoubleArray(centers.size) { if (usable[it]) targetDb[it] else 0.0 }
            if (gains.all { abs(it) < SoftEq.MIN_DB }) return DoubleArray(centers.size)
            repeat(SOLVE_ROUNDS) {
                val filters = centers.indices.map { if (usable[it]) Biquad.peaking(centers[it].toDouble(), gains[it], SoftEq.Q, sampleRate) else null }
                val heard = DoubleArray(centers.size) { i -> filters.sumOf { it?.responseDb(centers[i].toDouble(), sampleRate) ?: 0.0 } }
                for (i in centers.indices) if (usable[i]) {
                    gains[i] = (gains[i] + SOLVE_STEP * (targetDb[i] - heard[i])).coerceIn(-MAX_BAND_DB, MAX_BAND_DB)
                }
            }
            return gains
        }

        /** The filters for [gainsDb] (bands near 0 dB or above what [sampleRate] can carry are left out) and the gain before them. */
        fun design(gainsDb: DoubleArray, sampleRate: Int): Pair<Array<Biquad>, Double> {
            val bands = bandGains(gainsDb, sampleRate)
            val filters = SoftEq.CENTERS_HZ.indices
                .filter { abs(bands[it]) >= SoftEq.MIN_DB && SoftEq.CENTERS_HZ[it] < sampleRate * 0.45 }
                .map { Biquad.peaking(SoftEq.CENTERS_HZ[it].toDouble(), bands[it], SoftEq.Q, sampleRate) }
                .toTypedArray()
            val peak = (0 until 64).maxOfOrNull { j ->
                val hz = 20.0 * 1000.0.pow(j / 63.0) // 20 Hz … 20 kHz
                if (hz >= sampleRate / 2.0) Double.NEGATIVE_INFINITY else filters.sumOf { it.responseDb(hz, sampleRate) }
            } ?: 0.0
            val pre = 10.0.pow(-(peak.coerceAtLeast(0.0) * SoftEq.HEADROOM) / 20)
            return filters to pre
        }

        /** Gain (dB) the curve [gainsDb] gives at [hz], headroom included. */
        fun responseDb(gainsDb: DoubleArray, hz: Double, sampleRate: Int): Double {
            val (filters, pre) = design(gainsDb, sampleRate)
            return 20 * log10(pre) + filters.sumOf { it.responseDb(hz, sampleRate) }
        }

        /** A sample, rounded off softly above [KNEE] so it never passes full scale. */
        fun soft(x: Double): Double {
            val m = abs(x)
            if (m <= KNEE) return x
            val over = (m - KNEE) / (1 - KNEE)
            val y = KNEE + (1 - KNEE) * tanh(over)
            return if (x < 0) -y else y
        }
    }
}

/**
 * Runs [SoftEq] on a player's audio (16-bit or float PCM, any channel count); passes it through
 * untouched while the equalizer is off or flat. Lives on the playback thread.
 */
@OptIn(UnstableApi::class)
class SoftEqProcessor(private val eq: SoftEq) : BaseAudioProcessor() {
    private var dsp: SoftEqDsp? = null
    private var float = false
    private var work = FloatArray(0)
    private var wasActive = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val f = inputAudioFormat
        float = f.encoding == C.ENCODING_PCM_FLOAT
        val current = dsp
        if (current == null || current.sampleRate != f.sampleRate || current.channels != f.channelCount) {
            dsp = if (f.sampleRate > 0 && f.channelCount > 0) SoftEqDsp(f.sampleRate, f.channelCount) else null
        } else {
            current.reset()
        }
    }

    override fun onReset() {
        dsp = null
        work = FloatArray(0)
        wasActive = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val setting = eq.setting
        val dsp = dsp
        if (dsp == null || !setting.active) {
            out.put(inputBuffer)
            out.flip()
            wasActive = false
            return
        }
        if (!wasActive) dsp.reset()
        wasActive = true
        dsp.use(setting)
        val bytesPerSample = if (float) 4 else 2
        val samples = size / bytesPerSample
        if (work.size < samples) work = FloatArray(samples)
        if (float) {
            for (i in 0 until samples) work[i] = inputBuffer.getFloat()
        } else {
            for (i in 0 until samples) work[i] = inputBuffer.getShort() / 32768f
        }
        // A stray odd byte (never in practice) passes as it came.
        dsp.process(work, samples / dsp.channels)
        val processed = samples / dsp.channels * dsp.channels
        if (float) {
            for (i in 0 until samples) out.putFloat(work[i])
        } else {
            for (i in 0 until samples) {
                val v = if (i < processed) (work[i] * 32767f).toInt().coerceIn(-32768, 32767) else (work[i] * 32768f).toInt()
                out.putShort(v.toShort())
            }
        }
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        out.flip()
    }
}
