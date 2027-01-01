// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.shared

import com.yai.player.core.audio.EqPresets
import com.yai.player.core.common.ByteArrayInput
import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.openPlainFile
import com.yai.player.core.m3u.M3uPlaylist
import com.yai.player.core.model.*
import com.yai.player.core.stalker.ListReport
import com.yai.player.core.stalker.PortalTrace
import com.yai.player.core.stalker.StalkerClient
import com.yai.player.core.stalker.StalkerDevice
import com.yai.player.core.xmltv.EpgChannelMatcher
import com.yai.player.core.xmltv.XmltvChannel
import com.yai.player.core.xmltv.XmltvParser
import com.yai.player.core.xmltv.XmltvProgramme
import com.yai.player.core.xtream.XtreamClient
import com.yai.player.core.xtream.XtreamUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Каталог источника для Swift. [error] — короткий код без адресов и паролей; пусто — всё получилось. */
class CoreCatalog(
    val channels: List<Channel> = emptyList(),
    val movies: List<Movie> = emptyList(),
    val series: List<Series> = emptyList(),
    /** Названия категорий эфира в порядке провайдера. */
    val groups: List<String> = emptyList(),
    val guideUrls: List<String> = emptyList(),
    /** Фильмы или сериалы не пришли: прежние на устройстве надо оставить. */
    val moviesFailed: Boolean = false,
    val seriesFailed: Boolean = false,
    /** Конец подписки, секунды эпохи; 0 — неизвестно. */
    val expiresAt: Long = 0,
    val error: String = "",
)

/** Передача для записи в базу. Время — секунды эпохи. */
class GuideRow(val channel: String, val start: Long, val stop: Long, val title: String, val detail: String, val event: String)

/** Канал, которому ищем программу. [shift] — поправка tvg-shift в минутах. */
class GuideTarget(val id: String, val name: String, val tvgId: String, val tvgName: String, val shift: Int)

/** Сюда программа приходит частями: целиком в памяти она не лежит. */
interface GuideSink {
    fun rows(rows: List<GuideRow>)
}

/** Мост для Swift: разбор и сеть остаются в общем ядре. */
object CoreBridge {
    private const val BATCH = 2_000

    // ---------- плейлист ----------

    fun playlist(path: String): CoreCatalog = guarded {
        val input = openPlainFile(path)
        try { M3uPlaylist.read(input).catalog() } finally { input.close() }
    }

    fun playlistText(text: String): CoreCatalog = guarded { M3uPlaylist.read(ByteArrayInput(text.encodeToByteArray())).catalog() }

    private fun M3uPlaylist.catalog() = CoreCatalog(
        channels, movies, series,
        channels.mapNotNull { it.group?.takeIf(String::isNotBlank) }.distinct(), header.epgUrls,
    )

