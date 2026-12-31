// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Измеритель громкости по ITU-R BS.1770-4 / EBU R128.
 *
 * Сигнал проходит K-взвешивание (два фильтра: подъём верхов и срез самых низких частот),
 * затем считается средняя мощность. Выдаёт:
 * - [momentaryLufs] — за последние 0,4 с;
 * - [shortTermLufs] — за последние 3 с;
 * - [integratedLufs] — за всё время с двойным отсевом (тише −70 LUFS и тише «средняя −10 LU» не учитывается);
 * - [loudnessRangeLu] — разброс громкости (EBU Tech 3342).
 *
 * [analyze] вызывается из звукового потока и сигнал не меняет; показания читаются из любого потока.
 */
class LoudnessMeter {
    @Volatile
    var momentaryLufs: Double = SILENCE
        private set

    @Volatile
    var shortTermLufs: Double = SILENCE
        private set

    @Volatile
    var integratedLufs: Double = SILENCE
        private set

    @Volatile
    var loudnessRangeLu: Double = 0.0
        private set

    /** Наибольший по модулю отсчёт с начала измерения, дБFS. */
    @Volatile
    var samplePeakDb: Double = SILENCE
        private set

    /** Сколько отрезков по 0,1 с уже измерено. По изменению этого числа видно, что показания обновились. */
    @Volatile
    var blocksMeasured: Long = 0
        private set

    /** Мощность последнего отрезка 0,4 с (в единицах BS.1770, до перевода в LUFS). */
    internal var lastMomentaryEnergy: Double = 0.0
        private set

    private var sampleRate = 0
    private var channels = 0
    private var weights = DoubleArray(0)
    private val shelf = DoubleArray(BiquadDesign.COEFFICIENTS)
    private val highPass = DoubleArray(BiquadDesign.COEFFICIENTS)
    private var state = DoubleArray(0)

    private var blockFrames = 0
    private var blockFill = 0
    private var blockSum = 0.0
    private val recent = DoubleArray(SHORT_BLOCKS)
    private var recentPos = 0
    private var recentCount = 0
    private var peak = 0f
    private var rangeCountdown = 0

    // гистограммы для отсева: шаг 0,01 LU от −70 до +10 LUFS
    private val gateCount = IntArray(BINS)
    private val gateEnergy = DoubleArray(BINS)
    private val rangeCount = IntArray(BINS)

    /**
     * @param channelWeights веса каналов; по умолчанию: моно и стерео — 1, для 5.1 (L R C LFE Ls Rs) —
     * 1, 1, 1, 0, 1.41, 1.41, как в BS.1770
     */
    fun configure(sampleRate: Int, channels: Int, channelWeights: DoubleArray? = null) {
        this.sampleRate = sampleRate
        this.channels = channels
        weights = DoubleArray(channels) { ch ->
            when {
                channelWeights != null && ch < channelWeights.size -> channelWeights[ch]
                channels == 6 -> when (ch) {
                    3 -> 0.0
                    4, 5 -> 1.41
                    else -> 1.0
                }
                channels == 5 -> if (ch >= 3) 1.41 else 1.0
                else -> 1.0
            }
        }
        kWeighting(sampleRate.toDouble(), shelf, highPass)
        state = DoubleArray(channels * 4)
        blockFrames = maxOf(1, (sampleRate + 5) / 10)
        reset()
    }

    /** Начинает измерение заново. */
    fun reset() {
        state.fill(0.0)
        blockFill = 0
        blockSum = 0.0
        recent.fill(0.0)
        recentPos = 0
        recentCount = 0
        peak = 0f
        rangeCountdown = 0
        gateCount.fill(0)
        gateEnergy.fill(0.0)
        rangeCount.fill(0)
        lastMomentaryEnergy = 0.0
        momentaryLufs = SILENCE
        shortTermLufs = SILENCE
        integratedLufs = SILENCE
        loudnessRangeLu = 0.0
        samplePeakDb = SILENCE
        blocksMeasured = 0
    }

    /** Сбрасывает только накопленную (integrated) громкость и разброс, например при смене трека. */
    fun resetIntegrated() {
        gateCount.fill(0)
        gateEnergy.fill(0.0)
        rangeCount.fill(0)
        integratedLufs = SILENCE
        loudnessRangeLu = 0.0
    }

