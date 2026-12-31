// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Тестовые сигналы и измерения. Все сигналы создаются в памяти, файлов нет. */
object TestSignals {
    /** Синус во всех каналах: [amplitude] — пиковое значение. */
    fun sine(frequency: Double, amplitude: Double, sampleRate: Int, channels: Int, frames: Int, phase: Double = 0.0): FloatArray {
        val out = FloatArray(frames * channels)
        val step = 2.0 * PI * frequency / sampleRate
        for (f in 0 until frames) {
            val v = (amplitude * sin(phase + step * f)).toFloat()
            for (ch in 0 until channels) out[f * channels + ch] = v
        }
        return out
    }

    fun dbToAmplitude(db: Double): Double = Math.pow(10.0, db / 20.0)

    /** Обрабатывает сигнал блоками по [block] кадров, как это делает звуковой поток. */
    fun processInBlocks(effect: AudioEffect, signal: FloatArray, channels: Int, block: Int = 512) {
        val frames = signal.size / channels
        val buffer = FloatArray(block * channels)
        var done = 0
        while (done < frames) {
            val n = minOf(block, frames - done)
            System.arraycopy(signal, done * channels, buffer, 0, n * channels)
            effect.process(buffer, n)
            System.arraycopy(buffer, 0, signal, done * channels, n * channels)
            done += n
        }
    }

    fun rms(signal: FloatArray, channels: Int, channel: Int, fromFrame: Int, toFrame: Int): Double {
        var sum = 0.0
        for (f in fromFrame until toFrame) {
            val v = signal[f * channels + channel].toDouble()
            sum += v * v
        }
        return sqrt(sum / (toFrame - fromFrame))
    }

    fun peak(signal: FloatArray, from: Int = 0, to: Int = signal.size): Double {
        var p = 0f
        for (i in from until to) if (abs(signal[i]) > p) p = abs(signal[i])
        return p.toDouble()
    }

    /**
     * Измеряет усиление эффекта на частоте [frequency] в дБ: подаёт синус, ждёт, пока фильтр установится,
     * и сравнивает среднеквадратичные уровни на целом числе периодов.
     */
    fun measureGainDb(effect: AudioEffect, frequency: Double, sampleRate: Int, channels: Int = 2, channel: Int = 0): Double {
        val seconds = if (frequency < 100) 6.0 else 2.0
        val frames = (seconds * sampleRate).toInt()
        val input = sine(frequency, 0.1, sampleRate, channels, frames)
        val output = input.copyOf()
        effect.reset()
        processInBlocks(effect, output, channels)
        val periodFrames = sampleRate / frequency
        val periods = Math.floor(frames / 2 / periodFrames)
        val window = Math.round(periods * periodFrames).toInt()
        val from = frames - window
        return 20.0 * log10(rms(output, channels, channel, from, frames) / rms(input, channels, channel, from, frames))
    }

    /** Наибольший скачок между соседними отсчётами одного канала. */
    fun maxStep(signal: FloatArray, channels: Int, fromFrame: Int, toFrame: Int): Double {
        var worst = 0.0
        for (ch in 0 until channels) {
            for (f in maxOf(1, fromFrame) until toFrame) {
                val d = abs(signal[f * channels + ch] - signal[(f - 1) * channels + ch]).toDouble()
                if (d > worst) worst = d
            }
        }
        return worst
    }

    /** Истинный пик: сигнал восстанавливается между отсчётами длинным sinc-фильтром (16 точек на отсчёт). */
    fun truePeak(signal: FloatArray, channels: Int, fromFrame: Int, toFrame: Int): Double {
        val half = 48
        var worst = 0.0
        for (ch in 0 until channels) {
            for (f in fromFrame + half until toFrame - half) {
                for (sub in 0 until 16) {
                    val frac = sub / 16.0
                    var acc = 0.0
                    for (k in -half + 1..half) {
                        val t = k - frac
                        val sinc = if (abs(t) < 1e-9) 1.0 else sin(PI * t) / (PI * t)
                        val window = 0.5 * (1.0 + Math.cos(PI * t / half))
                        acc += signal[(f + k) * channels + ch] * sinc * window
                    }
                    if (abs(acc) > worst) worst = abs(acc)
                }
            }
        }
        return worst
    }

    /** Повторяемый «шум»: одинаковый при каждом запуске теста. */
    fun noise(amplitude: Double, channels: Int, frames: Int, seed: Long = 42): FloatArray {
        val random = java.util.Random(seed)
        return FloatArray(frames * channels) { ((random.nextDouble() * 2 - 1) * amplitude).toFloat() }
    }
}
