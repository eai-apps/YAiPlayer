// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

/**
 * Поток байтов без привязки к java.io. Нужен разбору M3U и XMLTV на всех платформах.
 */
interface ByteInput {
    /** Один байт 0..255 либо −1 в конце. */
    fun read(): Int

    /** Читает до [length] байтов; −1 — данных больше нет. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    fun close() {}
}

/** Поток поверх массива в памяти. */
class ByteArrayInput(private val data: ByteArray, private var position: Int = 0) : ByteInput {
    override fun read(): Int {
        if (position >= data.size) return -1
        return data[position++].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (position >= data.size) return -1
        val n = minOf(length, data.size - position)
        data.copyInto(buffer, offset, position, position + n)
        position += n
        return n
    }
}

/**
 * Буфер с меткой: заглянуть в начало (BOM, gzip) и вернуться.
 * Пока метка активна, уже прочитанные байты не выбрасываются.
 */
class BufferedByteInput(
    private val source: ByteInput,
    private val bufferSize: Int = 64 * 1024,
) : ByteInput {
    private var buffer = ByteArray(bufferSize)
    private var position = 0
    private var limit = 0
    private var mark = -1
    private var eof = false

    override fun read(): Int {
        if (position >= limit && !fill()) return -1
        return buffer[position++].toInt() and 0xFF
    }

    override fun read(out: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        var done = 0
        while (done < length) {
            if (position >= limit && !fill()) break
            val n = minOf(length - done, limit - position)
            buffer.copyInto(out, offset + done, position, position + n)
            position += n
            done += n
        }
        return if (done == 0) -1 else done
    }

    fun mark(@Suppress("UNUSED_PARAMETER") readLimit: Int) {
        mark = position
    }

    fun reset() {
        // Метка одноразовая: иначе буфер рос бы до размера всего файла.
        if (mark >= 0) position = mark
        mark = -1
    }

    fun skip(count: Long) {
        var left = count
        while (left > 0) {
            if (read() < 0) return
            left--
        }
    }

    override fun close() = source.close()

    private fun fill(): Boolean {
        if (eof) return false
        if (mark < 0) {
            position = 0
            limit = 0
        } else if (limit >= buffer.size) {
            // метка ещё нужна, а места нет: расширяем буфер
            buffer = buffer.copyOf(buffer.size * 2)
        }
        val n = source.read(buffer, limit, buffer.size - limit)
        if (n <= 0) {
            eof = true
            return position < limit
        }
        limit += n
        return true
    }
}

/** Поток символов для XmlScanner. */
fun interface CharInput {
    fun read(buffer: CharArray, offset: Int, length: Int): Int
}

/** Строка целиком как поток символов. */
class StringCharInput(private val text: String) : CharInput {
    private var position = 0
    override fun read(buffer: CharArray, offset: Int, length: Int): Int {
        if (position >= text.length) return -1
        val n = minOf(length, text.length - position)
        for (i in 0 until n) buffer[offset + i] = text[position + i]
        position += n
        return n
    }
}

/**
 * Декодирует байтовый поток в символы.
 * Незавершённая последовательность в конце куска переносится на следующий.
 */
class DecodingCharInput(
    private val input: ByteInput,
    charset: String,
) : CharInput {
    private val charset = CharsetCodec.canonical(charset)
    private var leftover = ByteArray(0)
    private var chars = CharArray(0)
    private var charPos = 0
    private var eof = false
    private val raw = ByteArray(4096)

    override fun read(buffer: CharArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        var written = 0
        while (written < length) {
            if (charPos >= chars.size && !decodeMore()) break
            val n = minOf(length - written, chars.size - charPos)
            chars.copyInto(buffer, offset + written, charPos, charPos + n)
            charPos += n
            written += n
        }
        return if (written == 0) -1 else written
    }

    private fun decodeMore(): Boolean {
        if (eof && leftover.isEmpty()) return false
        val n = input.read(raw, 0, raw.size)
        val incoming = if (n <= 0) {
            eof = true
            ByteArray(0)
        } else {
            raw.copyOf(n)
        }
        val combined = if (leftover.isEmpty()) incoming else leftover + incoming
        if (combined.isEmpty()) return false
        val consumed = if (eof) combined.size else CharsetCodec.consumedBytes(combined, charset).let { if (it == 0) 0 else it }
        if (consumed == 0) {
            leftover = combined
            return !eof && decodeMore()
        }
        leftover = if (consumed < combined.size) combined.copyOfRange(consumed, combined.size) else ByteArray(0)
        val text = CharsetCodec.decode(combined, 0, consumed, charset, replace = true)
        chars = CharArray(text.length) { text[it] }
        charPos = 0
        return chars.isNotEmpty()
    }
}
