// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

/**
 * Готовая звуковая цепочка плеера. Порядок обработки:
 *
 * выравнивание громкости → общее усиление → эквалайзер → бас → объём → баланс → компрессор → лимитер
 *
 * Все ручки доступны через поля ([equalizer], [bassBoost] и т.д.) и меняются из любого потока.
 * Лимитер стоит последним и гарантирует, что подъём эквалайзера или баса не вызовет перегрузки.
 */
class SoundEngine(lookaheadMs: Double = 5.0, truePeakLimiter: Boolean = true) : AudioEffect {
    val normalizer = LoudnessNormalizer()
    val preamp = Gain()
    val equalizer = Equalizer()
    val bassBoost = BassBoost()
    val widener = StereoWidener()
    val balance = Balance()
    val compressor = Compressor()
    val limiter = Limiter(lookaheadMs, truePeakLimiter)

    private val chain = AudioChain(normalizer, preamp, equalizer, bassBoost, widener, balance, compressor, limiter)

    override fun configure(sampleRate: Int, channels: Int) = chain.configure(sampleRate, channels)

    override fun process(buffer: FloatArray, frames: Int) = chain.process(buffer, frames)

    override fun reset() = chain.reset()

    override val latencyFrames: Int get() = chain.latencyFrames

    /** Включает пресет эквалайзера. */
    fun applyPreset(preset: EqPreset) = equalizer.applyPreset(preset)

    /**
     * «Ночной режим»: тихие звуки слышны, громкие не будят соседей.
     * Включает пресет [EqPresets.NIGHT] и сжатие динамики; [off] возвращает обычный звук.
     */
    fun nightMode(on: Boolean) {
        if (on) {
            equalizer.applyPreset(EqPresets.NIGHT)
            compressor.thresholdDb = -28.0
            compressor.ratio = 4.0
            compressor.kneeDb = 10.0
            compressor.attackMs = 8.0
            compressor.releaseMs = 250.0
            compressor.makeupDb = 8.0
            compressor.enabled = true
        } else {
            equalizer.applyPreset(EqPresets.FLAT)
            compressor.enabled = false
        }
    }
}
