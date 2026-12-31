// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.common.BufferedByteInput
import com.yai.player.core.common.ByteInput
import com.yai.player.core.common.CharsetCodec
import com.yai.player.core.common.DecodingCharInput
import com.yai.player.core.common.ZoneId
import com.yai.player.core.common.gunzip

data class XmltvChannel(
    val id: String,
    val displayNames: List<String>,
    val icon: String? = null,
)

data class XmltvProgramme(
    val channelId: String,
    val startMillis: Long,
    /** null — в файле нет времени окончания. */
    val stopMillis: Long?,
    val title: String,
    val description: String? = null,
    val category: String? = null,
    val icon: String? = null,
)

data class XmltvStats(val channels: Int, val programmes: Int, val skipped: Int)

/**
 * Потоковый разбор XMLTV. Файл может быть сжат gzip — это определяется по первым байтам.
 * Передачи отдаются по одной, память не растёт вместе с размером файла.
 */
object XmltvParser {
    /**
     * @param shiftMillis сдвиг всех времён (например, +3 часа = 10 800 000)
     * @param defaultZone пояс для времён, записанных без пояса
     */
    fun parse(
        input: ByteInput,
        shiftMillis: Long = 0,
        defaultZone: ZoneId = ZoneId.UTC,
        onChannel: (XmltvChannel) -> Unit = {},
        onProgramme: (XmltvProgramme) -> Unit,
    ): XmltvStats {
        val scanner = XmlScanner(open(input))
        var channels = 0
        var programmes = 0
        var skipped = 0
        val text = StringBuilder()

        var channelId: String? = null
        val names = ArrayList<String>()
        var channelIcon: String? = null

        var inProgramme = false
        var pChannel: String? = null
        var pStart: Long? = null
        var pStop: Long? = null
        var title: String? = null
        var description: String? = null
        var category: String? = null
        var icon: String? = null

        while (true) {
            when (scanner.next()) {
                XmlScanner.Event.EOF -> break
                XmlScanner.Event.TEXT -> if (channelId != null || inProgramme) text.append(scanner.text)
                XmlScanner.Event.START -> {
                    text.setLength(0)
                    when (scanner.name) {
                        "channel" -> {
                            channelId = scanner.attributes["id"]?.trim()
                            names.clear()
                            channelIcon = null
                        }
                        "programme" -> {
                            inProgramme = true
                            pChannel = scanner.attributes["channel"]?.trim()
                            pStart = parseTime(scanner.attributes["start"], defaultZone)
                            pStop = parseTime(scanner.attributes["stop"], defaultZone)
                            title = null
                            description = null
                            category = null
                            icon = null
                        }
                        "icon" -> {
                            val src = scanner.attributes["src"]?.trim()?.takeIf { it.isNotEmpty() }
                            if (inProgramme) icon = icon ?: src else if (channelId != null) channelIcon = channelIcon ?: src
                        }
                    }
                }
                XmlScanner.Event.END -> {
                    val value = text.toString().trim()
                    text.setLength(0)
                    when (scanner.name) {
                        "display-name" -> if (channelId != null && value.isNotEmpty()) names += value
                        "title" -> if (inProgramme && title == null && value.isNotEmpty()) title = value
                        "desc" -> if (inProgramme && description == null && value.isNotEmpty()) description = value
                        "category" -> if (inProgramme && category == null && value.isNotEmpty()) category = value
                        "channel" -> {
                            val id = channelId
                            if (!id.isNullOrEmpty()) {
                                onChannel(XmltvChannel(id, names.toList(), channelIcon))
                                channels++
                            } else {
                                skipped++
                            }
                            channelId = null
                        }
                        "programme" -> {
                            val ch = pChannel
                            val start = pStart
                            if (inProgramme && !ch.isNullOrEmpty() && start != null && (pStop == null || pStop!! > start)) {
                                onProgramme(
                                    XmltvProgramme(ch, start + shiftMillis, pStop?.let { it + shiftMillis }, title.orEmpty(), description, category, icon),
                                )
                                programmes++
                            } else {
                                skipped++
                            }
                            inProgramme = false
                        }
                    }
                }
            }
        }
        return XmltvStats(channels, programmes, skipped)
    }

    /** Открывает поток: распаковывает gzip, определяет кодировку по BOM и по заголовку XML. */
    private fun open(input: ByteInput): DecodingCharInput {
        var stream = BufferedByteInput(input, 64 * 1024)
        stream.mark(2)
        val b0 = stream.read()
        val b1 = stream.read()
        stream.reset()
        if (b0 == 0x1F && b1 == 0x8B) stream = BufferedByteInput(gunzip(stream), 64 * 1024)

        stream.mark(256)
        val head = ByteArray(200)
        var n = 0
        while (n < head.size) {
            val r = stream.read(head, n, head.size - n)
            if (r <= 0) break
            n += r
        }
        stream.reset()
        val u = { i: Int -> if (i < n) head[i].toInt() and 0xFF else -1 }
        val charset: String = when {
            u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF -> {
                stream.skip(3)
                "utf-8"
            }
            u(0) == 0xFF && u(1) == 0xFE -> "utf-16le"
            u(0) == 0xFE && u(1) == 0xFF -> "utf-16be"
            else -> {
                val declaration = CharsetCodec.decode(head, 0, n, "iso-8859-1")
                val name = Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._\\-]+)[\"']").find(declaration)?.groupValues?.get(1)
                CharsetCodec.canonical(name)
            }
        }
        return DecodingCharInput(stream, charset)
    }

    /**
     * Время XMLTV: «20231114220000 +0300», «202311142200», «20231114220000 UTC».
     * Без пояса считается временем в [defaultZone]. Возвращает миллисекунды эпохи или null.
     */
    fun parseTime(text: String?, defaultZone: ZoneId = ZoneId.UTC): Long? {
        val raw = text?.trim() ?: return null
        var i = 0
        while (i < raw.length && raw[i].isDigit()) i++
        val digits = raw.substring(0, i)
        if (digits.length < 8) return null
        fun part(from: Int, to: Int, default: Int) = if (digits.length >= to) digits.substring(from, to).toInt() else default
        val year = part(0, 4, 0)
        val month = part(4, 6, 1)
        val day = part(6, 8, 1)
        val hour = part(8, 10, 0)
        val minute = part(10, 12, 0)
        val second = part(12, 14, 0)
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        val zoneText = raw.substring(i).trim()
        val zone: ZoneId = when {
            zoneText.isEmpty() -> defaultZone
            zoneText.equals("Z", ignoreCase = true) || zoneText.equals("UTC", ignoreCase = true) || zoneText.equals("GMT", ignoreCase = true) -> ZoneId.UTC
            else -> offset(zoneText) ?: return null
        }
        return try {
            zone.epochMillis(year, month, day, hour, minute, second)
        } catch (e: Exception) {
            null
        }
    }

    private fun offset(text: String): ZoneId? {
        val sign = when (text[0]) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        val digits = text.substring(1).replace(":", "")
        if (digits.length !in 2..4 || !digits.all { it.isDigit() }) return null
        val hours = digits.substring(0, 2).toInt()
        val minutes = if (digits.length == 4) digits.substring(2, 4).toInt() else 0
        if (hours > 18 || minutes > 59) return null
        return ZoneId.ofOffsetSeconds(sign * (hours * 3600 + minutes * 60))
    }
}
