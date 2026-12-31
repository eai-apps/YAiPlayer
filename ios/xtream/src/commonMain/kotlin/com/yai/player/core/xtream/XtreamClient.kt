// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xtream

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.JsonStreamReader
import com.yai.player.core.common.JsonX
import com.yai.player.core.common.NetworkException
import com.yai.player.core.common.TextUtil
import com.yai.player.core.common.at
import com.yai.player.core.common.bool
import com.yai.player.core.common.int
import com.yai.player.core.common.list
import com.yai.player.core.common.long
import com.yai.player.core.common.str
import com.yai.player.core.model.AccountInfo
import com.yai.player.core.model.AuthException
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.Category
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.Episode
import com.yai.player.core.model.HttpStatusException
import com.yai.player.core.model.Movie
import com.yai.player.core.model.MovieDetails
import com.yai.player.core.model.Programme
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.Season
import com.yai.player.core.model.Series
import com.yai.player.core.model.SourceClient
import kotlin.concurrent.Volatile
import com.yai.player.core.model.StreamHeaders
import com.yai.player.core.model.StreamLink
import com.yai.player.core.model.StreamRequest
import com.yai.player.core.model.UnsupportedSourceOperation
import com.yai.player.core.model.XtreamSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import com.yai.player.core.common.ZoneId

