// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.audio

import com.yai.player.core.audio.BassBoost
import com.yai.player.core.audio.Compressor
import com.yai.player.core.audio.Equalizer
import com.yai.player.core.audio.LoudnessNormalizer
import com.yai.player.core.audio.SoundEngine

/**
 * Уровень воздействия «Улучшителя звука».
 */
enum class EnhancerLevel {
    OFF,
    LIGHT,
    MEDIUM,
    STRONG,
}

/**
 * Тип воспроизводимого контента для оптимизации настроек звучания.
 */
enum class EnhancerContentType {
    /** Речь, телевизионные каналы, новости, ток-шоу, подкасты. */
    SPEECH,
    /** Музыка, интернет-радиостанции, музыкальные клипы и концерты. */
    MUSIC,
}

/**
 * Конфигурация выравнивания громкости (LoudnessNormalizer).
 */
data class NormalizerPreset(
    val enabled: Boolean,
    val targetLufs: Double = LoudnessNormalizer.TARGET_PHONE,
    val maxBoostDb: Double = 12.0,
    val maxCutDb: Double = 24.0,
)

/**
 * Конфигурация мягкого динамического компрессора (Compressor).
 */
data class CompressorPreset(
    val enabled: Boolean,
    val thresholdDb: Double = -18.0,
    val ratio: Double = 2.0,
    val kneeDb: Double = 6.0,
    val attackMs: Double = 20.0,
    val releaseMs: Double = 150.0,
    val makeupDb: Double = 2.0,
)

/**
 * Конфигурация 10-полосного графического эквалайзера (Equalizer).
 */
data class EqualizerPreset(
    val enabled: Boolean,
    val preampDb: Double = 0.0,
    val gainsDb: DoubleArray = DoubleArray(Equalizer.GRAPHIC_BANDS),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EqualizerPreset) return false
        return enabled == other.enabled &&
            preampDb == other.preampDb &&
            gainsDb.contentEquals(other.gainsDb)
    }

    override fun hashCode(): Int {
        var result = enabled.hashCode()
        result = 31 * result + preampDb.hashCode()
        result = 31 * result + gainsDb.contentHashCode()
        return result
    }
}

/**
 * Конфигурация усиления баса (BassBoost).
 */
data class BassBoostPreset(
    val enabled: Boolean,
    val amount: Double = 0.0,
    val frequencyHz: Double = 90.0,
)

/**
 * Полный готовый набор параметров «Улучшителя звука».
 */
data class EnhancerConfig(
    val level: EnhancerLevel,
    val content: EnhancerContentType,
    val normalizer: NormalizerPreset,
    val compressor: CompressorPreset,
    val equalizer: EqualizerPreset,
    val bassBoost: BassBoostPreset,
) {
    /**
     * Применяет готовую конфигурацию к компонентам аудио-ядра.
     */
    fun applyTo(
        normalizer: LoudnessNormalizer,
        compressor: Compressor,
        equalizer: Equalizer,
        bassBoost: BassBoost,
    ) {
        normalizer.enabled = this.normalizer.enabled
        if (this.normalizer.enabled) {
            normalizer.targetLufs = this.normalizer.targetLufs
            normalizer.maxBoostDb = this.normalizer.maxBoostDb
            normalizer.maxCutDb = this.normalizer.maxCutDb
        }

        compressor.enabled = this.compressor.enabled
        if (this.compressor.enabled) {
            compressor.thresholdDb = this.compressor.thresholdDb
            compressor.ratio = this.compressor.ratio
            compressor.kneeDb = this.compressor.kneeDb
            compressor.attackMs = this.compressor.attackMs
            compressor.releaseMs = this.compressor.releaseMs
            compressor.makeupDb = this.compressor.makeupDb
        }

        equalizer.enabled = this.equalizer.enabled
        if (this.equalizer.enabled) {
            equalizer.setGraphicGains(this.equalizer.gainsDb, this.equalizer.preampDb)
        }

        if (this.bassBoost.enabled && this.bassBoost.amount > 0.0) {
            bassBoost.frequencyHz = this.bassBoost.frequencyHz
            bassBoost.amount = this.bassBoost.amount
        } else {
            bassBoost.amount = 0.0
        }
    }

    /**
     * Применяет готовую конфигурацию к главной звуковой цепочке SoundEngine.
     */
    fun applyTo(engine: SoundEngine) {
        applyTo(
            normalizer = engine.normalizer,
            compressor = engine.compressor,
            equalizer = engine.equalizer,
            bassBoost = engine.bassBoost,
        )
    }
}

/**
 * Пресеты и алгоритм настройки «Улучшителя звука» (EnhancerPresets).
 *
 * Объединяет:
 * - Выравнивание громкости по EBU R128 (LoudnessNormalizer)
 * - Мягкий компрессор для уплотнения динамического диапазона (Compressor)
 * - Чёткость речи с акцентом в полосах 2–4 кГц (Equalizer)
 * - Контролируемый глубокий бас (BassBoost)
 */
object EnhancerPresets {

