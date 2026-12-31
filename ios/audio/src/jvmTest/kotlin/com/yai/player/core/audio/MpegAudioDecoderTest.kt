// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import java.util.Base64
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpegAudioDecoderTest {
    // Синус 1000 Гц, моно 48 кГц, MP2 32 кбит/с.
    private val sample = Base64.getDecoder().decode(
        "//0UxENoIjg9SA9q/5zPaDeTZ3dbFsfPmu8LYtj5809ip7TayKw70muz583hak1wOfK8LUmtjnuzhak1sc92cLUmtjnuzhak7QNd2cLUnaBruzhak7QNd2cLUnaBruwA//0UxFNoIiqqA/7bnbwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4wAA//0UxFNoIiqqA/7bnbwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4wAA//0UxFNoIiqqA/7bnbwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4wAA//0UxFNoIiqqA/7bnbwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4zwm0naBr4wAA",
    )

    private fun decodeAll(): List<Short> {
        val decoder = MpegAudioDecoder()
        val out = ShortArray(MpegAudioDecoder.MAX_SAMPLES)
        val result = ArrayList<Short>()
        var position = 0
        while (position < sample.size - 4) {
            val header = checkNotNull(MpegAudioDecoder.parseHeader(sample, position, sample.size - position))
            val count = decoder.decode(sample, position, sample.size - position, out)
            assertEquals(header.samplesPerFrame * header.channels, count)
            for (i in 0 until count) result.add(out[i])
            position += header.frameBytes
        }
        return result
    }

    @Test fun decodesSineWave() {
        val pcm = decodeAll().drop(1152)
        val crossings = pcm.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }
        assertEquals(1000.0, crossings * 48000.0 / pcm.size, 25.0)
        val level = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)
        assertTrue("level", abs(level - 0.125 * 0.5 * 32768 / sqrt(2.0)) < 120)
    }

    @Test fun rejectsDamagedInput() {
        assertNull(MpegAudioDecoder.parseHeader(byteArrayOf(1, 2, 3, 4), 0, 4))
        assertNull(MpegAudioDecoder.parseHeader(sample, 0, 3))
        val decoder = MpegAudioDecoder()
        val out = ShortArray(MpegAudioDecoder.MAX_SAMPLES)
        assertEquals(0, decoder.decode(sample, 0, 20, out))
        val random = java.util.Random(7)
        repeat(3000) {
            val broken = sample.copyOf()
            repeat(20) { broken[4 + random.nextInt(broken.size - 4)] = random.nextInt().toByte() }
            decoder.decode(broken, 0, broken.size, out)
        }
    }
}
