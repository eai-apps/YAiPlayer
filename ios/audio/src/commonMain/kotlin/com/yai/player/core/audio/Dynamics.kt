// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Компрессор: сжимает динамический диапазон — громкое делает тише, после чего всё можно поднять ([makeupDb]).
 * Уровень меряется по самому громкому каналу, усиление общее для всех каналов (стереокартина не плывёт).
 */
class Compressor : AudioEffect {
    private class Settings(
        val enabled: Boolean,
        val thresholdDb: Double,
        val ratio: Double,
        val kneeDb: Double,
        val attackMs: Double,
        val releaseMs: Double,
        val makeupDb: Double,
    )

    @Volatile
    private var requested = Settings(false, -18.0, 3.0, 6.0, 10.0, 150.0, 0.0)
    private var applied: Settings? = null

    private var sampleRate = 0
    private var channels = 0
    private var attackK = 0.0
    private var releaseK = 0.0
    private var slope = 0.0
    private var threshold = 0.0
    private var knee = 0.0
    private var active = false
    private var reductionDb = 0.0
    private val makeup = SmoothedGain(1.0)

    /** Текущее ослабление в дБ (0 — не сжимает, −6 — тише на 6 дБ). Для индикатора в интерфейсе. */
    @Volatile
    var gainReductionDb: Double = 0.0
        private set

    var enabled: Boolean
        get() = requested.enabled
        set(value) = update { Settings(value, it.thresholdDb, it.ratio, it.kneeDb, it.attackMs, it.releaseMs, it.makeupDb) }

    /** Порог, дБFS: выше него начинается сжатие. */
    var thresholdDb: Double
        get() = requested.thresholdDb
        set(value) = update { Settings(it.enabled, value.coerceIn(-60.0, 0.0), it.ratio, it.kneeDb, it.attackMs, it.releaseMs, it.makeupDb) }

    /** Степень сжатия: 4 означает, что превышение порога на 4 дБ даёт на выходе 1 дБ. */
    var ratio: Double
        get() = requested.ratio
        set(value) = update { Settings(it.enabled, it.thresholdDb, value.coerceIn(1.0, 100.0), it.kneeDb, it.attackMs, it.releaseMs, it.makeupDb) }

    /** Ширина плавного перехода вокруг порога, дБ (0 — жёсткий излом). */
    var kneeDb: Double
        get() = requested.kneeDb
        set(value) = update { Settings(it.enabled, it.thresholdDb, it.ratio, value.coerceIn(0.0, 24.0), it.attackMs, it.releaseMs, it.makeupDb) }

    var attackMs: Double
        get() = requested.attackMs
        set(value) = update { Settings(it.enabled, it.thresholdDb, it.ratio, it.kneeDb, value.coerceIn(0.1, 500.0), it.releaseMs, it.makeupDb) }

    var releaseMs: Double
        get() = requested.releaseMs
        set(value) = update { Settings(it.enabled, it.thresholdDb, it.ratio, it.kneeDb, it.attackMs, value.coerceIn(5.0, 5000.0), it.makeupDb) }

    /** Усиление после сжатия, дБ. */
    var makeupDb: Double
        get() = requested.makeupDb
        set(value) = update { Settings(it.enabled, it.thresholdDb, it.ratio, it.kneeDb, it.attackMs, it.releaseMs, value.coerceIn(-12.0, 24.0)) }

    private inline fun update(change: (Settings) -> Settings) {
        requested = change(requested)
    }

