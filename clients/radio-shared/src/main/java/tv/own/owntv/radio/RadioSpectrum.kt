// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The loudness of each band of what the radio plays, for the waves on the full player (owner 25.12, п.329: «волны
 * бегают, соответствие под звук»). It looks at the decoded sound on its way to the speaker, so no microphone and no
 * permission; nothing is computed while nobody draws it.
 */
@OptIn(UnstableApi::class)
class RadioSpectrum(private val clock: () -> Long = System::nanoTime) : TeeAudioProcessor.AudioBufferSink {
    private var rate = 44_100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private val block = FloatArray(SIZE)
    private var filled = 0
    private val real = FloatArray(SIZE)
    private val imaginary = FloatArray(SIZE)
    private var edges = bandEdges(rate)

    // The sound is handed over in bursts, up to a second ahead of the speaker: each block keeps the moment it is heard.
    private val times = LongArray(KEPT)
    private val kept = Array(KEPT) { FloatArray(BANDS) }
    private var next = 0
    private var lastAt = 0L
    @Volatile private var askedAt = Long.MIN_VALUE / 2

    @Synchronized
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        rate = sampleRateHz.coerceAtLeast(8_000)
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        edges = bandEdges(rate)
        filled = 0
        lastAt = 0L
        times.fill(0L)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val now = clock()
        if (now - askedAt > IDLE_NS) { synchronized(this) { lastAt = 0L; filled = 0 }; return }
        val sound = buffer.duplicate().order(ByteOrder.nativeOrder())
        val sample = when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_FLOAT -> 4; else -> return }
        synchronized(this) {
            while (sound.remaining() >= sample * channels) {
                var sum = 0f
                repeat(channels) { sum += if (sample == 2) sound.short / 32_768f else sound.float }
                block[filled++] = sum / channels
                if (filled == SIZE) { filled = 0; keep(now) }
            }
        }
    }

    private fun keep(now: Long) {
        val length = SIZE * 1_000_000_000L / rate
        lastAt = maxOf(lastAt + length, now)
        analyse(block, real, imaginary, edges, kept[next])
        times[next] = lastAt
        next = (next + 1) % KEPT
    }

    /** The bands heard now, low to high, 0..1; empty until there is something to show. */
    fun levels(): FloatArray {
        val now = clock()
        askedAt = now
        val heard = now - AHEAD_NS
        synchronized(this) {
            var best = -1
            for (i in 0 until KEPT) if (times[i] in 1..heard && (best < 0 || times[i] > times[best])) best = i
            return if (best < 0 || heard - times[best] > STALE_NS) EMPTY else kept[best]
        }
    }

    /** The radio player's own sound path with this listener in it. */
    fun renderers(context: Context): DefaultRenderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(TeeAudioProcessor(this@RadioSpectrum))).build()
    }

    companion object {
        const val BANDS = 24
        const val SIZE = 1024
        private const val KEPT = 96
        private const val AHEAD_NS = 280_000_000L
        private const val STALE_NS = 400_000_000L
        private const val IDLE_NS = 1_000_000_000L
        private val EMPTY = FloatArray(0)
        private val WINDOW = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * it / (SIZE - 1))).toFloat() }

        /** The bins of each band: even steps for the ear from 45 Hz to 14 kHz, at least one bin each. */
        internal fun bandEdges(rate: Int): IntArray {
            val top = minOf(14_000.0, rate / 2.0 * 0.95)
            val edges = IntArray(BANDS + 1)
            for (i in 0..BANDS) {
                val hz = 45.0 * (top / 45.0).pow(i / BANDS.toDouble())
                edges[i] = (hz * SIZE / rate).toInt().coerceAtLeast(if (i == 0) 1 else edges[i - 1] + 1)
            }
            return edges
        }

        /** The loudness of each band of [sound] into [out]. */
        internal fun analyse(sound: FloatArray, re: FloatArray, im: FloatArray, edges: IntArray, out: FloatArray) {
            for (i in 0 until SIZE) { re[i] = sound[i] * WINDOW[i]; im[i] = 0f }
            fft(re, im)
            for (b in 0 until BANDS) {
                var peak = 0f
                for (i in edges[b] until minOf(edges[b + 1], SIZE / 2)) peak = maxOf(peak, re[i] * re[i] + im[i] * im[i])
                val size = sqrt(peak) / (SIZE / 4f) // 1 = a full tone
                // The ear hears high notes louder than their size: lift them so the right side of the picture lives too.
                val db = 20 * log10(size.coerceAtLeast(1e-6f)) + 14f * b / BANDS
                out[b] = ((db + 52f) / 46f).coerceIn(0f, 1f)
            }
        }

        private fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j or bit
                if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
            }
            var span = 2
            while (span <= n) {
                val angle = -2 * PI / span
                val stepRe = cos(angle).toFloat()
                val stepIm = sin(angle).toFloat()
                for (start in 0 until n step span) {
                    var wr = 1f
                    var wi = 0f
                    for (k in start until start + span / 2) {
                        val o = k + span / 2
                        val tr = re[o] * wr - im[o] * wi
                        val ti = re[o] * wi + im[o] * wr
                        re[o] = re[k] - tr; im[o] = im[k] - ti
                        re[k] += tr; im[k] += ti
                        val next = wr * stepRe - wi * stepIm
                        wi = wr * stepIm + wi * stepRe
                        wr = next
                    }
                }
                span = span shl 1
            }
        }
    }
}
