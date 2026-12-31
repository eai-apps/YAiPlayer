// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.audio

/**
 * Пресет эквалайзера — обычные данные, которые можно сохранить в JSON и прочитать обратно.
 *
 * Если [bands] пуст, пресет десятиполосный и использует [gainsDb];
 * иначе параметрический и использует [bands].
 */
class EqPreset(
    val id: String,
    val name: String,
    val preampDb: Double = 0.0,
    gainsDb: DoubleArray = DoubleArray(Equalizer.GRAPHIC_BANDS),
    bands: List<EqBand> = emptyList(),
    /** true — встроенный пресет, false — сохранён пользователем. */
    val builtIn: Boolean = false,
) {
    private val gains: DoubleArray = DoubleArray(Equalizer.GRAPHIC_BANDS) { i -> if (i < gainsDb.size) gainsDb[i] else 0.0 }
    val bands: List<EqBand> = bands.toList()

    /** Усиления десяти полос, дБ (копия). */
    val gainsDb: DoubleArray get() = gains.copyOf()

    val isParametric: Boolean get() = bands.isNotEmpty()

    fun toJson(): String = PresetJson.write(toMap())

    internal fun toMap(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["id"] = id
        map["name"] = name
        map["preampDb"] = preampDb
        map["gainsDb"] = gains.toList()
        if (bands.isNotEmpty()) {
            map["bands"] = bands.map { band ->
                val b = LinkedHashMap<String, Any?>()
                b["type"] = band.type.name
                b["frequencyHz"] = band.frequencyHz
                b["gainDb"] = band.gainDb
                b["q"] = band.q
                b
            }
        }
        return map
    }

    override fun equals(other: Any?): Boolean =
        other is EqPreset && id == other.id && name == other.name && preampDb == other.preampDb &&
            gains.contentEquals(other.gains) && bands == other.bands

    override fun hashCode(): Int = (id.hashCode() * 31 + name.hashCode()) * 31 + gains.contentHashCode()

    override fun toString(): String = "EqPreset($id, $name)"

    companion object {
        /** Читает пресет из JSON. Незнакомые поля пропускаются, недостающие заменяются значениями по умолчанию. */
        fun fromJson(text: String): EqPreset = fromMap(
            PresetJson.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("Preset JSON must be an object"),
        )

        internal fun fromMap(map: Map<*, *>): EqPreset {
            val gains = DoubleArray(Equalizer.GRAPHIC_BANDS)
            (map["gainsDb"] as? List<*>)?.forEachIndexed { i, v ->
                if (i < gains.size) gains[i] = ((v as? Double) ?: 0.0).coerceIn(-Equalizer.MAX_GAIN_DB, Equalizer.MAX_GAIN_DB)
            }
            val bands = (map["bands"] as? List<*>).orEmpty().mapNotNull { item ->
                val b = item as? Map<*, *> ?: return@mapNotNull null
                val type = FilterType.entries.firstOrNull { it.name == b["type"] } ?: return@mapNotNull null
                val frequency = b["frequencyHz"] as? Double ?: return@mapNotNull null
                EqBand(type, frequency, (b["gainDb"] as? Double) ?: 0.0, (b["q"] as? Double) ?: Equalizer.OCTAVE_Q)
            }
            val name = map["name"] as? String ?: ""
            return EqPreset(
                id = map["id"] as? String ?: name,
                name = name,
                preampDb = (map["preampDb"] as? Double) ?: 0.0,
                gainsDb = gains,
                bands = bands,
            )
        }
    }
}

/** Встроенные пресеты и сохранение пользовательских. */
object EqPresets {
    private fun preset(id: String, name: String, preampDb: Double, vararg gains: Double) =
        EqPreset(id, name, preampDb, gains, builtIn = true)

