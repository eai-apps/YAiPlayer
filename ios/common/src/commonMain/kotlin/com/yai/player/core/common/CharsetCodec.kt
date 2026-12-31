// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

/**
 * Кодировки, которые встречаются в плейлистах и XMLTV.
 * windows-1251 и windows-1252 заданы таблицами: на iOS нет java.nio.charset.
 */
object CharsetCodec {
    fun canonical(name: String?): String {
        val n = name?.trim()?.lowercase()?.replace('_', '-') ?: return "utf-8"
        return when (n) {
            "utf-8", "utf8" -> "utf-8"
            "utf-16", "utf-16le", "utf-16-le", "unicode" -> "utf-16le"
            "utf-16be", "utf-16-be" -> "utf-16be"
            "iso-8859-1", "latin1", "latin-1", "windows-1252", "cp1252" -> if (n.startsWith("windows") || n.startsWith("cp1252")) "windows-1252" else "iso-8859-1"
            "windows-1251", "cp1251", "cp-1251" -> "windows-1251"
            "us-ascii", "ascii" -> "us-ascii"
            else -> "utf-8"
        }
    }

    fun decode(bytes: ByteArray, charset: String, replace: Boolean = true): String =
        decode(bytes, 0, bytes.size, charset, replace)

    fun decode(bytes: ByteArray, offset: Int, length: Int, charset: String, replace: Boolean = true): String {
        return when (canonical(charset)) {
            "utf-8" -> decodeUtf8(bytes, offset, length, replace)
            "utf-16le" -> decodeUtf16(bytes, offset, length, littleEndian = true)
            "utf-16be" -> decodeUtf16(bytes, offset, length, littleEndian = false)
            "windows-1251" -> decodeTable(bytes, offset, length, CP1251)
            "windows-1252" -> decodeTable(bytes, offset, length, CP1252)
            "iso-8859-1" -> decodeLatin1(bytes, offset, length)
            "us-ascii" -> decodeAscii(bytes, offset, length, replace)
            else -> decodeUtf8(bytes, offset, length, replace)
        }
    }