    override fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        reductionDb = 0.0
        applied = null
        apply(requested, snap = true)
    }

    override fun reset() {
        reductionDb = 0.0
    }

    private fun apply(s: Settings, snap: Boolean) {
        attackK = exp(-1.0 / (s.attackMs * 0.001 * sampleRate))
        releaseK = exp(-1.0 / (s.releaseMs * 0.001 * sampleRate))
        slope = 1.0 / s.ratio - 1.0
        threshold = s.thresholdDb
        knee = s.kneeDb
        active = s.enabled
        val gain = if (s.enabled) Decibels.toGain(s.makeupDb) else 1.0
        if (snap) makeup.snap(gain) else makeup.setTarget(gain, maxOf(1, sampleRate / 20))
        applied = s
    }

    override fun process(buffer: FloatArray, frames: Int) {
        val wanted = requested
        if (wanted !== applied) apply(wanted, snap = false)
        // выключенный компрессор, который уже отпустил сигнал, ничего не делает
        if (!active && reductionDb > -0.001 && !makeup.isRamping && makeup.current == 1.0) {
            reductionDb = 0.0
            gainReductionDb = 0.0
            return
        }
        val channels = this.channels
        var env = reductionDb
        var i = 0
        for (frame in 0 until frames) {
            var peak = 0f
            for (ch in 0 until channels) {
                val a = abs(buffer[i + ch])
                if (a > peak) peak = a
            }
            var target = 0.0
            if (active && peak > 1e-6f) {
                val over = DB_PER_LN * ln(peak.toDouble()) - threshold
                target = when {
                    2.0 * over <= -knee -> 0.0
                    2.0 * over < knee -> slope * (over + knee / 2.0) * (over + knee / 2.0) / (2.0 * knee)
                    else -> slope * over
                }
            }
            // ослабление нарастает со скоростью атаки и отпускает со скоростью восстановления
            env = if (target < env) attackK * env + (1.0 - attackK) * target else releaseK * env + (1.0 - releaseK) * target
            val gain = (exp(env * LN_PER_DB) * makeup.next()).toFloat()
            for (ch in 0 until channels) {
                buffer[i] *= gain
                i++
            }
        }
        reductionDb = if (env > -1e-9) 0.0 else env
        gainReductionDb = reductionDb
    }

    private companion object {
        const val DB_PER_LN = 8.685889638065035 // 20 / ln(10)
        const val LN_PER_DB = 0.11512925464970229 // ln(10) / 20
    }
}

/**
 * Лимитер с заглядыванием вперёд: на выходе ни один отсчёт не превышает потолок [ceilingDb].
 *
 * Сигнал задерживается на несколько миллисекунд; за это время лимитер заранее и плавно убирает
 * громкость перед пиком, поэтому звук не хрипит и не «хлопает». При [truePeak] учитываются и пики
 * между отсчётами (оценка с четырёхкратной передискретизацией), которые возникают уже в ЦАП.
 *
 * Ставится последним в цепочке — после эквалайзера и усиления баса.
 */
