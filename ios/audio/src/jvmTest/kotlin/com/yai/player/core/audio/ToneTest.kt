// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    private val rate = 48000

    @Test
    fun bassBoostLiftsOnlyLowFrequencies() {
        val bass = BassBoost()
        bass.configure(rate, 2)
        assertEquals(0.0, TestSignals.measureGainDb(bass, 40.0, rate), 0.01)
        bass.amount = 1.0
        bass.process(FloatArray(9600), 4800)
        assertEquals(12.0, TestSignals.measureGainDb(bass, 20.0, rate), 0.35)
        assertEquals(6.0, TestSignals.measureGainDb(bass, 90.0, rate), 0.1)
        assertEquals(0.0, TestSignals.measureGainDb(bass, 3000.0, rate), 0.1)
        bass.amount = 0.5
        bass.frequencyHz = 120.0
        bass.process(FloatArray(9600), 4800)
        assertEquals(3.0, TestSignals.measureGainDb(bass, 120.0, rate), 0.1)
        bass.amount = 7.0 // за пределами — обрезается до 1
        assertEquals(1.0, bass.amount, 0.0)
    }

    @Test
    fun bassBoostChangeDoesNotClick() {
        val bass = BassBoost()
        bass.configure(rate, 2)
        val signal = TestSignals.sine(50.0, 0.2, rate, 2, rate)
        val half = rate / 2
        val a = signal.copyOfRange(0, half * 2)
        val b = signal.copyOfRange(half * 2, rate * 2)
        TestSignals.processInBlocks(bass, a, 2, 256)
        bass.amount = 1.0
        TestSignals.processInBlocks(bass, b, 2, 256)
        val joined = a + b
        // синус 50 Гц амплитудой 0,2 при подъёме на 12 дБ шагает не больше 0,0053
        assertTrue(TestSignals.maxStep(joined, 2, half - 2, rate) < 0.0065)
    }

    @Test
    fun widenerScalesTheDifferenceBetweenChannels() {
        val frames = 4800
        fun stereo(): FloatArray {
            val l = TestSignals.sine(440.0, 0.3, rate, 1, frames)
            val r = TestSignals.sine(660.0, 0.2, rate, 1, frames)
            return FloatArray(frames * 2) { if (it % 2 == 0) l[it / 2] else r[it / 2] }
        }
        val original = stereo()

        val unchanged = stereo()
        StereoWidener().apply { configure(rate, 2) }.process(unchanged, frames)
        assertArrayEquals(original, unchanged, 0f)

        val mono = stereo()
        StereoWidener().apply { width = 0.0; configure(rate, 2) }.process(mono, frames)
        for (f in 0 until frames) {
            assertEquals(mono[f * 2], mono[f * 2 + 1], 1e-6f)
            assertEquals((original[f * 2] + original[f * 2 + 1]) / 2, mono[f * 2], 1e-6f)
        }

        val wide = stereo()
        StereoWidener().apply { width = 2.0; configure(rate, 2) }.process(wide, frames)
        for (f in 0 until frames) {
            val side = (original[f * 2] - original[f * 2 + 1]) / 2
            val mid = (original[f * 2] + original[f * 2 + 1]) / 2
            assertEquals(mid + 2 * side, wide[f * 2], 1e-6f)
            assertEquals(mid - 2 * side, wide[f * 2 + 1], 1e-6f)
        }

        // одинаковый сигнал в обоих каналах расширять нечем — он не меняется
        val centre = TestSignals.sine(440.0, 0.3, rate, 2, frames)
        val centreOut = centre.copyOf()
        StereoWidener().apply { width = 2.0; configure(rate, 2) }.process(centreOut, frames)
        assertArrayEquals(centre, centreOut, 1e-7f)
    }

    @Test
    fun widenerLeavesMonoAndExtraChannelsAlone() {
        val mono = TestSignals.sine(440.0, 0.3, rate, 1, 480)
        val out = mono.copyOf()
        StereoWidener().apply { width = 0.0; configure(rate, 1) }.process(out, 480)
        assertArrayEquals(mono, out, 0f)

        val six = TestSignals.noise(0.3, 6, 480)
        val sixOut = six.copyOf()
        StereoWidener().apply { width = 0.0; configure(rate, 6) }.process(sixOut, 480)
        for (f in 0 until 480) for (ch in 2 until 6) assertEquals(six[f * 6 + ch], sixOut[f * 6 + ch], 0f)
    }

    @Test
    fun balanceAttenuatesTheOppositeChannel() {
        fun levels(b: Double): Pair<Double, Double> {
            val signal = TestSignals.sine(1000.0, 0.5, rate, 2, 4800)
            Balance().apply { balance = b; configure(rate, 2) }.process(signal, 4800)
            return TestSignals.peak(signal.filterIndexed { i, _ -> i % 2 == 0 }.toFloatArray()) to
                TestSignals.peak(signal.filterIndexed { i, _ -> i % 2 == 1 }.toFloatArray())
        }
        assertEquals(0.5 to 0.5, levels(0.0).let { Math.round(it.first * 100) / 100.0 to Math.round(it.second * 100) / 100.0 })
        val right = levels(1.0)
        assertEquals(0.0, right.first, 1e-6)
        assertEquals(0.5, right.second, 1e-3)
        val leftHalf = levels(-0.5)
        assertEquals(0.5, leftHalf.first, 1e-3)
        assertEquals(0.25, leftHalf.second, 1e-3)
    }

    @Test
    fun balanceAndGainMoveSmoothly() {
        val balance = Balance()
        val gain = Gain()
        val chain = AudioChain(balance, gain)
        chain.configure(rate, 2)
        val signal = TestSignals.sine(100.0, 0.5, rate, 2, rate)
        val buffer = FloatArray(96 * 2)
        var done = 0
        var tick = 0
        while (done < rate) {
            balance.balance = if (tick % 2 == 0) -1.0 else 1.0
            gain.gainDb = if (tick % 3 == 0) -20.0 else 0.0
            tick++
            val n = minOf(96, rate - done)
            System.arraycopy(signal, done * 2, buffer, 0, n * 2)
            chain.process(buffer, n)
            System.arraycopy(buffer, 0, signal, done * 2, n * 2)
            done += n
        }
        // сам синус шагает на 0,0065; переходы длиной 30 мс добавляют совсем немного
        assertTrue("step ${TestSignals.maxStep(signal, 2, 0, rate)}", TestSignals.maxStep(signal, 2, 0, rate) < 0.009)
    }

    @Test
    fun gainAppliesDecibels() {
        val gain = Gain()
        gain.gainDb = -6.0
        gain.configure(rate, 2)
        val signal = TestSignals.sine(1000.0, 0.5, rate, 2, 4800)
        gain.process(signal, 4800)
        assertEquals(0.5 * TestSignals.dbToAmplitude(-6.0), TestSignals.peak(signal), 1e-3)
        assertEquals(0, AudioChain(gain, Balance()).latencyFrames)
    }

    @Test
    fun pcm16ConversionRoundTrips() {
        val bytes = byteArrayOf(0x00, 0x00, 0xFF.toByte(), 0x7F, 0x00, 0x80.toByte(), 0x00, 0x40, 0x00, 0xC0.toByte())
        val floats = FloatArray(5)
        PcmConvert.int16ToFloat(bytes, 0, floats, 5)
        assertArrayEquals(floatArrayOf(0f, 32767f / 32768f, -1f, 0.5f, -0.5f), floats, 1e-7f)
        val back = ByteArray(10)
        PcmConvert.floatToInt16(floats, back, 0, 5)
        assertArrayEquals(bytes, back)
        // перегруз обрезается, а не «заворачивается»
        PcmConvert.floatToInt16(floatArrayOf(2f, -2f), back, 0, 2)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x7F, 0x00, 0x80.toByte()), back.copyOf(4))
    }
}
