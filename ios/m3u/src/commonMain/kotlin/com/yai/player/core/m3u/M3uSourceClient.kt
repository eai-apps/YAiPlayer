// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.model.AccountInfo
import com.yai.player.core.model.Category
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.EpgProvider
import com.yai.player.core.model.M3uSource
import com.yai.player.core.model.Movie
import com.yai.player.core.model.Programme
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.Series
import com.yai.player.core.model.SourceClient
import kotlin.concurrent.Volatile
import com.yai.player.core.model.StreamLink
import com.yai.player.core.model.StreamRequest
import com.yai.player.core.model.UnsupportedSourceOperation
import kotlinx.coroutines.sync.Mutex
import com.yai.player.core.common.CharsetCodec
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock

/**
 * Источник «плейлист M3U по ссылке». Плейлист скачивается потоком один раз и хранится разобранным;
 * [refresh] скачивает его заново.
 *
 * @param epg поставщик телепрограммы (например, XMLTV); без него [programmes] возвращает пустой список
 * @param clock текущее время в секундах эпохи (подменяется в тестах)
 */
class M3uSourceClient(
    override val source: M3uSource,
    private val engine: HttpEngine,
    private val epg: EpgProvider? = null,
    private val clock: () -> Long = { Clock.System.now().epochSeconds },
) : SourceClient {
    private val mutex = Mutex()

    @Volatile
    private var cached: M3uPlaylist? = null

    /** Разобранный плейлист (скачивается при первом обращении). */
    suspend fun playlist(): M3uPlaylist = cached ?: mutex.withLock { cached ?: download().also { cached = it } }

    /** Скачивает плейлист заново. */
    suspend fun refresh(): M3uPlaylist = mutex.withLock { download().also { cached = it } }

    /** Адреса телепрограммы: заданные в источнике и найденные в шапке плейлиста. */
    suspend fun epgUrls(): List<String> = (source.epgUrls + playlist().header.epgUrls).distinct()

    private suspend fun download(): M3uPlaylist {
        val headers = source.userAgent?.let { mapOf("User-Agent" to it) } ?: emptyMap()
        val charset = CharsetCodec.canonical(source.fallbackCharset)
        val playlist = engine.call(HttpEngine.get(source.url, headers)) { response ->
            M3uPlaylist.read(response.body.byteStream(), charset)
        }
        if (playlist.stats.entries == 0) {
            throw ProtocolException("No playlist entries found (lines: ${playlist.stats.totalLines})")
        }
        return playlist
    }

    override suspend fun accountInfo(): AccountInfo? = null

    override suspend fun categories(kind: ContentKind): List<Category> = playlist().categories.filter { it.kind == kind }

    override suspend fun channels(categoryId: String?): List<Channel> =
        playlist().channels.let { all -> if (categoryId == null) all else all.filter { it.categoryId == categoryId } }

    override suspend fun movies(categoryId: String?): List<Movie> =
        playlist().movies.let { all -> if (categoryId == null) all else all.filter { it.categoryId == categoryId } }

    override suspend fun series(categoryId: String?): List<Series> =
        playlist().series.let { all -> if (categoryId == null) all else all.filter { it.categoryId == categoryId } }

    override suspend fun seriesDetails(series: Series): Series =
        playlist().series.firstOrNull { it.id == series.id } ?: series

    override suspend fun streamLink(request: StreamRequest): StreamLink = when (request) {
        is StreamRequest.Live -> StreamLink(
            request.channel.url ?: throw UnsupportedSourceOperation("Channel has no URL"),
            request.channel.headers,
        )
        is StreamRequest.Archive -> {
            val channel = request.channel
            val live = channel.url ?: throw UnsupportedSourceOperation("Channel has no URL")
            val catchup = channel.catchup ?: throw UnsupportedSourceOperation("Channel has no archive")
            val url = CatchupUrlBuilder.build(live, catchup, request.startEpochSeconds, request.durationSeconds, clock())
                ?: throw UnsupportedSourceOperation("Cannot build archive URL for catch-up type ${catchup.type}")
            StreamLink(url, channel.headers)
        }
        is StreamRequest.MovieStream -> StreamLink(
            request.movie.url ?: throw UnsupportedSourceOperation("Movie has no URL"),
            request.movie.headers,
        )
        is StreamRequest.EpisodeStream -> StreamLink(
            request.episode.url ?: throw UnsupportedSourceOperation("Episode has no URL"),
            request.episode.headers,
        )
    }

    override suspend fun programmes(channel: Channel, fromMillis: Long?, toMillis: Long?): List<Programme> =
        epg?.programmes(channel, fromMillis, toMillis) ?: emptyList()
}
