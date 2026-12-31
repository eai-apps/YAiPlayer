// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/**
 * Программный декодер MPEG Audio Layer I и Layer II (MP1/MP2), написан по описанию формата ISO/IEC 11172-3 и 13818-3.
 *
 * Зачем: у многих приставок нет аппаратного декодера MP2, а на ТВ-каналах в MPEG-TS этот звук встречается часто —
 * без декодера такой канал идёт без звука. FFmpeg не нужен, поэтому вопросов с чужой лицензией нет.
 * Чистый Kotlin без java.*: тот же код пойдёт на iPhone.
 */
class MpegAudioDecoder {
    /** Разобранный заголовок кадра. */
    data class Header(
        val layer: Int, val sampleRate: Int, val channels: Int, val bitrateKbps: Int,
        val frameBytes: Int, val samplesPerFrame: Int,
        internal val lsf: Boolean, internal val protected: Boolean, internal val mode: Int, internal val modeExtension: Int,
    )

    private val v = Array(2) { FloatArray(1024) }
    private val vOffset = IntArray(2)
    private val bands = Array(2) { FloatArray(SUBBANDS) }
    private var data = ByteArray(0)
    private var bit = 0
    private var bitEnd = 0

    fun reset() {
        v.forEach { it.fill(0f) }
        vOffset.fill(0)
    }

    /**
     * Декодирует один кадр. В [out] кладёт 16-битные отсчёты вперемешку по каналам, возвращает их число
     * или 0, если кадр повреждён.
     */
    fun decode(input: ByteArray, offset: Int, length: Int, out: ShortArray): Int {
        val header = parseHeader(input, offset, length) ?: return 0
        if (header.frameBytes > length || out.size < header.samplesPerFrame * header.channels) return 0
        data = input
        bit = (offset + 4 + if (header.protected) 2 else 0) * 8
        bitEnd = (offset + header.frameBytes) * 8
        return if (header.layer == 1) layer1(header, out) else layer2(header, out)
    }

    private fun bits(count: Int): Int {
        var value = 0
        var left = count
        while (left > 0) {
            if (bit >= bitEnd) return value shl left
            val available = 8 - (bit and 7)
            val take = minOf(available, left)
            val chunk = (data[bit shr 3].toInt() and 0xFF shr (available - take)) and ((1 shl take) - 1)
            value = (value shl take) or chunk
            bit += take
            left -= take
        }
        return value
    }

    private fun layer1(header: Header, out: ShortArray): Int {
        val channels = header.channels
        val bound = if (header.mode == JOINT) (header.modeExtension + 1) * 4 else SUBBANDS
        val allocation = Array(channels) { IntArray(SUBBANDS) }
        for (sb in 0 until SUBBANDS) {
            if (sb < bound) for (ch in 0 until channels) allocation[ch][sb] = bits(4)
            else bits(4).let { shared -> for (ch in 0 until channels) allocation[ch][sb] = shared }
        }
        val scale = Array(channels) { FloatArray(SUBBANDS) }
        for (sb in 0 until SUBBANDS) for (ch in 0 until channels) if (allocation[ch][sb] != 0) scale[ch][sb] = SCALE[bits(6)]
        var written = 0
        repeat(12) {
            for (sb in 0 until SUBBANDS) {
                var shared = 0f
                for (ch in 0 until channels) {
                    val code = allocation[ch][sb]
                    val value = when {
                        code == 0 || code == 15 -> 0f
                        sb >= bound && ch > 0 -> shared
                        else -> {
                            val steps = (1 shl (code + 1)) - 1
                            (2 * bits(code + 1) + 1 - steps).toFloat() / steps
                        }
                    }
                    shared = value
                    bands[ch][sb] = value * scale[ch][sb]
                }
            }
            for (ch in 0 until channels) synthesize(ch, out, written + ch, channels)
            written += SUBBANDS * channels
        }
        return written
    }

    private fun layer2(header: Header, out: ShortArray): Int {
        val channels = header.channels
        val table = layer2Table(header)
        val limit = table.size
        val bound = if (header.mode == JOINT) minOf((header.modeExtension + 1) * 4, limit) else limit
        val steps = Array(channels) { IntArray(SUBBANDS) }
        for (sb in 0 until limit) {
            val levels = table[sb]
            val width = when (levels.size) { 16 -> 4; 8 -> 3; else -> 2 }
            if (sb < bound) for (ch in 0 until channels) steps[ch][sb] = levels[bits(width)]
            else levels[bits(width)].let { shared -> for (ch in 0 until channels) steps[ch][sb] = shared }
        }
        val selection = Array(channels) { IntArray(SUBBANDS) }
        for (sb in 0 until limit) for (ch in 0 until channels) if (steps[ch][sb] != 0) selection[ch][sb] = bits(2)
        val scale = Array(channels) { Array(SUBBANDS) { FloatArray(3) } }
        for (sb in 0 until limit) for (ch in 0 until channels) if (steps[ch][sb] != 0) {
            val target = scale[ch][sb]
            when (selection[ch][sb]) {
                0 -> for (part in 0..2) target[part] = SCALE[bits(6)]
                1 -> { target[0] = SCALE[bits(6)]; target[1] = target[0]; target[2] = SCALE[bits(6)] }
                2 -> SCALE[bits(6)].let { target.fill(it) }
                else -> { target[0] = SCALE[bits(6)]; target[1] = SCALE[bits(6)]; target[2] = target[1] }
            }
        }
        val samples = Array(channels) { Array(SUBBANDS) { FloatArray(3) } }
        var written = 0
        for (granule in 0 until 12) {
            val part = granule / 4
            for (sb in 0 until limit) {
                for (ch in 0 until channels) {
                    val target = samples[ch][sb]
                    if (sb >= bound && ch > 0) samples[0][sb].copyInto(target)
                    else triplet(steps[ch][sb], target)
                }
            }
            for (index in 0..2) for (ch in 0 until channels) {
                val band = bands[ch]
                band.fill(0f)
                for (sb in 0 until limit) band[sb] = samples[ch][sb][index] * scale[ch][sb][part]
                synthesize(ch, out, written + index * SUBBANDS * channels + ch, channels)
            }
            written += 3 * SUBBANDS * channels
        }
        return written
    }