    fun analyze(buffer: FloatArray, frames: Int) {
        val channels = this.channels
        val s0 = shelf[0]
        val s1 = shelf[1]
        val s2 = shelf[2]
        val s3 = shelf[3]
        val s4 = shelf[4]
        val h0 = highPass[0]
        val h1 = highPass[1]
        val h2 = highPass[2]
        val h3 = highPass[3]
        val h4 = highPass[4]
        var done = 0
        while (done < frames) {
            val n = minOf(frames - done, blockFrames - blockFill)
            var sum = 0.0
            for (ch in 0 until channels) {
                val weight = weights[ch]
                val so = ch * 4
                var a1 = state[so]
                var a2 = state[so + 1]
                var b1 = state[so + 2]
                var b2 = state[so + 3]
                var channelSum = 0.0
                var i = done * channels + ch
                for (frame in 0 until n) {
                    val raw = buffer[i]
                    val magnitude = abs(raw)
                    if (magnitude > peak) peak = magnitude
                    val x = raw.toDouble()
                    val y = s0 * x + a1
                    a1 = s1 * x - s3 * y + a2
                    a2 = s2 * x - s4 * y
                    val z = h0 * y + b1
                    b1 = h1 * y - h3 * z + b2
                    b2 = h2 * y - h4 * z
                    channelSum += z * z
                    i += channels
                }
                state[so] = if (abs(a1) < TINY) 0.0 else a1
                state[so + 1] = if (abs(a2) < TINY) 0.0 else a2
                state[so + 2] = if (abs(b1) < TINY) 0.0 else b1
                state[so + 3] = if (abs(b2) < TINY) 0.0 else b2
                sum += weight * channelSum
            }
            blockSum += sum
            blockFill += n
            done += n
            if (blockFill == blockFrames) {
                finishBlock(blockSum / blockFrames)
                blockFill = 0
                blockSum = 0.0
            }
        }
    }

    private fun finishBlock(energy: Double) {
        recent[recentPos] = energy
        recentPos = (recentPos + 1) % SHORT_BLOCKS
        if (recentCount < SHORT_BLOCKS) recentCount++

        if (recentCount >= MOMENTARY_BLOCKS) {
            val momentary = meanOfLast(MOMENTARY_BLOCKS)
            lastMomentaryEnergy = momentary
            val lufs = toLufs(momentary)
            momentaryLufs = lufs
            // отрезок 0,4 с с перекрытием 75 % участвует в накопленной громкости, если он не тише −70 LUFS
            val bin = binOf(lufs)
            if (bin >= 0) {
                gateCount[bin]++
                gateEnergy[bin] += momentary
                integratedLufs = integrated()
            }
        }
        if (recentCount >= SHORT_BLOCKS) {
            val lufs = toLufs(meanOfLast(SHORT_BLOCKS))
            shortTermLufs = lufs
            val bin = binOf(lufs)
            if (bin >= 0) rangeCount[bin]++
            if (--rangeCountdown <= 0) {
                rangeCountdown = 10
                loudnessRangeLu = loudnessRange()
            }
        }
        samplePeakDb = if (peak > 0f) 20.0 * log10(peak.toDouble()) else SILENCE
        blocksMeasured++
    }

    private fun meanOfLast(count: Int): Double {
        var sum = 0.0
        var index = recentPos
        for (k in 0 until count) {
            index = if (index == 0) SHORT_BLOCKS - 1 else index - 1
            sum += recent[index]
        }
        return sum / count
    }

    private fun integrated(): Double {
        var count = 0L
        var energy = 0.0
        for (b in 0 until BINS) {
            count += gateCount[b]
            energy += gateEnergy[b]
        }
        if (count == 0L) return SILENCE
        val relativeGate = toLufs(energy / count) - 10.0
        val first = maxOf(0, binCeil(relativeGate))
        count = 0
        energy = 0.0
        for (b in first until BINS) {
            count += gateCount[b]
            energy += gateEnergy[b]
        }
        return if (count == 0L) SILENCE else toLufs(energy / count)
    }

    private fun loudnessRange(): Double {
        var count = 0L
        var energy = 0.0
        for (b in 0 until BINS) {
            val c = rangeCount[b]
            if (c > 0) {
                count += c
                energy += c * fromLufs(BIN_FLOOR + (b + 0.5) * BIN_STEP)
            }
        }
        if (count == 0L) return 0.0
        val first = maxOf(0, binCeil(toLufs(energy / count) - 20.0))
        var kept = 0L
        for (b in first until BINS) kept += rangeCount[b]
        if (kept < 2) return 0.0
        val lowRank = ((kept - 1) * 0.10 + 0.5).toLong()
        val highRank = ((kept - 1) * 0.95 + 0.5).toLong()
        var seen = 0L
        var low = Double.NaN
        var high = Double.NaN
        for (b in first until BINS) {
            val c = rangeCount[b]
            if (c == 0) continue
            seen += c
            val value = BIN_FLOOR + (b + 0.5) * BIN_STEP
            if (low.isNaN() && seen > lowRank) low = value
            if (seen > highRank) {
                high = value
                break
            }
        }
        return if (low.isNaN() || high.isNaN()) 0.0 else maxOf(0.0, high - low)
    }

