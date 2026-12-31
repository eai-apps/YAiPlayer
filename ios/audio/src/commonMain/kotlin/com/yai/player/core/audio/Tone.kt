// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.concurrent.Volatile

/** Простое усиление в дБ с плавным переходом. */
class Gain(private val rampMs: Double = 30.0) : AudioEffect {
    @Volatile
    var gainDb: Double = 0.0

    private var appliedDb = 0.0
    private val gain = SmoothedGain(1.0)
    private var channels = 0
    private var rampFrames = 0

    override fun configure(sampleRate: Int, channels: Int) {
        this.channels = channels
        rampFrames = maxOf(1, (rampMs * sampleRate / 1000.0).toInt())
        appliedDb = gainDb
        gain.snap(Decibels.toGain(appliedDb))
    }

    override fun reset() = Unit

    override fun process(buffer: FloatArray, frames: Int) {
        val wanted = gainDb
        if (wanted != appliedDb) {
            appliedDb = wanted
            gain.setTarget(Decibels.toGain(wanted.coerceIn(-96.0, 36.0)), rampFrames)
        }
        if (!gain.isRamping && gain.current == 1.0) return
        var i = 0
        for (frame in 0 until frames) {
            val g = gain.next().toFloat()
            for (ch in 0 until channels) {
                buffer[i] *= g
                i++
            }
        }
    }
}

/**
 * Усиление баса: низкочастотная полка. [amount] от 0 (выключено) до 1 (наибольший подъём [maxBoostDb]).
 */
class BassBoost(
    private val maxBoostDb: Double = 12.0,
    private val transitionMs: Double = 25.0,
) : AudioEffect {
    private class Settings(val amount: Double, val frequencyHz: Double)

    @Volatile
    private var requested = Settings(0.0, 90.0)
    private var applied: Settings? = null
    private val bank = FilterBank(1)
    private var sampleRate = 0
    private var transitionFrames = 0

    /** Сила эффекта, 0..1. */
    var amount: Double
        get() = requested.amount
        set(value) {
            requested = Settings(value.coerceIn(0.0, 1.0), requested.frequencyHz)
        }

    /** Частота, ниже которой поднимается бас, Гц. */
    var frequencyHz: Double
        get() = requested.frequencyHz
        set(value) {
            requested = Settings(requested.amount, value.coerceIn(30.0, 300.0))
        }

    override fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        transitionFrames = maxOf(1, (transitionMs * sampleRate / 1000.0).toInt())
        bank.configure(channels)
        apply(requested, 0)
    }

    override fun reset() = bank.reset()

    override fun process(buffer: FloatArray, frames: Int) {
        val wanted = requested
        if (wanted !== applied && !bank.isFading) apply(wanted, transitionFrames)
        bank.process(buffer, frames)
    }

    private fun apply(settings: Settings, fadeFrames: Int) {
        var count = 0
        if (settings.amount > 0.0) {
            BiquadDesign.design(
                FilterType.LOW_SHELF, sampleRate.toDouble(), settings.frequencyHz,
                settings.amount * maxBoostDb, 0.7071067811865476, bank.stagingCoefficients(), 0,
            )
            count = 1
        }
        bank.commit(count, fadeFrames)
        applied = settings
    }
}

/**
 * «Объём»: расширение стереобазы через сумму и разность каналов (mid/side).
 * [width] = 1 — без изменений, 0 — моно, 2 — наибольшее расширение.
 * Работает с первыми двумя каналами; моно не трогает.
 */
class StereoWidener(private val rampMs: Double = 30.0) : AudioEffect {
    @Volatile
    var width: Double = 1.0

    private var appliedWidth = 1.0
    private val side = SmoothedGain(1.0)
    private var channels = 0
    private var rampFrames = 0

    override fun configure(sampleRate: Int, channels: Int) {
        this.channels = channels
        rampFrames = maxOf(1, (rampMs * sampleRate / 1000.0).toInt())
        appliedWidth = width.coerceIn(0.0, 2.0)
        side.snap(appliedWidth)
    }

    override fun reset() = Unit

    override fun process(buffer: FloatArray, frames: Int) {
        if (channels < 2) return
        val wanted = width.coerceIn(0.0, 2.0)
        if (wanted != appliedWidth) {
            appliedWidth = wanted
            side.setTarget(wanted, rampFrames)
        }
        if (!side.isRamping && side.current == 1.0) return
        var i = 0
        for (frame in 0 until frames) {
            val w = side.next().toFloat()
            val l = buffer[i]
            val r = buffer[i + 1]
            val mid = (l + r) * 0.5f
            val s = (l - r) * 0.5f * w
            buffer[i] = mid + s
            buffer[i + 1] = mid - s
            i += channels
        }
    }
}

/**
 * Баланс: −1 — только левый канал, 0 — поровну, +1 — только правый.
 * Противоположный канал приглушается, громкий не усиливается (перегрузки не будет).
 */
class Balance(private val rampMs: Double = 30.0) : AudioEffect {
    @Volatile
    var balance: Double = 0.0

    private var appliedBalance = 0.0
    private val left = SmoothedGain(1.0)
    private val right = SmoothedGain(1.0)
    private var channels = 0
    private var rampFrames = 0

    override fun configure(sampleRate: Int, channels: Int) {
        this.channels = channels
        rampFrames = maxOf(1, (rampMs * sampleRate / 1000.0).toInt())
        appliedBalance = balance.coerceIn(-1.0, 1.0)
        left.snap(leftGain(appliedBalance))
        right.snap(rightGain(appliedBalance))
    }

    override fun reset() = Unit

    override fun process(buffer: FloatArray, frames: Int) {
        if (channels < 2) return
        val wanted = balance.coerceIn(-1.0, 1.0)
        if (wanted != appliedBalance) {
            appliedBalance = wanted
            left.setTarget(leftGain(wanted), rampFrames)
            right.setTarget(rightGain(wanted), rampFrames)
        }
        if (!left.isRamping && !right.isRamping && left.current == 1.0 && right.current == 1.0) return
        var i = 0
        for (frame in 0 until frames) {
            buffer[i] *= left.next().toFloat()
            buffer[i + 1] *= right.next().toFloat()
            i += channels
        }
    }

    private fun leftGain(b: Double) = if (b > 0.0) 1.0 - b else 1.0

    private fun rightGain(b: Double) = if (b < 0.0) 1.0 + b else 1.0
}
