// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.ProtocolException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Источник символов для потокового разбора (обёртка над сетевым ответом, файлом, строкой). */
fun interface CharSource {
    /** Читает до [length] символов в [buffer]; 0 или меньше — данных больше нет. */
    fun read(buffer: CharArray, offset: Int, length: Int): Int
}

/**
 * Потоковый разбор JSON: документ читается по мере поступления и целиком в памяти не держится.
 * Нужен для больших ответов — списков на сотни тысяч записей и телепрограммы на неделю.
 *
 * Пользоваться можно на двух уровнях:
 * - пошагово: [beginObject] / [nextName] / [hasNext] / [skipValue] / [readElement];
 * - готовым обходом [forEachIn]: дойти до нужного списка и получить его элементы по одному.
 *
 * Отдельные элементы выдаются как обычные [JsonElement], поэтому весь остальной код
 * (`at`, `str`, `int`, `list`) работает с ними как раньше.
 */
class JsonStreamReader(private val source: CharSource) {
    enum class Token { BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY, NAME, STRING, NUMBER, BOOLEAN, NULL, END }

    private val buffer = CharArray(8192)
    private var position = 0
    private var limit = 0
    private var consumed = 0L
    private val text = StringBuilder()

    // стек вложенности: true — объект, false — массив
    private var stack = BooleanArray(32)
    private var needComma = BooleanArray(32)
    private var depth = 0
    private var expectName = false
    private var peeked: Token? = null
    private var head: StringBuilder? = StringBuilder()

    constructor(text: String) : this(StringSource(text))