    //                                                         31    62    125   250   500   1к    2к    4к    8к    16к
    val FLAT = preset("flat", "Обычный", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    val BASS = preset("bass", "Бас", -3.0, 5.0, 4.5, 3.5, 2.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0)
    val BASS_PLUS = preset("bass_plus", "Бас+", -5.0, 8.0, 7.0, 5.5, 3.0, 1.0, 0.0, 0.0, 0.0, 0.5, 1.0)
    val VOCAL = preset("vocal", "Вокал", -2.5, -3.0, -2.0, -1.0, 1.0, 3.0, 4.0, 4.0, 3.0, 1.0, 0.0)
    val ROCK = preset("rock", "Рок", -3.0, 4.5, 3.5, 2.0, 0.0, -1.5, -1.0, 1.0, 3.0, 4.0, 4.5)
    val POP = preset("pop", "Поп", -2.5, -1.0, 0.0, 1.5, 3.0, 4.0, 3.0, 1.5, 0.0, -0.5, -1.0)
    val JAZZ = preset("jazz", "Джаз", -2.0, 3.0, 2.5, 1.5, 1.5, -1.0, -1.0, 0.0, 1.5, 2.5, 3.0)
    val CLASSICAL = preset("classical", "Классика", -2.5, 3.5, 3.0, 2.0, 1.5, 0.0, 0.0, 0.0, 1.5, 2.5, 3.0)
    val ELECTRONIC = preset("electronic", "Электроника", -3.5, 5.0, 4.5, 2.5, 0.0, -2.0, 1.0, 0.5, 1.5, 4.0, 5.0)
    val NIGHT = preset("night", "Ночной режим", -1.0, -6.0, -4.5, -3.0, -1.0, 1.0, 2.5, 3.0, 2.0, 0.0, -2.0)
    val SPEECH = preset("speech", "Речь/новости", -2.0, -8.0, -6.0, -3.0, 0.0, 2.0, 4.0, 4.5, 3.0, 0.0, -3.0)
    val CINEMA = preset("cinema", "Кино", -3.0, 4.0, 3.5, 2.0, 0.0, -1.0, 0.0, 1.5, 3.0, 3.0, 2.0)

    val builtIn: List<EqPreset> =
        listOf(FLAT, BASS, BASS_PLUS, VOCAL, ROCK, POP, JAZZ, CLASSICAL, ELECTRONIC, NIGHT, SPEECH, CINEMA)

    fun byId(id: String): EqPreset? = builtIn.firstOrNull { it.id == id }

    /** Список пресетов (например, пользовательских) в JSON-массив. */
    fun toJson(presets: List<EqPreset>): String = PresetJson.write(presets.map { it.toMap() })

    /** Читает JSON-массив пресетов; записи, которые не удалось разобрать, пропускаются. */
    fun listFromJson(text: String): List<EqPreset> {
        val list = PresetJson.parse(text) as? List<*> ?: throw IllegalArgumentException("Preset list JSON must be an array")
        return list.mapNotNull { item -> (item as? Map<*, *>)?.let(EqPreset::fromMap) }
    }
}

/**
 * Маленький JSON для пресетов: объекты → Map, массивы → List, числа → Double, строки, true/false/null.
 * Модуль audio не зависит ни от каких библиотек, поэтому разбор свой.
 */
internal object PresetJson {
    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(value, out)
            is Boolean -> out.append(if (value) "true" else "false")
            is Double -> {
                // целые значения пишутся без «.0», бесконечности и NaN в JSON не бывает
                if (value.isNaN() || value.isInfinite()) out.append('0')
                else if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) out.append(value.toLong())
                else out.append(value)
            }
            is Number -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(k.toString(), out)
                    out.append(':')
                    write(v, out)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                for (i in value.indices) {
                    if (i > 0) out.append(',')
                    write(value[i], out)
                }
                out.append(']')
            }
            else -> writeString(value.toString(), out)
        }
    }

    private fun writeString(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c < ' ') {
                    out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipSpace()
        val value = p.value(0)
        p.skipSpace()
        if (p.pos != text.length) throw IllegalArgumentException("Unexpected text after JSON at ${p.pos}")
        return value
    }

    private class Parser(val s: String) {
        var pos = 0

        fun skipSpace() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) pos++
        }

        fun value(depth: Int): Any? {
            if (depth > 32) fail("JSON is nested too deeply")
            if (pos >= s.length) fail("Unexpected end of JSON")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else fail("Unexpected character '$c'")
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++
            skipSpace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipSpace()
                if (peek() != '"') fail("Expected a field name")
                val key = str()
                skipSpace()
                if (peek() != ':') fail("Expected ':'")
                pos++
                skipSpace()
                map[key] = value(depth + 1)
                skipSpace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail("Expected ',' or '}'")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val list = ArrayList<Any?>()
            pos++
            skipSpace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                skipSpace()
                list += value(depth + 1)
                skipSpace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> fail("Expected ',' or ']'")
                }
            }
        }

        private fun str(): String {
            val out = StringBuilder()
            pos++
            while (true) {
                if (pos >= s.length) fail("Unterminated string")
                val c = s[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (pos >= s.length) fail("Unterminated escape")
                        when (val e = s[pos++]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (pos + 4 > s.length) fail("Bad \\u escape")
                                val code = s.substring(pos, pos + 4).toIntOrNull(16) ?: fail("Bad \\u escape")
                                out.append(code.toChar())
                                pos += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun num(): Double {
            val start = pos
            while (pos < s.length && (s[pos] in '0'..'9' || s[pos] == '-' || s[pos] == '+' || s[pos] == '.' || s[pos] == 'e' || s[pos] == 'E')) pos++
            return s.substring(start, pos).toDoubleOrNull() ?: fail("Bad number")
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, pos)) fail("Unexpected token")
            pos += word.length
            return value
        }

        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'

        private fun fail(message: String): Nothing = throw IllegalArgumentException("$message (position $pos)")
    }
}
