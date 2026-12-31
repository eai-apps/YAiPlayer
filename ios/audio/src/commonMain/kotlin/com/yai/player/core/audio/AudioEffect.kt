// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

/**
 * Звуковой эффект над PCM float (−1..1). Отсчёты каналов идут вперемежку (L R L R …).
 *
 * Потоки: [configure], [process] и [reset] вызываются из одного звукового потока.
 * Ручки эффектов (сеттеры) можно крутить из любого другого потока: они не блокируют [process]
 * и применяются плавно, без щелчков. Внутри [process] память не выделяется.
 */
interface AudioEffect {
    /** Вызывается перед началом обработки и при смене формата. Здесь выделяется вся память. */
    fun configure(sampleRate: Int, channels: Int)

    /** Обрабатывает [frames] кадров на месте; в [buffer] должно быть не меньше frames × channels отсчётов. */
    fun process(buffer: FloatArray, frames: Int)

    /** Сбрасывает внутреннюю память (хвосты фильтров, задержки) — при перемотке и смене потока. */
    fun reset()

    /** Задержка, которую эффект вносит в сигнал, в кадрах. */
    val latencyFrames: Int get() = 0
}

/** Цепочка эффектов: сигнал проходит их по порядку. */
class AudioChain(vararg effects: AudioEffect) : AudioEffect {
    private val effects: Array<AudioEffect> = arrayOf(*effects)

    val size: Int get() = effects.size

    operator fun get(index: Int): AudioEffect = effects[index]

    override fun configure(sampleRate: Int, channels: Int) {
        for (i in effects.indices) effects[i].configure(sampleRate, channels)
    }

    override fun process(buffer: FloatArray, frames: Int) {
        for (i in effects.indices) effects[i].process(buffer, frames)
    }

    override fun reset() {
        for (i in effects.indices) effects[i].reset()
    }

    override val latencyFrames: Int
        get() {
            var total = 0
            for (i in effects.indices) total += effects[i].latencyFrames
            return total
        }
}

/** Плавно меняющийся множитель: линейный переход к новому значению за заданное число кадров. */
internal class SmoothedGain(initial: Double = 1.0) {
    var current: Double = initial
        private set
    private var target: Double = initial
    private var step: Double = 0.0
    private var remaining: Int = 0

    val isRamping: Boolean get() = remaining > 0

    fun setTarget(value: Double, rampFrames: Int) {
        if (value == target && remaining == 0) return
        target = value
        if (rampFrames <= 0) {
            current = value
            remaining = 0
        } else {
            step = (value - current) / rampFrames
            remaining = rampFrames
        }
    }

    fun snap(value: Double) {
        current = value
        target = value
        remaining = 0
    }

    /** Значение для очередного кадра. */
    fun next(): Double {
        if (remaining > 0) {
            remaining--
            current = if (remaining == 0) target else current + step
        }
        return current
    }
}

/** Перевод уровней. */
object Decibels {
    private const val LN10_OVER_20 = 0.11512925464970229

    fun toGain(db: Double): Double = kotlin.math.exp(db * LN10_OVER_20)

    fun fromGain(gain: Double): Double = if (gain <= 1e-12) -240.0 else kotlin.math.ln(gain) / LN10_OVER_20
}

/** Преобразование PCM 16 бит (little-endian, как отдают Android и iOS) в float и обратно. */
object PcmConvert {
    fun int16ToFloat(source: ByteArray, sourceOffset: Int, target: FloatArray, samples: Int) {
        var p = sourceOffset
        for (i in 0 until samples) {
            val value = (source[p].toInt() and 0xFF) or (source[p + 1].toInt() shl 8)
            target[i] = value / 32768f
            p += 2
        }
    }

    fun floatToInt16(source: FloatArray, target: ByteArray, targetOffset: Int, samples: Int) {
        var p = targetOffset
        for (i in 0 until samples) {
            var v = source[i] * 32768f
            if (v > 32767f) v = 32767f else if (v < -32768f) v = -32768f
            val value = if (v >= 0f) (v + 0.5f).toInt() else (v - 0.5f).toInt()
            target[p] = value.toByte()
            target[p + 1] = (value shr 8).toByte()
            p += 2
        }
    }
}
