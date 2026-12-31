// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.audio

import com.yai.player.core.audio.BassBoost
import com.yai.player.core.audio.Compressor
import com.yai.player.core.audio.Equalizer
import com.yai.player.core.audio.LoudnessNormalizer
import com.yai.player.core.audio.SoundEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnhancerPresetsTest {

    @Test
    fun testLevelOffDisablesAll() {
        val configSpeech = EnhancerPresets.apply(EnhancerLevel.OFF, EnhancerContentType.SPEECH)
        assertFalse(configSpeech.normalizer.enabled)
        assertFalse(configSpeech.compressor.enabled)
        assertFalse(configSpeech.equalizer.enabled)
        assertFalse(configSpeech.bassBoost.enabled)
        assertEquals(0.0, configSpeech.bassBoost.amount, 1e-6)

        val configMusic = EnhancerPresets.apply(EnhancerLevel.OFF, EnhancerContentType.MUSIC)
        assertFalse(configMusic.normalizer.enabled)
        assertFalse(configMusic.compressor.enabled)
        assertFalse(configMusic.equalizer.enabled)
        assertFalse(configMusic.bassBoost.enabled)
    }

    @Test
    fun testSpeechPresetsSpeechClarity() {
        val levels = listOf(EnhancerLevel.LIGHT, EnhancerLevel.MEDIUM, EnhancerLevel.STRONG)

        for (level in levels) {
            val config = EnhancerPresets.apply(level, EnhancerContentType.SPEECH)

            assertTrue(config.normalizer.enabled)
            assertTrue(config.compressor.enabled)
            assertTrue(config.equalizer.enabled)

            // Проверяем чёткость речи: подъём в полосах 2 кГц (индекс 6) и 4 кГц (индекс 7)
            val gains = config.equalizer.gainsDb
            assertTrue("2 kHz must be boosted for speech at $level", gains[6] >= 2.5)
            assertTrue("4 kHz must be boosted for speech at $level", gains[7] >= 2.0)

            // Проверяем срез/ослабление саб-баса (31 и 62 Гц), чтобы речь не бубнила
            assertTrue("31 Hz should be reduced for speech at $level", gains[0] <= 0.0)
            assertTrue("62 Hz should be reduced for speech at $level", gains[1] <= 0.0)

            // Запас по перегрузке (preampDb отрицательный)
            assertTrue("Preamp must be negative to avoid clipping", config.equalizer.preampDb < 0.0)

            // Бас-буст для речи выключен или минимален
            assertTrue("Bass boost should not be aggressive for speech", config.bassBoost.amount <= 0.1)
        }
    }

    @Test
    fun testMusicPresetsDynamicsAndBass() {
        val levels = listOf(EnhancerLevel.LIGHT, EnhancerLevel.MEDIUM, EnhancerLevel.STRONG)

        for (level in levels) {
            val config = EnhancerPresets.apply(level, EnhancerContentType.MUSIC)

            assertTrue(config.normalizer.enabled)
            assertTrue(config.compressor.enabled)
            assertTrue(config.equalizer.enabled)
            assertTrue(config.bassBoost.enabled)

            // Бас-буст активен и положителен
            assertTrue("Bass boost must be positive for music at $level", config.bassBoost.amount >= 0.2)

            // Подъём низких частот (31..125 Гц) и высоких частот (8k..16k)
            val gains = config.equalizer.gainsDb
            assertTrue("31 Hz boosted for music", gains[0] > 0.0)
            assertTrue("62 Hz boosted for music", gains[1] > 0.0)
            assertTrue("16 kHz boosted for music sparkle", gains[9] > 0.0)

            // Предусиление отрицательное
            assertTrue("Preamp negative", config.equalizer.preampDb < 0.0)
        }
    }

    @Test
    fun testBoundaryValuesAcrossAllPresets() {
        for (content in EnhancerContentType.entries) {
            for (level in EnhancerLevel.entries) {
                val config = EnhancerPresets.apply(level, content)

                // 1. Equalizer gains
                val gains = config.equalizer.gainsDb
                assertEquals(10, gains.size)
                for (g in gains) {
                    assertTrue("Gain within ±12 dB: $g", g in -12.0..12.0)
                }
                assertTrue("Preamp within [-24, 0] dB", config.equalizer.preampDb in -24.0..0.0)

                // 2. Compressor settings
                if (config.compressor.enabled) {
                    assertTrue("Compressor ratio >= 1.0", config.compressor.ratio >= 1.0)
                    assertTrue("Compressor threshold in [-60, 0] dB", config.compressor.thresholdDb in -60.0..0.0)
                    assertTrue("Compressor attack in [0.1, 500] ms", config.compressor.attackMs in 0.1..500.0)
                    assertTrue("Compressor release in [5, 5000] ms", config.compressor.releaseMs in 5.0..5000.0)
                }

                // 3. Normalizer settings
                if (config.normalizer.enabled) {
                    assertTrue("Target LUFS in [-24, 0]", config.normalizer.targetLufs in -24.0..0.0)
                    assertTrue("Max boost > 0", config.normalizer.maxBoostDb > 0.0)
                }

                // 4. Bass boost
                assertTrue("Bass amount in [0, 1]", config.bassBoost.amount in 0.0..1.0)
                assertTrue("Bass freq in [30, 300] Hz", config.bassBoost.frequencyHz in 30.0..300.0)
            }
        }
    }

    @Test
    fun testApplyToSoundEngine() {
        val engine = SoundEngine()

        // 1. Применяем Medium Speech
        val speechMedium = EnhancerPresets.apply(EnhancerLevel.MEDIUM, EnhancerContentType.SPEECH)
        speechMedium.applyTo(engine)

        assertTrue(engine.normalizer.enabled)
        assertEquals(-16.0, engine.normalizer.targetLufs, 1e-6)
        assertTrue(engine.compressor.enabled)
        assertEquals(-22.0, engine.compressor.thresholdDb, 1e-6)
        assertTrue(engine.equalizer.enabled)
        assertEquals(-2.5, engine.equalizer.preampDb, 1e-6)

        // 2. Применяем Strong Music
        val musicStrong = EnhancerPresets.apply(EnhancerLevel.STRONG, EnhancerContentType.MUSIC)
        musicStrong.applyTo(engine)

        assertTrue(engine.normalizer.enabled)
        assertEquals(-14.0, engine.normalizer.targetLufs, 1e-6)
        assertTrue(engine.compressor.enabled)
        assertEquals(3.2, engine.compressor.ratio, 1e-6)
        assertEquals(0.75, engine.bassBoost.amount, 1e-6)
        assertEquals(75.0, engine.bassBoost.frequencyHz, 1e-6)

        // 3. Выключаем (OFF)
        val offConfig = EnhancerPresets.apply(EnhancerLevel.OFF, EnhancerContentType.MUSIC)
        offConfig.applyTo(engine)

        assertFalse(engine.normalizer.enabled)
        assertFalse(engine.compressor.enabled)
        assertFalse(engine.equalizer.enabled)
        assertEquals(0.0, engine.bassBoost.amount, 1e-6)
    }
}