    /** Три подряд идущих отсчёта полосы: для 3, 5 и 9 уровней они упакованы в одно число. */
    private fun triplet(steps: Int, target: FloatArray) {
        when (steps) {
            0 -> target.fill(0f)
            3, 5, 9 -> {
                var code = bits(when (steps) { 3 -> 5; 5 -> 7; else -> 10 })
                for (i in 0..2) {
                    target[i] = (2 * (code % steps) + 1 - steps).toFloat() / steps
                    code /= steps
                }
            }
            else -> {
                val width = 32 - steps.countLeadingZeroBits()
                for (i in 0..2) target[i] = (2 * bits(width) + 1 - steps).toFloat() / steps
            }
        }
    }

    /** Полифазный синтез 32 полос в 32 отсчёта. */
    private fun synthesize(channel: Int, out: ShortArray, start: Int, stride: Int) {
        val band = bands[channel]
        val buffer = v[channel]
        val base = (vOffset[channel] - 64) and 1023
        vOffset[channel] = base
        // Половина строк матрицы получается из другой половины: cos((16+i)…) симметричен вокруг i = 16 и i = 48.
        for (i in 17..48) {
            var sum = 0f
            val row = (i - 17) * SUBBANDS
            for (k in 0 until SUBBANDS) sum += MATRIX[row + k] * band[k]
            buffer[base + i] = sum
        }
        for (i in 0..15) buffer[base + i] = -buffer[base + 32 - i]
        buffer[base + 16] = 0f
        for (i in 49..63) buffer[base + i] = buffer[base + 96 - i]
        var position = start
        for (j in 0 until SUBBANDS) {
            var sum = 0f
            for (i in 0 until 8) {
                sum += buffer[(base + i * 128 + j) and 1023] * WINDOW[i * 64 + j]
                sum += buffer[(base + i * 128 + 96 + j) and 1023] * WINDOW[i * 64 + 32 + j]
            }
            val sample = sum * 32768f
            out[position] = when {
                sample >= 32767f -> 32767
                sample <= -32768f -> -32768
                sample >= 0f -> (sample + 0.5f).toInt()
                else -> (sample - 0.5f).toInt()
            }.toShort()
            position += stride
        }
    }

    companion object {
        const val MAX_SAMPLES = 1152 * 2
        private const val SUBBANDS = 32
        private const val JOINT = 1

        fun parseHeader(input: ByteArray, offset: Int, length: Int): Header? {
            if (length < 4 || offset < 0 || offset + 4 > input.size) return null
            val b1 = input[offset + 1].toInt() and 0xFF
            val b2 = input[offset + 2].toInt() and 0xFF
            val b3 = input[offset + 3].toInt() and 0xFF
            if ((input[offset].toInt() and 0xFF) != 0xFF || b1 and 0xE0 != 0xE0) return null
            val version = b1 shr 3 and 3
            val layer = 4 - (b1 shr 1 and 3)
            val rateIndex = b2 shr 4
            val frequency = b2 shr 2 and 3
            if (version == 1 || layer !in 1..2 || rateIndex == 0 || rateIndex == 15 || frequency == 3) return null
            val lsf = version != 3
            val sampleRate = RATES[frequency] shr when (version) { 3 -> 0; 2 -> 1; else -> 2 }
            val bitrate = when {
                layer == 1 -> if (lsf) BITRATE_L1_LSF[rateIndex] else rateIndex * 32
                lsf -> BITRATE_L2_LSF[rateIndex]
                else -> BITRATE_L2[rateIndex]
            }
            val padding = b2 shr 1 and 1
            val bytes = if (layer == 1) (12 * bitrate * 1000 / sampleRate + padding) * 4
                else 144 * bitrate * 1000 / sampleRate + padding
            val mode = b3 shr 6
            return Header(layer, sampleRate, if (mode == 3) 1 else 2, bitrate, bytes, if (layer == 1) 384 else 1152,
                lsf, b1 and 1 == 0, mode, b3 shr 4 and 3)
        }

        private val RATES = intArrayOf(44100, 48000, 32000)
        private val BITRATE_L2 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
        private val BITRATE_L2_LSF = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        private val BITRATE_L1_LSF = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)

