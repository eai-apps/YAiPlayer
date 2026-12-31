// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class FilterType { PEAKING, LOW_SHELF, HIGH_SHELF, LOW_PASS, HIGH_PASS }

/**
 * Расчёт биквадратных фильтров по формулам RBJ Audio EQ Cookbook.
 * Коэффициенты нормированы на a0 и хранятся пятёрками: b0, b1, b2, a1, a2.
 */
object BiquadDesign {
    const val COEFFICIENTS = 5

    /** Наибольшая рабочая частота фильтра — чуть ниже половины частоты дискретизации. */
    fun maxFrequency(sampleRate: Double): Double = sampleRate * 0.49

    /**
     * Записывает коэффициенты в [out], начиная с [offset].
     * Для LOW_PASS и HIGH_PASS [gainDb] не используется.
     */
    fun design(
        type: FilterType,
        sampleRate: Double,
        frequencyHz: Double,
        gainDb: Double,
        q: Double,
        out: DoubleArray,
        offset: Int,
    ) {
        val f = frequencyHz.coerceIn(1.0, maxFrequency(sampleRate))
        val qq = q.coerceIn(0.05, 40.0)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / (2.0 * qq)
        val a = 10.0.pow(gainDb / 40.0)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double
        when (type) {
            FilterType.PEAKING -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW
                a2 = 1.0 - alpha / a
            }
            FilterType.LOW_SHELF -> {
                val k = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW + k)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW - k)
                a0 = (a + 1.0) + (a - 1.0) * cosW + k
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW)
                a2 = (a + 1.0) + (a - 1.0) * cosW - k
            }
            FilterType.HIGH_SHELF -> {
                val k = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW + k)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW - k)
                a0 = (a + 1.0) - (a - 1.0) * cosW + k
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW)
                a2 = (a + 1.0) - (a - 1.0) * cosW - k
            }
            FilterType.LOW_PASS -> {
                b0 = (1.0 - cosW) / 2.0
                b1 = 1.0 - cosW
                b2 = (1.0 - cosW) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW
                a2 = 1.0 - alpha
            }
            FilterType.HIGH_PASS -> {
                b0 = (1.0 + cosW) / 2.0
                b1 = -(1.0 + cosW)
                b2 = (1.0 + cosW) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW
                a2 = 1.0 - alpha
            }
        }
        out[offset] = b0 / a0
        out[offset + 1] = b1 / a0
        out[offset + 2] = b2 / a0
        out[offset + 3] = a1 / a0
        out[offset + 4] = a2 / a0
    }

    /** Усиление фильтра на частоте [frequencyHz] в дБ — точная формула по коэффициентам. */
    fun magnitudeDb(coefficients: DoubleArray, offset: Int, frequencyHz: Double, sampleRate: Double): Double {
        val w = 2.0 * PI * frequencyHz / sampleRate
        val c1 = cos(w)
        val c2 = cos(2.0 * w)
        val b0 = coefficients[offset]
        val b1 = coefficients[offset + 1]
        val b2 = coefficients[offset + 2]
        val a1 = coefficients[offset + 3]
        val a2 = coefficients[offset + 4]
        val numerator = b0 * b0 + b1 * b1 + b2 * b2 + 2.0 * (b0 * b1 + b1 * b2) * c1 + 2.0 * b0 * b2 * c2
        val denominator = 1.0 + a1 * a1 + a2 * a2 + 2.0 * (a1 + a1 * a2) * c1 + 2.0 * a2 * c2
        if (numerator <= 0.0 || denominator <= 0.0) return -300.0
        return 10.0 * log10(numerator / denominator)
    }
}

/**
 * Набор последовательных биквадов для всех каналов с плавной сменой настроек.
 *
 * Фильтры считаются в транспонированной прямой форме II с двойной точностью: она устойчива
 * к накоплению ошибок округления. Память фильтра, упавшая до исчезающе малых значений,
 * обнуляется, чтобы процессор не тормозил на денормализованных числах.
 *
 * Смена настроек — перекрёстный переход: старый и новый набор фильтров некоторое время
 * работают одновременно, и выход плавно перетекает от одного к другому. Скачков нет
 * при любой перестройке, включая смену типа фильтра.
 *
 * Все методы вызываются только из звукового потока.
 */