    /**
     * Возвращает готовую конфигурацию для заданного уровня и типа контента.
     *
     * @param level уровень воздействия (OFF, LIGHT, MEDIUM, STRONG).
     * @param content тип контента (SPEECH — речь/ТВ, MUSIC — музыка/радио).
     */
    fun apply(level: EnhancerLevel, content: EnhancerContentType): EnhancerConfig {
        if (level == EnhancerLevel.OFF) {
            return EnhancerConfig(
                level = level,
                content = content,
                normalizer = NormalizerPreset(enabled = false),
                compressor = CompressorPreset(enabled = false),
                equalizer = EqualizerPreset(
                    enabled = false,
                    preampDb = 0.0,
                    gainsDb = DoubleArray(Equalizer.GRAPHIC_BANDS),
                ),
                bassBoost = BassBoostPreset(enabled = false, amount = 0.0),
            )
        }

        return when (content) {
            EnhancerContentType.SPEECH -> configureSpeech(level)
            EnhancerContentType.MUSIC -> configureMusic(level)
        }
    }

    private fun configureSpeech(level: EnhancerLevel): EnhancerConfig = when (level) {
        EnhancerLevel.OFF -> apply(EnhancerLevel.OFF, EnhancerContentType.SPEECH)

        EnhancerLevel.LIGHT -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.SPEECH,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -18.0,
                maxBoostDb = 6.0,
                maxCutDb = 12.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -18.0,
                ratio = 2.0,
                kneeDb = 6.0,
                attackMs = 25.0,
                releaseMs = 150.0,
                makeupDb = 1.5,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -1.5,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf(-2.0, -1.5,  0.0,  0.5,  1.0,  1.5,  3.0,  2.5,  1.0,  0.0),
            ),
            bassBoost = BassBoostPreset(enabled = false, amount = 0.0, frequencyHz = 90.0),
        )

        EnhancerLevel.MEDIUM -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.SPEECH,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -16.0,
                maxBoostDb = 9.0,
                maxCutDb = 18.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -22.0,
                ratio = 2.8,
                kneeDb = 8.0,
                attackMs = 20.0,
                releaseMs = 200.0,
                makeupDb = 3.0,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -2.5,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf(-4.0, -3.0, -1.0,  1.0,  2.0,  2.5,  4.5,  4.0,  2.0,  0.5),
            ),
            bassBoost = BassBoostPreset(enabled = false, amount = 0.0, frequencyHz = 90.0),
        )

        EnhancerLevel.STRONG -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.SPEECH,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -15.0,
                maxBoostDb = 12.0,
                maxCutDb = 24.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -26.0,
                ratio = 3.5,
                kneeDb = 10.0,
                attackMs = 15.0,
                releaseMs = 250.0,
                makeupDb = 4.5,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -3.5,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf(-6.0, -4.5, -2.0,  1.5,  2.5,  3.5,  6.0,  5.5,  3.0,  1.0),
            ),
            bassBoost = BassBoostPreset(enabled = false, amount = 0.0, frequencyHz = 90.0),
        )
    }

    private fun configureMusic(level: EnhancerLevel): EnhancerConfig = when (level) {
        EnhancerLevel.OFF -> apply(EnhancerLevel.OFF, EnhancerContentType.MUSIC)

        EnhancerLevel.LIGHT -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.MUSIC,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -16.0,
                maxBoostDb = 6.0,
                maxCutDb = 12.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -16.0,
                ratio = 1.8,
                kneeDb = 6.0,
                attackMs = 30.0,
                releaseMs = 120.0,
                makeupDb = 1.0,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -1.5,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf( 2.0,  2.0,  1.5,  0.5,  0.0,  0.0,  1.0,  1.5,  2.0,  2.0),
            ),
            bassBoost = BassBoostPreset(enabled = true, amount = 0.25, frequencyHz = 80.0),
        )

        EnhancerLevel.MEDIUM -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.MUSIC,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -15.0,
                maxBoostDb = 9.0,
                maxCutDb = 18.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -20.0,
                ratio = 2.4,
                kneeDb = 8.0,
                attackMs = 20.0,
                releaseMs = 160.0,
                makeupDb = 2.5,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -2.5,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf( 4.0,  3.5,  2.5,  1.0,  0.0,  0.5,  2.0,  3.0,  3.5,  4.0),
            ),
            bassBoost = BassBoostPreset(enabled = true, amount = 0.50, frequencyHz = 80.0),
        )

        EnhancerLevel.STRONG -> EnhancerConfig(
            level = level,
            content = EnhancerContentType.MUSIC,
            normalizer = NormalizerPreset(
                enabled = true,
                targetLufs = -14.0,
                maxBoostDb = 12.0,
                maxCutDb = 24.0,
            ),
            compressor = CompressorPreset(
                enabled = true,
                thresholdDb = -24.0,
                ratio = 3.2,
                kneeDb = 10.0,
                attackMs = 15.0,
                releaseMs = 200.0,
                makeupDb = 4.0,
            ),
            equalizer = EqualizerPreset(
                enabled = true,
                preampDb = -4.0,
                //                                       31    62   125   250   500    1k    2k    4k    8k   16k
                gainsDb = doubleArrayOf( 6.0,  5.5,  4.0,  1.5,  0.0,  1.0,  3.0,  4.5,  5.0,  6.0),
            ),
            bassBoost = BassBoostPreset(enabled = true, amount = 0.75, frequencyHz = 75.0),
        )
    }
}
