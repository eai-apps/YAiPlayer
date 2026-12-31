// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

object TextUtil {
    /** Кодирование значения для строки запроса (пробел — %20). */
    fun urlEncode(value: String): String {
        val bytes = value.encodeToByteArray()
        val out = StringBuilder(bytes.size)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val c = v.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '*') {
                out.append(c)
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[v ushr 4])
                out.append("0123456789ABCDEF"[v and 0x0F])
            }
        }
        return out.toString()
    }

    /** Раскодирует %XX; «+» остаётся плюсом, как в путях и заголовках плейлиста. */
    fun urlDecode(value: String): String {
        val out = ArrayList<Byte>(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3)
                val n = hex.toIntOrNull(16)
                if (n != null) {
                    out += n.toByte()
                    i += 3
                    continue
                }
            }
            // символ может быть не ASCII: кодируем как UTF-8
            for (b in c.toString().encodeToByteArray()) out += b
            i++
        }
        return CharsetCodec.decode(out.toByteArray(), "utf-8")
    }

    /** Собирает строку запроса из пар, сохраняя порядок. */
    fun query(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (k, v) -> urlEncode(k) + "=" + urlEncode(v) }

    /** Раскодирует Base64; если это не Base64 или не текст UTF-8 — возвращает исходную строку. */
    fun decodeBase64OrSelf(value: String?): String? {
        if (value.isNullOrBlank()) return value
        val compact = value.trim()
        return try {
            val bytes = decodeBase64(compact) ?: return value
            val text = CharsetCodec.decode(bytes, "utf-8", replace = false)
            if (bytes.isEmpty() || text.contains('\uFFFD')) value else text
        } catch (e: Exception) {
            value
        }
    }

    /**
     * Разбирает дату в распространённых у порталов форматах либо число секунд эпохи.
     * Возвращает миллисекунды эпохи или null (в том числе для 0000-00-00).
     */
    fun parseDateMillis(text: String?, zone: ZoneId = ZoneId.UTC): Long? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("0000")) return null
        raw.toLongOrNull()?.let { n ->
            return when {
                n <= 0 -> null
                n < 100_000_000_000L -> n * 1000
                else -> n
            }
        }
        val normalized = raw.replace(" pm", " PM").replace(" am", " AM")
        parseDateTime(normalized, zone)?.let { return it }
        parseDateOnly(normalized, zone)?.let { return it }
        return null
    }

    fun zoneOrUtc(id: String?): ZoneId = try {
        if (id.isNullOrBlank()) ZoneId.UTC else ZoneId.of(id.trim())
    } catch (e: Exception) {
        ZoneId.UTC
    }

    private fun parseDateTime(text: String, zone: ZoneId): Long? {
        // yyyy-MM-dd HH:mm:ss / yyyy-MM-dd HH:mm / yyyy-MM-dd'T'HH:mm:ss
        isoDateTime(text, ' ') ?.let { return zone.epochMillis(it[0], it[1], it[2], it[3], it[4], it[5]) }
        isoDateTime(text, 'T') ?.let { return zone.epochMillis(it[0], it[1], it[2], it[3], it[4], it[5]) }
        dotted(text, '.')?.let { return zone.epochMillis(it[0], it[1], it[2], it[3], it[4], it[5]) }
        dotted(text, '/')?.let { return zone.epochMillis(it[0], it[1], it[2], it[3], it[4], it[5]) }
        englishDateTime(text)?.let { return zone.epochMillis(it[0], it[1], it[2], it[3], it[4], it[5]) }
        return null
    }

    private fun parseDateOnly(text: String, zone: ZoneId): Long? {
        isoDate(text)?.let { return zone.epochMillis(it[0], it[1], it[2], 23, 59, 59) }
        dottedDate(text, '.')?.let { return zone.epochMillis(it[0], it[1], it[2], 23, 59, 59) }
        dottedDate(text, '/')?.let { return zone.epochMillis(it[0], it[1], it[2], 23, 59, 59) }
        englishDate(text)?.let { return zone.epochMillis(it[0], it[1], it[2], 23, 59, 59) }
        return null
    }

    private fun isoDateTime(text: String, sep: Char): IntArray? {
        // 2026-12-31 23:59:59 или 2026-12-31 23:59
        if (text.length < 16) return null
        if (text[4] != '-' || text[7] != '-' || text[10] != sep || text[13] != ':') return null
        val year = text.substring(0, 4).toIntOrNull() ?: return null
        val month = text.substring(5, 7).toIntOrNull() ?: return null
        val day = text.substring(8, 10).toIntOrNull() ?: return null
        val hour = text.substring(11, 13).toIntOrNull() ?: return null
        val minute = text.substring(14, 16).toIntOrNull() ?: return null
        val second = if (text.length >= 19 && text[16] == ':') text.substring(17, 19).toIntOrNull() ?: return null else 0
        if (text.length > 19 && sep == ' ') return null
        if (text.length > 19 && sep == 'T') return null
        if (!validDate(year, month, day, hour, minute, second)) return null
        return intArrayOf(year, month, day, hour, minute, second)
    }

    private fun isoDate(text: String): IntArray? {
        if (text.length != 10 || text[4] != '-' || text[7] != '-') return null
        val year = text.substring(0, 4).toIntOrNull() ?: return null
        val month = text.substring(5, 7).toIntOrNull() ?: return null
        val day = text.substring(8, 10).toIntOrNull() ?: return null
        if (!validDate(year, month, day, 0, 0, 0)) return null
        return intArrayOf(year, month, day)
    }

    private fun dotted(text: String, sep: Char): IntArray? {
        // dd.MM.yyyy HH:mm:ss или dd.MM.yyyy HH:mm ; также dd/MM/yyyy HH:mm
        val space = text.indexOf(' ')
        if (space < 0) return null
        val date = dottedDate(text.substring(0, space), sep) ?: return null
        val time = text.substring(space + 1)
        val parts = time.split(':')
        if (parts.size !in 2..3) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        val second = if (parts.size == 3) parts[2].toIntOrNull() ?: return null else 0
        if (!validDate(date[0], date[1], date[2], hour, minute, second)) return null
        return intArrayOf(date[0], date[1], date[2], hour, minute, second)
    }

    private fun dottedDate(text: String, sep: Char): IntArray? {
        val parts = text.split(sep)
        if (parts.size != 3) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val year = parts[2].toIntOrNull() ?: return null
        if (parts[2].length != 4) return null
        if (!validDate(year, month, day, 0, 0, 0)) return null
        return intArrayOf(year, month, day)
    }

    private fun englishDateTime(text: String): IntArray? {
        // December 31, 2026, 11:59 PM   / December 31, 2026 11:59 PM / Dec 31, 2026, 11:59 PM
        val upper = text
        val am = upper.endsWith(" AM") || upper.endsWith(" PM")
        if (!am) return null
        val pm = upper.endsWith(" PM")
        val body = upper.dropLast(3).trim()
        val comma = body.lastIndexOf(',')
        val timePart: String
        val datePart: String
        if (comma > 0 && body.substring(comma + 1).trim().contains(':')) {
            timePart = body.substring(comma + 1).trim()
            datePart = body.substring(0, comma).trim()
        } else {
            val sp = body.lastIndexOf(' ')
            if (sp < 0) return null
            timePart = body.substring(sp + 1)
            datePart = body.substring(0, sp).trim().removeSuffix(",")
        }
        val date = englishDate(datePart) ?: return null
        val tp = timePart.split(':')
        if (tp.size != 2) return null
        var hour = tp[0].toIntOrNull() ?: return null
        val minute = tp[1].toIntOrNull() ?: return null
        if (hour !in 1..12 || minute !in 0..59) return null
        if (pm && hour != 12) hour += 12
        if (!pm && hour == 12) hour = 0
        return intArrayOf(date[0], date[1], date[2], hour, minute, 0)
    }

    private fun englishDate(text: String): IntArray? {
        // December 31, 2026 / Dec 31, 2026
        val cleaned = text.replace(",", " ").replace(Regex("\\s+"), " ").trim()
        val parts = cleaned.split(' ')
        if (parts.size != 3) return null
        val month = monthNumber(parts[0]) ?: return null
        val day = parts[1].toIntOrNull() ?: return null
        val year = parts[2].toIntOrNull() ?: return null
        if (!validDate(year, month, day, 0, 0, 0)) return null
        return intArrayOf(year, month, day)
    }

    private fun monthNumber(name: String): Int? = when (name.lowercase()) {
        "january", "jan" -> 1
        "february", "feb" -> 2
        "march", "mar" -> 3
        "april", "apr" -> 4
        "may" -> 5
        "june", "jun" -> 6
        "july", "jul" -> 7
        "august", "aug" -> 8
        "september", "sep", "sept" -> 9
        "october", "oct" -> 10
        "november", "nov" -> 11
        "december", "dec" -> 12
        else -> null
    }

    private fun validDate(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Boolean {
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return false
        val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        val dim = intArrayOf(0, 31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        return day <= dim[month]
    }

    private fun decodeBase64(text: String): ByteArray? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val clean = StringBuilder()
        for (c in text) {
            if (c == '=' || c in alphabet) clean.append(c)
            else if (c.isWhitespace()) continue
            else return null
        }
        if (clean.isEmpty() || clean.length % 4 != 0) return null
        val out = ArrayList<Byte>(clean.length / 4 * 3)
        var i = 0
        while (i < clean.length) {
            val a = alphabet.indexOf(clean[i]).let { if (clean[i] == '=') 0 else it }
            val b = alphabet.indexOf(clean[i + 1]).let { if (clean[i + 1] == '=') 0 else it }
            val c = if (clean[i + 2] == '=') 0 else alphabet.indexOf(clean[i + 2])
            val d = if (clean[i + 3] == '=') 0 else alphabet.indexOf(clean[i + 3])
            if (a < 0 || b < 0 || c < 0 || d < 0) return null
            val triple = (a shl 18) or (b shl 12) or (c shl 6) or d
            out += ((triple shr 16) and 0xFF).toByte()
            if (clean[i + 2] != '=') out += ((triple shr 8) and 0xFF).toByte()
            if (clean[i + 3] != '=') out += (triple and 0xFF).toByte()
            i += 4
        }
        return out.toByteArray()
    }
}