    private fun binOf(lufs: Double): Int {
        if (lufs < BIN_FLOOR) return -1
        val bin = ((lufs - BIN_FLOOR) / BIN_STEP).toInt()
        return if (bin >= BINS) BINS - 1 else bin
    }

    private fun binCeil(lufs: Double): Int {
        val position = (lufs - BIN_FLOOR) / BIN_STEP
        val bin = position.toInt()
        return if (bin < position) bin + 1 else bin
    }

    companion object {
        /** Значение «тишина», когда измерять ещё нечего. */
        const val SILENCE = -200.0

        private const val MOMENTARY_BLOCKS = 4
        private const val SHORT_BLOCKS = 30
        private const val BIN_FLOOR = -70.0
        private const val BIN_STEP = 0.01
        private const val BINS = 8000
        private const val TINY = 1e-30

        fun toLufs(energy: Double): Double = if (energy <= 1e-20) SILENCE else -0.691 + 10.0 * log10(energy)

        fun fromLufs(lufs: Double): Double = 10.0.pow((lufs + 0.691) / 10.0)

        /**
         * Коэффициенты K-взвешивания для произвольной частоты дискретизации.
         * Параметры аналоговых прототипов подобраны так, что при 48 кГц получаются
         * в точности коэффициенты из таблиц BS.1770.
         */
        fun kWeighting(sampleRate: Double, shelf: DoubleArray, highPass: DoubleArray) {
            // ступень 1: подъём верхних частот (акустика головы)
            var k = tan(PI * 1681.974450955533 / sampleRate)
            var q = 0.7071752369554196
            val vh = 10.0.pow(3.999843853973347 / 20.0)
            val vb = vh.pow(0.4996667741545416)
            var a0 = 1.0 + k / q + k * k
            shelf[0] = (vh + vb * k / q + k * k) / a0
            shelf[1] = 2.0 * (k * k - vh) / a0
            shelf[2] = (vh - vb * k / q + k * k) / a0
            shelf[3] = 2.0 * (k * k - 1.0) / a0
            shelf[4] = (1.0 - k / q + k * k) / a0
            // ступень 2: срез самых низких частот
            k = tan(PI * 38.13547087602444 / sampleRate)
            q = 0.5003270373238773
            a0 = 1.0 + k / q + k * k
            highPass[0] = 1.0
            highPass[1] = -2.0
            highPass[2] = 1.0
            highPass[3] = 2.0 * (k * k - 1.0) / a0
            highPass[4] = (1.0 - k / q + k * k) / a0
        }
    }
}

/**
 * Выравнивание громкости: каналы, передачи и треки звучат примерно одинаково громко.
 *
 * Эффект слушает входной сигнал, оценивает его громкость по BS.1770 и плавно подстраивает усиление
 * так, чтобы громкость на выходе была близка к [targetLufs] (−16 LUFS для телефона, −23 для ТВ).
 * Тихие места и паузы в оценку не входят, поэтому усиление не «качает» на паузах в речи.
 *
 * После него в цепочке должен стоять [Limiter]: при подъёме тихого материала возможны пики.
 */
class LoudnessNormalizer : AudioEffect {
    @Volatile
    var enabled: Boolean = false

    /** Желаемая громкость, LUFS. */
    @Volatile
    var targetLufs: Double = TARGET_PHONE

    /** Наибольший подъём, дБ: тихую запись не поднимаем выше этого, чтобы не вытаскивать шум. */
    @Volatile
    var maxBoostDb: Double = 12.0

    /** Наибольшее ослабление, дБ. */
    @Volatile
    var maxCutDb: Double = 24.0

    /** Текущее усиление, дБ. Для отображения в интерфейсе. */
    @Volatile
    var currentGainDb: Double = 0.0
        private set

    /** Оценка громкости входного материала, LUFS ([LoudnessMeter.SILENCE], пока данных нет). */
    @Volatile
    var estimatedLufs: Double = LoudnessMeter.SILENCE
        private set

    private class Command(val replayGainDb: Double?)

    @Volatile
    private var command: Command? = null
    private var handled: Command? = null

    private val meter = LoudnessMeter()
    private val gain = SmoothedGain(1.0)
    private var channels = 0
    private var sampleRate = 0
    private var blockFrames = 0
    private var seenBlocks = 0L
    private var estimate = 0.0
    private var observed = 0
    private var gainDb = 0.0

    /**
     * Сообщает о смене трека или канала: оценка громкости начинается заново, усиление при этом не прыгает.
     *
     * @param replayGainDb усиление из тега ReplayGain (REPLAYGAIN_TRACK_GAIN), если оно есть:
     * тогда громкость трека известна сразу и подстройка на слух почти не нужна
     */
    fun notifyTrackChange(replayGainDb: Double? = null) {
        command = Command(replayGainDb)
    }

