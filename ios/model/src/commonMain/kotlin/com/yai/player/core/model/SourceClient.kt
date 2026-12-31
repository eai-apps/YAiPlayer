// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.model

/**
 * Единый интерфейс для любого источника (M3U, Xtream, Stalker).
 * Все методы приостанавливаемые и отменяются вместе с корутиной.
 */
interface SourceClient {
    val source: Source

    /** Проверка входа и срок подписки; null — источник таких сведений не даёт (M3U). */
    suspend fun accountInfo(): AccountInfo?

    suspend fun categories(kind: ContentKind): List<Category>

    /** Каналы; [categoryId] = null — все. */
    suspend fun channels(categoryId: String? = null): List<Channel>

    suspend fun movies(categoryId: String? = null): List<Movie>

    /** Сериалы без серий; сезоны и серии — через [seriesDetails]. */
    suspend fun series(categoryId: String? = null): List<Series>

    /** Сериал с заполненными сезонами и сериями. */
    suspend fun seriesDetails(series: Series): Series

    suspend fun streamLink(request: StreamRequest): StreamLink

    /** Телепрограмма канала, отсортированная по времени. Границы — миллисекунды эпохи. */
    suspend fun programmes(channel: Channel, fromMillis: Long? = null, toMillis: Long? = null): List<Programme>
}

/** Внешний поставщик телепрограммы (например, XMLTV). */
fun interface EpgProvider {
    suspend fun programmes(channel: Channel, fromMillis: Long?, toMillis: Long?): List<Programme>
}

/** Базовая ошибка работы с источником. */
open class SourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Неверный логин/пароль/MAC, подписка заблокирована или закончилась. */
class AuthException(message: String, cause: Throwable? = null) : SourceException(message, cause)

/** Сервер ответил кодом ошибки. */
class HttpStatusException(val code: Int, val url: String, message: String = "HTTP $code") :
    SourceException("$message ($url)")

/** Ответ сервера не удалось разобрать. */
class ProtocolException(message: String, cause: Throwable? = null) : SourceException(message, cause)

/** Источник не умеет выполнять запрошенное действие. */
class UnsupportedSourceOperation(message: String) : SourceException(message)
