package tv.own.owntv.core.stalker

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import tv.own.owntv.core.database.entity.SourceEntity
import java.io.File
import java.io.IOException

/**
 * The portal's own guide, crawled into the shared EPG tables (report: "with my Stalker portal I
 * cannot see EPG or catch-up — STBEmu and TiviMate show both on the same portal and MAC").
 *
 * They can because they ask the portal for its guide. We only ever asked for the two programmes a
 * channel is showing around now (`get_short_epg`), which is enough for the preview pane and nothing
 * else: the Guide screen stayed empty, and **catch-up stayed unusable**, because picking a programme
 * to replay means picking it out of a guide that was never there.
 *
 * ## Why it is shaped like this
 *
 * Measured against a real 12 000-channel portal: `get_epg_info&period=7` answers in about a second
 * with 9 MB — 2 148 channels and 15 219 programmes. The endpoint is neither slow nor fragile. The
 * first version of this class still failed on it every time, with `unexpected end of stream`, because
 * it parsed the reply as it arrived and wrote each batch to the database with the HTTP response still
 * open. A keep-alive socket left idle while SQLite works gets closed by the far end.
 *
 * So: [download] the whole reply first and close the connection, then parse the file. Between those
 * two the portal is no longer involved, and a slow database cannot break a download. Everything else
 * here is about not giving up too early:
 *
 * 1. a broken or stale connection is **retried**, because that is precisely the failure above;
 * 2. a period the portal cannot serve steps **down** — 7 days, then 3, then 1;
 * 3. a portal with no working bulk endpoint at all falls back to **per-channel** `get_short_epg`,
 *    which every portal supports because it is what the Live preview already uses.
 */
