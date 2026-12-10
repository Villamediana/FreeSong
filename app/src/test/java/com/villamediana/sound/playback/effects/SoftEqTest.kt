package com.villamediana.sound.playback.effects

import com.villamediana.sound.playback.EqPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Sound's own equalizer, heard on sine waves: what it lifts is lifted, what it cuts is cut, nothing clips. */
class SoftEqTest {
    private val rate = 48_000

    private fun sine(hz: Double, amp: Double = 0.25, seconds: Double = 1.0, channels: Int = 2): FloatArray {
        val frames = (rate * seconds).toInt()
        return FloatArray(frames * channels) { i -> (amp * sin(2 * PI * hz * (i / channels) / rate)).toFloat() }
    }

    /** RMS (dB) of the second half (the filters settled). */
    private fun level(x: FloatArray): Double {
        val half = x.copyOfRange(x.size / 2, x.size)
        return 20 * log10(sqrt(half.sumOf { (it * it).toDouble() } / half.size))
    }

    private fun gains(vararg byBand: Pair<Int, Double>): DoubleArray =
        DoubleArray(SoftEq.CENTERS_HZ.size).also { g -> byBand.forEach { (b, db) -> g[b] = db } }

    private fun through(gainsDb: DoubleArray, input: FloatArray): FloatArray {
        val eq = SoftEq().apply { set(true, gainsDb.map { (it * 100).toInt() }) }
        val dsp = SoftEqDsp(rate, 2).apply { use(eq.setting) }
        return input.copyOf().also { dsp.process(it, it.size / 2) }
    }

    @Test
    fun aBassBoostIsClearlyHeardAgainstTheMids() {
        val curve = gains(1 to 9.0) // +9 dB at 63 Hz
        val bass = level(through(curve, sine(63.0))) - level(sine(63.0))
        val mids = level(through(curve, sine(1_000.0))) - level(sine(1_000.0))
        assertEquals("63 Hz stands 9 dB over 1 kHz", 9.0, bass - mids, 0.8)
    }

    @Test
    fun aCutIsACut() {
        val curve = gains(5 to -9.0)
        val at1k = level(through(curve, sine(1_000.0))) - level(sine(1_000.0))
        assertEquals(-9.0, at1k, 0.8)
        // Far from the band, nothing changes (no boost anywhere: no headroom taken).
        val at63 = level(through(curve, sine(63.0))) - level(sine(63.0))
        assertEquals(0.0, at63, 0.5)
    }

    @Test
    fun theStrongestPresetNeverClips() {
        for (preset in EqPreset.entries) {
            val curve = EqCurves.presetLevels(preset, SoftEq.CENTERS_HZ, SoftEq.MIN_MB, SoftEq.MAX_MB).map { it / 100.0 }.toDoubleArray()
            for (hz in listOf(40.0, 63.0, 125.0, 3_000.0, 9_000.0)) {
                val out = through(curve, sine(hz, amp = 0.99, seconds = 0.3))
                assertTrue("$preset at $hz Hz stays within full scale", out.all { abs(it) <= 1f })
            }
        }
        // Everything at the top: still within full scale.
        val all = DoubleArray(SoftEq.CENTERS_HZ.size) { 12.0 }
        assertTrue(through(all, sine(100.0, amp = 1.0, seconds = 0.3)).all { abs(it) <= 1f })
    }

    @Test
    fun presetsAreStrongerThanBefore() {
        // ROCK's 8 kHz was +4 dB: now +6, heard as such through the filters.
        val curve = EqCurves.presetLevels(EqPreset.ROCK, SoftEq.CENTERS_HZ, SoftEq.MIN_MB, SoftEq.MAX_MB)
        assertEquals(600, curve[8])
        val bass = SoftEqDsp.responseDb(curve.map { it / 100.0 }.toDoubleArray(), 31.0, rate)
        val mids = SoftEqDsp.responseDb(curve.map { it / 100.0 }.toDoubleArray(), 1_000.0, rate)
        assertTrue("rock's bass stands well over its mids (${bass - mids} dB)", bass - mids > 8.0)
    }

    @Test
    fun offOrFlatChangesNothing() {
        val eq = SoftEq()
        assertFalse(eq.setting.active)
        eq.set(true, List(10) { 0 })
        assertFalse("flat", eq.setting.active)
        eq.set(false, List(10) { 600 })
        assertFalse("off", eq.setting.active)
        eq.set(true, List(10) { 600 })
        assertTrue(eq.setting.active)
        val v = eq.setting.version
        eq.set(true, List(10) { 600 })
        assertEquals("the same curve again is no change", v, eq.setting.version)
    }

    @Test
    fun aSampleOverTheTopIsRoundedNotCut() {
        assertEquals(0.5, SoftEqDsp.soft(0.5), 0.0)
        assertTrue(SoftEqDsp.soft(1.5) < 1.0)
        assertTrue(SoftEqDsp.soft(1.5) > SoftEqDsp.soft(1.0))
        assertEquals(-SoftEqDsp.soft(1.2), SoftEqDsp.soft(-1.2), 1e-12)
    }

    @Test fun theCurveHeardIsTheCurveOnTheScreen() {
        // Neighbouring bands add up: uncorrected, BASS's +9 dB was heard as +13 dB at 63 Hz.
        for (sampleRate in listOf(44_100, 48_000)) {
            for (preset in EqPreset.entries) {
                val target = EqCurves.presetLevels(preset, SoftEq.CENTERS_HZ, SoftEq.MIN_MB, SoftEq.MAX_MB).map { it / 100.0 }.toDoubleArray()
                val (filters, _) = SoftEqDsp.design(target, sampleRate)
                SoftEq.CENTERS_HZ.forEachIndexed { i, hz ->
                    val heard = filters.sumOf { it.responseDb(hz.toDouble(), sampleRate) }
                    assertEquals("$preset at $hz Hz ($sampleRate Hz)", target[i], heard, 0.5)
                }
            }
        }
    }

    @Test fun aBassBoostDoesntMakeTheRestMuchQuieter() {
        val bass = EqCurves.presetLevels(EqPreset.BASS, SoftEq.CENTERS_HZ, SoftEq.MIN_MB, SoftEq.MAX_MB).map { it / 100.0 }.toDoubleArray()
        // The mids come down only by the headroom of the curve's real top (+9 dB), not of an overshoot.
        val mids = SoftEqDsp.responseDb(bass, 1_000.0, rate)
        assertTrue("mids at $mids dB", mids > -6.0)
    }
}
