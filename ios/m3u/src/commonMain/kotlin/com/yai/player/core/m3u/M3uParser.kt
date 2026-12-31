// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.JsonX
import com.yai.player.core.common.str
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.common.ByteInput
import com.yai.player.core.common.TextUtil
import kotlinx.serialization.json.JsonObject

/** Шапка плейлиста (#EXTM3U). */
data class M3uHeader(
    /** Адреса телепрограммы из url-tvg / x-tvg-url. */
    val epgUrls: List<String> = emptyList(),
    /** Все атрибуты шапки, ключи в нижнем регистре. */
    val attributes: Map<String, String> = emptyMap(),
)

/** Одна запись плейлиста: #EXTINF со всеми относящимися к ней строками и ссылкой. */
data class M3uEntry(
    val name: String,
    val durationSeconds: Long,
    /** Атрибуты #EXTINF, ключи в нижнем регистре. */
    val attributes: Map<String, String>,
    /** Группа: group-title, а если его нет — #EXTGRP. */
    val group: String?,
    val url: String,
    /** Параметры #EXTVLCOPT, ключи в нижнем регистре. */
    val vlcOptions: Map<String, String> = emptyMap(),
    /** Свойства #KODIPROP. */
    val kodiProps: Map<String, String> = emptyMap(),
    /** Заголовки из #EXTHTTP и из хвоста ссылки вида url|User-Agent=…&Referer=… */
    val httpHeaders: Map<String, String> = emptyMap(),
    val lineNumber: Int = 0,
)

data class M3uStats(val entries: Int, val skippedLines: Int, val totalLines: Int)

/**
 * Потоковый разбор M3U/M3U8: записи отдаются в [parse] по одной,
 * файл целиком в памяти не держится.
 */
object M3uParser {
    private val urlLike = Regex("^[A-Za-z][A-Za-z0-9+.\\-]*:.+")

