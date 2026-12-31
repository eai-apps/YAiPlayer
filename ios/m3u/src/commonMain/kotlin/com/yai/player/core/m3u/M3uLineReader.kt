// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.BufferedByteInput
import com.yai.player.core.common.ByteInput
import com.yai.player.core.common.CharsetCodec

/**
 * Читает плейлист по одной строке, не загружая файл в память.
 * Понимает BOM (UTF-8, UTF-16), окончания строк LF, CRLF и CR.
 * Каждая строка сначала читается как UTF-8; если это не UTF-8 — в запасной кодировке.
 */
internal class M3uLineReader(input: ByteInput, private val fallback: String) {
    private val stream = BufferedByteInput(input, 64 * 1024)
    private var utf16: String? = null
    private var buffer = ByteArray(1024)
    private var skipLineFeed = false
    private var eof = false
    private var utf16PendingHigh: Int = -1
    private var utf16SkipBom = false

    init {
        stream.mark(4)
        val b0 = stream.read()
        val b1 = stream.read()
        val b2 = stream.read()
        stream.reset()
        when {
            b0 == 0xEF && b1 == 0xBB && b2 == 0xBF -> stream.skip(3)
            b0 == 0xFF && b1 == 0xFE -> {
                utf16 = "utf-16le"
                utf16SkipBom = true
            }
            b0 == 0xFE && b1 == 0xFF -> {
                utf16 = "utf-16be"
                utf16SkipBom = true
            }
        }
    }

    /** Следующая строка без символов конца строки; null — файл закончился. */
    fun readLine(): String? {
        if (utf16 != null) return readUtf16Line()
        if (eof) return null
        var length = 0
        var sawAnything = false
        while (true) {
            val b = stream.read()
            if (b == -1) {
                eof = true
                break
            }
            if (skipLineFeed) {
                skipLineFeed = false
                if (b == '\n'.code) continue
            }
            sawAnything = true
            if (b == '\n'.code) break
            if (b == '\r'.code) {
                skipLineFeed = true
                break
            }
            if (length < MAX_LINE_BYTES) {
                if (length == buffer.size) buffer = buffer.copyOf(buffer.size * 2)
                buffer[length++] = b.toByte()
            }
        }
        if (!sawAnything && eof) return null
        return decode(length)
    }

    private fun readUtf16Line(): String? {
        val little = utf16 == "utf-16le"
        if (utf16SkipBom) {
            stream.read(); stream.read()
            utf16SkipBom = false
        }
        if (eof) return null
        val chars = StringBuilder()
        var sawAnything = false
        while (true) {
            val unit = readUtf16Unit(little)
            if (unit < 0) {
                eof = true
                break
            }
            if (skipLineFeed) {
                skipLineFeed = false
                if (unit == '\n'.code) continue
            }
            sawAnything = true
            if (unit == '\n'.code) break
            if (unit == '\r'.code) {
                skipLineFeed = true
                break
            }
            if (chars.length < MAX_LINE_BYTES) chars.append(unit.toChar())
        }
        if (!sawAnything && eof) return null
        return chars.toString()
    }

    private fun readUtf16Unit(little: Boolean): Int {
        val b0 = stream.read()
        val b1 = stream.read()
        if (b0 < 0 || b1 < 0) return -1
        return if (little) b0 or (b1 shl 8) else (b0 shl 8) or b1
    }

    private fun decode(length: Int): String {
        if (length == 0) return ""
        return if (CharsetCodec.isValidUtf8(buffer, 0, length)) {
            CharsetCodec.decode(buffer, 0, length, "utf-8", replace = false)
        } else {
            CharsetCodec.decode(buffer, 0, length, fallback, replace = true)
        }
    }

    private companion object {
        /** Строки длиннее обрезаются: это защита от мусора и двоичных файлов. */
        const val MAX_LINE_BYTES = 1024 * 1024
    }
}