    private class StringSource(private val text: String) : CharSource {
        private var at = 0
        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
            if (at >= text.length) return -1
            val n = minOf(length, text.length - at)
            text.toCharArray(buffer, offset, at, at + n)
            at += n
            return n
        }
    }

    private fun fill(): Boolean {
        val n = source.read(buffer, 0, buffer.size)
        if (n <= 0) return false
        // начало документа запоминается: по нему видно, что сервер прислал не JSON, а текст ошибки
        head?.let { h ->
            if (h.length < HEAD_LENGTH) h.appendRange(buffer, 0, minOf(n, HEAD_LENGTH - h.length)) else head = null
        }
        consumed += position
        position = 0
        limit = n
        return true
    }

    private fun readChar(): Int {
        if (position >= limit && !fill()) return -1
        return buffer[position++].code
    }

    private fun peekChar(): Int {
        if (position >= limit && !fill()) return -1
        return buffer[position].code
    }

    private fun skipSpace(): Int {
        while (true) {
            val c = peekChar()
            if (c == -1) return -1
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0xFEFF) position++ else return c
        }
    }

    private fun fail(message: String): Nothing {
        val start = head?.toString() ?: ""
        val shown = if (consumed + position <= HEAD_LENGTH && start.isNotEmpty()) ": " + start.trim().take(160) else ""
        throw ProtocolException("$message at character ${consumed + position}$shown")
    }

    /** Что идёт дальше, не продвигаясь по документу. */
    fun peek(): Token {
        peeked?.let { return it }
        val token = scan()
        peeked = token
        return token
    }

    private fun scan(): Token {
        var c = skipSpace()
        if (depth > 0) {
            val inObject = stack[depth - 1]
            if (c == (if (inObject) '}' else ']').code) return if (inObject) Token.END_OBJECT else Token.END_ARRAY
            if (needComma[depth - 1] && !(inObject && !expectName)) {
                if (c != ','.code) fail("Expected ',' in JSON")
                position++
                c = skipSpace()
            }
            if (inObject && expectName) {
                if (c != '"'.code) fail("Expected a field name in JSON")
                return Token.NAME
            }
        } else if (c == -1) {
            return Token.END
        }
        return when (c) {
            -1 -> fail("Unexpected end of JSON")
            '{'.code -> Token.BEGIN_OBJECT
            '['.code -> Token.BEGIN_ARRAY
            '"'.code -> Token.STRING
            't'.code, 'f'.code -> Token.BOOLEAN
            'n'.code -> Token.NULL
            else -> if (c == '-'.code || (c >= '0'.code && c <= '9'.code)) Token.NUMBER else fail("Response is not JSON")
        }
    }

    private fun push(isObject: Boolean) {
        if (depth >= MAX_DEPTH) fail("JSON is nested too deeply")
        if (depth == stack.size) {
            stack = stack.copyOf(depth * 2)
            needComma = needComma.copyOf(depth * 2)
        }
        stack[depth] = isObject
        needComma[depth] = false
        depth++
        expectName = isObject
    }

    /** Отмечает, что очередное значение прочитано. */
    private fun valueDone() {
        if (depth > 0) {
            needComma[depth - 1] = true
            expectName = stack[depth - 1]
        }
    }

    private fun expect(token: Token) {
        val actual = peek()
        if (actual != token) fail("Expected $token but found $actual in JSON")
        peeked = null
    }

    fun beginObject() {
        expect(Token.BEGIN_OBJECT)
        position++
        push(true)
    }

    fun endObject() {
        expect(Token.END_OBJECT)
        position++
        depth--
        valueDone()
    }

    fun beginArray() {
        expect(Token.BEGIN_ARRAY)
        position++
        push(false)
    }

    fun endArray() {
        expect(Token.END_ARRAY)
        position++
        depth--
        valueDone()
    }

    /** Есть ли ещё элементы в текущем объекте или массиве. */
    fun hasNext(): Boolean {
        val token = peek()
        return token != Token.END_OBJECT && token != Token.END_ARRAY && token != Token.END
    }

    fun nextName(): String {
        expect(Token.NAME)
        val name = readString()
        if (skipSpace() != ':'.code) fail("Expected ':' in JSON")
        position++
        expectName = false
        return name
    }

    fun nextString(): String {
        expect(Token.STRING)
        val value = readString()
        valueDone()
        return value
    }

    private fun readString(): String {
        position++ // открывающая кавычка
        text.setLength(0)
        while (true) {
            // быстрый проход по буферу до кавычки или обратной черты
            val start = position
            while (position < limit && buffer[position] != '"' && buffer[position] != '\\') position++
            text.appendRange(buffer, start, position)
            if (position >= limit) {
                if (!fill()) fail("Unterminated string in JSON")
                continue
            }
            val c = buffer[position++]
            if (c == '"') return text.toString()
            when (val e = readChar()) {
                -1 -> fail("Unterminated string in JSON")
                'n'.code -> text.append('\n')
                'r'.code -> text.append('\r')
                't'.code -> text.append('\t')
                'b'.code -> text.append('\b')
                'f'.code -> text.append('\u000C')
                'u'.code -> {
                    var code = 0
                    for (i in 0 until 4) {
                        val h = readChar()
                        val digit = when {
                            h >= '0'.code && h <= '9'.code -> h - '0'.code
                            h >= 'a'.code && h <= 'f'.code -> h - 'a'.code + 10
                            h >= 'A'.code && h <= 'F'.code -> h - 'A'.code + 10
                            else -> fail("Bad \\u escape in JSON")
                        }
                        code = code * 16 + digit
                    }
                    text.append(code.toChar())
                }
                else -> text.append(e.toChar())
            }
        }
    }

    private fun readLiteral(): String {
        text.setLength(0)
        while (true) {
            val c = peekChar()
            if (c == -1 || c == ','.code || c == '}'.code || c == ']'.code || c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) break
            if (text.length > 64) fail("Bad literal in JSON")
            text.append(c.toChar())
            position++
        }
        return text.toString()
    }

    /** Пропускает очередное значение целиком, каким бы большим оно ни было. */
    fun skipValue() {
        var level = 0
        do {
            when (peek()) {
                Token.BEGIN_OBJECT -> {
                    beginObject()
                    level++
                }
                Token.BEGIN_ARRAY -> {
                    beginArray()
                    level++
                }
                Token.END_OBJECT -> {
                    endObject()
                    level--
                }
                Token.END_ARRAY -> {
                    endArray()
                    level--
                }
                Token.NAME -> nextName()
                Token.STRING -> {
                    // строку можно не собирать: просто доходим до закрывающей кавычки
                    peeked = null
                    position++
                    while (true) {
                        while (position < limit && buffer[position] != '"' && buffer[position] != '\\') position++
                        if (position >= limit) {
                            if (!fill()) fail("Unterminated string in JSON")
                            continue
                        }
                        if (buffer[position++] == '"') break
                        if (readChar() == -1) fail("Unterminated string in JSON")
                    }
                    valueDone()
                }
                Token.NUMBER, Token.BOOLEAN, Token.NULL -> {
                    peeked = null
                    readLiteral()
                    valueDone()
                }
                Token.END -> fail("Unexpected end of JSON")
            }
        } while (level > 0)
    }

    /** Читает очередное значение целиком в память как [JsonElement]. Для отдельных записей, не для всего ответа. */
    fun readElement(): JsonElement = when (peek()) {
        Token.BEGIN_OBJECT -> {
            beginObject()
            val map = LinkedHashMap<String, JsonElement>()
            while (hasNext()) {
                val name = nextName()
                map[name] = readElement()
            }
            endObject()
            JsonObject(map)
        }
        Token.BEGIN_ARRAY -> {
            beginArray()
            val list = ArrayList<JsonElement>()
            while (hasNext()) list += readElement()
            endArray()
            JsonArray(list)
        }
        Token.STRING -> JsonPrimitive(nextString())
        Token.NUMBER -> {
            peeked = null
            val literal = readLiteral()
            valueDone()
            literal.toLongOrNull()?.let { JsonPrimitive(it) } ?: literal.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: fail("Bad number in JSON")
        }
        Token.BOOLEAN -> {
            peeked = null
            val literal = readLiteral()
            valueDone()
            when (literal) {
                "true" -> JsonPrimitive(true)
                "false" -> JsonPrimitive(false)
                else -> fail("Bad literal in JSON")
            }
        }
        Token.NULL -> {
            peeked = null
            if (readLiteral() != "null") fail("Bad literal in JSON")
            valueDone()
            JsonNull
        }
        Token.NAME, Token.END_OBJECT, Token.END_ARRAY, Token.END -> fail("Unexpected ${peek()} in JSON")
    }

    /**
     * Доходит до значения по пути [path] (имена полей вложенных объектов) и отдаёт его элементы по одному:
     * для массива — элементы (ключ null), для объекта — пары «имя поля → значение».
     * Остальные поля пропускаются без разбора. Если по пути оказалось не то (false, null, строка) — ничего не отдаёт.
     *
     * @param onOther получает прочие поля объектов на пути (маленькие служебные значения рядом со списком);
     * если не нужен — они пропускаются
     * @return сколько элементов отдано
     */
    fun forEachIn(
        path: List<String> = emptyList(),
        onOther: ((name: String, value: JsonElement) -> Unit)? = null,
        onItem: (key: String?, value: JsonElement) -> Unit,
    ): Int {
        var level = 0
        var found = true
        // спуск по пути
        while (level < path.size) {
            if (peek() != Token.BEGIN_OBJECT) {
                found = false
                break
            }
            beginObject()
            var matched = false
            while (hasNext()) {
                val name = nextName()
                if (name == path[level]) {
                    matched = true
                    break
                }
                if (onOther != null) onOther(name, readElement()) else skipValue()
            }
            if (!matched) {
                found = false
                break
            }
            level++
        }
        var count = 0
        if (found) {
            when (peek()) {
                Token.BEGIN_ARRAY -> {
                    beginArray()
                    while (hasNext()) {
                        onItem(null, readElement())
                        count++
                    }
                    endArray()
                }
                Token.BEGIN_OBJECT -> {
                    beginObject()
                    while (hasNext()) {
                        val name = nextName()
                        onItem(name, readElement())
                        count++
                    }
                    endObject()
                }
                else -> skipValue()
            }
        }
        return count
    }

    private companion object {
        const val MAX_DEPTH = 128
        const val HEAD_LENGTH = 256
    }
}