    fun parse(
        input: ByteInput,
        fallbackCharset: String = "windows-1251",
        onHeader: (M3uHeader) -> Unit = {},
        onEntry: (M3uEntry) -> Unit,
    ): M3uStats {
        val reader = M3uLineReader(input, fallbackCharset)
        var lineNumber = 0
        var entries = 0
        var skipped = 0

        var pending: PendingInfo? = null
        var extGroup: String? = null
        val vlc = LinkedHashMap<String, String>()
        val kodi = LinkedHashMap<String, String>()
        val http = LinkedHashMap<String, String>()

        fun reset() {
            pending = null
            extGroup = null
            vlc.clear()
            kodi.clear()
            http.clear()
        }

        while (true) {
            val raw = reader.readLine() ?: break
            lineNumber++
            val line = raw.trim().trim('﻿')
            if (line.isEmpty()) continue

            if (line[0] == '#') {
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> onHeader(parseHeader(line))
                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        if (pending != null) skipped++ // у предыдущей записи не оказалось ссылки
                        reset()
                        pending = parseExtInf(line.substring(8))
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) ->
                        extGroup = line.substring(8).trim().takeIf { it.isNotEmpty() }
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) ->
                        keyValue(line.substring(11))?.let { (k, v) -> vlc[k.lowercase()] = v }
                    line.startsWith("#KODIPROP:", ignoreCase = true) ->
                        keyValue(line.substring(10))?.let { (k, v) -> kodi[k] = v }
                    line.startsWith("#EXTHTTP:", ignoreCase = true) -> parseExtHttp(line.substring(9), http)
                    // остальные строки с # — комментарии
                }
                continue
            }

            val isUrl = urlLike.matches(line) || line.startsWith("/") || line.startsWith("\\\\")
            if (!isUrl) {
                skipped++ // битая строка: ни тег, ни ссылка
                continue
            }

            val (url, pipeHeaders) = splitPipeHeaders(line)
            val info = pending
            val headers = if (pipeHeaders.isEmpty() && http.isEmpty()) emptyMap() else LinkedHashMap(http).apply { putAll(pipeHeaders) }
            val name = info?.name?.takeIf { it.isNotEmpty() }
                ?: info?.attributes?.get("tvg-name")?.takeIf { it.isNotEmpty() }
                ?: nameFromUrl(url)
            onEntry(
                M3uEntry(
                    name = name,
                    durationSeconds = info?.duration ?: -1,
                    attributes = info?.attributes ?: emptyMap(),
                    group = info?.attributes?.get("group-title")?.takeIf { it.isNotBlank() } ?: extGroup,
                    url = url,
                    vlcOptions = if (vlc.isEmpty()) emptyMap() else LinkedHashMap(vlc),
                    kodiProps = if (kodi.isEmpty()) emptyMap() else LinkedHashMap(kodi),
                    httpHeaders = headers,
                    lineNumber = lineNumber,
                ),
            )
            entries++
            reset()
        }
        if (pending != null) skipped++
        return M3uStats(entries, skipped, lineNumber)
    }

    internal class PendingInfo(val duration: Long, val attributes: Map<String, String>, val name: String)

    internal fun parseHeader(line: String): M3uHeader {
        val attrs = parseAttributes(line.substring(7), stopAtComma = false).first
        val urls = listOfNotNull(attrs["url-tvg"], attrs["x-tvg-url"], attrs["tvg-url"])
            .flatMap { it.split(',', ';', ' ') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return M3uHeader(urls, attrs)
    }

    /** Разбор части после «#EXTINF:» — длительность, атрибуты, название. */
    internal fun parseExtInf(body: String): PendingInfo {
        var i = 0
        while (i < body.length && body[i] != ' ' && body[i] != '\t' && body[i] != ',') i++
        val duration = body.substring(0, i).trim().toDoubleOrNull()?.toLong() ?: -1
        val (attrs, nameStart) = parseAttributes(body.substring(i), stopAtComma = true)
        val rest = body.substring(i)
        val name = when {
            nameStart in 0..rest.length -> rest.substring(nameStart).trim()
            attrs.isEmpty() -> rest.trim() // «#EXTINF:-1 Название» без запятой
            else -> ""
        }
        return PendingInfo(duration, attrs, name)
    }

    /**
     * Читает пары key="value" / key=value. Возвращает атрибуты и позицию начала названия
     * (после запятой вне кавычек) либо -1, если запятой нет.
     */
    private fun parseAttributes(text: String, stopAtComma: Boolean): Pair<Map<String, String>, Int> {
        val attrs = LinkedHashMap<String, String>()
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c == ' ' || c == '\t') {
                i++
                continue
            }
            if (c == ',' && stopAtComma) return attrs to i + 1
            // ключ
            val keyStart = i
            while (i < n && (text[i].isLetterOrDigit() || text[i] == '-' || text[i] == '_' || text[i] == '.')) i++
            if (i == keyStart || i >= n || text[i] != '=') {
                // не атрибут: дальше до запятой идёт мусор, после запятой — название
                if (!stopAtComma) {
                    i = if (i == keyStart) i + 1 else i
                    continue
                }
                val comma = text.indexOf(',', i)
                return attrs to if (comma >= 0) comma + 1 else -1
            }
            val key = text.substring(keyStart, i).lowercase()
            i++ // '='
            val value: String
            if (i < n && (text[i] == '"' || text[i] == '\'')) {
                val quote = text[i]
                val end = text.indexOf(quote, i + 1)
                if (end < 0) {
                    // кавычка не закрыта: значение — до запятой либо до конца строки
                    val comma = if (stopAtComma) text.indexOf(',', i + 1) else -1
                    value = text.substring(i + 1, if (comma >= 0) comma else n)
                    attrs[key] = value.trim()
                    return attrs to if (comma >= 0) comma + 1 else -1
                }
                value = text.substring(i + 1, end)
                i = end + 1
            } else {
                val start = i
                while (i < n && text[i] != ' ' && text[i] != '\t' && !(stopAtComma && text[i] == ',')) i++
                value = text.substring(start, i)
            }
            attrs[key] = value.trim()
        }
        return attrs to -1
    }

    private fun keyValue(text: String): Pair<String, String>? {
        val eq = text.indexOf('=')
        if (eq <= 0) return null
        val key = text.substring(0, eq).trim()
        val value = text.substring(eq + 1).trim().removeSurrounding("\"")
        return if (key.isEmpty()) null else key to value
    }

    private fun parseExtHttp(text: String, into: MutableMap<String, String>) {
        try {
            val obj = JsonX.parse(text) as? JsonObject ?: return
            for ((k, v) in obj) v.str()?.let { into[k] = it }
        } catch (e: ProtocolException) {
            // битый #EXTHTTP пропускаем
        }
    }

    /** Отделяет заголовки в стиле Kodi: http://host/a.m3u8|User-Agent=X&Referer=Y */
    internal fun splitPipeHeaders(line: String): Pair<String, Map<String, String>> {
        val pipe = line.indexOf('|')
        if (pipe <= 0) return line to emptyMap()
        val tail = line.substring(pipe + 1)
        if (!tail.contains('=')) return line to emptyMap()
        return line.substring(0, pipe).trim() to parseHeaderList(tail)
    }

    internal fun parseHeaderList(text: String): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        for (part in text.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val value = part.substring(eq + 1).trim()
            headers[part.substring(0, eq).trim()] = try {
                TextUtil.urlDecode(value)
            } catch (e: Exception) {
                value
            }
        }
        return headers
    }

    private fun nameFromUrl(url: String): String {
        val path = url.substringBefore('?').trimEnd('/')
        return path.substringAfterLast('/').substringBeforeLast('.').ifEmpty { url }
    }
}