    private inline fun guarded(block: () -> CoreCatalog): CoreCatalog = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        PortalTrace.add("итог: ${e::class.simpleName}: ${e.message.orEmpty().take(150)}")
        CoreCatalog(error = code(e))
    }

    private fun code(e: Throwable): String = when (e) {
        is AuthException -> "auth"
        is HttpStatusException -> if (e.code == 401 || e.code == 403) "auth" else "http"
        is ProtocolException -> "format"
        is IllegalArgumentException -> "address"
        else -> "network"
    }

    fun archive(live: String, kind: String, template: String, start: Long, length: Long, now: Long): String {
        if (start >= now || length <= 0) return ""
        val type = CatchupType.entries.firstOrNull { it.name == kind } ?: return ""
        return com.yai.player.core.m3u.CatchupUrlBuilder.build(live,
            Catchup(type, source = template.ifBlank { null }), start, length, now).orEmpty()
    }

    // ---------- провайдеры ----------

    private val network by lazy { HttpEngine() }

    private class Fields(json: String) {
        private val fields = Json.parseToJsonElement(json) as JsonObject
        operator fun get(key: String): String = (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun opt(key: String): String? = get(key).trim().ifBlank { null }
    }

    private fun client(config: Fields): SourceClient {
        val id = config["id"]
        val name = config["name"]
        return if (config["kind"] == "xtream") XtreamClient(
            XtreamSource(id, name, config["url"], config["login"], config["password"],
                liveFormat = if (config["liveFormat"] == "m3u8") "m3u8" else "ts", userAgent = config.opt("agent")), network,
        ) else StalkerClient(portal(config), network)
    }

    private fun portal(config: Fields) = StalkerSource(
        config["id"], config["name"], config["url"], mac = config.opt("mac"),
        login = config.opt("login"), password = config.opt("password"),
        deviceId = config.opt("deviceId"), deviceId2 = config.opt("deviceId2"), signature = config.opt("signature"),
        timezone = config.opt("timezone") ?: "UTC", language = config.opt("portalLanguage") ?: "ru",
        serialNumber = config.opt("serial"), model = config.opt("model"),
    )

    /** [skip] — что не загружать: «live», «movies», «series» через запятую. */
    suspend fun catalog(config: String, skip: String): CoreCatalog = withContext(Dispatchers.Default) {
        guarded {
            val fields = Fields(config)
            val client = client(fields)
            val off = skip.split(',').toSet()
            val account = client.accountInfo()
            if (account?.active == false) throw AuthException("Subscription inactive")

            val genres = if ("live" in off) emptyList() else names(client, ContentKind.LIVE)
            val live = genres.associateBy { it.id }
            val channels = when {
                "live" in off -> emptyList()
                client is StalkerClient -> client.channelsReport().usable().also { PortalTrace.add("каналов: ${it.size}, категорий: ${genres.size}") }
                else -> client.channels()
            }.map { channel ->
                val genre = live[channel.categoryId]
                channel.copy(group = genre?.name ?: channel.group ?: channel.categoryId, adult = channel.adult || genre?.adult == true)
            }

            var moviesFailed = false
            val movies = if ("movies" in off) emptyList() else try {
                val groups = names(client, ContentKind.MOVIE).associate { it.id to it.name }
                (if (client is StalkerClient) client.moviesReport().usable() else client.movies())
                    .map { it.copy(group = groups[it.categoryId] ?: it.group ?: it.categoryId) }
            } catch (e: SourceException) {
                moviesFailed = true
                emptyList()
            }
            var seriesFailed = false
            val series = if ("series" in off) emptyList() else try {
                val groups = names(client, ContentKind.SERIES).associate { it.id to it.name }
                (if (client is StalkerClient) client.seriesReport().usable() else client.series())
                    .map { it.copy(group = groups[it.categoryId] ?: it.group ?: it.categoryId) }
            } catch (e: SourceException) {
                seriesFailed = true
                emptyList()
            }
            CoreCatalog(channels, movies, series, genres.map { it.name }.distinct(),
                if (client is XtreamClient) listOf(XtreamUrls.xmltv(client.source)) else emptyList(),
                moviesFailed, seriesFailed, (account?.expiresAtMillis ?: 0) / 1000)
        }
    }

    /** Без названий категорий каналы всё равно нужны. */
    private suspend fun names(client: SourceClient, kind: ContentKind): List<Category> = try {
        client.categories(kind)
    } catch (e: AuthException) {
        throw e
    } catch (e: SourceException) {
        emptyList()
    }

    /** Из тысяч страниц одна-две могут не прийти: это не повод остаться без фильмов. */
    private fun <T> ListReport<T>.usable(): List<T> {
        if (failedPages * 50 > totalPages) throw ProtocolException("Incomplete catalog")
        return items
    }

    private fun <T> ListReport<T>.complete(): List<T> {
        if (failedPages > 0) throw ProtocolException("Incomplete catalog")
        return items
    }

    /** Ссылка на поток либо «!код» при ошибке. [action]: movie, episode, live, archive. */
    suspend fun link(config: String, action: String, key: String, command: String, start: Long, duration: Long, event: String): String =
        withContext(Dispatchers.Default) {
            try {
                val fields = Fields(config)
                val client = client(fields)
                val request = when (action) {
                    "movie" -> StreamRequest.MovieStream(Movie(key, "", cmd = command))
                    "episode" -> StreamRequest.EpisodeStream(Episode(key, "", 1, 1, cmd = command))
                    else -> {
                        val channel = Channel(key, "", cmd = command, catchup = Catchup(CatchupType.DEFAULT))
                        if (action == "archive") StreamRequest.Archive(channel, start, duration,
                            Programme(key, "", start * 1000, (start + duration) * 1000, id = event.ifBlank { null }))
                        else StreamRequest.Live(channel)
                    }
                }
                client.streamLink(request).url.ifBlank { "!format" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                "!" + code(e)
            }
        }

    suspend fun seasons(config: String, key: String): CoreCatalog = withContext(Dispatchers.Default) {
        guarded { CoreCatalog(series = listOf(client(Fields(config)).seriesDetails(Series(key, "")))) }
    }

    // ---------- телепрограмма ----------

    /** Программа портала на неделю вперёд, частями. Возвращает код ошибки или пустую строку. */
    suspend fun portalGuide(config: String, from: Long, to: Long, sink: GuideSink): String = withContext(Dispatchers.Default) {
        try {
            val batch = Batch(sink)
            StalkerClient(portal(Fields(config)), network).forEachEpgWeek { channel, programmes ->
                for (p in programmes) {
                    val row = p.row(channel)
                    if (row.stop > from && row.start < to) batch.add(row)
                }
            }
            batch.flush()
            ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            code(e)
        }
    }

    /**
     * Прошлые дни канала портала: от сегодня к старым, пока портал отвечает.
     * Общую программу портал отдаёт только вперёд.
     */
    suspend fun portalPast(config: String, key: String, days: Int): List<GuideRow> = withContext(Dispatchers.Default) {
        val found = ArrayList<GuideRow>()
        try {
            val client = StalkerClient(portal(Fields(config)), network)
            val channel = Channel(key, "", catchup = Catchup(CatchupType.STALKER))
            val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
            var empty = 0
            for (back in 0..days) {
                val rows = client.pastProgrammes(channel, now - back * 86_400_000L).filter { it.startMillis < now }.map { it.row(key) }
                // Сегодняшний день у портала с другим поясом бывает ещё пустым: до первой находки терпим дольше.
                if (rows.isEmpty()) { if (++empty == (if (found.isEmpty()) 4 else 2)) break else continue }
                empty = 0
                found += rows
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Остаётся то, что успели получить.
        }
        found.distinctBy { it.start }
    }

    private fun Programme.row(channel: String) =
        GuideRow(channel, startMillis / 1000, stopMillis / 1000, title, description.orEmpty(), id.orEmpty())

    private class Batch(private val sink: GuideSink) {
        private var rows = ArrayList<GuideRow>()
        fun add(row: GuideRow) { rows.add(row); if (rows.size >= BATCH) flush() }
        fun flush() { if (rows.isNotEmpty()) { val ready = rows; rows = ArrayList(); sink.rows(ready) } }
    }

    /** XMLTV из файла (в том числе .gz). Каналы сопоставляются так же, как на Android. Возвращает код ошибки или пустую строку. */
    fun xmlGuide(path: String, targets: List<GuideTarget>, from: Long, to: Long, sink: GuideSink): String = try {
        val shared = HashSet<String>()
        val seen = HashSet<String>()
        for (t in targets) t.tvgId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { if (!seen.add(it)) shared.add(it) }
        val batch = Batch(sink)
        val known = ArrayList<XmltvChannel>()
        var map: Map<String, List<GuideTarget>>? = null
        var late = false

        fun build(): Map<String, List<GuideTarget>> {
            val matcher = EpgChannelMatcher(known)
            val result = HashMap<String, MutableList<GuideTarget>>()
            for (t in targets) {
                val own = t.tvgId.trim().ifEmpty { null }
                val usable = own == null || own.lowercase() !in shared
                val channel = Channel(t.id, t.name, tvgId = own.takeIf { usable }, tvgName = t.tvgName.ifBlank { null }.takeIf { usable })
                val id = matcher.match(channel) ?: own?.takeIf { usable } ?: continue
                result.getOrPut(id.lowercase()) { ArrayList() }.add(t)
            }
            return result
        }

        fun emit(p: XmltvProgramme, stop: Long) {
            for (t in (map ?: return)[p.channelId.lowercase()] ?: return) {
                val shift = t.shift * 60L
                val row = GuideRow(t.id, p.startMillis / 1000 + shift, stop / 1000 + shift, p.title, p.description.orEmpty(), "")
                if (row.stop > from && row.start < to) batch.add(row)
            }
        }

        fun pass(collect: Boolean) {
            // Без времени окончания передача идёт до следующей.
            val open = HashMap<String, XmltvProgramme>()
            val input = openPlainFile(path)
            try {
                XmltvParser.parse(input, onChannel = { if (collect) { known.add(it); if (map != null) late = true } }) { p ->
                    if (map == null) map = build()
                    open.remove(p.channelId)?.let { emit(it, minOf(p.startMillis, it.startMillis + LONGEST)) }
                    val stop = p.stopMillis
                    if (stop == null) open[p.channelId] = p else emit(p, stop)
                }
            } finally {
                input.close()
            }
            open.values.forEach { emit(it, it.startMillis + 3_600_000L) }
            batch.flush()
        }

        pass(collect = true)
        // Каналы перечислены после передач: теперь известны все, читаем ещё раз.
        if (late) { map = build(); pass(collect = false) }
        ""
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        code(e)
    }

    private const val LONGEST = 6 * 3_600_000L

    // ---------- названия ----------

    private val SERVICE = Regex("""\s*\[(?:\d{1,4}\s*(?:из|з|of|/)\s*\d{1,4}|ua|ru|S\d{1,3}(?:E\d{1,4})?)]""", RegexOption.IGNORE_CASE)

    /** Название без служебных пометок портала и с годом: «Гарри Поттер [02 из 08] [ua] [ru]» → «Гарри Поттер (2026)». [4K] и [EN] остаются. */
    fun title(name: String, year: Int): String {
        if ('[' !in name) return name // у больших каталогов выражение на каждое название слишком дорого
        val clean = SERVICE.replace(name, " ").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return name
        return if (clean == name.trim() || year < 1900 || year.toString() in clean) clean else "$clean ($year)"
    }

    // ---------- приставка ----------

    /** Постоянный MAC: у одного источника он всегда один и тот же. */
    fun generateMac(seed: String): String = StalkerDevice.generateMac(seed.ifBlank { "yaiplayer" })

    /** Приводит MAC к виду 00:1A:79:AB:CD:EF; пустая строка — адрес неверный. */
    fun normalizeMac(mac: String): String = try { StalkerDevice.normalizeMac(mac) } catch (_: IllegalArgumentException) { "" }

    /** Серийный номер, ID, ID 2 и подпись, подходящие к MAC. */
    fun deviceFor(mac: String): List<String> = try {
        val device = StalkerDevice.from(StalkerSource("", "", "", mac = mac))
        listOf(device.serialNumber, device.deviceId, device.deviceId2, device.signature)
    } catch (_: IllegalArgumentException) { emptyList() }

    fun deviceId(seed: String): String = StalkerDevice.sha256Upper(seed)

    val models: List<String> get() = StalkerDevice.MODELS
    val portalAgent: String get() = StalkerDevice.USER_AGENT

    /** Шаги последней работы с порталом, без адресов и ключей. */
    fun portalTrace(): String = PortalTrace.text()
    fun clearPortalTrace() = PortalTrace.clear()

    // ---------- звук ----------

    // Output is preamplification followed by VLC's ten band gains.
    fun tone(profile: String, bass: Double, mid: Double, treble: Double,
             voice: Boolean, adjustments: String): DoubleArray {
        val preset = when (profile) {
            "toneNight" -> EqPresets.NIGHT
            "toneCinema" -> EqPresets.CINEMA
            "toneBass" -> EqPresets.BASS
            "dialogue" -> EqPresets.VOCAL
            else -> EqPresets.FLAT
        }
        val speech = if (voice) EqPresets.SPEECH.gainsDb else EqPresets.FLAT.gainsDb
        val base = preset.gainsDb
        val fine = adjustments.split(',')
        val result = DoubleArray(11)
        for (i in base.indices) {
            val trim = fine.getOrNull(i)?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
            val shelf = if (i < 3) bass else if (i < 7) mid else treble
            result[i + 1] = (base[i] + speech[i] * 0.75 + shelf + trim).coerceIn(-18.0,18.0)
        }
        result[0] = minOf(preset.preampDb, -(result.maxOrNull() ?: 0.0))
        return result
    }
}
