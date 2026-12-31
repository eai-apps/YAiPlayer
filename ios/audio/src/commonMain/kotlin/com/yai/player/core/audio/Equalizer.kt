// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.concurrent.Volatile

/** Одна полоса эквалайзера. */
class EqBand(
    val type: FilterType,
    val frequencyHz: Double,
    val gainDb: Double,
    val q: Double,
) {
    override fun equals(other: Any?): Boolean =
        other is EqBand && type == other.type && frequencyHz == other.frequencyHz && gainDb == other.gainDb && q == other.q

    override fun hashCode(): Int = ((type.hashCode() * 31 + frequencyHz.hashCode()) * 31 + gainDb.hashCode()) * 31 + q.hashCode()

    override fun toString(): String = "EqBand($type, $frequencyHz Hz, $gainDb dB, Q=$q)"
}

/**
 * Эквалайзер: 10 полос (31 Гц … 16 кГц, ±12 дБ) либо параметрический режим
 * (до [MAX_BANDS] полос с произвольными типом, частотой, усилением и добротностью).
 *
 * Ручки можно менять из любого потока. Новые настройки включаются перекрёстным переходом
 * длиной [transitionMs] миллисекунд — щелчков нет даже при резкой смене пресета.
 */
class Equalizer(private val transitionMs: Double = 25.0) : AudioEffect {
    private class Settings(val enabled: Boolean, val preampDb: Double, val bands: Array<EqBand>)

    @Volatile
    private var requested = Settings(true, 0.0, graphicBands(DoubleArray(GRAPHIC_BANDS)))
    private var applied: Settings? = null

    private val bank = FilterBank(MAX_BANDS)
    private val preamp = SmoothedGain(1.0)
    private var sampleRate = 0
    private var channels = 0
    private var transitionFrames = 0

    // ---------- ручки (любой поток) ----------

    var enabled: Boolean
        get() = requested.enabled
        set(value) {
            val s = requested
            requested = Settings(value, s.preampDb, s.bands)
        }

    /** Общее усиление перед фильтрами, дБ. Отрицательное значение оставляет запас под подъём полос. */
    var preampDb: Double
        get() = requested.preampDb
        set(value) {
            val s = requested
            requested = Settings(s.enabled, value.coerceIn(-24.0, 24.0), s.bands)
        }

    /** Текущие полосы (копия). */
    val bands: List<EqBand> get() = requested.bands.toList()

    /** Десятиполосный режим: усиления в дБ для частот [GRAPHIC_FREQUENCIES], каждое в пределах ±12. */
    fun setGraphicGains(gainsDb: DoubleArray, preampDb: Double = requested.preampDb) {
        require(gainsDb.size == GRAPHIC_BANDS) { "Need $GRAPHIC_BANDS gains" }
        requested = Settings(requested.enabled, preampDb.coerceIn(-24.0, 24.0), graphicBands(gainsDb))
    }

