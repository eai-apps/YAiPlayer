// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.ZoneId
import com.yai.player.core.common.pad2
import com.yai.player.core.common.pad4
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType

/** Строит ссылку на архив передачи для канала из плейлиста. */
object CatchupUrlBuilder {
    private val xtreamLive = Regex("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\\d+)(?:\\.(ts|m3u8))?$")

    /**
     * @param liveUrl ссылка на прямой эфир
     * @param startEpochSeconds начало передачи
     * @param durationSeconds длительность
     * @param nowEpochSeconds текущее время
     * @param zone часовой пояс сервера (нужен только для архива Xtream)
     * @return ссылка на архив либо null, если построить её нельзя
     */
    fun build(
        liveUrl: String,
        catchup: Catchup,
        startEpochSeconds: Long,
        durationSeconds: Long,
        nowEpochSeconds: Long,
        zone: ZoneId = ZoneId.UTC,
    ): String? {
        val source = catchup.source?.takeIf { it.isNotBlank() }
        return when (catchup.type) {
            CatchupType.DEFAULT -> source?.let { fill(it, startEpochSeconds, durationSeconds, nowEpochSeconds) }
            CatchupType.APPEND -> source?.let { liveUrl + fill(it, startEpochSeconds, durationSeconds, nowEpochSeconds) }
            CatchupType.SHIFT -> {
                val separator = if (liveUrl.contains('?')) '&' else '?'
                "$liveUrl${separator}utc=$startEpochSeconds&lutc=$nowEpochSeconds"
            }
            CatchupType.FLUSSONIC ->
                if (source != null) fill(source, startEpochSeconds, durationSeconds, nowEpochSeconds)
                else flussonic(liveUrl, startEpochSeconds, durationSeconds)
            CatchupType.XTREAM -> xtream(liveUrl, startEpochSeconds, durationSeconds, zone)
            CatchupType.STALKER -> null
        }
    }

    /** Подставляет время в шаблон: ${start}, {utc}, ${end}, {utcend}, {lutc}, ${timestamp}, {duration}, ${offset}, {Y}{m}{d}{H}{M}{S}. */
    fun fill(template: String, start: Long, duration: Long, now: Long): String {
        val end = start + duration
        val t = ZoneId.UTC.localDateTime(start * 1000)
        var out = template
            .replace("\${start}", start.toString()).replace("{utc}", start.toString())
            .replace("\${end}", end.toString()).replace("{utcend}", end.toString())
            .replace("\${timestamp}", now.toString()).replace("{lutc}", now.toString())
            .replace("\${now}", now.toString())
            .replace("\${duration}", duration.toString()).replace("{duration}", duration.toString())
            .replace("\${offset}", (now - start).toString()).replace("{offset}", (now - start).toString())
            .replace("{Y}", pad4(t.year)).replace("{m}", pad2(t.month))
            .replace("{d}", pad2(t.day)).replace("{H}", pad2(t.hour))
            .replace("{M}", pad2(t.minute)).replace("{S}", pad2(t.second))
        // {duration:60} — длительность, делённая на число (например, в минутах)
        out = Regex("\\{duration:(\\d+)}").replace(out) { m ->
            val divider = m.groupValues[1].toLongOrNull()?.takeIf { it > 0 } ?: 1
            (duration / divider).toString()
        }
        return out
    }

    private fun flussonic(liveUrl: String, start: Long, duration: Long): String? {
        val query = liveUrl.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
        val path = liveUrl.substringBefore('?')
        val slash = path.lastIndexOf('/')
        if (slash < 0) return null
        val base = path.substring(0, slash + 1)
        val file = path.substring(slash + 1)
        return when {
            file.endsWith(".m3u8", ignoreCase = true) ->
                "$base${file.dropLast(5)}-$start-$duration.m3u8$query"
            file.equals("mpegts", ignoreCase = true) || file.endsWith(".ts", ignoreCase = true) ->
                "${base}timeshift_abs-$start.ts$query"
            else -> null
        }
    }

    private fun xtream(liveUrl: String, start: Long, duration: Long, zone: ZoneId): String? {
        val m = xtreamLive.find(liveUrl.substringBefore('?')) ?: return null
        val (host, user, pass, id) = m.destructured
        val minutes = ((duration + 59) / 60).coerceAtLeast(1)
        val t = zone.localDateTime(start * 1000)
        val time = "${pad4(t.year)}-${pad2(t.month)}-${pad2(t.day)}:${pad2(t.hour)}-${pad2(t.minute)}"
        return "$host/timeshift/$user/$pass/$minutes/$time/$id.ts"
    }
}
