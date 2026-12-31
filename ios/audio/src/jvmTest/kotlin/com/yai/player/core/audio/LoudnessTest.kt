// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    /** Синус 1 кГц во всех каналах; уровни в дБFS по отрезкам (секунды → дБFS). */
    private fun meterFor(rate: Int, channels: Int, segments: List<Pair<Double, Double>>, perChannelDb: DoubleArray? = null): LoudnessMeter {
        val meter = LoudnessMeter()
        meter.configure(rate, channels)
        val block = 1024
        val buffer = FloatArray(block * channels)
        var phase = 0.0
        val step = 2 * Math.PI * 1000.0 / rate
        for ((seconds, db) in segments) {
            var left = Math.round(seconds * rate).toInt()
            while (left > 0) {
                val n = minOf(block, left)
                for (f in 0 until n) {
                    val s = Math.sin(phase)
                    phase += step
                    for (ch in 0 until channels) {
                        val level = if (perChannelDb != null) perChannelDb[ch] else db
                        buffer[f * channels + ch] = (TestSignals.dbToAmplitude(level) * s).toFloat()
                    }
                }
                meter.analyze(buffer, n)
                left -= n
            }
        }
        return meter
    }

    @Test
    fun kWeightingMatchesBs1770TablesAt48k() {
        val shelf = DoubleArray(5)
        val highPass = DoubleArray(5)
        LoudnessMeter.kWeighting(48000.0, shelf, highPass)
        val expectedShelf = doubleArrayOf(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585)
        val expectedHighPass = doubleArrayOf(1.0, -2.0, 1.0, -1.99004745483398, 0.99007225036621)
        for (i in 0 until 5) {
            assertEquals("shelf[$i]", expectedShelf[i], shelf[i], 1e-9)
            assertEquals("highPass[$i]", expectedHighPass[i], highPass[i], 1e-9)
        }
    }

    /** EBU Tech 3341, случаи 1 и 2: стереосинус 1 кГц, −23 и −33 дБFS → −23,0 и −33,0 LUFS (±0,1). */
    @Test
    fun ebu3341SteadyTones() {
        for (rate in intArrayOf(44100, 48000, 96000)) {
            val m23 = meterFor(rate, 2, listOf(20.0 to -23.0))
            assertEquals("M @ $rate", -23.0, m23.momentaryLufs, 0.1)
            assertEquals("S @ $rate", -23.0, m23.shortTermLufs, 0.1)
            assertEquals("I @ $rate", -23.0, m23.integratedLufs, 0.1)
            val m33 = meterFor(rate, 2, listOf(20.0 to -33.0))
            assertEquals(-33.0, m33.momentaryLufs, 0.1)
            assertEquals(-33.0, m33.shortTermLufs, 0.1)
            assertEquals(-33.0, m33.integratedLufs, 0.1)
            println(
                "AUDIO-REPORT EBU 3341 case 1/2 @ %d Hz: I = %.3f / %.3f LUFS (expected -23.0 / -33.0)"
                    .format(rate, m23.integratedLufs, m33.integratedLufs),
            )
        }
    }

    /** Случай 3: 10 с −36, 60 с −23, 10 с −36 дБFS → −23,0 LUFS: тихие края отсеиваются относительным порогом. */
    @Test
    fun ebu3341RelativeGate() {
        val meter = meterFor(48000, 2, listOf(10.0 to -36.0, 60.0 to -23.0, 10.0 to -36.0))
        println("AUDIO-REPORT EBU 3341 case 3: I = %.3f LUFS (expected -23.0)".format(meter.integratedLufs))
        assertEquals(-23.0, meter.integratedLufs, 0.1)
    }

    /** Случай 4: то же с отрезками −72 дБFS по краям → −23,0 LUFS: они отсеиваются абсолютным порогом −70. */
    @Test
    fun ebu3341AbsoluteGate() {
        val meter = meterFor(48000, 2, listOf(10.0 to -72.0, 10.0 to -36.0, 60.0 to -23.0, 10.0 to -36.0, 10.0 to -72.0))
        println("AUDIO-REPORT EBU 3341 case 4: I = %.3f LUFS (expected -23.0)".format(meter.integratedLufs))
        assertEquals(-23.0, meter.integratedLufs, 0.1)
    }

    /** Случай 5: 20 с −26, 20,1 с −20, 20 с −26 дБFS → −23,0 LUFS. */
    @Test
    fun ebu3341LevelSteps() {
        val meter = meterFor(48000, 2, listOf(20.0 to -26.0, 20.1 to -20.0, 20.0 to -26.0))
        println("AUDIO-REPORT EBU 3341 case 5: I = %.3f LUFS (expected -23.0)".format(meter.integratedLufs))
        assertEquals(-23.0, meter.integratedLufs, 0.1)
    }

    /** Случай 6: 5.0, L и R −28, C −24, Ls и Rs −30 дБFS → −23,0 LUFS (тыловые каналы с весом 1,41). */
    @Test
    fun ebu3341SurroundWeights() {
        val five = meterFor(48000, 5, listOf(20.0 to 0.0), perChannelDb = doubleArrayOf(-28.0, -28.0, -24.0, -30.0, -30.0))
        println("AUDIO-REPORT EBU 3341 case 6: I = %.3f LUFS (expected -23.0)".format(five.integratedLufs))
        assertEquals(-23.0, five.integratedLufs, 0.1)
        // 5.1: канал сабвуфера (четвёртый) в измерение не входит
        val six = meterFor(48000, 6, listOf(20.0 to 0.0), perChannelDb = doubleArrayOf(-28.0, -28.0, -24.0, 0.0, -30.0, -30.0))
        assertEquals(-23.0, six.integratedLufs, 0.1)
    }

    @Test
    fun monoToneIsThreeDbQuieterThanStereo() {
        val mono = meterFor(48000, 1, listOf(10.0 to -23.0))
        assertEquals(-26.01, mono.integratedLufs, 0.1)
        assertEquals(-23.0, mono.samplePeakDb, 0.01)
    }

    @Test
    fun momentaryAndShortTermFollowTheirWindows() {
        // 10 с громко, затем тихо: через 0,5 с короткое окно уже тихое, трёхсекундное ещё помнит громкое
        val meter = meterFor(48000, 2, listOf(10.0 to -20.0, 0.5 to -40.0))
        assertEquals(-40.0, meter.momentaryLufs, 0.1)
        assertTrue(meter.shortTermLufs > -22.0)
        val later = meterFor(48000, 2, listOf(10.0 to -20.0, 3.5 to -40.0))
        assertEquals(-40.0, later.shortTermLufs, 0.1)
        assertEquals(135L, later.blocksMeasured)
    }

    /** EBU Tech 3342: 20 с −20 LUFS и 20 с −30 LUFS → разброс 10 LU (±1). */
    @Test
    fun loudnessRange() {
        val ten = meterFor(48000, 2, listOf(20.0 to -20.0, 20.0 to -30.0))
        println("AUDIO-REPORT EBU 3342: LRA = %.2f LU (expected 10)".format(ten.loudnessRangeLu))
        assertEquals(10.0, ten.loudnessRangeLu, 1.0)
        val five = meterFor(48000, 2, listOf(20.0 to -20.0, 20.0 to -15.0))
        assertEquals(5.0, five.loudnessRangeLu, 1.0)
        val steady = meterFor(48000, 2, listOf(30.0 to -23.0))
        assertEquals(0.0, steady.loudnessRangeLu, 0.1)
    }

    @Test
    fun silenceAndResetReportNothing() {
        val meter = LoudnessMeter()
        meter.configure(48000, 2)
        meter.analyze(FloatArray(96000), 48000)
        assertEquals(LoudnessMeter.SILENCE, meter.integratedLufs, 0.0)
        assertEquals(LoudnessMeter.SILENCE, meter.momentaryLufs, 0.0)
        val loud = meterFor(48000, 2, listOf(5.0 to -10.0))
        assertEquals(-10.0, loud.integratedLufs, 0.1)
        loud.resetIntegrated()
        assertEquals(LoudnessMeter.SILENCE, loud.integratedLufs, 0.0)
        assertEquals(-10.0, loud.momentaryLufs, 0.1)
        loud.reset()
        assertEquals(LoudnessMeter.SILENCE, loud.momentaryLufs, 0.0)
    }

    // ---------- выравнивание громкости ----------

    private fun loudnessAfter(normalizer: LoudnessNormalizer, rate: Int, inputDb: Double, seconds: Double, measureLast: Double = 3.0): Double {
        val signal = TestSignals.sine(1000.0, TestSignals.dbToAmplitude(inputDb), rate, 2, (seconds * rate).toInt())
        TestSignals.processInBlocks(normalizer, signal, 2, block = 480)
        val meter = LoudnessMeter()
        meter.configure(rate, 2)
        val from = signal.size - (measureLast * rate).toInt() * 2
        meter.analyze(signal.copyOfRange(from, signal.size), (measureLast * rate).toInt())
        return meter.shortTermLufs
    }

    @Test
    fun normalizerBringsDifferentSourcesToTheTarget() {
        for (target in doubleArrayOf(LoudnessNormalizer.TARGET_PHONE, LoudnessNormalizer.TARGET_TV)) {
            val normalizer = LoudnessNormalizer()
            normalizer.enabled = true
            normalizer.targetLufs = target
            normalizer.configure(48000, 2)
            // тихий «канал»
            assertEquals(target, loudnessAfter(normalizer, 48000, -27.0, 15.0), 0.5)
            assertEquals(-27.0, normalizer.estimatedLufs, 0.5)
            // переключились на громкий
            normalizer.notifyTrackChange()
            assertEquals(target, loudnessAfter(normalizer, 48000, -8.0, 15.0), 0.5)
            assertEquals(target + 8.0, normalizer.currentGainDb, 0.5)
        }
    }

    @Test
    fun normalizerRespectsBoostLimitAndIgnoresPauses() {
        val normalizer = LoudnessNormalizer()
        normalizer.enabled = true
        normalizer.maxBoostDb = 6.0
        normalizer.configure(48000, 2)
        // очень тихая запись: подняли только на разрешённые 6 дБ
        assertEquals(-40.0 + 6.0, loudnessAfter(normalizer, 48000, -40.0, 15.0), 0.5)

        // речь с паузами: в паузах оценка громкости не падает, усиление не «качает»
        val speech = LoudnessNormalizer().apply { enabled = true; configure(48000, 2) }
        loudnessAfter(speech, 48000, -20.0, 10.0)
        val gainBefore = speech.currentGainDb
        val pause = TestSignals.sine(1000.0, TestSignals.dbToAmplitude(-65.0), 48000, 2, 48000 * 5)
        TestSignals.processInBlocks(speech, pause, 2, block = 480)
        assertEquals(gainBefore, speech.currentGainDb, 0.3)
        assertEquals(4.0, gainBefore, 0.5) // −20 LUFS → цель −16
    }

    @Test
    fun normalizerUsesReplayGainImmediately() {
        val normalizer = LoudnessNormalizer()
        normalizer.enabled = true
        normalizer.targetLufs = -16.0
        normalizer.configure(48000, 2)
        // ReplayGain −6 дБ означает, что трек звучит на −12 LUFS; до цели −16 нужно −4 дБ
        normalizer.notifyTrackChange(replayGainDb = -6.0)
        val signal = TestSignals.sine(1000.0, TestSignals.dbToAmplitude(-12.0), 48000, 2, 48000 * 3)
        TestSignals.processInBlocks(normalizer, signal, 2, block = 480)
        assertEquals(-12.0, normalizer.estimatedLufs, 0.3)
        assertEquals(-4.0, normalizer.currentGainDb, 0.5)
    }

    @Test
    fun normalizerGainMovesWithoutClicks() {
        val normalizer = LoudnessNormalizer()
        normalizer.enabled = true
        normalizer.configure(48000, 2)
        val rate = 48000
        val quiet = TestSignals.sine(200.0, TestSignals.dbToAmplitude(-35.0), rate, 2, rate * 4)
        val loud = TestSignals.sine(200.0, TestSignals.dbToAmplitude(-6.0), rate, 2, rate * 4)
        val signal = quiet + loud
        val input = signal.copyOf()
        TestSignals.processInBlocks(normalizer, signal, 2, block = 333)
        // усиление = выход / вход; за один отсчёт оно меняется не больше чем на 0,02 %
        var previous = Double.NaN
        var worst = 0.0
        for (f in 0 until rate * 8) {
            val x = input[f * 2]
            if (Math.abs(x) < 0.005f) {
                previous = Double.NaN
                continue
            }
            val g = (signal[f * 2] / x).toDouble()
            if (!previous.isNaN()) worst = maxOf(worst, Math.abs(g / previous - 1.0))
            previous = g
        }
        assertTrue("relative gain step $worst", worst < 0.002)
    }

    @Test
    fun disabledNormalizerIsTransparentAndFadesOutSmoothly() {
        val normalizer = LoudnessNormalizer()
        normalizer.configure(48000, 2)
        val original = TestSignals.noise(0.3, 2, 48000)
        val out = original.copyOf()
        TestSignals.processInBlocks(normalizer, out, 2)
        assertTrue(original.contentEquals(out))

        normalizer.enabled = true
        loudnessAfter(normalizer, 48000, -30.0, 10.0)
        assertTrue(normalizer.currentGainDb > 10.0)
        normalizer.enabled = false
        loudnessAfter(normalizer, 48000, -30.0, 15.0)
        assertEquals(0.0, normalizer.currentGainDb, 0.05)
    }
}
