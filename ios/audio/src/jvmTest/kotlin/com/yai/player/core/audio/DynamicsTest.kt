// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class DynamicsTest {
    private val rate = 48000

    private fun levelAfter(compressor: Compressor, inputDb: Double): Double {
        compressor.reset()
        val signal = TestSignals.sine(1000.0, TestSignals.dbToAmplitude(inputDb), rate, 2, rate * 2)
        TestSignals.processInBlocks(compressor, signal, 2)
        return 20 * log10(TestSignals.peak(signal, rate * 2, rate * 4))
    }

    @Test
    fun compressorFollowsItsStaticCurve() {
        val c = Compressor()
        c.enabled = true
        c.thresholdDb = -20.0
        c.ratio = 4.0
        c.kneeDb = 0.0
        c.attackMs = 1.0
        c.releaseMs = 400.0
        c.configure(rate, 2)
        // ниже порога — без изменений
        assertEquals(-30.0, levelAfter(c, -30.0), 0.05)
        // выше порога: превышение делится на степень сжатия
        assertEquals(-20.0 + 12.0 / 4.0, levelAfter(c, -8.0), 0.5)
        assertEquals(-20.0 + 20.0 / 4.0, levelAfter(c, 0.0), 0.5)
        assertTrue(c.gainReductionDb < -13.0)
        c.ratio = 2.0
        assertEquals(-20.0 + 20.0 / 2.0, levelAfter(c, 0.0), 0.5)
        c.makeupDb = 6.0
        assertEquals(-30.0 + 6.0, levelAfter(c, -30.0), 0.1)
    }

    @Test
    fun softKneeStartsCompressingEarlierAndGently() {
        val hard = Compressor().apply { enabled = true; thresholdDb = -20.0; ratio = 4.0; kneeDb = 0.0; attackMs = 1.0; releaseMs = 400.0; configure(rate, 2) }
        val soft = Compressor().apply { enabled = true; thresholdDb = -20.0; ratio = 4.0; kneeDb = 12.0; attackMs = 1.0; releaseMs = 400.0; configure(rate, 2) }
        // на самом пороге жёсткий ещё не сжимает, мягкий уже немного сжимает: (1/4 − 1) · 6² / 24 = −1,125 дБ
        assertEquals(-20.0, levelAfter(hard, -20.0), 0.1)
        assertEquals(-21.125, levelAfter(soft, -20.0), 0.3)
        // далеко за переходом кривые совпадают
        assertEquals(levelAfter(hard, 0.0), levelAfter(soft, 0.0), 0.2)
        // ниже перехода мягкий тоже не трогает сигнал
        assertEquals(-30.0, levelAfter(soft, -30.0), 0.05)
    }

    @Test
    fun disabledCompressorIsTransparentAndTogglingIsSmooth() {
        val c = Compressor()
        c.thresholdDb = -30.0
        c.ratio = 8.0
        c.makeupDb = 12.0
        c.configure(rate, 2)
        val original = TestSignals.sine(300.0, 0.5, rate, 2, rate)
        val off = original.copyOf()
        TestSignals.processInBlocks(c, off, 2)
        assertTrue(original.contentEquals(off))

        val signal = TestSignals.sine(300.0, 0.5, rate, 2, rate * 3)
        val buffer = FloatArray(256 * 2)
        var done = 0
        while (done < rate * 3) {
            c.enabled = (done / 12000) % 2 == 1 // включаем и выключаем каждые четверть секунды
            val n = minOf(256, rate * 3 - done)
            System.arraycopy(signal, done * 2, buffer, 0, n * 2)
            c.process(buffer, n)
            System.arraycopy(buffer, 0, signal, done * 2, n * 2)
            done += n
        }
        // синус 300 Гц амплитудой 0,5 шагает на 0,0196; с подъёмом до +12 дБ — не больше 0,08
        assertTrue("step ${TestSignals.maxStep(signal, 2, 0, rate * 3)}", TestSignals.maxStep(signal, 2, 0, rate * 3) < 0.08)
    }

    @Test
    fun compressorAttackAndReleaseTakeTheConfiguredTime() {
        val c = Compressor().apply { enabled = true; thresholdDb = -20.0; ratio = 10.0; kneeDb = 0.0; attackMs = 20.0; releaseMs = 200.0; configure(rate, 1) }
        val quiet = TestSignals.sine(1000.0, TestSignals.dbToAmplitude(-30.0), rate, 1, rate / 2)
        val loud = TestSignals.sine(1000.0, 1.0, rate, 1, rate / 2)
        val signal = quiet + loud + quiet
        TestSignals.processInBlocks(c, signal, 1)
        // сразу после скачка громкости компрессор ещё не успел: первые 2 мс пик почти полный
        assertTrue(TestSignals.peak(signal, rate / 2, rate / 2 + 96) > 0.7)
        // через 150 мс (много времён атаки) сжатие установилось. При медленной атаке компрессор следит
        // за мгновенным уровнем синуса и сжимает чуть слабее предельных −18 дБ
        val settled = 20 * log10(TestSignals.peak(signal, rate / 2 + 7200, rate))
        assertTrue("settled $settled", settled > -18.5 && settled < -15.0)
        // сразу после возврата к тихому звуку он ещё придавлен, через секунду... отпущен почти полностью за 0,5 с
        val justAfter = 20 * log10(TestSignals.peak(signal, rate, rate + 480))
        val later = 20 * log10(TestSignals.peak(signal, rate + rate / 2 - 2400, rate + rate / 2))
        assertTrue("just after $justAfter", justAfter < -42.0)
        assertTrue("later $later", later > -32.5)
    }

    @Test
    fun limiterNeverExceedsCeiling() {
        for (ceilingDb in doubleArrayOf(-0.1, -1.0, -6.0)) {
            for (truePeak in booleanArrayOf(true, false)) {
                val limiter = Limiter(truePeak = truePeak)
                limiter.ceilingDb = ceilingDb
                limiter.configure(rate, 2)
                val ceiling = TestSignals.dbToAmplitude(ceilingDb)
                // очень громкий шум, всплески, прямоугольник и синус +12 дБ
                val noise = TestSignals.noise(4.0, 2, rate)
                val square = FloatArray(rate * 2) { if ((it / 2 / 50) % 2 == 0) 3f else -3f }
                val sine = TestSignals.sine(997.0, 4.0, rate, 2, rate)
                val clicks = FloatArray(rate * 2) { if (it % 9001 == 0) 10f else 0.01f }
                for (signal in listOf(noise, square, sine, clicks)) {
                    TestSignals.processInBlocks(limiter, signal, 2, block = 441)
                    val peak = TestSignals.peak(signal)
                    assertTrue("ceiling $ceilingDb dB, truePeak=$truePeak: peak $peak", peak <= ceiling + 1e-6)
                }
            }
        }
    }

    @Test
    fun limiterLeavesQuietSignalUntouchedExceptDelay() {
        val limiter = Limiter()
        limiter.configure(rate, 2)
        val latency = limiter.latencyFrames
        assertEquals((5.0 * rate / 1000).toInt() + 12, latency)
        val original = TestSignals.noise(0.5, 2, rate)
        val out = original.copyOf()
        TestSignals.processInBlocks(limiter, out, 2, block = 100)
        for (f in latency until rate) {
            assertEquals(original[(f - latency) * 2], out[f * 2], 0f)
            assertEquals(original[(f - latency) * 2 + 1], out[f * 2 + 1], 0f)
        }
        for (i in 0 until latency * 2) assertEquals(0f, out[i], 0f)
        assertEquals(0.0, limiter.gainReductionDb, 0.0)
    }

    @Test
    fun limiterReducesGainSmoothlyBeforeThePeak() {
        val limiter = Limiter()
        limiter.ceilingDb = -1.0
        limiter.configure(rate, 1)
        // тихий синус с коротким громким участком в середине
        val signal = TestSignals.sine(500.0, 0.3, rate, 1, rate)
        for (f in rate / 2 until rate / 2 + 480) signal[f] *= 8f
        val input = signal.copyOf()
        TestSignals.processInBlocks(limiter, signal, 1, block = 64)
        assertTrue(TestSignals.peak(signal) <= TestSignals.dbToAmplitude(-1.0) + 1e-6)
        assertTrue(limiter.latencyFrames > 0)
        // усиление = выход / задержанный вход; оно не должно прыгать больше чем на 1,5 % за отсчёт
        val latency = limiter.latencyFrames
        var previous = 1.0
        var worstJump = 0.0
        var minimum = 1.0
        for (f in latency until rate) {
            val x = input[f - latency]
            if (Math.abs(x) < 0.05f) {
                previous = Double.NaN // около нуля деление неточное: такие отсчёты пропускаем
                continue
            }
            val g = (signal[f] / x).toDouble()
            if (!previous.isNaN()) worstJump = maxOf(worstJump, Math.abs(g - previous))
            minimum = minOf(minimum, g)
            previous = g
        }
        assertTrue("gain jump $worstJump", worstJump < 0.006)
        assertEquals(TestSignals.dbToAmplitude(-1.0) / 2.4, minimum, 0.02)
        // после громкого участка усиление возвращается к единице
        assertEquals(1.0, previous, 0.01)
    }

    @Test
    fun truePeakModeCatchesPeaksBetweenSamples() {
        // синус на четверти частоты дискретизации со сдвигом 45°: отсчёты равны ±0,707·A, а настоящий пик — A
        val amplitude = 1.0
        fun make() = TestSignals.sine(rate / 4.0, amplitude, rate, 1, rate, phase = Math.PI / 4)
        assertEquals(0.7071, TestSignals.peak(make()), 0.001)
        assertEquals(1.0, TestSignals.truePeak(make(), 1, 1000, 3000), 0.01)

        val ceiling = TestSignals.dbToAmplitude(-1.0) // 0,891: отсчёты ниже потолка, настоящий пик — выше
        val plain = make()
        Limiter(truePeak = false).apply { ceilingDb = -1.0; configure(rate, 1) }.let { TestSignals.processInBlocks(it, plain, 1) }
        assertEquals(1.0, TestSignals.truePeak(plain, 1, 20000, 22000), 0.01) // обычный режим пик не заметил

        val careful = make()
        Limiter(truePeak = true).apply { ceilingDb = -1.0; configure(rate, 1) }.let { TestSignals.processInBlocks(it, careful, 1) }
        val measured = TestSignals.truePeak(careful, 1, 20000, 22000)
        println("AUDIO-REPORT true-peak limiter: ceiling %.3f, measured true peak %.3f (%.2f dBTP)".format(ceiling, measured, 20 * log10(measured)))
        assertTrue("true peak $measured", measured <= ceiling * 1.02) // допуск 0,17 дБ на точность оценки
        assertTrue(measured > ceiling * 0.9)
    }

    @Test
    fun boostedEqualizerNeverClipsThroughTheEngine() {
        for (sampleRate in intArrayOf(44100, 48000, 96000)) {
            val engine = SoundEngine()
            engine.applyPreset(EqPreset("max", "Всё на максимум", 12.0, DoubleArray(10) { 12.0 }))
            engine.bassBoost.amount = 1.0
            engine.widener.width = 2.0
            engine.limiter.ceilingDb = -0.5
            engine.configure(sampleRate, 2)
            val signal = TestSignals.noise(1.0, 2, sampleRate * 2, seed = 7)
            for (f in 0 until sampleRate * 2) signal[f * 2] += (0.9 * Math.sin(2 * Math.PI * 55.0 * f / sampleRate)).toFloat()
            TestSignals.processInBlocks(engine, signal, 2, block = 480)
            val peak = TestSignals.peak(signal)
            assertTrue("$sampleRate Hz: peak $peak", peak <= TestSignals.dbToAmplitude(-0.5) + 1e-6)
            assertTrue(peak > 0.5)
            assertTrue(engine.limiter.gainReductionDb < -6.0)
            assertEquals(engine.limiter.latencyFrames, engine.latencyFrames)
        }
    }

    @Test
    fun resetClearsDelayLine() {
        val limiter = Limiter()
        limiter.configure(rate, 2)
        val loud = TestSignals.noise(0.9, 2, 1000)
        limiter.process(loud, 1000)
        limiter.reset()
        val silence = FloatArray(2000)
        limiter.process(silence, 1000)
        assertTrue(silence.all { it == 0f })
    }
}