internal class FilterBank(private val maxSections: Int) {
    private var channels = 0
    private var coefficients = arrayOf(DoubleArray(0), DoubleArray(0))
    private var states = arrayOf(DoubleArray(0), DoubleArray(0))
    private val sections = IntArray(2)
    private var active = 0
    private var fadeTotal = 0
    private var fadeLeft = 0
    private var scratch = FloatArray(0)

    val isFading: Boolean get() = fadeLeft > 0

    fun configure(channels: Int) {
        this.channels = channels
        coefficients = arrayOf(
            DoubleArray(maxSections * BiquadDesign.COEFFICIENTS),
            DoubleArray(maxSections * BiquadDesign.COEFFICIENTS),
        )
        states = arrayOf(DoubleArray(maxSections * channels * 2), DoubleArray(maxSections * channels * 2))
        scratch = FloatArray(CHUNK_FRAMES * channels)
        sections[0] = 0
        sections[1] = 0
        active = 0
        fadeLeft = 0
    }

    fun reset() {
        states[0].fill(0.0)
        states[1].fill(0.0)
        // незаконченный переход завершается сразу: после сброса звучать нечему
        if (fadeLeft > 0) {
            active = 1 - active
            fadeLeft = 0
        }
    }

    /** Массив коэффициентов запасного набора: в него записываются новые фильтры. Нельзя вызывать во время перехода. */
    fun stagingCoefficients(): DoubleArray = coefficients[1 - active]

    /**
     * Включает запасной набор из [sectionCount] фильтров с переходом длиной [fadeFrames] кадров.
     * При [fadeFrames] = 0 переключение мгновенное (годится до начала воспроизведения).
     */
    fun commit(sectionCount: Int, fadeFrames: Int) {
        val next = 1 - active
        sections[next] = sectionCount
        states[next].fill(0.0)
        if (fadeFrames <= 0) {
            active = next
            fadeLeft = 0
        } else {
            fadeTotal = fadeFrames
            fadeLeft = fadeFrames
        }
    }

    fun process(buffer: FloatArray, frames: Int) {
        var done = 0
        while (done < frames) {
            if (fadeLeft == 0) {
                run(active, buffer, done, frames - done)
                return
            }
            val n = minOf(frames - done, CHUNK_FRAMES, fadeLeft)
            val from = done * channels
            buffer.copyInto(scratch, 0, from, from + n * channels)
            run(active, buffer, done, n)
            run(1 - active, scratch, 0, n)
            var t = (fadeTotal - fadeLeft).toDouble() / fadeTotal
            val dt = 1.0 / fadeTotal
            var i = from
            var j = 0
            for (frame in 0 until n) {
                t += dt
                // плавная S-образная кривая: без изломов в начале и в конце перехода
                val mix = (t * t * (3.0 - 2.0 * t)).toFloat()
                for (ch in 0 until channels) {
                    buffer[i] = buffer[i] + (scratch[j] - buffer[i]) * mix
                    i++
                    j++
                }
            }
            fadeLeft -= n
            if (fadeLeft == 0) active = 1 - active
            done += n
        }
    }

    private fun run(bank: Int, buffer: FloatArray, firstFrame: Int, frames: Int) {
        val count = sections[bank]
        if (count == 0 || frames <= 0) return
        val c = coefficients[bank]
        val state = states[bank]
        val channels = this.channels
        for (ch in 0 until channels) {
            for (s in 0 until count) {
                val o = s * BiquadDesign.COEFFICIENTS
                val b0 = c[o]
                val b1 = c[o + 1]
                val b2 = c[o + 2]
                val a1 = c[o + 3]
                val a2 = c[o + 4]
                val so = (s * channels + ch) * 2
                var z1 = state[so]
                var z2 = state[so + 1]
                var i = firstFrame * channels + ch
                for (frame in 0 until frames) {
                    val x = buffer[i].toDouble()
                    val y = b0 * x + z1
                    z1 = b1 * x - a1 * y + z2
                    z2 = b2 * x - a2 * y
                    buffer[i] = y.toFloat()
                    i += channels
                }
                state[so] = if (abs(z1) < TINY) 0.0 else z1
                state[so + 1] = if (abs(z2) < TINY) 0.0 else z2
            }
        }
    }

    private companion object {
        const val CHUNK_FRAMES = 1024
        const val TINY = 1e-30
    }
}
