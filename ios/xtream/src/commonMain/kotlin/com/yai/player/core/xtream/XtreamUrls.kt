// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xtream

import com.yai.player.core.common.TextUtil
import com.yai.player.core.common.ZoneId
import com.yai.player.core.common.pad2
import com.yai.player.core.common.pad4
import com.yai.player.core.model.XtreamSource

/** Адреса Xtream Codes: API и потоки. */
object XtreamUrls {

    /**
     * Приводит введённый адрес к виду «протокол://сервер:порт[/префикс]».
     * Понимает адреса с player_api.php, get.php, xmltv.php и лишними косыми чертами.
     */
    fun normalizeBase(input: String): String {
        var url = input.trim()
        if (!url.contains("://")) url = "http://$url"
        url = url.substringBefore('?').substringBefore('#').trimEnd('/')
        val lastSegment = url.substringAfterLast('/')
        if (lastSegment.endsWith(".php", ignoreCase = true) && url.count { it == '/' } > 2) {
            url = url.substringBeforeLast('/')
        }
        return url.trimEnd('/')
    }

    /**
     * Достаёт сервер, логин и пароль из ссылки на плейлист вида
     * http://host:port/get.php?username=U&password=P&type=m3u_plus
     */
    fun sourceFromPlaylistUrl(id: String, name: String, playlistUrl: String): XtreamSource? {
        val trimmed = playlistUrl.trim()
        val q = trimmed.indexOf('?')
        if (q < 0) return null
        val query = trimmed.substring(q + 1).substringBefore('#')
        val params = query.split('&').mapNotNull {
            val eq = it.indexOf('=')
            if (eq <= 0) null else it.substring(0, eq) to TextUtil.urlDecode(it.substring(eq + 1).replace('+', ' '))
        }.toMap()
        val user = params["username"]?.takeIf { it.isNotEmpty() } ?: return null
        val pass = params["password"]?.takeIf { it.isNotEmpty() } ?: return null
        return XtreamSource(id, name, normalizeBase(playlistUrl), user, pass)
    }

    fun api(source: XtreamSource, action: String? = null, params: List<Pair<String, String>> = emptyList()): String {
        val all = ArrayList<Pair<String, String>>()
        all += "username" to source.username
        all += "password" to source.password
        if (action != null) all += "action" to action
        all += params
        return normalizeBase(source.baseUrl) + "/player_api.php?" + TextUtil.query(all)
    }

    private fun credentials(source: XtreamSource) =
        TextUtil.urlEncode(source.username) + "/" + TextUtil.urlEncode(source.password)

    fun live(source: XtreamSource, streamId: String): String {
        val format = if (source.liveFormat.equals("m3u8", ignoreCase = true)) "m3u8" else "ts"
        return "${normalizeBase(source.baseUrl)}/live/${credentials(source)}/$streamId.$format"
    }

    fun movie(source: XtreamSource, streamId: String, extension: String?): String =
        "${normalizeBase(source.baseUrl)}/movie/${credentials(source)}/$streamId.${extension?.takeIf { it.isNotBlank() } ?: "mp4"}"

    fun episode(source: XtreamSource, episodeId: String, extension: String?): String =
        "${normalizeBase(source.baseUrl)}/series/${credentials(source)}/$episodeId.${extension?.takeIf { it.isNotBlank() } ?: "mp4"}"

    /** Архив: время начала указывается в часовом поясе сервера, длительность — в минутах. */
    fun timeshift(source: XtreamSource, streamId: String, startEpochSeconds: Long, durationSeconds: Long, serverZone: ZoneId): String {
        val minutes = ((durationSeconds + 59) / 60).coerceAtLeast(1)
        val t = serverZone.localDateTime(startEpochSeconds * 1000)
        val start = "${pad4(t.year)}-${pad2(t.month)}-${pad2(t.day)}:${pad2(t.hour)}-${pad2(t.minute)}"
        return "${normalizeBase(source.baseUrl)}/timeshift/${credentials(source)}/$minutes/$start/$streamId.ts"
    }

    fun xmltv(source: XtreamSource): String =
        normalizeBase(source.baseUrl) + "/xmltv.php?" + TextUtil.query(listOf("username" to source.username, "password" to source.password))
}