    /** Строгая проверка: байты — корректный UTF-8. */
    fun isValidUtf8(bytes: ByteArray, offset: Int, length: Int): Boolean {
        var i = offset
        val end = offset + length
        while (i < end) {
            val b = bytes[i].toInt() and 0xFF
            val need = when {
                b < 0x80 -> 1
                b in 0xC2..0xDF -> 2
                b in 0xE0..0xEF -> 3
                b in 0xF0..0xF4 -> 4
                else -> return false
            }
            if (i + need > end) return false
            for (k in 1 until need) {
                val c = bytes[i + k].toInt() and 0xFF
                if (c !in 0x80..0xBF) return false
            }
            if (need == 3) {
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b == 0xE0 && b1 < 0xA0) return false
                if (b == 0xED && b1 >= 0xA0) return false
            }
            if (need == 4) {
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b == 0xF0 && b1 < 0x90) return false
                if (b == 0xF4 && b1 >= 0x90) return false
            }
            i += need
        }
        return true
    }

    /** Сколько байтов с начала можно отдать декодеру, не разрезая символ. */
    fun consumedBytes(bytes: ByteArray, charset: String): Int {
        val kind = canonical(charset)
        if (kind == "utf-16le" || kind == "utf-16be") return bytes.size - (bytes.size % 2)
        if (kind != "utf-8") return bytes.size
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val need = when {
                b < 0x80 -> 1
                b in 0xC2..0xDF -> 2
                b in 0xE0..0xEF -> 3
                b in 0xF0..0xF4 -> 4
                else -> 1
            }
            if (i + need > bytes.size) break
            i += need
        }
        return i
    }

    private fun decodeUtf8(bytes: ByteArray, offset: Int, length: Int, replace: Boolean): String {
        val out = StringBuilder(length)
        var i = offset
        val end = offset + length
        while (i < end) {
            val b = bytes[i].toInt() and 0xFF
            when {
                b < 0x80 -> {
                    out.append(b.toChar())
                    i++
                }
                b in 0xC2..0xDF && i + 1 < end && cont(bytes[i + 1]) -> {
                    val cp = ((b and 0x1F) shl 6) or (bytes[i + 1].toInt() and 0x3F)
                    out.append(cp.toChar())
                    i += 2
                }
                b in 0xE0..0xEF && i + 2 < end && cont(bytes[i + 1]) && cont(bytes[i + 2]) -> {
                    val cp = ((b and 0x0F) shl 12) or ((bytes[i + 1].toInt() and 0x3F) shl 6) or (bytes[i + 2].toInt() and 0x3F)
                    if (cp in 0xD800..0xDFFF || (b == 0xE0 && (bytes[i + 1].toInt() and 0xFF) < 0xA0)) {
                        if (!replace) throw IllegalArgumentException("Invalid UTF-8")
                        out.append('\uFFFD')
                        i++
                    } else {
                        out.append(cp.toChar())
                        i += 3
                    }
                }
                b in 0xF0..0xF4 && i + 3 < end && cont(bytes[i + 1]) && cont(bytes[i + 2]) && cont(bytes[i + 3]) -> {
                    val cp = ((b and 0x07) shl 18) or ((bytes[i + 1].toInt() and 0x3F) shl 12) or
                        ((bytes[i + 2].toInt() and 0x3F) shl 6) or (bytes[i + 3].toInt() and 0x3F)
                    if (cp > 0x10FFFF || (b == 0xF0 && (bytes[i + 1].toInt() and 0xFF) < 0x90) || (b == 0xF4 && (bytes[i + 1].toInt() and 0xFF) >= 0x90)) {
                        if (!replace) throw IllegalArgumentException("Invalid UTF-8")
                        out.append('\uFFFD')
                        i++
                    } else {
                        out.append(charArrayOf(((cp - 0x10000) shr 10 or 0xD800).toChar(), ((cp - 0x10000) and 0x3FF or 0xDC00).toChar()))
                        i += 4
                    }
                }
                else -> {
                    if (!replace) throw IllegalArgumentException("Invalid UTF-8")
                    out.append('\uFFFD')
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun cont(b: Byte) = (b.toInt() and 0xC0) == 0x80

    private fun decodeUtf16(bytes: ByteArray, offset: Int, length: Int, littleEndian: Boolean): String {
        val out = StringBuilder(length / 2)
        var i = offset
        val end = offset + length - 1
        while (i < end) {
            val unit = if (littleEndian) {
                (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            } else {
                ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            }
            out.append(unit.toChar())
            i += 2
        }
        return out.toString()
    }

    private fun decodeLatin1(bytes: ByteArray, offset: Int, length: Int): String {
        val chars = CharArray(length)
        for (i in 0 until length) chars[i] = (bytes[offset + i].toInt() and 0xFF).toChar()
        return chars.concatToString()
    }

    private fun decodeAscii(bytes: ByteArray, offset: Int, length: Int, replace: Boolean): String {
        val out = StringBuilder(length)
        for (i in 0 until length) {
            val b = bytes[offset + i].toInt() and 0xFF
            out.append(if (b < 0x80) b.toChar() else if (replace) '\uFFFD' else throw IllegalArgumentException("Invalid ASCII"))
        }
        return out.toString()
    }

    private fun decodeTable(bytes: ByteArray, offset: Int, length: Int, table: CharArray): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            val b = bytes[offset + i].toInt() and 0xFF
            chars[i] = if (b < 0x80) b.toChar() else table[b - 0x80]
        }
        return chars.concatToString()
    }

    // windows-1251, байты 0x80..0xFF
    private val CP1251 = charArrayOf(
        '\u0402', '\u0403', '\u201A', '\u0453', '\u201E', '\u2026', '\u2020', '\u2021',
        '\u20AC', '\u2030', '\u0409', '\u2039', '\u040A', '\u040C', '\u040B', '\u040F',
        '\u0452', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
        '\uFFFD', '\u2122', '\u0459', '\u203A', '\u045A', '\u045C', '\u045B', '\u045F',
        '\u00A0', '\u040E', '\u045E', '\u0408', '\u00A4', '\u0490', '\u00A6', '\u00A7',
        '\u0401', '\u00A9', '\u0404', '\u00AB', '\u00AC', '\u00AD', '\u00AE', '\u0407',
        '\u00B0', '\u00B1', '\u0406', '\u0456', '\u0491', '\u00B5', '\u00B6', '\u00B7',
        '\u0451', '\u2116', '\u0454', '\u00BB', '\u0458', '\u0405', '\u0455', '\u0457',
        '\u0410', '\u0411', '\u0412', '\u0413', '\u0414', '\u0415', '\u0416', '\u0417',
        '\u0418', '\u0419', '\u041A', '\u041B', '\u041C', '\u041D', '\u041E', '\u041F',
        '\u0420', '\u0421', '\u0422', '\u0423', '\u0424', '\u0425', '\u0426', '\u0427',
        '\u0428', '\u0429', '\u042A', '\u042B', '\u042C', '\u042D', '\u042E', '\u042F',
        '\u0430', '\u0431', '\u0432', '\u0433', '\u0434', '\u0435', '\u0436', '\u0437',
        '\u0438', '\u0439', '\u043A', '\u043B', '\u043C', '\u043D', '\u043E', '\u043F',
        '\u0440', '\u0441', '\u0442', '\u0443', '\u0444', '\u0445', '\u0446', '\u0447',
        '\u0448', '\u0449', '\u044A', '\u044B', '\u044C', '\u044D', '\u044E', '\u044F',
    )

    private val CP1252 = charArrayOf(
        '\u20AC', '\uFFFD', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
        '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\uFFFD', '\u017D', '\uFFFD',
        '\uFFFD', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
        '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\uFFFD', '\u017E', '\u0178',
        '\u00A0', '\u00A1', '\u00A2', '\u00A3', '\u00A4', '\u00A5', '\u00A6', '\u00A7',
        '\u00A8', '\u00A9', '\u00AA', '\u00AB', '\u00AC', '\u00AD', '\u00AE', '\u00AF',
        '\u00B0', '\u00B1', '\u00B2', '\u00B3', '\u00B4', '\u00B5', '\u00B6', '\u00B7',
        '\u00B8', '\u00B9', '\u00BA', '\u00BB', '\u00BC', '\u00BD', '\u00BE', '\u00BF',
        '\u00C0', '\u00C1', '\u00C2', '\u00C3', '\u00C4', '\u00C5', '\u00C6', '\u00C7',
        '\u00C8', '\u00C9', '\u00CA', '\u00CB', '\u00CC', '\u00CD', '\u00CE', '\u00CF',
        '\u00D0', '\u00D1', '\u00D2', '\u00D3', '\u00D4', '\u00D5', '\u00D6', '\u00D7',
        '\u00D8', '\u00D9', '\u00DA', '\u00DB', '\u00DC', '\u00DD', '\u00DE', '\u00DF',
        '\u00E0', '\u00E1', '\u00E2', '\u00E3', '\u00E4', '\u00E5', '\u00E6', '\u00E7',
        '\u00E8', '\u00E9', '\u00EA', '\u00EB', '\u00EC', '\u00ED', '\u00EE', '\u00EF',
        '\u00F0', '\u00F1', '\u00F2', '\u00F3', '\u00F4', '\u00F5', '\u00F6', '\u00F7',
        '\u00F8', '\u00F9', '\u00FA', '\u00FB', '\u00FC', '\u00FD', '\u00FE', '\u00FF',
    )
}