/** Клиент Xtream Codes API (player_api.php). */
class XtreamClient(
    override val source: XtreamSource,
    private val engine: HttpEngine,
    /** Сколько передач запрашивать в короткой программе. */
    private val shortEpgLimit: Int = 20,
) : SourceClient {
    private val requestHeaders: Map<String, String> =
        source.userAgent?.let { mapOf("User-Agent" to it) } ?: emptyMap()
    private val streamHeaders: StreamHeaders =
        source.userAgent?.let { StreamHeaders(userAgent = it) } ?: StreamHeaders.NONE

    @Volatile
    private var serverZone: ZoneId? = null

    private suspend fun request(action: String?, params: List<Pair<String, String>> = emptyList()): JsonElement {
        val text = try {
            engine.text(XtreamUrls.api(source, action, params), requestHeaders)
        } catch (e: HttpStatusException) {
            if (e.code == 401 || e.code == 403) throw AuthException("Xtream: access denied (HTTP ${e.code})", e)
            throw e
        }
        val json = JsonX.parse(text)
        val userInfo = json.at("user_info")
        if (action != null && userInfo != null && userInfo.at("auth").str() == "0") {
            throw AuthException("Xtream: wrong username or password")
        }
        return json
    }

    /** Вход: проверяет логин и пароль, возвращает статус и срок подписки. */
    override suspend fun accountInfo(): AccountInfo {
        val json = request(null)
        val user = json.at("user_info") as? JsonObject
            ?: throw ProtocolException("Xtream: no user_info in response")
        if (user.at("auth").str() == "0") {
            throw AuthException("Xtream: wrong username or password")
        }
        val server = json.at("server_info")
        val zoneId = server.at("timezone").str()
        serverZone = TextUtil.zoneOrUtc(zoneId)
        val status = user.at("status").str()
        val expires = user.at("exp_date").long()?.takeIf { it > 0 }
        return AccountInfo(
            active = status == null || status.equals("Active", ignoreCase = true),
            status = status,
            expiresAtMillis = expires?.let { it * 1000 },
            unlimited = expires == null,
            trial = user.at("is_trial").bool(),
            maxConnections = user.at("max_connections").int(),
            activeConnections = user.at("active_cons").int(),
            serverTimezone = zoneId,
        )
    }

    override suspend fun categories(kind: ContentKind): List<Category> {
        val action = when (kind) {
            ContentKind.LIVE -> "get_live_categories"
            ContentKind.MOVIE -> "get_vod_categories"
            ContentKind.SERIES -> "get_series_categories"
        }
        return request(action).list().mapNotNull { item ->
            val id = item.at("category_id").str() ?: return@mapNotNull null
            Category(
                id = id,
                name = item.at("category_name").str() ?: id,
                kind = kind,
                parentId = item.at("parent_id").str()?.takeIf { it != "0" },
            )
        }
    }

    private fun categoryParam(categoryId: String?) =
        if (categoryId == null) emptyList() else listOf("category_id" to categoryId)

    // ---------- большие списки: потоковое чтение ----------

    /**
     * Запрос, ответ на который читается потоком. Списки каналов и фильмов у крупных поставщиков —
     * это сотни тысяч записей и десятки мегабайт; целиком в память такой ответ не загружается.
     */
    private suspend fun <T> stream(action: String, params: List<Pair<String, String>>, read: (JsonStreamReader) -> T): T =
        try {
            engine.json(XtreamUrls.api(source, action, params), requestHeaders, read)
        } catch (e: HttpStatusException) {
            if (e.code == 401 || e.code == 403) throw AuthException("Xtream: access denied (HTTP ${e.code})", e)
            throw e
        }

    /** Элементы списка по одному. Сервер присылает массив либо объект «номер → запись». */
    private fun items(reader: JsonStreamReader, onItem: (JsonElement) -> Unit) {
        reader.forEachIn { key, value ->
            when (key) {
                // вместо списка пришёл ответ входа: значит, логин или пароль не приняты
                "user_info" -> if (value.at("auth").str() == "0") throw AuthException("Xtream: wrong username or password")
                "server_info" -> Unit
                else -> onItem(value)
            }
        }
    }

    private suspend fun <T : Any> list(action: String, params: List<Pair<String, String>>, map: (JsonElement) -> T?): List<T> =
        stream(action, params) { reader ->
            val out = ArrayList<T>() // при повторе запроса список собирается заново
            items(reader) { item -> map(item)?.let(out::add) }
            out
        }

    /**
     * Отдаёт записи по одной, не накапливая список (для записи прямо в базу).
     * Если связь оборвётся после первой отданной записи, запрос не повторяется, чтобы записи не пришли дважды.
     */
    private suspend fun <T : Any> each(action: String, params: List<Pair<String, String>>, map: (JsonElement) -> T?, onItem: (T) -> Unit): Int =
        stream(action, params) { reader ->
            var count = 0
            try {
                items(reader) { item ->
                    val mapped = map(item)
                    if (mapped != null) {
                        count++
                        onItem(mapped)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (e is com.yai.player.core.model.SourceException) throw e
                if (count > 0) throw NetworkException("Xtream: connection lost after $count items", e)
                throw e
            }
            count
        }

    override suspend fun channels(categoryId: String?): List<Channel> =
        list("get_live_streams", categoryParam(categoryId), ::channelOf)

    override suspend fun movies(categoryId: String?): List<Movie> =
        list("get_vod_streams", categoryParam(categoryId), ::movieOf)

    override suspend fun series(categoryId: String?): List<Series> =
        list("get_series", categoryParam(categoryId), ::seriesOf)

    /** Каналы по одному, без накопления списка в памяти. Возвращает число каналов. */
    suspend fun forEachChannel(categoryId: String? = null, onChannel: (Channel) -> Unit): Int =
        each("get_live_streams", categoryParam(categoryId), ::channelOf, onChannel)

    /** Фильмы по одному, без накопления списка в памяти. */
    suspend fun forEachMovie(categoryId: String? = null, onMovie: (Movie) -> Unit): Int =
        each("get_vod_streams", categoryParam(categoryId), ::movieOf, onMovie)

    /** Сериалы по одному, без накопления списка в памяти. */
    suspend fun forEachSeries(categoryId: String? = null, onSeries: (Series) -> Unit): Int =
        each("get_series", categoryParam(categoryId), ::seriesOf, onSeries)

    private fun channelOf(item: JsonElement): Channel? {
        val id = item.at("stream_id").str() ?: return null
        val archiveDays = item.at("tv_archive_duration").int() ?: 0
        return Channel(
            id = id,
            name = item.at("name").str() ?: id,
            number = item.at("num").int(),
            logo = item.at("stream_icon").str(),
            tvgId = item.at("epg_channel_id").str(),
            categoryId = item.at("category_id").str(),
            url = XtreamUrls.live(source, id),
            catchup = if (item.at("tv_archive").bool()) Catchup(CatchupType.XTREAM, archiveDays) else null,
            headers = streamHeaders,
            adult = item.at("is_adult").bool(),
        )
    }

    private fun movieOf(item: JsonElement): Movie? {
        val id = item.at("stream_id").str() ?: return null
        val extension = item.at("container_extension").str()
        return Movie(
            id = id,
            name = item.at("name").str() ?: id,
            categoryId = item.at("category_id").str(),
            poster = item.at("stream_icon").str(),
            plot = item.at("plot").str(),
            year = item.at("year").int(),
            rating = item.at("rating").str(),
            genre = item.at("genre").str(),
            containerExtension = extension,
            url = XtreamUrls.movie(source, id, extension),
            addedEpochSeconds = item.at("added").long(),
            headers = streamHeaders,
        )
    }

    private fun seriesOf(item: JsonElement): Series? {
        val id = item.at("series_id").str() ?: return null
        return Series(
            id = id,
            name = item.at("name").str() ?: id,
            categoryId = item.at("category_id").str(),
            poster = item.at("cover").str(),
            plot = item.at("plot").str(),
            year = (item.at("year").str() ?: item.at("releaseDate").str())?.take(4)?.toIntOrNull(),
            rating = item.at("rating").str(),
            genre = item.at("genre").str(),
        )
    }

    /** get_series_info: сезоны и серии. */
    override suspend fun seriesDetails(series: Series): Series {
        val json = request("get_series_info", listOf("series_id" to series.id))
        val info = json.at("info")
        val seasonNames = json.at("seasons").list().mapNotNull { s ->
            s.at("season_number").int()?.let { it to s.at("name").str() }
        }.toMap()

        // episodes бывает объектом {"1":[…],"2":[…]} или массивом массивов
        val episodesNode = json.at("episodes")
        val groups: List<Pair<Int?, List<JsonElement>>> = when (episodesNode) {
            is JsonObject -> episodesNode.entries.map { (key, value) -> key.toIntOrNull() to value.list() }
            is JsonArray -> episodesNode.map { group ->
                if (group is JsonArray) null to group.toList() else null to listOf(group)
            }
            else -> emptyList()
        }
        val episodes = ArrayList<Episode>()
        for ((groupSeason, items) in groups) {
            items.forEachIndexed { index, item ->
                val id = item.at("id").str() ?: return@forEachIndexed
                val season = item.at("season").int() ?: groupSeason ?: 1
                val extension = item.at("container_extension").str()
                val details = item.at("info")
                episodes += Episode(
                    id = id,
                    seriesId = series.id,
                    season = season,
                    number = item.at("episode_num").int() ?: (index + 1),
                    title = item.at("title").str(),
                    plot = details.at("plot").str(),
                    poster = details.at("movie_image").str(),
                    durationSeconds = details.at("duration_secs").long(),
                    containerExtension = extension,
                    url = XtreamUrls.episode(source, id, extension),
                    headers = streamHeaders,
                )
            }
        }
        val seasons = episodes.groupBy { it.season }.entries.sortedBy { it.key }.map { (number, list) ->
            Season(number = number, name = seasonNames[number], episodes = list.sortedBy { it.number })
        }
        return series.copy(
            name = info.at("name").str() ?: series.name,
            poster = info.at("cover").str() ?: series.poster,
            plot = info.at("plot").str() ?: series.plot,
            genre = info.at("genre").str() ?: series.genre,
            rating = info.at("rating").str() ?: series.rating,
            seasons = seasons,
        )
    }

    /**
     * get_vod_info: подробная карточка фильма.
     * Возвращает [MovieDetails] со всеми доступными метаданными (режиссёр, актёры, сюжет, рейтинг, трейлер).
     */
    suspend fun movieDetails(movie: Movie): MovieDetails = movieDetails(movie.id)

    suspend fun movieDetails(streamId: String): MovieDetails {
        val json = request("get_vod_info", listOf("vod_id" to streamId))
        val info = json.at("info")
        val movieData = json.at("movie_data")

        fun parseList(element: JsonElement?): List<String> = when (element) {
            is JsonArray -> element.mapNotNull { it.str() }.filter { it.isNotBlank() }
            else -> element?.str()?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        }

        fun parseDuration(element: JsonElement?): Long? {
            val directSeconds = element?.long()?.takeIf { it > 0 }
            if (directSeconds != null) return directSeconds
            val text = element?.str()?.trim() ?: return null
            val parts = text.split(':')
            if (parts.size == 3) {
                val h = parts[0].toLongOrNull() ?: 0L
                val m = parts[1].toLongOrNull() ?: 0L
                val s = parts[2].toLongOrNull() ?: 0L
                return h * 3600 + m * 60 + s
            }
            return text.toLongOrNull()
        }

        val cast = parseList(info.at("actors") ?: info.at("cast"))
        val genres = parseList(info.at("genre") ?: info.at("genres"))
        val duration = parseDuration(info.at("duration_secs") ?: info.at("duration"))

        val backdropNode = info.at("backdrop_path")
        val backdrop = when (backdropNode) {
            is JsonArray -> backdropNode.firstOrNull()?.str()
            else -> backdropNode?.str()
        }

        val year = info.at("year").int()
            ?: (info.at("releasedate").str() ?: info.at("release_date").str())?.take(4)?.toIntOrNull()

        return MovieDetails(
            id = movieData.at("stream_id").str() ?: streamId,
            name = info.at("name").str() ?: movieData.at("name").str(),
            description = info.at("description").str() ?: info.at("plot").str(),
            director = info.at("director").str(),
            cast = cast,
            genres = genres,
            releaseDate = info.at("releasedate").str() ?: info.at("release_date").str(),
            year = year,
            rating = info.at("rating").str() ?: info.at("rating_imdb").str() ?: info.at("rating_5based").str(),
            durationSeconds = duration,
            poster = info.at("cover_big").str() ?: info.at("movie_image").str() ?: info.at("poster").str(),
            backdrop = backdrop,
            trailerUrl = info.at("youtube_trailer").str() ?: info.at("trailer").str() ?: info.at("trailer_url").str(),
            country = info.at("country").str(),
            ageRating = info.at("age").str() ?: info.at("mpaa_rating").str(),
            tmdbId = info.at("tmdb_id").str(),
        )
    }

    override suspend fun streamLink(request: StreamRequest): StreamLink = when (request) {
        is StreamRequest.Live -> StreamLink(XtreamUrls.live(source, request.channel.id), streamHeaders)
        is StreamRequest.Archive -> {
            if (request.channel.catchup == null) throw UnsupportedSourceOperation("Channel has no archive")
            StreamLink(
                XtreamUrls.timeshift(source, request.channel.id, request.startEpochSeconds, request.durationSeconds, zone()),
                streamHeaders,
            )
        }
        is StreamRequest.MovieStream ->
            StreamLink(XtreamUrls.movie(source, request.movie.id, request.movie.containerExtension), streamHeaders)
        is StreamRequest.EpisodeStream ->
            StreamLink(XtreamUrls.episode(source, request.episode.id, request.episode.containerExtension), streamHeaders)
    }

    /** Часовой пояс сервера; узнаётся при входе. Если узнать не удалось — UTC. */
    private suspend fun zone(): ZoneId {
        serverZone?.let { return it }
        try {
            accountInfo()
        } catch (e: AuthException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            serverZone = ZoneId.UTC
        }
        return serverZone ?: ZoneId.UTC
    }

    /**
     * Телепрограмма канала. Без границ времени — короткая (get_short_epg),
     * с границами — полная таблица (get_simple_data_table) с отбором по времени.
     */
    override suspend fun programmes(channel: Channel, fromMillis: Long?, toMillis: Long?): List<Programme> {
        val short = fromMillis == null && toMillis == null
        val action = if (short) "get_short_epg" else "get_simple_data_table"
        val params = if (short) listOf("stream_id" to channel.id, "limit" to shortEpgLimit.toString()) else listOf("stream_id" to channel.id)
        val zone = serverZone ?: ZoneId.UTC
        // полная таблица программы может быть большой: читается потоком, в памяти остаётся только нужный промежуток
        return stream(action, params) { reader ->
            val out = ArrayList<Programme>()
            reader.forEachIn(listOf("epg_listings")) { _, item ->
                val start = item.at("start_timestamp").long()?.let { it * 1000 }
                    ?: TextUtil.parseDateMillis(item.at("start").str(), zone) ?: return@forEachIn
                val stop = item.at("stop_timestamp").long()?.let { it * 1000 }
                    ?: TextUtil.parseDateMillis(item.at("end").str(), zone) ?: return@forEachIn
                if (fromMillis != null && stop <= fromMillis) return@forEachIn
                if (toMillis != null && start >= toMillis) return@forEachIn
                out += Programme(
                    channelId = channel.id,
                    title = TextUtil.decodeBase64OrSelf(item.at("title").str()) ?: "",
                    startMillis = start,
                    stopMillis = stop,
                    description = TextUtil.decodeBase64OrSelf(item.at("description").str()),
                    id = item.at("id").str(),
                    hasArchive = item.at("has_archive").bool(),
                )
            }
            out
        }.sortedBy { it.startMillis }
    }
}
