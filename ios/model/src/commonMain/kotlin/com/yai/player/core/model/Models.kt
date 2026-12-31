// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.model

/** Тип содержимого: прямой эфир, фильмы или сериалы. */
enum class ContentKind { LIVE, MOVIE, SERIES }

/** Источник, из которого плеер получает каналы и видео. */
sealed interface Source {
    val id: String
    val name: String
}

/** Плейлист M3U/M3U8 по ссылке. */
data class M3uSource(
    override val id: String,
    override val name: String,
    val url: String,
    /** Дополнительные адреса телепрограммы; адреса из шапки плейлиста добавляются к ним. */
    val epgUrls: List<String> = emptyList(),
    val userAgent: String? = null,
    /** Кодировка, если плейлист не в UTF-8 (определяется построчно). */
    val fallbackCharset: String = "windows-1251",
) : Source

/** Доступ по Xtream Codes API (адрес сервера + логин + пароль). */
data class XtreamSource(
    override val id: String,
    override val name: String,
    val baseUrl: String,
    val username: String,
    val password: String,
    /** Формат прямого эфира: "ts" или "m3u8". */
    val liveFormat: String = "ts",
    val userAgent: String? = null,
) : Source

/** Портал Stalker/Ministra. Достаточно адреса и MAC либо адреса, логина и пароля. */
data class StalkerSource(
    override val id: String,
    override val name: String,
    val portalUrl: String,
    /** MAC вида 00:1A:79:XX:XX:XX. Если null, он детерминированно выводится из логина. */
    val mac: String? = null,
    val login: String? = null,
    val password: String? = null,
    val serialNumber: String? = null,
    val deviceId: String? = null,
    val deviceId2: String? = null,
    val signature: String? = null,
    val timezone: String = "Europe/Kiev",
    val language: String = "ru",
    /** Модель приставки, которой представляемся порталу: «MAG250», «MAG322»… Если null — MAG250. */
    val model: String? = null,
) : Source

data class Category(
    val id: String,
    val name: String,
    val kind: ContentKind,
    val parentId: String? = null,
    val adult: Boolean = false,
)

/** Вид архива (catch-up) у канала. */
enum class CatchupType {
    /** Готовый шаблон ссылки в [Catchup.source]. */
    DEFAULT,
    /** [Catchup.source] дописывается в конец ссылки на эфир. */
    APPEND,
    /** К ссылке на эфир добавляются utc и lutc. */
    SHIFT,
    /** Ссылки в стиле Flussonic (timeshift_abs / index-…m3u8). */
    FLUSSONIC,
    /** Архив Xtream Codes (timeshift). */
    XTREAM,
    /** Архив портала Stalker (tv_archive). */
    STALKER,
}

data class Catchup(
    val type: CatchupType,
    /** Глубина архива в днях; 0 — неизвестно. */
    val days: Int = 0,
    val source: String? = null,
)

/** Заголовки, с которыми нужно открывать поток. */
data class StreamHeaders(
    val userAgent: String? = null,
    val referer: String? = null,
    val extra: Map<String, String> = emptyMap(),
) {
    fun isEmpty(): Boolean = userAgent == null && referer == null && extra.isEmpty()

    /** Все заголовки одной картой (User-Agent и Referer включены). */
    fun asMap(): Map<String, String> = buildMap {
        putAll(extra)
        userAgent?.let { put("User-Agent", it) }
        referer?.let { put("Referer", it) }
    }

    companion object {
        val NONE = StreamHeaders()
    }
}

