// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BiquadTest {
    private val rates = intArrayOf(44100, 48000, 96000)

    private fun design(type: FilterType, rate: Int, f: Double, gain: Double, q: Double): DoubleArray =
        DoubleArray(5).also { BiquadDesign.design(type, rate.toDouble(), f, gain, q, it, 0) }

    private fun db(c: DoubleArray, f: Double, rate: Int) = BiquadDesign.magnitudeDb(c, 0, f, rate.toDouble())

    @Test
    fun peakingHasExactGainAtCentreAndNoneFarAway() {
        for (rate in rates) {
            for (gain in doubleArrayOf(-12.0, -6.0, 3.0, 12.0)) {
                val c = design(FilterType.PEAKING, rate, 1000.0, gain, 1.414)
                assertEquals(gain, db(c, 1000.0, rate), 1e-6)
                assertEquals(0.0, db(c, 20.0, rate), 0.05)
                assertEquals(0.0, db(c, rate * 0.499, rate), 0.05)
                // на границах полосы шириной в октаву усиление заметно меньше, чем в центре
                assertTrue(Math.abs(db(c, 707.0, rate)) < Math.abs(gain) * 0.75)
            }
        }
    }

    @Test
    fun shelvesReachFullGainOnTheirSide() {
        for (rate in rates) {
            val low = design(FilterType.LOW_SHELF, rate, 100.0, 9.0, 0.7071)
            assertEquals(9.0, db(low, 1.0, rate), 0.01)
            assertEquals(0.0, db(low, 10000.0, rate), 0.01)
            assertEquals(4.5, db(low, 100.0, rate), 0.01) // на частоте полки — половина усиления в дБ
            val high = design(FilterType.HIGH_SHELF, rate, 8000.0, -6.0, 0.7071)
            assertEquals(0.0, db(high, 20.0, rate), 0.01)
            assertEquals(-6.0, db(high, rate * 0.4999, rate), 0.01)
            assertEquals(-3.0, db(high, 8000.0, rate), 0.01)
        }
    }

    @Test
    fun lowAndHighPassAreMinusThreeDbAtCutoff() {
        for (rate in rates) {
            val lp = design(FilterType.LOW_PASS, rate, 2000.0, 0.0, 0.7071067811865476)
            assertEquals(-3.0103, db(lp, 2000.0, rate), 0.001)
            assertEquals(0.0, db(lp, 20.0, rate), 0.001)
            assertTrue(db(lp, 16000.0, rate) < -30.0)
            val hp = design(FilterType.HIGH_PASS, rate, 200.0, 0.0, 0.7071067811865476)
            assertEquals(-3.0103, db(hp, 200.0, rate), 0.001)
            assertEquals(0.0, db(hp, 10000.0, rate), 0.001)
            assertTrue(db(hp, 20.0, rate) < -35.0)
        }
    }

    /** Главная проверка: измеренная АЧХ настоящей обработки совпадает с формулой с точностью 0,1 дБ. */
    @Test
    fun measuredResponseMatchesAnalyticFormula() {
        val cases = listOf(
            EqBand(FilterType.PEAKING, 1000.0, 12.0, 1.414),
            EqBand(FilterType.PEAKING, 62.5, -12.0, 1.414),
            EqBand(FilterType.PEAKING, 8000.0, 6.0, 4.0),
            EqBand(FilterType.LOW_SHELF, 120.0, 10.0, 0.7071),
            EqBand(FilterType.HIGH_SHELF, 6000.0, -8.0, 0.7071),
            EqBand(FilterType.LOW_PASS, 3000.0, 0.0, 0.7071),
            EqBand(FilterType.HIGH_PASS, 150.0, 0.0, 0.7071),
        )
        val probes = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        var worst = 0.0
        for (rate in rates) {
            for (band in cases) {
                val eq = Equalizer()
                eq.setParametric(listOf(band), preampDb = 0.0)
                eq.configure(rate, 2)
                val c = design(band.type, rate, band.frequencyHz, band.gainDb, band.q)
                for (f in probes) {
                    val expected = db(c, f, rate)
                    if (expected < -40.0) continue // глубоко в полосе подавления мерить нечего
                    val measured = TestSignals.measureGainDb(eq, f, rate)
                    val error = Math.abs(measured - expected)
                    if (error > worst) worst = error
                    assertEquals("$band @ $f Hz, $rate Hz", expected, measured, 0.1)
                }
            }
        }
        println("AUDIO-REPORT filter response: worst deviation from formula = %.4f dB".format(worst))
    }

    @Test
    fun graphicEqualizerMatchesSumOfBands() {
        val gains = doubleArrayOf(12.0, -12.0, 6.0, -3.0, 0.0, 9.0, -9.0, 4.0, -6.0, 12.0)
        for (rate in rates) {
            val eq = Equalizer()
            eq.setGraphicGains(gains, preampDb = -4.0)
            eq.configure(rate, 2)
            for (f in doubleArrayOf(31.25, 44.0, 125.0, 350.0, 1000.0, 1400.0, 4000.0, 11000.0, 16000.0)) {
                assertEquals("$f Hz @ $rate", eq.responseDb(f, rate), TestSignals.measureGainDb(eq, f, rate), 0.1)
            }
        }
    }

    @Test
    fun extremeSettingsStayStableAndFinite() {
        val eq = Equalizer()
        eq.setParametric(
            listOf(
                EqBand(FilterType.PEAKING, 5.0, 18.0, 40.0),
                EqBand(FilterType.PEAKING, 30000.0, 18.0, 0.05),
                EqBand(FilterType.LOW_PASS, 1e9, 0.0, 100.0),
                EqBand(FilterType.HIGH_PASS, -5.0, 0.0, 0.0),
                EqBand(FilterType.HIGH_SHELF, 20000.0, -18.0, 0.3),
            ),
        )
        eq.configure(44100, 2)
        val signal = TestSignals.noise(0.5, 2, 44100)
        TestSignals.processInBlocks(eq, signal, 2)
        assertTrue(signal.all { it.isFinite() && Math.abs(it) < 100f })
    }

    @Test
    fun filterTailDecaysToExactZeroWithoutDenormals() {
        val eq = Equalizer()
        eq.setGraphicGains(doubleArrayOf(12.0, 12.0, 12.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))
        eq.configure(48000, 2)
        val burst = TestSignals.sine(40.0, 0.5, 48000, 2, 4800)
        TestSignals.processInBlocks(eq, burst, 2)
        val silence = FloatArray(480 * 2)
        var lastNonZeroBlock = -1
        val start = System.nanoTime()
        for (block in 0 until 6000) { // минута тишины
            silence.fill(0f)
            eq.process(silence, 480)
            if (silence.any { it != 0f }) lastNonZeroBlock = block
            assertTrue(silence.all { it == 0f || Math.abs(it) > 1e-37f }) // денормализованных значений на выходе нет
        }
        val millis = (System.nanoTime() - start) / 1e6
        assertTrue("tail must die out, last non-zero block $lastNonZeroBlock", lastNonZeroBlock < 5000)
        assertTrue("silence took $millis ms", millis < 3000)
    }

    @Test
    fun channelsAreFilteredIndependently() {
        val eq = Equalizer()
        eq.setGraphicGains(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 6.0, 0.0, 0.0, 0.0, 0.0))
        eq.configure(48000, 6)
        // сигнал только в канале 2: остальные должны остаться тишиной
        val frames = 48000
        val signal = FloatArray(frames * 6)
        val mono = TestSignals.sine(1000.0, 0.2, 48000, 1, frames)
        for (f in 0 until frames) signal[f * 6 + 2] = mono[f]
        TestSignals.processInBlocks(eq, signal, 6, block = 333)
        for (ch in 0 until 6) {
            val level = TestSignals.rms(signal, 6, ch, frames / 2, frames)
            if (ch == 2) assertEquals(0.2 / Math.sqrt(2.0) * TestSignals.dbToAmplitude(6.0), level, 0.002) else assertEquals(0.0, level, 0.0)
        }
    }
}