    override fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        meter.configure(sampleRate, channels)
        blockFrames = maxOf(1, (sampleRate + 5) / 10)
        slice = FloatArray(blockFrames * channels)
        reset()
    }

    override fun reset() {
        meter.reset()
        seenBlocks = 0
        estimate = 0.0
        observed = 0
        gainDb = 0.0
        gain.snap(1.0)
        currentGainDb = 0.0
        estimatedLufs = LoudnessMeter.SILENCE
    }

    override fun process(buffer: FloatArray, frames: Int) {
        val cmd = command
        if (cmd !== handled) {
            handled = cmd
            observed = 0
            val rg = cmd?.replayGainDb
            if (rg != null) {
                // ReplayGain считает опорной громкость −18 LUFS: громкость трека = −18 − усиление
                estimate = LoudnessMeter.fromLufs(REPLAY_GAIN_REFERENCE - rg)
                observed = REPLAY_GAIN_WEIGHT
                estimatedLufs = REPLAY_GAIN_REFERENCE - rg
                // громкость трека известна заранее: нужное усиление включается сразу (коротким плавным переходом)
                if (enabled) {
                    gainDb = (targetLufs - estimatedLufs).coerceIn(-maxCutDb, maxBoostDb)
                    gain.setTarget(Decibels.toGain(gainDb), blockFrames / 2)
                    currentGainDb = gainDb
                }
            }
        }
        val on = enabled
        if (!on && !gain.isRamping && gain.current == 1.0) {
            // выключено и усиление уже вернулось к единице: измерять и умножать незачем
            gainDb = 0.0
            return
        }
        var done = 0
        while (done < frames) {
            // обрабатываем кусками не длиннее 0,1 с, чтобы новое усиление включалось вовремя
            val n = minOf(frames - done, blockFrames)
            if (done == 0 && n == frames) {
                meter.analyze(buffer, frames)
            } else {
                analyzeSlice(buffer, done, n)
            }
            if (meter.blocksMeasured != seenBlocks) {
                seenBlocks = meter.blocksMeasured
                retarget(on)
            }
            var i = done * channels
            if (gain.isRamping || gain.current != 1.0) {
                for (frame in 0 until n) {
                    val g = gain.next().toFloat()
                    for (ch in 0 until channels) {
                        buffer[i] *= g
                        i++
                    }
                }
            }
            done += n
        }
    }

    private var slice = FloatArray(0)

    private fun analyzeSlice(buffer: FloatArray, firstFrame: Int, frames: Int) {
        // срез копируется во внутренний буфер, выделенный в configure
        buffer.copyInto(slice, 0, firstFrame * channels, (firstFrame + frames) * channels)
        meter.analyze(slice, frames)
    }

    private fun retarget(on: Boolean) {
        val energy = meter.lastMomentaryEnergy
        val momentary = LoudnessMeter.toLufs(energy)
        val known = if (observed > 0) LoudnessMeter.toLufs(estimate) else LoudnessMeter.SILENCE
        // в оценку идут только звучащие отрезки: не тише −70 LUFS и не тише «оценка − 20 LU»
        if (momentary > ABSOLUTE_GATE && (observed == 0 || momentary > known - RELATIVE_GATE)) {
            observed++
            val alpha = maxOf(1.0 / observed, BLOCK_SECONDS / ESTIMATE_SECONDS)
            estimate += alpha * (energy - estimate)
            estimatedLufs = LoudnessMeter.toLufs(estimate)
        }
        val wanted = if (on && observed > 0) {
            (targetLufs - LoudnessMeter.toLufs(estimate)).coerceIn(-maxCutDb, maxBoostDb)
        } else {
            0.0
        }
        // в начале трека усиление подходит к нужному быстро, дальше — медленно
        val seconds = if (observed < FAST_BLOCKS) FAST_SECONDS else SLOW_SECONDS
        gainDb += (wanted - gainDb) * (1.0 - exp(-BLOCK_SECONDS / seconds))
        if (abs(gainDb) < 0.005 && wanted == 0.0) gainDb = 0.0
        gain.setTarget(Decibels.toGain(gainDb), blockFrames)
        currentGainDb = gainDb
    }

    companion object {
        /** Цель для телефона и наушников. */
        const val TARGET_PHONE = -16.0

        /** Цель для телевизора (EBU R128). */
        const val TARGET_TV = -23.0

        private const val REPLAY_GAIN_REFERENCE = -18.0
        private const val REPLAY_GAIN_WEIGHT = 300
        private const val ABSOLUTE_GATE = -70.0
        private const val RELATIVE_GATE = 20.0
        private const val BLOCK_SECONDS = 0.1
        private const val ESTIMATE_SECONDS = 10.0
        private const val FAST_BLOCKS = 30
        private const val FAST_SECONDS = 0.5
        private const val SLOW_SECONDS = 2.0
    }
}