    /** Меняет усиление одной полосы, остальные остаются как были. */
    fun setBandGain(index: Int, gainDb: Double) {
        val s = requested
        require(index in s.bands.indices) { "No band $index" }
        val old = s.bands[index]
        val copy = s.bands.copyOf()
        copy[index] = EqBand(old.type, old.frequencyHz, gainDb.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB), old.q)
        requested = Settings(s.enabled, s.preampDb, copy)
    }

    /** Параметрический режим: произвольные полосы (лишние сверх [MAX_BANDS] отбрасываются). */
    fun setParametric(bands: List<EqBand>, preampDb: Double = requested.preampDb) {
        val limited = Array(minOf(bands.size, MAX_BANDS)) { i ->
            val b = bands[i]
            EqBand(b.type, b.frequencyHz, b.gainDb.coerceIn(-MAX_PARAMETRIC_GAIN_DB, MAX_PARAMETRIC_GAIN_DB), b.q)
        }
        requested = Settings(requested.enabled, preampDb.coerceIn(-24.0, 24.0), limited)
    }

    fun applyPreset(preset: EqPreset) {
        if (preset.bands.isNotEmpty()) setParametric(preset.bands, preset.preampDb) else setGraphicGains(preset.gainsDb, preset.preampDb)
    }

    /** Усиление эквалайзера на заданной частоте, дБ (для рисования кривой в интерфейсе). */
    fun responseDb(frequencyHz: Double, sampleRate: Int = if (this.sampleRate > 0) this.sampleRate else 48000): Double {
        val s = requested
        if (!s.enabled) return 0.0
        val c = DoubleArray(BiquadDesign.COEFFICIENTS)
        var total = s.preampDb
        for (band in s.bands) {
            if (isIdentity(band, sampleRate.toDouble())) continue
            BiquadDesign.design(band.type, sampleRate.toDouble(), band.frequencyHz, band.gainDb, band.q, c, 0)
            total += BiquadDesign.magnitudeDb(c, 0, frequencyHz, sampleRate.toDouble())
        }
        return total
    }

    // ---------- звуковой поток ----------

    override fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        transitionFrames = maxOf(1, (transitionMs * sampleRate / 1000.0).toInt())
        bank.configure(channels)
        applied = null
        // первое включение — без перехода: до начала воспроизведения щёлкнуть нечему
        apply(requested, 0)
        preamp.snap(preamp.current)
    }

    override fun reset() {
        bank.reset()
    }

    override fun process(buffer: FloatArray, frames: Int) {
        val wanted = requested
        if (wanted !== applied && !bank.isFading) apply(wanted, transitionFrames)
        bank.process(buffer, frames)
        if (preamp.isRamping || preamp.current != 1.0) {
            val total = frames * channels
            var i = 0
            if (preamp.isRamping) {
                while (i < total) {
                    val g = preamp.next().toFloat()
                    for (ch in 0 until channels) {
                        buffer[i] *= g
                        i++
                    }
                }
            } else {
                val g = preamp.current.toFloat()
                while (i < total) {
                    buffer[i] *= g
                    i++
                }
            }
        }
    }

    private fun apply(settings: Settings, fadeFrames: Int) {
        val out = bank.stagingCoefficients()
        var count = 0
        if (settings.enabled) {
            val rate = sampleRate.toDouble()
            val bands = settings.bands
            for (i in bands.indices) {
                val band = bands[i]
                if (isIdentity(band, rate)) continue
                BiquadDesign.design(band.type, rate, band.frequencyHz, band.gainDb, band.q, out, count * BiquadDesign.COEFFICIENTS)
                count++
            }
        }
        bank.commit(count, fadeFrames)
        val gain = if (settings.enabled) Decibels.toGain(settings.preampDb) else 1.0
        if (fadeFrames <= 0) preamp.snap(gain) else preamp.setTarget(gain, fadeFrames)
        applied = settings
    }

    companion object {
        const val GRAPHIC_BANDS = 10
        const val MAX_BANDS = 16
        const val MAX_GAIN_DB = 12.0
        const val MAX_PARAMETRIC_GAIN_DB = 18.0

        /** Добротность полосы шириной в одну октаву. */
        const val OCTAVE_Q = 1.4142135623730951

        /** Центральные частоты десяти полос, Гц. */
        val GRAPHIC_FREQUENCIES: DoubleArray
            get() = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

        internal fun graphicBands(gainsDb: DoubleArray): Array<EqBand> {
            val frequencies = GRAPHIC_FREQUENCIES
            return Array(GRAPHIC_BANDS) { i ->
                EqBand(FilterType.PEAKING, frequencies[i], gainsDb[i].coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB), OCTAVE_Q)
            }
        }

        /** Полоса, которая ничего не меняет (нулевое усиление или частота выше рабочего диапазона), пропускается. */
        internal fun isIdentity(band: EqBand, sampleRate: Double): Boolean = when (band.type) {
            FilterType.PEAKING, FilterType.LOW_SHELF, FilterType.HIGH_SHELF ->
                band.gainDb == 0.0 || band.frequencyHz >= BiquadDesign.maxFrequency(sampleRate)
            FilterType.LOW_PASS -> band.frequencyHz >= BiquadDesign.maxFrequency(sampleRate)
            FilterType.HIGH_PASS -> band.frequencyHz <= 1.0
        }
    }
}