        private val SCALE = FloatArray(64) { if (it == 63) 0f else 2.0.pow(1 - it / 3.0).toFloat() }
        private val MATRIX = FloatArray(32 * SUBBANDS) { index ->
            val i = index / SUBBANDS + 17
            val k = index % SUBBANDS
            cos((16 + i) * (2 * k + 1) * PI / 64).toFloat()
        }

        // Число уровней квантования по полосам (таблицы распределения бит стандарта).
        private val WIDE = intArrayOf(0, 3, 7, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 16383, 32767, 65535)
        private val MIDDLE = intArrayOf(0, 3, 5, 7, 9, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 65535)
        private val NARROW = intArrayOf(0, 3, 5, 7, 9, 15, 31, 65535)
        private val TOP = intArrayOf(0, 3, 5, 65535)
        private val LOW = intArrayOf(0, 3, 5, 9, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 16383, 32767)
        private val LOW_NARROW = intArrayOf(0, 3, 5, 9, 15, 31, 63, 127)
        private val LSF_LOW = intArrayOf(0, 3, 5, 7, 9, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 16383)
        private val LSF_TOP = intArrayOf(0, 3, 5, 9)

        private val FULL_30 = Array(30) { if (it < 3) WIDE else if (it < 11) MIDDLE else if (it < 23) NARROW else TOP }
        private val FULL_27 = FULL_30.copyOfRange(0, 27)
        private val SMALL_12 = Array(12) { if (it < 2) LOW else LOW_NARROW }
        private val SMALL_8 = SMALL_12.copyOfRange(0, 8)
        private val LSF_30 = Array(30) { if (it < 4) LSF_LOW else if (it < 11) LOW_NARROW else LSF_TOP }

        private fun layer2Table(header: Header): Array<IntArray> {
            if (header.lsf) return LSF_30
            val perChannel = header.bitrateKbps / header.channels
            return when {
                perChannel < 56 -> if (header.sampleRate == 32000) SMALL_12 else SMALL_8
                header.sampleRate == 48000 || perChannel <= 80 -> FULL_27
                else -> FULL_30
            }
        }

        /** Модуль первой половины окна синтеза, умноженный на 65536; вторая половина симметрична. */
        private val WINDOW_HALF = intArrayOf(
            0, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 4, 4, 5,
            5, 6, 7, 7, 8, 9, 10, 11, 13, 14, 16, 17, 19, 21, 24, 26,
            29, 31, 35, 38, 41, 45, 49, 53, 58, 63, 68, 73, 79, 85, 91, 97,
            104, 111, 117, 125, 132, 139, 147, 154, 161, 169, 176, 183, 190, 196, 202, 208,
            213, 218, 222, 225, 227, 228, 228, 227, 224, 221, 215, 208, 200, 189, 177, 163,
            146, 127, 106, 83, 57, 29, 2, 36, 72, 111, 153, 197, 244, 294, 347, 401,
            459, 519, 581, 645, 711, 779, 848, 919, 991, 1064, 1137, 1210, 1283, 1356, 1428, 1498,
            1567, 1634, 1698, 1759, 1817, 1870, 1919, 1962, 2001, 2032, 2057, 2075, 2085, 2087, 2080, 2063,
            2037, 2000, 1952, 1893, 1822, 1739, 1644, 1535, 1414, 1280, 1131, 970, 794, 605, 402, 185,
            45, 288, 545, 814, 1095, 1388, 1692, 2006, 2330, 2663, 3004, 3351, 3705, 4063, 4425, 4788,
            5153, 5517, 5879, 6237, 6589, 6935, 7271, 7597, 7910, 8209, 8491, 8755, 8998, 9219, 9416, 9585,
            9727, 9838, 9916, 9959, 9966, 9935, 9863, 9750, 9592, 9389, 9139, 8840, 8492, 8092, 7640, 7134,
            6574, 5959, 5288, 4561, 3776, 2935, 2037, 1082, 70, 998, 2122, 3300, 4533, 5818, 7154, 8540,
            9975, 11455, 12980, 14548, 16155, 17799, 19478, 21189, 22929, 24694, 26482, 28289, 30112, 31947, 33791, 35640,
            37489, 39336, 41176, 43006, 44821, 46617, 48390, 50137, 51853, 53534, 55178, 56778, 58333, 59838, 61289, 62684,
            64019, 65290, 66494, 67629, 68692, 69679, 70590, 71420, 72169, 72835, 73415, 73908, 74313, 74630, 74856, 74992,
            75038,
        )
        private val WINDOW = FloatArray(512) { index ->
            val mirrored = if (index <= 256) index else 512 - index
            // Знаки лепестков исходного фильтра и смена знака через каждые 64 отсчёта.
            val lobe = if (mirrored in 86..143 || mirrored >= 201) 1 else -1
            val sign = if (index / 64 % 2 == 0) lobe else -lobe
            sign * WINDOW_HALF[mirrored] / 65536f
        }
    }
}
