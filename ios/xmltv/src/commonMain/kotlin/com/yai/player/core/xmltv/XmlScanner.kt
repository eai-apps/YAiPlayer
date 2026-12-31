// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.common.CharInput

/**
 * Небольшой потоковый разборщик XML: выдаёт события одно за другим и не строит дерево.
 * Рассчитан на XMLTV: теги, атрибуты, текст, CDATA, сущности; комментарии, DOCTYPE и
 * инструкции обработки пропускаются. Внешние сущности не загружаются вовсе.
 * Написан без javax.xml, поэтому одинаково работает на JVM и на Android.
 */
internal class XmlScanner(private val reader: CharInput) {
    enum class Event { START, END, TEXT, EOF }

    /** Имя тега для START и END. */
    var name: String = ""
        private set

    /** Атрибуты последнего START. */
    val attributes = HashMap<String, String>()

    /** Текст последнего TEXT. */
    var text: String = ""
        private set

    private val buffer = CharArray(16 * 1024)
    private var position = 0
    private var limit = 0
    private var pendingEnd = false
    private val builder = StringBuilder()

    private fun read(): Int {
        if (position >= limit) {
            limit = reader.read(buffer, 0, buffer.size)
            position = 0
            if (limit <= 0) {
                limit = 0
                return -1
            }
        }
        return buffer[position++].code
    }

    private fun peek(): Int {
        val c = read()
        if (c != -1) position--
        return c
    }

    fun next(): Event {
        if (pendingEnd) {
            pendingEnd = false
            return Event.END
        }
        while (true) {
            val c = read()
            if (c == -1) return Event.EOF
            if (c != '<'.code) {
                builder.setLength(0)
                builder.append(c.toChar())
                readTextUntilTag()
                text = decodeEntities(builder)
                return Event.TEXT
            }
            when (peek()) {
                -1 -> return Event.EOF
                '?'.code -> skipUntil("?>")
                '!'.code -> {
                    read()
                    if (tryConsume("--")) {
                        skipUntil("-->")
                    } else if (tryConsume("[CDATA[")) {
                        builder.setLength(0)
                        readUntil("]]>", builder)
                        text = builder.toString()
                        return Event.TEXT
                    } else {
                        skipDeclaration()
                    }
                }
                '/'.code -> {
                    read()
                    builder.setLength(0)
                    while (true) {
                        val ch = read()
                        if (ch == -1 || ch == '>'.code) break
                        builder.append(ch.toChar())
                    }
                    name = builder.toString().trim()
                    return Event.END
                }
                else -> {
                    if (readStartTag()) return Event.START
                    return Event.EOF
                }
            }
        }
    }

    private fun readTextUntilTag() {
        while (true) {
            if (position >= limit && peek() == -1) return
            // быстрый проход по буферу до ближайшего '<'
            val start = position
            while (position < limit && buffer[position] != '<') position++
            builder.appendRange(buffer, start, position)
            if (position < limit) return
        }
    }

    /** Читает открывающий тег; false — файл оборвался посреди тега. */
    private fun readStartTag(): Boolean {
        attributes.clear()
        builder.setLength(0)
        var c: Int
        while (true) {
            c = read()
            if (c == -1) return false
            if (c == '>'.code || c == '/'.code || c.toChar().isWhitespace()) break
            builder.append(c.toChar())
        }
        name = builder.toString()
        while (true) {
            while (c != -1 && c.toChar().isWhitespace()) c = read()
            when (c) {
                -1 -> return false
                '>'.code -> return true
                '/'.code -> {
                    c = read()
                    if (c == '>'.code) {
                        pendingEnd = true
                        return true
                    }
                    continue
                }
            }
            // имя атрибута
            builder.setLength(0)
            while (c != -1 && c != '='.code && c != '>'.code && c != '/'.code && !c.toChar().isWhitespace()) {
                builder.append(c.toChar())
                c = read()
            }
            val attributeName = builder.toString()
            while (c != -1 && c.toChar().isWhitespace()) c = read()
            if (c != '='.code) {
                if (attributeName.isNotEmpty()) attributes[attributeName] = ""
                continue
            }
            c = read()
            while (c != -1 && c.toChar().isWhitespace()) c = read()
            builder.setLength(0)
            if (c == '"'.code || c == '\''.code) {
                val quote = c
                while (true) {
                    c = read()
                    if (c == -1) return false
                    if (c == quote) break
                    builder.append(c.toChar())
                }
                c = read()
            } else {
                while (c != -1 && c != '>'.code && !c.toChar().isWhitespace()) {
                    builder.append(c.toChar())
                    c = read()
                }
            }
            attributes[attributeName] = decodeEntities(builder)
        }
    }

