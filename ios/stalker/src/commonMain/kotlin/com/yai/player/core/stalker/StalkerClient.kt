// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.TextUtil
import com.yai.player.core.common.at
import com.yai.player.core.common.bool
import com.yai.player.core.common.int
import com.yai.player.core.common.list
import com.yai.player.core.common.long
import com.yai.player.core.common.pad2
import com.yai.player.core.common.pad4
import com.yai.player.core.common.str
import com.yai.player.core.model.AccountInfo
import com.yai.player.core.model.AuthException
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.Category
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.Episode
import com.yai.player.core.model.Movie
import com.yai.player.core.model.Programme
import com.yai.player.core.model.Season
import com.yai.player.core.model.Series
import com.yai.player.core.model.SourceClient
import com.yai.player.core.model.SourceException
import com.yai.player.core.model.StalkerSource
import com.yai.player.core.model.StreamHeaders
import com.yai.player.core.model.StreamLink
import com.yai.player.core.model.StreamRequest
import com.yai.player.core.model.UnsupportedSourceOperation
import kotlin.concurrent.Volatile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.Clock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Клиент портала Stalker/Ministra.
 *
 * @param maxPages предел страниц при постраничной загрузке одного списка (защита от бесконечного цикла)
 * @param clock текущее время в секундах эпохи (подменяется в тестах)
 */