class StalkerEpgLoader(
    private val auth: StalkerAuthManager,
    private val client: StalkerClient,
) {
    /** One programme, already keyed the way the guide tables want it. */
    data class Row(val epgChannelId: String, val title: String, val description: String?, val startMs: Long, val stopMs: Long)

    /** How the guide was obtained, for the log and for deciding whether to try the bulk call again. */
    enum class Method { BULK, PER_CHANNEL }

    /**
     * Every route answered, and every one of them was empty. The portal is reachable and the account
     * is fine — it simply has no guide to give, which is a *final* answer rather than a failure worth
     * retrying. A portal whose guide is merely late says exactly this too, so the source stays on the
     * list to be tried again another day; only the pointless retry ladder goes away.
     *
     * Distinct from a network failure on purpose: that one still arrives as itself and is still
     * retried. The message is unchanged from the plain IOException this replaced, because it is
     * already stored per source and classified for display.
     */
    class PortalHasNoGuideException : IOException(NO_GUIDE)

    data class Outcome(val method: Method, val periodDays: Int, val channels: Int, val programmes: Int)

    /** Day tables supply history on portals whose bulk endpoint only returns future programmes. */
    suspend fun loadDayTables(
        source: SourceEntity,
        channels: List<Pair<String, Int>>,
        from: Long,
        to: Long,
        /** Called after each channel, with how many of [channels] are done — for an honest percentage. */
        onChannelDone: (done: Int, total: Int) -> Unit = { _, _ -> },
        onBatch: suspend (List<Row>) -> Unit,
    ): Int {
        val resolver = StreamUrlResolver(auth, client)
        val list = channels.distinctBy { it.first }
        val written = java.util.concurrent.atomic.AtomicInteger(0)
        val empty = java.util.concurrent.atomic.AtomicInteger(0)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val refused = java.util.concurrent.atomic.AtomicInteger(0)
        val writeLock = kotlinx.coroutines.sync.Mutex()
        // A few channels at a time (each asks for its days at most DAY_PARALLEL at once): one channel after the
        // other made thousands of round trips on a big portal and took minutes.
        val gate = kotlinx.coroutines.sync.Semaphore(CHANNEL_PARALLEL)
        kotlinx.coroutines.coroutineScope {
            for ((channelId, pastDays) in list) {
                // Nothing came back for the first channels at all: the portal has no day tables; stop asking.
                if (empty.get() >= PER_CHANNEL_GIVE_UP && written.get() == 0) break
                if (refused.get() >= DAY_REFUSALS) break
                gate.acquire()
                launch {
                    try {
                        // pastDays 0: a channel without archive only needs today and tomorrow.
                        val days = (-pastDays.coerceIn(0, 14)..FUTURE_DAYS).toList()
                        val entries = resolver.scheduleDays(source, channelId, days)
                            .filter { it.title.isNotBlank() && it.stopMs > it.startMs && it.stopMs > from && it.startMs < to }
                        if (entries.isEmpty()) {
                            empty.incrementAndGet()
                        } else {
                            val rows = entries.map { Row(channelId, it.title, it.description, it.startMs, it.stopMs) }
                            writeLock.withLock { rows.chunked(250).forEach { onBatch(it) } }
                            written.addAndGet(rows.size)
                        }
                        refused.set(0)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        // Owner 26.12 (п.345): one channel's refused archive days threw away the whole portal's guide.
                        tv.own.owntv.core.util.GuideTrace.put("archive days", "a channel failed (${tv.own.owntv.core.util.GuideTrace.why(e)})")
                        refused.incrementAndGet()
                    } finally {
                        gate.release()
                        onChannelDone(done.incrementAndGet(), list.size)
                    }
                }
            }
        }
        return written.get()
    }

    /**
     * Crawl [source]'s portal guide, calling [onBatch] with every [BATCH] programmes (and once more
     * with the remainder). Only programmes overlapping [from]..[to] are kept, so a portal serving a
     * longer period than we retain costs nothing extra to store.
     *
     * [channelIds] are the portal ids of this source's channels, used only by the per-channel fallback
     * — the bulk call needs no such list. [onProgress] reports running channel and programme counts so
     * the screen can show the same live numbers an XMLTV feed does.
     *
     * Throws only when every route failed; the caller then reports it and leaves the stored guide be.
     */
    suspend fun crawl(
        source: SourceEntity,
        from: Long,
        to: Long,
        cacheDir: File,
        channelIds: List<String> = emptyList(),
        onProgress: (channels: Int, programmes: Int) -> Unit = { _, _ -> },
        /** After every request that brought programmes: they are stored, even if a longer one is still to come. */
        onAnswered: suspend () -> Unit = {},
        onBatch: suspend (List<Row>) -> Unit,
    ): Outcome {
        val mac = source.mac?.let { StalkerClient.canonicalizeMac(it) }
            ?: throw IOException("Stalker source ${source.id} has no valid MAC")
        val creds = source.stalkerCredentials(mac)
        var bestSpanH = 0L
        val sink = Sink(from, to, onProgress, onBatch)

        var lastError: Exception? = null
        var best: Outcome? = null
        // Hours or days: learnt from the first reply (see below). Null until something answered.
        var unitIsHours: Boolean? = null
        // The request that brought the most guide last time goes first: a portal that counts in hours answered «7» with
        // a few hours of guide, and all of it was read and stored before «168» was asked for, every time.
        val learned = File(cacheDir, "portal_epg_period_${source.id}")
        val queue = ArrayDeque(periodOrder(runCatching { learned.readText().trim().toIntOrNull() }.getOrNull()))
        var fitted = false
        var bestBytes = 0L
        fun remember(period: Int) { runCatching { learned.writeText(period.toString()) } }
        while (queue.isNotEmpty()) {
            val period = queue.removeFirst()
            // Once a request has answered, only one asking for more hours can improve on it. Owner 20.11:
            // this used to compare the raw numbers — after `7` (read as 7 hours → 10 h of guide) and a failed
            // `168`, the `3` stopped the loop and 72, 48 and 24 hours were never asked for.
            if (best != null) {
                val askedHours = if (unitIsHours == true) period.toLong() else period * 24L
                if (askedHours <= bestSpanH) continue
                // Owner's log 25.12 (п.343): after «7» (10 h of guide) it asked for 168 and 72 hours, and both ran to the
                // 192 MB limit and were thrown away — 400 MB from the portal while he was trying to open channels, on
                // every refresh. The first reply tells how much an hour weighs, so a hopeless one is not asked for.
                val mb = expectedBytes(bestBytes, bestSpanH, askedHours) / 1_000_000
                if (mb > MAX_LONGER_MB) {
                    tv.own.owntv.core.util.GuideTrace.add("guide: period=$period not asked, about $mb MB")
                    // The portal counts in hours, so it can be asked for exactly as many as arrive (owner 26.12, п.345).
                    if (unitIsHours == true && !fitted) {
                        fitted = true
                        fittingHours(bestBytes, bestSpanH)?.let { queue.addFirst(it); remember(it) }
                    }
                    continue
                }
            }
            val attemptSink = Sink(from, to, onProgress, onBatch)
            try {
                var bytes = 0L
                val programmes = bulk(creds, mac, period, cacheDir, source.id, attemptSink) { bytes = it }
                // A portal that answers 200 with an empty guide has told us the bulk route is useless
                // here; fall through to the per-channel one rather than storing nothing.
                if (programmes > 0) {
                    attemptSink.flush()
                    onAnswered()
                    val spanH = attemptSink.spanHours()
                    Log.i(TAG, "portal guide sourceId=${source.id} bulk period=$period channels=${attemptSink.channels} programmes=${attemptSink.kept} spanH=$spanH")
                    tv.own.owntv.core.util.GuideTrace.add("guide: period=$period channels=${attemptSink.channels} programmes=${attemptSink.kept} covers ${spanH}h")
                    val outcome = Outcome(Method.BULK, period, attemptSink.channels, attemptSink.kept)
                    if (unitIsHours == null && period <= 14) unitIsHours = spanH < period * 12L
                    if (best == null || spanH > bestSpanH) { best = outcome; bestSpanH = spanH; bestBytes = bytes }
                    // `period` is DAYS on some portals and HOURS on others. A reply covering far less than
                    // was asked for says it was read as hours: ask again in hours (the next entries).
                    if (spanH >= wantedSpanHours(period, (to - from) / 3_600_000L)) {
                        tv.own.owntv.core.util.GuideTrace.add("guide ok: period=$period covers ${spanH}h")
                        remember(period)
                        return outcome
                    }
                    // Far more than `period` hours came back, so the unit is days and the portal simply has
                    // little guide: asking for 168 of them would be a download for nothing.
                    if (period <= 14 && spanH > period * 2L) { remember(period); return outcome }
                    continue
                }
                Log.w(TAG, "portal guide sourceId=${source.id} period=$period returned nothing usable")
                tv.own.owntv.core.util.GuideTrace.add("guide: period=$period returned nothing usable")
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "portal guide sourceId=${source.id} period=$period failed: ${e.message}")
                tv.own.owntv.core.util.GuideTrace.add("guide: period=$period failed (${tv.own.owntv.core.util.GuideTrace.why(e)})")
            }
        }
        best?.let { remember(it.periodDays); return it }

        if (channelIds.isEmpty()) throw lastError ?: PortalHasNoGuideException()
        val programmes = perChannel(creds, mac, channelIds, sink)
        sink.flush()
        if (programmes == 0) throw lastError ?: PortalHasNoGuideException()
        Log.i(TAG, "portal guide sourceId=${source.id} per-channel channels=${sink.channels} programmes=${sink.kept}")
        tv.own.owntv.core.util.GuideTrace.add("guide: only the short per-channel route worked, channels=${sink.channels} programmes=${sink.kept}")
        return Outcome(Method.PER_CHANNEL, 0, sink.channels, sink.kept)
    }

    /**
     * One bulk attempt at [periodDays], retried on a broken connection. Returns how many programmes
     * were accepted. The downloaded file is always deleted — it is a means, not a cache.
     */
    private suspend fun bulk(
        creds: StalkerCredentials, mac: String, periodDays: Int, cacheDir: File, sourceId: Long, sink: Sink,
        onDownloaded: (bytes: Long) -> Unit,
    ): Int {
        val dest = File(cacheDir, "portal_epg_$sourceId.json")
        try {
            var attempt = 1
            while (true) {
                try {
                    auth.withAuthRetry(creds) { session ->
                        client.downloadEpgInfo(session.apiBase, mac, session.token, creds.userAgent, periodDays, dest)
                    }
                    break
                } catch (e: IOException) {
                    // The stale keep-alive connection this class exists to survive. The shared HTTP
                    // client has OkHttp's own connection retry turned off (it would interfere with the
                    // syncers' accounting), so the retry has to happen here.
                    if (!isBrokenConnection(e) || attempt >= DOWNLOAD_ATTEMPTS) throw e
                    Log.w(TAG, "guide download attempt $attempt failed (${e.message}) — retrying")
                    delay(RETRY_DELAY_MS * attempt)
                    attempt++
                }
            }
            onDownloaded(dest.length())
            val before = sink.kept
            client.parseEpgInfoFile(dest) { channelId, entry -> sink.add(channelId, entry) }
            return sink.kept - before
        } finally {
            runCatching { dest.delete() }
        }
    }

    /**
     * The last resort: ask each channel for its own short guide. Every portal serves this — it is what
     * the Live preview already uses — but it is one request per channel, so it is bounded by
     * [MAX_PER_CHANNEL] and only reached when no bulk period worked at all.
     */
    private suspend fun perChannel(
        creds: StalkerCredentials, mac: String, channelIds: List<String>, sink: Sink,
    ): Int {
        val before = sink.kept
        var failures = 0
        var asked = 0
        channelIds.asSequence().distinct().take(MAX_PER_CHANNEL).forEach { channelId ->
            try {
                val entries = auth.withAuthRetry(creds) { session ->
                    client.getShortEpg(session.apiBase, mac, session.token, creds.userAgent, channelId, PER_CHANNEL_SIZE)
                }
                entries.forEach { sink.add(channelId, it) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                // A portal that refuses every channel is not going to start saying yes; stop early
                // rather than spend thousands of requests proving it.
                if (++failures >= PER_CHANNEL_GIVE_UP) {
                    Log.w(TAG, "per-channel guide abandoned after $failures failures: ${e.message}")
                    return sink.kept - before
                }
            }
            // The quieter version of the same thing: a portal whose guide is empty ACCEPTS every
            // channel and answers `{"js":[]}`, so nothing above ever throws and the full
            // MAX_PER_CHANNEL budget used to be spent proving it — 13 207 requests at one provider
            // on the report this fixes, enough to get a MAC blocked. Only while nothing at all has
            // come back: a real lineup is grouped by country, so a long run of channels with no
            // guide is ordinary and must not cut off the ones behind it.
            if (++asked >= PER_CHANNEL_GIVE_UP && sink.kept == before) {
                Log.w(TAG, "per-channel guide abandoned: $asked channels answered with nothing")
                return sink.kept - before
            }
        }
        return sink.kept - before
    }

    /** Collects programmes, filters them to the retained window, and hands them over in batches. */
    private class Sink(
        private val from: Long,
        private val to: Long,
        private val onProgress: (Int, Int) -> Unit,
        private val onBatch: suspend (List<Row>) -> Unit,
    ) {
        private val batch = ArrayList<Row>(BATCH)
        private val seenChannels = HashSet<String>()
        var kept = 0; private set
        val channels: Int get() = seenChannels.size
        /** Per channel: [first start, last stop]. One channel with a long guide must not speak for all. */
        private val spans = HashMap<String, LongArray>()

        /** How many hours a TYPICAL channel's guide covers (the median), first start to last stop. */
        fun spanHours(): Long {
            if (spans.isEmpty()) return 0L
            val hours = spans.values.map { (it[1] - it[0]) / 3_600_000L }.sorted()
            return hours[hours.size / 2]
        }

        suspend fun add(channelId: String, entry: StalkerClient.ShortEpgEntry) {
            // The portal keys its guide by the channel's PORTAL id, which is what StalkerSyncer stores
            // as each channel's epgChannelId when the portal offers no XMLTV id — normalised the same
            // way the XMLTV path normalises, so lookups hit the index directly.
            val key = channelId.trim().lowercase()
            if (key.isEmpty() || entry.stopMs <= from || entry.startMs >= to) return
            batch.add(Row(key, entry.title, entry.description, entry.startMs, entry.stopMs))
            val span = spans.getOrPut(key) { longArrayOf(entry.startMs, entry.stopMs) }
            if (entry.startMs < span[0]) span[0] = entry.startMs
            if (entry.stopMs > span[1]) span[1] = entry.stopMs
            seenChannels.add(key)
            kept++
            if (batch.size >= BATCH) flush()
        }

        suspend fun flush() {
            if (batch.isEmpty()) return
            onBatch(ArrayList(batch))
            batch.clear()
            onProgress(seenChannels.size, kept)
        }
    }

    private fun isBrokenConnection(e: IOException): Boolean = when {
        e is StalkerClient.StalkerAuthException -> false
        e is java.net.SocketException -> true
        e is java.io.InterruptedIOException -> true
        e is javax.net.ssl.SSLException -> true
        // "unexpected end of stream on …" — the keep-alive socket the far end had already closed.
        // It arrives as a plain IOException, so only the wrapped cause identifies it.
        else -> generateSequence(e as Throwable) { it.cause }.take(CAUSE_CHAIN_LIMIT)
            .any { it is java.io.EOFException } || e.message?.contains("unexpected end of stream", ignoreCase = true) == true
    }

    companion object {
        private const val TAG = "StalkerEpg"

        /**
         * Days of guide to ask for, in order. Seven is what a set-top box asks for and what the app
         * retains anyway; the shorter ones exist for panels that cannot build a week in one go.
         */
        val PERIODS = listOf(7, 168, 3, 72, 48, 1, 24)
        // miptv (owner 28.11): the 7-day request is a ~190 MB answer that is refused after minutes of downloading and then
        // 72 hours is taken anyway — it is simply not asked for.
        val OPERATOR_PERIODS = listOf(7, 72, 3, 48, 1, 24)

        /** [PERIODS] with the one that worked last time in front. */
        fun periodOrder(learned: Int?): List<Int> =
            base().let { periods -> if (learned != null && (learned in periods || learned in 15..167)) listOf(learned) + (periods - learned) else periods }

        private fun base(): List<Int> = if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) OPERATOR_PERIODS else PERIODS

        /** The largest reply worth asking for after the first one, in megabytes. */
        const val MAX_LONGER_MB = 80L

        /** How much a request for [hours] will weigh, when [bytes] brought [spanHours] of guide. */
        fun expectedBytes(bytes: Long, spanHours: Long, hours: Long): Long = bytes / spanHours.coerceAtLeast(1L) * hours

        /** The most hours that still fit into [MAX_LONGER_MB]; null when that is hardly more than [spanHours] already here. */
        fun fittingHours(bytes: Long, spanHours: Long): Int? {
            val hours = MAX_LONGER_MB * 1_000_000 / (bytes / spanHours.coerceAtLeast(1L)).coerceAtLeast(1L)
            return hours.coerceAtMost(167L).toInt().takeIf { it >= spanHours + 3 && it > 14 }
        }

        /** The hours of guide worth accepting for a request of [period]: half of it, read as days (≤ 14) or hours. */
        fun wantedSpanHours(period: Int, windowHours: Long = Long.MAX_VALUE): Long =
            minOf(if (period <= 14) period * 12L else period / 2L, windowHours / 2)

        /** Programmes per database write. */
        const val BATCH = 2_000

        /** Attempts per bulk download (1 original + 2 retries) — see [isBrokenConnection]. */
        const val DOWNLOAD_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 750L

        /** Ceiling on the per-channel fallback: it is one request per channel. */
        const val MAX_PER_CHANNEL = 1_500

        /** Programmes asked of each channel in the fallback — a day or so on most portals. */
        const val PER_CHANNEL_SIZE = 20

        /** Failures — or, since this fix, fruitless channels — after which the per-channel route is abandoned. */
        const val PER_CHANNEL_GIVE_UP = 25

        /** Channels in a row whose archive days failed, after which the rest is left for when they are opened. */
        const val DAY_REFUSALS = 5

        /** Channels whose day tables are fetched at the same time. */
        const val CHANNEL_PARALLEL = 1

        /** Days ahead read per channel: today, tomorrow and the day after. */
        const val FUTURE_DAYS = 2

        /** Owner 12.11: at least 3 days back on every channel, the archive length when longer (28.12: up to 14). */
        fun pastDaysFor(catchup: Boolean, catchupDays: Int): Int =
            if (catchup) catchupDays.coerceIn(3, 14) else 3

        /** The stored, classified-for-display text of [PortalHasNoGuideException]. Unchanged wording. */
        private const val NO_GUIDE = "Portal returned no guide"

        private const val CAUSE_CHAIN_LIMIT = 5
    }
}