    private fun tryConsume(expected: String): Boolean {
        // сравнение идёт по буферу; если конец буфера близко, дочитываем посимвольно
        for (i in expected.indices) {
            if (position + i >= limit) return tryConsumeSlow(expected)
            if (buffer[position + i] != expected[i]) return false
        }
        position += expected.length
        return true
    }

    private fun tryConsumeSlow(expected: String): Boolean {
        // хвост буфера: переносим остаток в начало и дочитываем
        val rest = limit - position
        buffer.copyInto(buffer, 0, position, position + rest)
        position = 0
        limit = rest
        while (limit < expected.length) {
            val n = reader.read(buffer, limit, buffer.size - limit)
            if (n <= 0) break
            limit += n
        }
        if (limit < expected.length) return false
        for (i in expected.indices) if (buffer[i] != expected[i]) return false
        position = expected.length
        return true
    }

    private fun skipUntil(terminator: String) = readUntil(terminator, null)

    private val scratch = StringBuilder()

    private fun readUntil(terminator: String, out: StringBuilder?) {
        val sink = out ?: scratch.also { it.setLength(0) }
        val last = terminator.last()
        while (true) {
            val c = read()
            if (c == -1) return
            sink.append(c.toChar())
            if (c.toChar() == last && sink.endsWith(terminator)) {
                sink.setLength(sink.length - terminator.length)
                return
            }
            // пропускаемое содержимое не копим: достаточно хвоста длиной с признак конца
            if (out == null && sink.length > 1024) {
                val tail = sink.substring(sink.length - terminator.length)
                sink.setLength(0)
                sink.append(tail)
            }
        }
    }

    /** Пропускает <!DOCTYPE …> вместе с внутренним подмножеством в квадратных скобках. */
    private fun skipDeclaration() {
        var depth = 0
        while (true) {
            when (read()) {
                -1 -> return
                '['.code -> depth++
                ']'.code -> depth--
                '>'.code -> if (depth <= 0) return
            }
        }
    }

    private fun decodeEntities(source: StringBuilder): String {
        if (source.indexOf("&") < 0) return source.toString()
        val out = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val c = source[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val end = source.indexOf(";", i)
            if (end < 0 || end - i > 10) {
                out.append(c)
                i++
                continue
            }
            val entity = source.substring(i + 1, end)
            val replacement: String? = when {
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity.startsWith("#x") || entity.startsWith("#X") -> codePoint(entity.substring(2).toIntOrNull(16))
                entity.startsWith("#") -> codePoint(entity.substring(1).toIntOrNull())
                else -> null
            }
            if (replacement == null) {
                out.append(c)
                i++
            } else {
                out.append(replacement)
                i = end + 1
            }
        }
        return out.toString()
    }

    private fun codePoint(value: Int?): String? {
        if (value == null || value == 0 || value < 0 || value > 0x10FFFF) return null
        if (value in 0xD800..0xDFFF) return null
        return if (value <= 0xFFFF) {
            value.toChar().toString()
        } else {
            val shifted = value - 0x10000
            charArrayOf(((shifted shr 10) + 0xD800).toChar(), ((shifted and 0x3FF) + 0xDC00).toChar()).concatToString()
        }
    }
}
