// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioSongTest {
    @Test fun `a title in windows-1251 is put right, a German one is left alone`() {
        val broken = String("Кино - Группа крови".toByteArray(charset("windows-1251")), Charsets.ISO_8859_1)
        assertEquals("Кино - Группа крови", RadioSong.repair(broken))
        assertEquals("Die Ärzte - Männer sind Schweine", RadioSong.repair("Die Ärzte - Männer sind Schweine"))
        assertEquals("Кино", RadioSong.repair("Кино"))
    }

    @Test fun `only a title worth showing is shown`() {
        assertEquals("Queen - Innuendo", RadioSong.clean("  Queen -  Innuendo  ", "Rock FM"))
        assertNull(RadioSong.clean(" - ", "Rock FM"))
        assertNull(RadioSong.clean("rock fm", "Rock FM"))
        assertNull(RadioSong.clean("https://rock.fm", "Rock FM"))
        assertEquals("Queen - Innuendo", RadioSong.line("Queen", "Innuendo"))
        assertEquals("Queen - Innuendo", RadioSong.line("Queen", "Queen - Innuendo"))
    }

    @Test fun `a cover is taken only from the artist on the air`() {
        val results = JSONArray().put(JSONObject().put("n", "Tribute Band").put("p", "https://a/1")).put(JSONObject().put("n", "Queen & Bowie").put("p", "https://a/2"))
        assertEquals("https://a/2", RadioCover.pick(results, "Queen", { it.optString("n") }) { it.optString("p") })
        assertNull(RadioCover.pick(results, "Abba", { it.optString("n") }) { it.optString("p") })
    }

    @Test fun `the waves follow the sound - a low note lifts the low bands`() {
        fun loudest(hz: Double): Int {
            val sound = FloatArray(RadioSpectrum.SIZE) { sin(2 * PI * hz * it / 44_100).toFloat() * 0.5f }
            val out = FloatArray(RadioSpectrum.BANDS)
            RadioSpectrum.analyse(sound, FloatArray(RadioSpectrum.SIZE), FloatArray(RadioSpectrum.SIZE), RadioSpectrum.bandEdges(44_100), out)
            return out.indices.maxBy { out[it] }
        }
        assertTrue(loudest(100.0) < 6)
        assertTrue(loudest(1_000.0) in 9..16)
        assertTrue(loudest(8_000.0) > 17)
    }

    @Test fun `the bands are heard later than they are handed over, and nothing is computed unwatched`() {
        var now = 1_000_000_000_000L
        val spectrum = RadioSpectrum { now }
        spectrum.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        val sound = ByteBuffer.allocate(44_100 * 4 / 2).order(ByteOrder.nativeOrder())
        while (sound.hasRemaining()) sound.putShort((sin(sound.position() / 40.0) * 20_000).toInt().toShort())
        sound.flip()
        spectrum.handleBuffer(sound.duplicate())
        assertEquals(0, spectrum.levels().size) // nobody had asked yet
        spectrum.handleBuffer(sound.duplicate())
        assertEquals(0, spectrum.levels().size) // handed over, not heard yet
        now += 400_000_000L
        val heard = spectrum.levels()
        assertEquals(RadioSpectrum.BANDS, heard.size)
        assertTrue(heard.max() > 0.5f)
    }
}