class StalkerClient(
    override val source: StalkerSource,
    engine: HttpEngine,
    private val maxPages: Int = 4000,
    private val shortEpgSize: Int = 10,
    private val clock: () -> Long = { Clock.System.now().epochSeconds },
    val authMode: StalkerAuthMode = StalkerAuthMode.DO_AUTH,
) : SourceClient {
    val address: StalkerPortalAddress = StalkerPortalAddress.parse(source.portalUrl)
    val device: StalkerDevice = StalkerDevice.from(source)
    private val session = StalkerSession(source, engine, address, device, clock, authMode)
    private val zone = TextUtil.zoneOrUtc(source.timezone)
    private val streamHeaders = StreamHeaders(userAgent = StalkerDevice.USER_AGENT)

    @Volatile
    private var seriesTypeSupported: Boolean? = null

    // ---------- вход и подписка ----------

    /** Вход на портал (handshake, профиль, при необходимости логин и пароль) и срок подписки. */
    override suspend fun accountInfo(): AccountInfo {
        session.ensureAuthorized()
        val profile = session.profile
        val main = try {
            session.call("account_info", "get_main_info")
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            null // портал без раздела «аккаунт»: берём что есть из профиля
        }
        val dateFields = listOf(
            main.at("end_date"), main.at("expire_billing_date"), main.at("expire_date"), main.at("phone"),
            profile.at("expire_billing_date"), profile.at("end_date"), profile.at("expire_date"),
        ).mapNotNull { it.str() }
        val expires = dateFields.firstNotNullOfOrNull { TextUtil.parseDateMillis(it, zone) }
        val unlimited = expires == null && dateFields.any {
            it.startsWith("0000") || it.equals("unlimited", ignoreCase = true) || it == "∞"
        }
        val status = profile.at("status").int() ?: 0
        return AccountInfo(
            active = status == 0,
            status = status.toString(),
            expiresAtMillis = expires,
            unlimited = unlimited,
            tariff = main.at("tariff_plan").str() ?: profile.at("tariff_plan").str(),
            serverTimezone = profile.at("default_timezone").str(),
        )
    }

    // ---------- категории ----------

    override suspend fun categories(kind: ContentKind): List<Category> {
        val js = when (kind) {
            ContentKind.LIVE -> session.call("itv", "get_genres")
            ContentKind.MOVIE -> session.call("vod", "get_categories")
            ContentKind.SERIES -> if (seriesType()) session.call("series", "get_categories") else null
        }
        return js.list().mapNotNull { item ->
            val id = item.at("id").str()?.takeIf { it != "*" } ?: return@mapNotNull null
            Category(id = id, name = item.at("title").str() ?: id, kind = kind, adult = item.at("censored").bool())
        }
    }

    /** Есть ли у портала отдельный раздел сериалов (type=series). Проверяется один раз. */
    private suspend fun seriesType(): Boolean {
        seriesTypeSupported?.let { return it }
        val supported = try {
            session.call("series", "get_categories").list().isNotEmpty()
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            false
        }
        seriesTypeSupported = supported
        return supported
    }

    /** Войти заранее, чтобы первый канал не ждал рукопожатия с порталом. */
    suspend fun warmUp() = session.ensureAuthorized()

    // ---------- каналы ----------

    override suspend fun channels(categoryId: String?): List<Channel> = channelsReport(categoryId).items

    /**
     * Каналы вместе со счётчиком сбоев. Сначала запрашивается общий список (читается потоком);
     * если портал его не отдаёт — постраничный, и тогда [ListReport.failedPages] показывает,
     * сколько страниц не удалось получить.
     */
    suspend fun channelsReport(categoryId: String? = null): ListReport<Channel> {
        val all = try {
            session.callStream("itv", "get_all_channels") { reader ->
                val out = ArrayList<Channel>()
                reader.forEachIn(listOf("js", "data")) { _, item ->
                    val channel = channelOf(item)
                    if (channel != null && (categoryId == null || channel.categoryId == categoryId)) out += channel
                }
                out
            }
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            emptyList<Channel>()
        }
        if (all.isNotEmpty()) {
            val hidden = if (categoryId == null) hiddenGenres(all) else emptyList()
            return ListReport((all + hidden).distinctBy { it.id }.byNumber(), failedPages = 0, totalPages = 1)
        }
        // запасной путь: постраничный список
        val pages = paged("itv", listOf("genre" to (categoryId ?: "*"), "force_ch_link_check" to "", "fav" to "0", "sortby" to "number", "hd" to "0"), ::channelOf)
        return ListReport(
            pages.items.filter { categoryId == null || it.categoryId == categoryId }.byNumber(),
            pages.failedPages, pages.totalPages,
        )
    }

    /** Порядок как на приставке портала: по номеру; каналы без номера — в конце, в порядке портала. */
    private fun List<Channel>.byNumber() = sortedBy { it.number?.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }

    /** Каналы для взрослых многие порталы не кладут в общий список, а отдают только по своему жанру. */
    private suspend fun hiddenGenres(known: List<Channel>): List<Channel> = try {
        val filled = known.mapTo(HashSet()) { it.categoryId }
        categories(ContentKind.LIVE).filter { it.adult && it.id !in filled }.flatMap { genre ->
            paged("itv", listOf("genre" to genre.id, "force_ch_link_check" to "", "fav" to "0", "sortby" to "number", "hd" to "0"), ::channelOf).items
        }
    } catch (e: AuthException) {
        throw e
    } catch (e: SourceException) {
        emptyList()
    }

    private fun channelOf(item: JsonElement): Channel? {
        val id = item.at("id").str() ?: return null
        val cmd = item.at("cmd").str() ?: item.at("cmds").list().firstNotNullOfOrNull { it.at("url").str() }
        val hasArchive = item.at("tv_archive").bool() || item.at("enable_tv_archive").bool()
        val archiveHours = item.at("tv_archive_duration").int() ?: 0
        return Channel(
            id = id,
            name = item.at("name").str() ?: id,
            number = item.at("number").int(),
            logo = mediaUrl(item.at("logo").str(), "misc/logos/320/"),
            tvgId = item.at("xmltv_id").str(),
            categoryId = item.at("tv_genre_id").str(),
            cmd = cmd,
            catchup = if (hasArchive) Catchup(CatchupType.STALKER, days = (archiveHours + 23) / 24) else null,
            headers = streamHeaders,
            adult = item.at("censored").bool(),
        )
    }

    private fun mediaUrl(value: String?, relativeDir: String): String? = when {
        value == null -> null
        value.startsWith("http://") || value.startsWith("https://") -> value
        value.startsWith("//") -> address.baseUrl.substringBefore("//") + value
        value.startsWith("/") -> address.origin() + value
        else -> address.baseUrl + relativeDir + value
    }

    private fun StalkerPortalAddress.origin(): String {
        val schemeEnd = baseUrl.indexOf("://") + 3
        return baseUrl.substring(0, baseUrl.indexOf('/', schemeEnd))
    }

    /**
     * Загружает все страницы get_ordered_list. Первая страница сообщает общее число записей,
     * остальные запрашиваются параллельно (число одновременных запросов ограничивает [HttpEngine]).
     *
     * Страница разбирается сразу, сырой ответ не хранится: у больших порталов это тысячи страниц.
     * Страницы, которые не удалось получить, в конце спокойно запрашиваются ещё раз по одной; если не вышло
     * и тогда, они считаются в [ListReport.failedPages]: один сбой не должен стоить всего списка.
     * Падает только первая страница (без неё неизвестен размер) и ошибки входа.
     */
    private suspend fun <T : Any> paged(
        type: String, params: List<Pair<String, String>>, read: (JsonElement) -> T?,
    ): ListReport<T> = coroutineScope {
        suspend fun page(number: Int) =
            session.call(type, "get_ordered_list", params + ("p" to number.toString()))

        suspend fun rows(number: Int): List<T>? = try {
            // Вместо страницы бывает мусор или пустой ответ: это не «фильмов нет», а сбой.
            (page(number).at("data") as? JsonArray)?.mapNotNull(read)
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            null
        }

        val first = page(1)
        val raw = first.at("data").list()
        val firstItems = raw.mapNotNull(read)
        val total = first.at("total_items").int() ?: raw.size
        val perPage = first.at("max_page_items").int()?.takeIf { it > 0 } ?: raw.size
        if (raw.isEmpty() || perPage == 0 || total <= raw.size) return@coroutineScope ListReport(firstItems, 0, 1)
        val pages = ((total + perPage - 1) / perPage).coerceAtMost(maxPages)
        val rest = (2..pages).map { number -> async { rows(number) } }.awaitAll().toMutableList()
        val missing = rest.indices.filter { rest[it].isNullOrEmpty() }
        // Сервер отказал почти во всём: повтор по одной странице только добавит ему нагрузки.
        if (missing.size <= maxOf(3, pages / 10)) for (index in missing) rest[index] = rows(index + 2)
        val items = ArrayList<T>(total.coerceAtMost(pages * perPage))
        items += firstItems
        rest.forEach { chunk -> chunk?.let(items::addAll) }
        ListReport(items, rest.count { it == null }, pages)
    }

    // ---------- видеоклуб ----------

    override suspend fun movies(categoryId: String?): List<Movie> = moviesReport(categoryId).items

    /** Фильмы вместе со счётчиком страниц, которые не удалось получить. */
    suspend fun moviesReport(categoryId: String? = null): ListReport<Movie> {
        val club = videoClub(categoryId, keep = true)
        return ListReport(club.items.filterIsInstance<Movie>(), club.failedPages, club.totalPages)
    }

    /** Фильмы и сериалы-записи лежат в одном списке. Он большой, поэтому для пары запросов подряд качается один раз. */
    private suspend fun videoClub(categoryId: String?, keep: Boolean): ListReport<Any> {
        val saved = club?.takeIf { it.first == categoryId }?.second
        club = null
        if (saved != null) return saved
        val loaded = paged("vod", listOf("category" to (categoryId ?: "*"), "genre" to "*", "sortby" to "added")) { item ->
            if (item.hasEpisodeNumbers()) seriesOf(item, prefix = VOD_PREFIX)?.let { base ->
                base.copy(seasons = numberedSeasons(item, base.id, 1))
            } else movieOf(item)
        }
        if (keep && loaded.isComplete && !seriesType()) club = categoryId to loaded
        return loaded
    }

    @Volatile
    private var club: Pair<String?, ListReport<Any>>? = null

    private fun JsonElement.hasEpisodeNumbers(): Boolean = (at("series") as? JsonArray)?.isNotEmpty() == true

    private fun movieOf(item: JsonElement): Movie? {
        val id = item.at("id").str() ?: return null
        return Movie(
            id = id,
            name = item.at("name").str() ?: item.at("o_name").str() ?: id,
            categoryId = item.at("category_id").str(),
            poster = mediaUrl(item.at("screenshot_uri").str(), ""),
            plot = item.at("description").str(),
            year = item.at("year").str()?.take(4)?.toIntOrNull(),
            rating = item.at("rating_imdb").str() ?: item.at("rating_kinopoisk").str(),
            genre = item.at("genres_str").str(),
            durationSeconds = item.at("time").long()?.takeIf { it > 0 }?.let { it * 60 },
            cmd = item.at("cmd").str(),
            addedEpochSeconds = TextUtil.parseDateMillis(item.at("added").str(), zone)?.let { it / 1000 },
            headers = streamHeaders,
        )
    }

    /**
     * Сериалы. Если у портала есть раздел type=series — берутся из него (сезоны загружает [seriesDetails]).
     * Иначе сериалами считаются записи видеоклуба со списком номеров серий; у них сезон уже заполнен.
     */
    override suspend fun series(categoryId: String?): List<Series> = seriesReport(categoryId).items

    /** Сериалы вместе со счётчиком страниц, которые не удалось получить. */
    suspend fun seriesReport(categoryId: String? = null): ListReport<Series> {
        if (seriesType()) {
            return paged("series", listOf("category" to (categoryId ?: "*"), "genre" to "*", "sortby" to "added")) { seriesOf(it, prefix = "") }
        }
        val club = videoClub(categoryId, keep = false)
        return ListReport(club.items.filterIsInstance<Series>(), club.failedPages, club.totalPages)
    }

    private fun seriesOf(item: JsonElement, prefix: String): Series? {
        val id = item.at("id").str() ?: return null
        return Series(
            id = prefix + id,
            name = item.at("name").str() ?: item.at("o_name").str() ?: id,
            categoryId = item.at("category_id").str(),
            poster = mediaUrl(item.at("screenshot_uri").str(), ""),
            plot = item.at("description").str(),
            year = item.at("year").str()?.take(4)?.toIntOrNull(),
            rating = item.at("rating_imdb").str() ?: item.at("rating_kinopoisk").str(),
            genre = item.at("genres_str").str(),
        )
    }

    /**
     * Сезоны из записи со списком номеров серий: у всех серий общая команда, различает их номер.
     * Портал может сложить в одну запись весь сериал: тогда номер серии — код «миллион + сезон × 1000 + серия».
     */
    private fun numberedSeasons(item: JsonElement, seriesId: String, fallbackNumber: Int): List<Season> {
        val codes = (item.at("series") as? JsonArray)?.mapNotNull { it.int() }?.distinct()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val itemId = item.at("id").str() ?: return emptyList()
        // Команда такой записи — файл одной серии, портал её для списка серий не принимает. Рабочая ссылка идёт по номеру записи.
        val cmd = item.at("cmd").str()?.takeUnless { FILE_ADDRESS.containsMatchIn(it) } ?: "/media/$itemId.mpg"
        val name = item.at("name").str()
        val merged = codes.all { it > SEASON_CODE && (it - SEASON_CODE) / 1000 in 1..999 && it % 1000 > 0 }
        val own = item.at("season_number").int() ?: name?.let(::seasonNumber) ?: fallbackNumber
        return codes.sorted().groupBy { if (merged) (it - SEASON_CODE) / 1000 else own }.map { (season, list) ->
            Season(
                number = season,
                name = name.takeUnless { merged },
                id = if (merged) "$itemId:$season" else itemId,
                episodes = list.map { code ->
                    Episode(
                        id = itemId + EPISODE_INDEX_SEPARATOR + code,
                        seriesId = seriesId,
                        season = season,
                        number = if (merged) code % 1000 else code,
                        cmd = cmd,
                        headers = streamHeaders,
                    )
                },
            )
        }
    }

    /** Сезоны и серии сериала из раздела type=series. */
    override suspend fun seriesDetails(series: Series): Series {
        if (series.id.startsWith(VOD_PREFIX)) return series // сезон уже заполнен в [series]
        val base = listOf("movie_id" to series.id, "category" to "*", "genre" to "*")
        val seasonItems = seasonRecords(series, base)
        val seasons = coroutineScope {
            seasonItems.mapIndexed { index, item -> async { seasonsOf(item, index, series.id, base) } }.awaitAll().flatten()
        }
        return series.copy(seasons = seasons.sortedBy { it.number })
    }

    /**
     * Записи сезонов. Часть порталов не понимает movie_id и отвечает всем каталогом. Сезонов столько не бывает,
     * поэтому каталог не качаем, а находим в нём сам сериал по названию.
     */
    private suspend fun seasonRecords(series: Series, base: List<Pair<String, String>>): List<JsonElement> {
        val request = base + listOf("season_id" to "0", "episode_id" to "0")
        val first = session.call("series", "get_ordered_list", request + ("p" to "1"))
        val items = first.at("data").list()
        val own = items.filter { it.at("id").str() == series.id }
        val total = first.at("total_items").int() ?: items.size
        if (own.isNotEmpty() && items.size > 1) return own
        if (total <= items.size || items.isEmpty()) return items
        if (total <= MAX_SEASONS) return paged("series", request) { it }.items
        val found = session.call("series", "get_ordered_list",
            listOf("category" to "*", "genre" to "*", "search" to series.name, "sortby" to "added", "p" to "1"))
        return found.at("data").list().filter { it.at("id").str() == series.id }
            .ifEmpty { throw SourceException("Stalker: portal did not return the seasons") }
    }

    private suspend fun seasonsOf(item: JsonElement, index: Int, seriesId: String, base: List<Pair<String, String>>): List<Season> {
        numberedSeasons(item, seriesId, index + 1).takeIf { it.isNotEmpty() }?.let { return it }
        // сезон без списка номеров: серии запрашиваются отдельно, у каждой своя команда
        val seasonId = item.at("id").str() ?: return emptyList()
        val number = item.at("season_number").int() ?: item.at("name").str()?.let(::seasonNumber) ?: (index + 1)
        val records = paged("series", base + listOf("season_id" to seasonId, "episode_id" to "0")) { it }.complete()
        val episodes = records.mapIndexedNotNull { i, e ->
            val id = e.at("id").str() ?: return@mapIndexedNotNull null
            val cmd = e.at("cmd").str() ?: return@mapIndexedNotNull null
            Episode(
                id = id,
                seriesId = seriesId,
                season = number,
                number = e.at("series_number").int() ?: e.at("episode_number").int() ?: (i + 1),
                title = e.at("name").str(),
                plot = e.at("description").str(),
                cmd = cmd,
                headers = streamHeaders,
            )
        }
        return listOf(Season(number, item.at("name").str(), seasonId, episodes.sortedBy { it.number }))
    }

    private fun <T> ListReport<T>.complete(): List<T> = if (isComplete) items else throw SourceException("Stalker: incomplete list")

    // ---------- ссылки на поток ----------

    override suspend fun streamLink(request: StreamRequest): StreamLink = when (request) {
        is StreamRequest.Live -> {
            val cmd = request.channel.cmd ?: throw UnsupportedSourceOperation("Channel has no cmd")
            createLink("itv", cmd, series = "", fallback = cmd)
        }
        is StreamRequest.Archive -> {
            val programmeId = request.programme?.id
                ?: throw UnsupportedSourceOperation("Stalker archive needs a programme with id")
            createLink("tv_archive", "auto /media/$programmeId.mpg", series = "", fallback = null)
        }
        is StreamRequest.MovieStream -> {
            val cmd = request.movie.cmd ?: throw UnsupportedSourceOperation("Movie has no cmd")
            createLink("vod", cmd, series = "", fallback = null)
        }
        is StreamRequest.EpisodeStream -> {
            val episode = request.episode
            val cmd = episode.cmd ?: throw UnsupportedSourceOperation("Episode has no cmd")
            // серия из «списка номеров» отличается от соседних только номером — его обязательно передать
            val number = if (episode.id.contains(EPISODE_INDEX_SEPARATOR)) episode.id.substringAfterLast(EPISODE_INDEX_SEPARATOR) else ""
            createLink("vod", cmd, series = number, fallback = null)
        }
    }

    private suspend fun createLink(type: String, cmd: String, series: String, fallback: String?): StreamLink {
        val js = try {
            session.call(
                type, "create_link",
                listOf("cmd" to cmd, "series" to series, "forced_storage" to "0", "disable_ad" to "0", "download" to "0", "force_ch_link_check" to "0"),
            )
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            val direct = fallback?.let(::extractUrl) ?: throw e
            return StreamLink(direct, streamHeaders)
        }
        val url = js.at("cmd").str()?.let(::extractUrl) ?: fallback?.let(::extractUrl)
        if (url == null) {
            val error = js.at("error").str()
            throw SourceException("Stalker: portal did not return a stream link" + (error?.let { " ($it)" } ?: ""))
        }
        return StreamLink(url, streamHeaders)
    }

    /** Из «ffmpeg http://…», «auto http://…» достаёт саму ссылку; localhost заменяет адресом портала. */
    internal fun extractUrl(cmd: String): String? {
        val url = cmd.trim().split(' ', '\t').lastOrNull { it.contains("://") } ?: return null
        val localhost = Regex("^(https?)://(localhost|127\\.0\\.0\\.1)(:\\d+)?/")
        return if (localhost.containsMatchIn(url)) url.replace(localhost, address.origin() + "/") else url
    }

    // ---------- телепрограмма ----------

    /**
     * Телепрограмма канала. Без границ — короткая (get_short_epg);
     * для прошедших дней — через get_simple_data_table;
     * для текущих/будущих — из общей программы портала (get_epg_info) с отбором по времени.
     */
    override suspend fun programmes(channel: Channel, fromMillis: Long?, toMillis: Long?): List<Programme> {
        if (fromMillis == null && toMillis == null) {
            return session.call("itv", "get_short_epg", listOf("ch_id" to channel.id, "size" to shortEpgSize.toString()))
                .list().mapNotNull { programmeOf(it, channel.id) }.sortedBy { it.startMillis }
        }
        val nowMillis = clock() * 1000
        // Если диапазон полностью в прошлом
        if (toMillis != null && toMillis <= nowMillis) {
            return pastProgrammes(channel, fromMillis ?: (toMillis - 24 * 3_600_000L), toMillis)
        }
        // Если диапазон захватывает прошедшие часы/дни
        if (fromMillis != null && fromMillis < nowMillis - 3_600_000L) {
            val past = pastProgrammes(channel, fromMillis, nowMillis)
            val future = futureProgrammes(channel, nowMillis, toMillis)
            return (past + future).distinctBy { it.id ?: "${it.startMillis}_${it.title}" }.sortedBy { it.startMillis }
        }
        return futureProgrammes(channel, fromMillis, toMillis)
    }

    private suspend fun futureProgrammes(channel: Channel, fromMillis: Long?, toMillis: Long?): List<Programme> {
        val nowMillis = clock() * 1000
        val hoursAhead = toMillis?.let { ((it - nowMillis) / 3_600_000L + 1).coerceIn(1, 168).toInt() } ?: 24
        var found: List<Programme> = emptyList()
        forEachEpgChannel(hoursAhead) { channelId, programmes -> if (channelId == channel.id) found = programmes }
        return found.filter { p ->
            (fromMillis == null || p.stopMillis > fromMillis) && (toMillis == null || p.startMillis < toMillis)
        }
    }

    /**
     * Телепрограмма канала за прошедшие дни через get_simple_data_table.
     * Используется для архива телепередач.
     *
     * @param channel канал
     * @param fromMillis начало диапазона (миллисекунды эпохи)
     * @param toMillis окончание диапазона (миллисекунды эпохи)
     * @param periodHours продолжительность запроса в часах (по умолчанию 24)
     * @param periodUnit единица измерения параметра period (HOURS или SECONDS)
     */
    suspend fun pastProgrammes(
        channel: Channel,
        fromMillis: Long,
        toMillis: Long? = null,
        periodHours: Int = 24,
        periodUnit: SimpleDataTablePeriodUnit = SimpleDataTablePeriodUnit.HOURS,
    ): List<Programme> {
        val local = zone.localDateTime(fromMillis)
        val dateStr = "${pad4(local.year)}-${pad2(local.month)}-${pad2(local.day)}"
        // День канала портал отдаёт с полуночи: «сутки назад» — это весь тот день, а не остаток после этого часа.
        val dayStart = zone.epochMillis(local.year, local.month, local.day, 0, 0, 0)
        val periodVal = if (periodUnit == SimpleDataTablePeriodUnit.SECONDS) (periodHours * 3600).toString() else periodHours.toString()
        suspend fun page(number: Int): JsonElement? {
            val params = listOf("ch_id" to channel.id, "date" to dateStr, "period" to periodVal, "p" to number.toString())
            return try {
                session.call("itv", "get_simple_data_table", params)
            } catch (e: SourceException) {
                try {
                    session.call("epg", "get_simple_data_table", params)
                } catch (e2: SourceException) {
                    null
                }
            }
        }
        val first = page(1) ?: return emptyList()
        fun JsonElement.rows() = when (val data = at("data")) {
            null -> list()
            else -> data.list()
        }
        val items = ArrayList(first.rows())
        // Настоящий портал отдаёт день страницами по десять передач.
        val total = first.at("total_items").int() ?: 0
        var number = 2
        while (items.size < total && number <= MAX_DAY_PAGES) {
            val more = page(number++)?.rows().orEmpty()
            if (more.isEmpty()) break
            items += more
        }

        return items.mapNotNull { programmeOf(it, channel.id) }
            .filter { p ->
                (p.stopMillis > minOf(fromMillis, dayStart)) && (toMillis == null || p.startMillis < toMillis)
            }
            .distinctBy { it.startMillis }
            .sortedBy { it.startMillis }
    }

    /** Программа сразу всех каналов на [periodHours] часов вперёд (get_epg_info): id канала → передачи. */
    suspend fun epgInfo(periodHours: Int): Map<String, List<Programme>> {
        val result = LinkedHashMap<String, List<Programme>>()
        forEachEpgChannel(periodHours) { channelId, programmes -> result[channelId] = programmes }
        return result
    }

    /**
     * Программа всех каналов по одному каналу за раз (get_epg_info читается потоком).
     * На неделю для тысяч каналов это десятки мегабайт: так их можно писать в базу, не держа всё в памяти.
     * При обрыве связи запрос повторяется и каналы приходят заново — запись в базу должна быть «вставить или заменить».
     *
     * @return число каналов
     */
    suspend fun forEachEpgChannel(periodHours: Int, onChannel: (channelId: String, programmes: List<Programme>) -> Unit): Int =
        session.callStream("itv", "get_epg_info", listOf("period" to periodHours.toString())) { reader ->
            var channels = 0
            // обычно data — объект «id канала → передачи»; встречается и плоский массив передач с полем ch_id
            val flat = LinkedHashMap<String, ArrayList<Programme>>()
            reader.forEachIn(listOf("js", "data")) { key, value ->
                if (key != null) {
                    onChannel(key, value.list().mapNotNull { programmeOf(it, key) }.sortedBy { it.startMillis })
                    channels++
                } else {
                    val channelId = value.at("ch_id").str()
                    if (channelId != null) programmeOf(value, channelId)?.let { flat.getOrPut(channelId) { ArrayList() } += it }
                }
            }
            for ((channelId, list) in flat) {
                onChannel(channelId, list.sortedBy { it.startMillis })
                channels++
            }
            channels
        }

    private fun programmeOf(item: JsonElement, channelId: String): Programme? {
        val start = item.at("start_timestamp").long()?.let { it * 1000 }
            ?: TextUtil.parseDateMillis(item.at("time").str(), zone) ?: return null
        val stop = item.at("stop_timestamp").long()?.let { it * 1000 }
            ?: TextUtil.parseDateMillis(item.at("time_to").str(), zone)
            ?: item.at("duration").long()?.let { start + it * 1000 }
            ?: return null
        return Programme(
            channelId = channelId,
            title = item.at("name").str() ?: "",
            startMillis = start,
            stopMillis = stop,
            description = item.at("descr").str(),
            category = item.at("category").str(),
            id = item.at("id").str(),
            hasArchive = item.at("mark_archive").bool(),
        )
    }

    /**
     * Программа всех каналов на неделю. Порталы понимают period по-разному: одни в днях, другие в часах.
     * Сначала просим 7: если пришло меньше суток вперёд, значит это часы, и просим неделю в часах.
     */
    suspend fun forEachEpgWeek(onChannel: (channelId: String, programmes: List<Programme>) -> Unit): Int {
        var last = 0L
        val channels = forEachEpgChannel(7) { id, programmes ->
            programmes.lastOrNull()?.let { if (it.stopMillis > last) last = it.stopMillis }
            onChannel(id, programmes)
        }
        if (channels == 0 || last - clock() * 1000 > 30 * 3_600_000L) return channels
        return try {
            maxOf(channels, forEachEpgChannel(168, onChannel))
        } catch (e: AuthException) {
            throw e
        } catch (e: SourceException) {
            channels // неделя для портала слишком много, остаётся то, что уже есть
        }
    }

    private inline fun <T, R : Any> List<T>.mapIndexedNotNull(transform: (Int, T) -> R?): List<R> {
        val out = ArrayList<R>(size)
        forEachIndexed { i, v -> transform(i, v)?.let(out::add) }
        return out
    }

    private companion object {
        const val MAX_SEASONS = 200
        const val MAX_DAY_PAGES = 30
        const val VOD_PREFIX = "vod:"
        const val EPISODE_INDEX_SEPARATOR = "|"
        const val SEASON_CODE = 1_000_000
        /** Прямой адрес файла: «http://…» или «ffmpeg http://…». */
        val FILE_ADDRESS = Regex("(?i)(?:^|\\s)[a-z][a-z0-9+.-]*://")
    }
}

/**
 * Список вместе со сведениями о сбоях постраничной загрузки.
 *
 * @property failedPages сколько страниц не удалось получить (их записей в [items] нет); 0 — список полный
 * @property totalPages сколько страниц было всего
 */
data class ListReport<T>(val items: List<T>, val failedPages: Int, val totalPages: Int) {
    val isComplete: Boolean get() = failedPages == 0
}

/** Номер сезона из названия: «[S02]», «Сезон 2», «2 сезон», «Season 2». Число из самого названия («24 часа») сезоном не считается. */
internal fun seasonNumber(name: String): Int? =
    SEASON_PATTERNS.firstNotNullOfOrNull { it.find(name)?.groupValues?.get(1)?.toIntOrNull() }

private val SEASON_PATTERNS = listOf(
    Regex("(?iu)(?:^|[\\s\\[(._-])S(\\d{1,2})(?=$|[\\s\\])._-]|E\\d)"),
    Regex("(?iu)(?:сезон|season|staffel)\\s*(\\d{1,3})"),
    Regex("(?iu)(\\d{1,3})(?:-?й)?\\s*(?:сезон|season|staffel)"),
    Regex("^\\s*(\\d{1,3})\\s*$"),
)