class Limiter(
    private val lookaheadMs: Double = 5.0,
    private val truePeak: Boolean = true,
) : AudioEffect {
    /** Потолок, дБFS. */
    @Volatile
    var ceilingDb: Double = -1.0

    /** Время восстановления громкости после пика, мс. */
    @Volatile
    var releaseMs: Double = 80.0

    /** false — сигнал проходит без ограничения (задержка остаётся прежней, чтобы не было скачка по времени). */
    @Volatile
    var enabled: Boolean = true

    /** Наибольшее ослабление за последний обработанный блок, дБ (0 — лимитер не срабатывал). */
    @Volatile
    var gainReductionDb: Double = 0.0
        private set

    private var sampleRate = 0
    private var channels = 0
    private var lookahead = 0
    private var delayFrames = 0

    private var delay = FloatArray(0)
    private var delayPos = 0

    // скользящий минимум требуемого усиления за последние delayFrames кадров
    private var queueValue = DoubleArray(0)
    private var queueIndex = LongArray(0)
    private var queueHead = 0
    private var queueSize = 0
    private var counter = 0L

    private var envelope = 1.0
    private var box = DoubleArray(0)
    private var boxPos = 0
    private var boxSum = 0.0

    private var history = FloatArray(0)
    private var historyPos = 0

    override val latencyFrames: Int get() = delayFrames

    override fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        lookahead = maxOf(8, (lookaheadMs * sampleRate / 1000.0).toInt())
        delayFrames = lookahead + if (truePeak) TAPS else 0
        delay = FloatArray(delayFrames * channels)
        queueValue = DoubleArray(delayFrames + 1)
        queueIndex = LongArray(delayFrames + 1)
        box = DoubleArray(lookahead)
        history = FloatArray(channels * TAPS * 2)
        reset()
    }

    override fun reset() {
        delay.fill(0f)
        delayPos = 0
        queueHead = 0
        queueSize = 0
        counter = 0
        envelope = 1.0
        box.fill(1.0)
        boxPos = 0
        boxSum = box.size.toDouble()
        history.fill(0f)
        historyPos = 0
    }

    override fun process(buffer: FloatArray, frames: Int) {
        val channels = this.channels
        val ceiling = Decibels.toGain(ceilingDb.coerceIn(-24.0, 0.0))
        val ceilingF = ceiling.toFloat()
        val on = enabled
        val releaseK = 1.0 - exp(-1.0 / (releaseMs.coerceIn(1.0, 5000.0) * 0.001 * sampleRate))
        val capacity = queueValue.size
        val window = delayFrames
        val boxLength = box.size
        var minGain = 1.0
        var i = 0
        for (frame in 0 until frames) {
            // 1. пик текущего кадра (с учётом пиков между отсчётами) и нужное для него усиление
            var peak = 0f
            for (ch in 0 until channels) {
                val x = buffer[i + ch]
                val a = abs(x)
                if (a > peak) peak = a
                if (truePeak) {
                    val base = ch * TAPS * 2
                    history[base + historyPos] = x
                    history[base + historyPos + TAPS] = x
                }
            }
            if (truePeak) {
                historyPos++
                if (historyPos == TAPS) historyPos = 0
                for (ch in 0 until channels) {
                    val start = ch * TAPS * 2 + historyPos // самый старый из TAPS последних отсчётов
                    for (phase in 0 until PHASES) {
                        val taps = INTERPOLATOR[phase]
                        var acc = 0f
                        for (k in 0 until TAPS) acc += taps[k] * history[start + k]
                        val a = abs(acc)
                        if (a > peak) peak = a
                    }
                }
            }
            val need = if (on && peak > ceilingF) ceiling / peak else 1.0

            // 2. минимум нужного усиления за окно: очередь с убыванием кандидатов
            while (queueSize > 0) {
                val last = (queueHead + queueSize - 1) % capacity
                if (queueValue[last] >= need) queueSize-- else break
            }
            val slot = (queueHead + queueSize) % capacity
            queueValue[slot] = need
            queueIndex[slot] = counter
            queueSize++
            if (queueIndex[queueHead] <= counter - window) {
                queueHead = (queueHead + 1) % capacity
                queueSize--
            }
            val hold = queueValue[queueHead]

            // 3. быстрое падение до минимума, плавное восстановление
            val recovered = envelope + (1.0 - envelope) * releaseK
            envelope = if (hold < recovered) hold else recovered

            // 4. усиление — среднее за lookahead предыдущих значений: к моменту выхода пика оно уже опущено
            val gain = boxSum / boxLength
            boxSum += envelope - box[boxPos]
            box[boxPos] = envelope
            boxPos++
            if (boxPos == boxLength) {
                boxPos = 0
                // раз в круг сумма пересчитывается заново, чтобы ошибки округления не копились
                var sum = 0.0
                for (k in 0 until boxLength) sum += box[k]
                boxSum = sum
            }
            if (gain < minGain) minGain = gain

            // 5. на выход идёт задержанный кадр
            val g = gain.toFloat()
            val d = delayPos * channels
            for (ch in 0 until channels) {
                val x = buffer[i]
                var y = delay[d + ch] * g
                // страховка от ошибок округления: за потолок не выходим никогда
                if (on) {
                    if (y > ceilingF) y = ceilingF else if (y < -ceilingF) y = -ceilingF
                }
                buffer[i] = y
                delay[d + ch] = x
                i++
            }
            delayPos++
            if (delayPos == delayFrames) delayPos = 0
            counter++
        }
        gainReductionDb = if (minGain >= 0.999999) 0.0 else Decibels.fromGain(minGain)
    }

    companion object {
        internal const val PHASES = 4
        internal const val TAPS = 12

        /** Интерполирующий фильтр 4×: оконный sinc (окно Кайзера), по [TAPS] коэффициентов на фазу. */
        internal val INTERPOLATOR: Array<FloatArray> = buildInterpolator()

        private fun buildInterpolator(): Array<FloatArray> {
            val length = PHASES * TAPS
            val center = (length - 1) / 2.0
            val beta = 7.0
            val prototype = DoubleArray(length) { n ->
                val t = (n - center) / PHASES
                val sinc = if (abs(t) < 1e-12) 1.0 else sin(PI * t) / (PI * t)
                val r = (n - center) / (center + 0.5)
                sinc * bessel0(beta * sqrt(maxOf(0.0, 1.0 - r * r))) / bessel0(beta)
            }
            return Array(PHASES) { phase ->
                // коэффициенты в порядке «от самого старого отсчёта к самому новому»
                val taps = DoubleArray(TAPS) { k -> prototype[phase + PHASES * (TAPS - 1 - k)] }
                val sum = taps.sum()
                FloatArray(TAPS) { k -> (taps[k] / sum).toFloat() }
            }
        }

        /** Модифицированная функция Бесселя нулевого порядка (ряд). */
        private fun bessel0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (k < 60) {
                term *= (x / (2.0 * k)) * (x / (2.0 * k))
                sum += term
                if (term < 1e-12 * sum) break
                k++
            }
            return sum
        }
    }
}
