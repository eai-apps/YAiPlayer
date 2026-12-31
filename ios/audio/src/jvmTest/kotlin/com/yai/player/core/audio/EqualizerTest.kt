// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class EqualizerTest {
    @Test
    fun hasTwelveBuiltInPresetsWithinLimits() {
        assertEquals(
            listOf("Обычный", "Бас", "Бас+", "Вокал", "Рок", "Поп", "Джаз", "Классика", "Электроника", "Ночной режим", "Речь/новости", "Кино"),
            EqPresets.builtIn.map { it.name },
        )
        assertEquals(12, EqPresets.builtIn.map { it.id }.distinct().size)
        for (preset in EqPresets.builtIn) {
            assertTrue(preset.builtIn)
            assertEquals(10, preset.gainsDb.size)
            assertTrue(preset.name, preset.gainsDb.all { it in -12.0..12.0 })
            // запас по громкости: подъём полос не должен превышать опускание общего усиления больше чем на 6 дБ
            assertTrue(preset.name, preset.gainsDb.max() + preset.preampDb <= 6.0)
        }
        assertTrue(EqPresets.FLAT.gainsDb.all { it == 0.0 })
        assertNotNull(EqPresets.byId("bass_plus"))
    }

    @Test
    fun presetSurvivesJsonRoundTrip() {
        for (preset in EqPresets.builtIn) assertEquals(preset, EqPreset.fromJson(preset.toJson()))
        val mine = EqPreset("my-1", "Мой \"любимый\"\nзвук \\ 1", -2.5, doubleArrayOf(1.5, 2.0, 0.0, -1.25, 0.0, 0.0, 3.0, 0.0, 0.0, -12.0))
        val json = mine.toJson()
        assertTrue(json.startsWith("{\"id\":\"my-1\""))
        val back = EqPreset.fromJson(json)
        assertEquals(mine, back)
        assertEquals("Мой \"любимый\"\nзвук \\ 1", back.name)
        assertFalse(back.builtIn)
    }

    @Test
    fun parametricPresetAndListRoundTrip() {
        val parametric = EqPreset(
            "p", "Параметрический", 0.0,
            bands = listOf(
                EqBand(FilterType.HIGH_PASS, 40.0, 0.0, 0.7),
                EqBand(FilterType.PEAKING, 2500.0, -4.5, 3.0),
                EqBand(FilterType.HIGH_SHELF, 9000.0, 3.0, 0.7071),
            ),
        )
        val list = listOf(parametric, EqPresets.ROCK)
        val back = EqPresets.listFromJson(EqPresets.toJson(list))
        assertEquals(list, back)
        assertTrue(back[0].isParametric)
        assertEquals(FilterType.HIGH_SHELF, back[0].bands[2].type)
    }

    @Test
    fun jsonReaderIsTolerantToUnknownFieldsAndStrictToGarbage() {
        val preset = EqPreset.fromJson(
            """ { "name": "Свой", "future": {"a":[1,2,{"b":null}]}, "gainsDb": [20, -20, 1e0, 2.5], "preampDb": -1, "ok": true } """,
        )
        assertEquals("Свой", preset.id)
        assertEquals(listOf(12.0, -12.0, 1.0, 2.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), preset.gainsDb.toList())
        assertEquals(-1.0, preset.preampDb, 0.0)
        for (bad in listOf("", "[1,2", "{\"name\": }", "{\"a\":1} extra", "\"just a string\"")) {
            try {
                EqPreset.fromJson(bad)
                fail("must reject: $bad")
            } catch (e: IllegalArgumentException) {
                // ожидаемо
            }
        }
    }

    @Test
    fun applyingPresetChangesResponse() {
        val eq = Equalizer()
        eq.configure(48000, 2)
        assertEquals(0.0, TestSignals.measureGainDb(eq, 62.5, 48000), 0.01)
        eq.applyPreset(EqPresets.BASS_PLUS)
        val settle = FloatArray(4800 * 2)
        eq.process(settle, 4800) // переход на новый пресет
        assertEquals(eq.responseDb(62.5), TestSignals.measureGainDb(eq, 62.5, 48000), 0.1)
        assertTrue(eq.responseDb(62.5) > 1.5) // с учётом общего усиления −5 дБ бас всё равно выше середины
        assertTrue(eq.responseDb(62.5) - eq.responseDb(1000.0) > 6.0)
        eq.setBandGain(1, -12.0)
        assertEquals(-12.0, eq.bands[1].gainDb, 0.0)
        eq.enabled = false
        eq.process(settle, 4800)
        assertEquals(0.0, TestSignals.measureGainDb(eq, 62.5, 48000), 0.01)
    }

    /**
     * Резкая смена пресета не даёт щелчка: скачок между соседними отсчётами во время перехода
     * не больше, чем в установившемся звуке до или после (с небольшим запасом).
     */
    @Test
    fun abruptPresetChangesDoNotClick() {
        val rate = 48000
        val sequence = listOf(EqPresets.FLAT, EqPresets.BASS_PLUS, EqPresets.SPEECH, EqPresets.ROCK, EqPresets.NIGHT, EqPresets.FLAT)
        for (frequency in doubleArrayOf(60.0, 440.0, 3000.0)) {
            val eq = Equalizer()
            eq.configure(rate, 2)
            val second = rate
            val signal = TestSignals.sine(frequency, 0.25, rate, 2, second * sequence.size)
            val steadySteps = DoubleArray(sequence.size)
            // обработка секундами; пресет меняется точно на границе секунды, посреди звука
            val buffer = FloatArray(128 * 2)
            for ((index, preset) in sequence.withIndex()) {
                eq.applyPreset(preset)
                var done = 0
                while (done < second) {
                    val n = minOf(128, second - done)
                    val from = (index * second + done) * 2
                    System.arraycopy(signal, from, buffer, 0, n * 2)
                    eq.process(buffer, n)
                    System.arraycopy(buffer, 0, signal, from, n * 2)
                    done += n
                }
                steadySteps[index] = TestSignals.maxStep(signal, 2, index * second + second / 2, (index + 1) * second)
            }
            for (index in 1 until sequence.size) {
                val transition = TestSignals.maxStep(signal, 2, index * second - 1, index * second + second / 4)
                val allowed = maxOf(steadySteps[index - 1], steadySteps[index]) * 1.15 + 0.001
                assertTrue("$frequency Hz, ${sequence[index].name}: step $transition > $allowed", transition <= allowed)
            }
        }
    }

    @Test
    fun rapidSliderDraggingStaysSmooth() {
        val rate = 44100
        val eq = Equalizer()
        eq.configure(rate, 2)
        val signal = TestSignals.sine(200.0, 0.2, rate, 2, rate * 2)
        val buffer = FloatArray(64 * 2)
        var done = 0
        var tick = 0
        while (done < rate * 2) {
            // ручку дёргают каждые ~1,5 мс — чаще, чем успевает закончиться переход
            eq.setBandGain(2, if (tick % 2 == 0) 12.0 else -12.0)
            eq.preampDb = if (tick % 3 == 0) -6.0 else 0.0
            tick++
            val n = minOf(64, rate * 2 - done)
            System.arraycopy(signal, done * 2, buffer, 0, n * 2)
            eq.process(buffer, n)
            System.arraycopy(buffer, 0, signal, done * 2, n * 2)
            done += n
        }
        // синус 200 Гц амплитудой 0,2 сам даёт шаг 0,0057; при усилении +12 дБ — до 0,023
        assertTrue("step ${TestSignals.maxStep(signal, 2, 0, rate * 2)}", TestSignals.maxStep(signal, 2, 0, rate * 2) < 0.03)
    }

    @Test
    fun knobsCanBeTurnedFromAnotherThreadWhileProcessing() {
        val engine = SoundEngine()
        engine.configure(48000, 2)
        val stop = AtomicBoolean(false)
        var failure: Throwable? = null
        val ui = Thread {
            try {
                var i = 0
                while (!stop.get()) {
                    engine.applyPreset(EqPresets.builtIn[i % 12])
                    engine.equalizer.setBandGain(i % 10, (i % 25) - 12.0)
                    engine.bassBoost.amount = (i % 11) / 10.0
                    engine.widener.width = (i % 21) / 10.0
                    engine.balance.balance = (i % 21) / 10.0 - 1.0
                    engine.compressor.enabled = i % 2 == 0
                    engine.compressor.thresholdDb = -30.0 + i % 20
                    engine.limiter.ceilingDb = -0.1 - (i % 30) / 10.0
                    engine.normalizer.enabled = i % 3 == 0
                    engine.preamp.gainDb = (i % 13) - 6.0
                    if (i % 50 == 0) engine.normalizer.notifyTrackChange(if (i % 100 == 0) -7.5 else null)
                    i++
                }
            } catch (t: Throwable) {
                failure = t
            }
        }
        ui.start()
        val buffer = FloatArray(480 * 2)
        val source = TestSignals.noise(0.5, 2, 480)
        var worst = 0f
        for (block in 0 until 3000) {
            System.arraycopy(source, 0, buffer, 0, buffer.size)
            engine.process(buffer, 480)
            for (v in buffer) {
                assertTrue(v.isFinite())
                if (Math.abs(v) > worst) worst = Math.abs(v)
            }
        }
        stop.set(true)
        ui.join()
        assertEquals(null, failure)
        assertTrue("limiter must hold, peak $worst", worst <= 1.0f)
    }
}