data class Channel(
    val id: String,
    val name: String,
    val number: Int? = null,
    val logo: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val categoryId: String? = null,
    val group: String? = null,
    /** Прямая ссылка на эфир (M3U, Xtream). У Stalker ссылка выдаётся через [SourceClient.streamLink]. */
    val url: String? = null,
    /** Команда портала Stalker (поле cmd). */
    val cmd: String? = null,
    val catchup: Catchup? = null,
    val headers: StreamHeaders = StreamHeaders.NONE,
    /** Свойства #KODIPROP (например, тип и ключи DRM). */
    val properties: Map<String, String> = emptyMap(),
    /** Сдвиг телепрограммы канала в минутах (tvg-shift). */
    val epgShiftMinutes: Int = 0,
    val adult: Boolean = false,
) {
    val hasArchive: Boolean get() = catchup != null
}

data class Movie(
    val id: String,
    val name: String,
    val categoryId: String? = null,
    val group: String? = null,
    val poster: String? = null,
    val plot: String? = null,
    val year: Int? = null,
    val rating: String? = null,
    val genre: String? = null,
    val durationSeconds: Long? = null,
    val containerExtension: String? = null,
    val url: String? = null,
    val cmd: String? = null,
    val addedEpochSeconds: Long? = null,
    val headers: StreamHeaders = StreamHeaders.NONE,
)

data class Series(
    val id: String,
    val name: String,
    val categoryId: String? = null,
    val group: String? = null,
    val poster: String? = null,
    val plot: String? = null,
    val year: Int? = null,
    val rating: String? = null,
    val genre: String? = null,
    /** Пусто, пока сезоны не загружены через [SourceClient.seriesDetails]. */
    val seasons: List<Season> = emptyList(),
)

data class Season(
    val number: Int,
    val name: String? = null,
    val id: String? = null,
    val episodes: List<Episode> = emptyList(),
)

data class Episode(
    val id: String,
    val seriesId: String,
    val season: Int,
    val number: Int,
    val title: String? = null,
    val plot: String? = null,
    val poster: String? = null,
    val durationSeconds: Long? = null,
    val containerExtension: String? = null,
    val url: String? = null,
    val cmd: String? = null,
    val headers: StreamHeaders = StreamHeaders.NONE,
)

/** Передача телепрограммы. Время — миллисекунды эпохи (UTC). */
data class Programme(
    val channelId: String,
    val title: String,
    val startMillis: Long,
    val stopMillis: Long,
    val description: String? = null,
    val category: String? = null,
    val icon: String? = null,
    /** Идентификатор передачи у источника (нужен для архива Stalker). */
    val id: String? = null,
    val hasArchive: Boolean = false,
)

/** Готовая ссылка на поток вместе с заголовками. */
data class StreamLink(
    val url: String,
    val headers: StreamHeaders = StreamHeaders.NONE,
)

/** Сведения о подписке. */
data class AccountInfo(
    /** true — подписка активна; null — источник этого не сообщает. */
    val active: Boolean?,
    val status: String? = null,
    /** Когда заканчивается подписка, миллисекунды эпохи; null — неизвестно или без срока. */
    val expiresAtMillis: Long? = null,
    /** true — источник явно сообщил, что срок не ограничен. */
    val unlimited: Boolean = false,
    val trial: Boolean = false,
    val maxConnections: Int? = null,
    val activeConnections: Int? = null,
    val tariff: String? = null,
    val serverTimezone: String? = null,
) {
    /** Сколько полных дней осталось; null — неизвестно или без срока. */
    fun daysLeft(nowMillis: Long): Long? =
        expiresAtMillis?.let { ((it - nowMillis).coerceAtLeast(0)) / 86_400_000L }
}

/** Что именно нужно воспроизвести. */
sealed interface StreamRequest {
    data class Live(val channel: Channel) : StreamRequest

    /** Архив канала: начало (секунды эпохи) и длительность в секундах. */
    data class Archive(
        val channel: Channel,
        val startEpochSeconds: Long,
        val durationSeconds: Long,
        /** Передача из телепрограммы (обязательна для архива Stalker). */
        val programme: Programme? = null,
    ) : StreamRequest

    data class MovieStream(val movie: Movie) : StreamRequest
    data class EpisodeStream(val episode: Episode) : StreamRequest
}
