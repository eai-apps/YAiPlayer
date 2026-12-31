package tv.own.owntv.core.repository

import android.os.SystemClock
import android.util.Log
import androidx.room.execSQL
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import tv.own.owntv.core.CorePerf
import tv.own.owntv.core.database.BulkInsertHelper
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.customize.SectionCustomizations
import tv.own.owntv.core.database.dao.ChannelDao
import tv.own.owntv.core.database.dao.EpgDao
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgChannelEntity
import tv.own.owntv.core.epg.ArchiveGuidePlan
import tv.own.owntv.core.epg.EpgMatcher
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.database.entity.computeContentHash
import tv.own.owntv.core.database.entity.withDetails
import tv.own.owntv.core.epg.FeedDedupe
import tv.own.owntv.core.live.epgKeyOf
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.network.HttpClient
import tv.own.owntv.core.parser.XmltvParser
import tv.own.owntv.core.parser.XtreamClient

/**
 * Fetches and stores the bulk XMLTV guide for a source (Xtream `xmltv.php`, or a M3U playlist's
 * `url-tvg`). Only programmes overlapping a rolling window are kept, and finished rows are pruned, so
 * the guide stays bounded. The grid reads from [EpgDao]; per-channel now/next still uses Xtream's
 * short-EPG separately.
 */
class EpgRepository(
    private val epgDao: EpgDao,
    private val http: HttpClient,
    private val xtream: XtreamClient,
    private val channelDao: ChannelDao,
    private val customize: CustomizationStore,
    private val settings: SettingsRepository,
    private val context: android.content.Context,
    private val db: tv.own.owntv.core.database.OwnTVDatabase,
    private val bulkInsertHelper: BulkInsertHelper,
    private val sourceDao: tv.own.owntv.core.database.dao.SourceDao,
    private val stalkerEpg: tv.own.owntv.core.stalker.StalkerEpgLoader,
    private val epgSourceStore: tv.own.owntv.core.epg.EpgSourceStore? = null,
) {

    /** Where a source's downloaded XMLTV is cached, so a later smart-match can top up programmes from it
     *  without re-hitting the network (see [storeProgrammesForIdsFromCache]). */
    private fun cacheFile(storeId: Long) = java.io.File(context.cacheDir, "epg_$storeId$EPG_CACHE_SUFFIX")

    /**
     * Where the download is tee'd *while it runs*. It only becomes [cacheFile] once the parse has
     * completed cleanly, so a guide truncated by a network drop is never left behind under the name
     * readers trust. The `.tmp` suffix also keeps it out of [storeProgrammesForIdsFromCache]'s
     * `endsWith(".xmltv")` scan while it's being written.
     */
    private fun tempCacheFile(storeId: Long) = java.io.File(context.cacheDir, "epg_$storeId$EPG_CACHE_TEMP_SUFFIX")

    /**
     * Drop temp caches abandoned by a killed process. Only files older than the cache TTL are touched:
     * a *fresh* `.tmp` may belong to another source syncing right now, and deleting it would silently
     * cost that sync its cache.
     */
    private fun sweepOrphanedTempCaches(now: Long) {
        runCatching {
            context.cacheDir.listFiles()
                ?.forEach { if (isOrphanedEpgTempCache(it.name, it.lastModified(), now, CACHE_TTL_MS)) it.delete() }
        }
    }

    /**
     * Ensure every non-unique `epg_programmes` index exists — the Guide read-index
     * `(sourceId, epgChannelId)` turns the "which channels have guide data" lookup from a
     * multi-second full scan into a fast index scan; the others are Room-declared and get dropped
     * by an eligible fresh EPG bulk import, so this pass must recreate ALL of them (the canonical
     * list is shared with BulkInsertHelper's restore and the migration heal — a missing index would
     * crash the next migration's schema validation). Indexes are **permanent** and
     * **auto-maintained** by SQLite, so this builds them exactly once (in the background) and is an
     * instant no-op every call after. Run at startup (for users who already have EPG) and after
     * each EPG sync (for brand-new EPG).
     */
    /**
     * Give deleted guide rows back to the box (owner 12.11: "the app already takes over a gigabyte").
     * SQLite never shrinks its file by itself: every pruned day stays as free pages. When those pass
     * [COMPACT_FREE_BYTES] and the box has room for the copy VACUUM makes, rewrite the file once; the WAL
     * is truncated either way. Runs after a guide sync, in the background; any failure is only logged.
     */
    suspend fun compactIfBloated(force: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            val startedAt = SystemClock.elapsedRealtime()
            val freedMb = db.useWriterConnection { connection ->
                suspend fun pragma(name: String): Long =
                    connection.usePrepared("PRAGMA $name") { st -> if (st.step()) st.getLong(0) else 0L }
                val page = pragma("page_size")
                val free = pragma("freelist_count") * page
                val total = pragma("page_count") * page
                val room = context.filesDir.usableSpace
                // VACUUM rewrites the whole file and blocks every write meanwhile (minutes on a TV box). With the app on
                // screen it waits for another time: the free pages are reused by the next guide anyway.
                val quiet = force || !appOnScreen()
                if (quiet && free >= COMPACT_FREE_BYTES && room > total + COMPACT_HEADROOM_BYTES) {
                    connection.execSQL("VACUUM")
                }
                if (quiet) runCatching { connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() } }
                free / (1024 * 1024)
            }
            Log.i("EpgRepository", "compact freeMb=$freedMb ms=${SystemClock.elapsedRealtime() - startedAt}")
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w("EpgRepository", "Unable to compact database", e)
        }
    }

    /** The app's window is in front of the user right now (a sync running as a foreground service does not count). */
    private fun appOnScreen(): Boolean = runCatching {
        android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
            .importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(true)

    private fun watching(): Boolean = runCatching {
        org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.live.WatchSession>().watching.value.isNotEmpty()
    }.getOrDefault(true)

    private suspend fun truncateWal() = withContext(Dispatchers.IO) {
        runCatching {
            db.useWriterConnection { connection -> connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() } }
        }.onFailure { Log.w("EpgRepository", "Unable to truncate the database log", it) }
    }

    suspend fun ensureEpgIndexes() = withContext(Dispatchers.IO) {
        try {
            val startedAt = SystemClock.elapsedRealtime()
            db.useWriterConnection { connection ->
                tv.own.owntv.core.database.OwnTVDatabase.EXPECTED_NON_UNIQUE_INDEXES
                    .getValue("epg_programmes")
                    .forEach { connection.execSQL(it) }
            }
            Log.d("EpgRepository", "ensureEpgIndexes ms=${SystemClock.elapsedRealtime() - startedAt}")
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w("EpgRepository", "Unable to create EPG guide index", e)
        }
    }

    /**
     * The set of normalised EPG ids the user's channels actually reference: every channel's tvg-id plus
     * any persisted smart-match overrides. Public XMLTV feeds carry thousands of channels the user doesn't
     * have, so the bulk sync filters programmes to this set instead of storing the whole feed. Returns null
     * when we can't determine any ids (no channels / no tvg-ids) — caller then stores everything (never
     * filter the guide down to empty).
     */
    /**
     * How far forward the guide is stored, from the user's "Guide days to keep".
     *
     * Read per sync rather than cached, so changing the setting takes effect on the next refresh
     * without an app restart. One value feeds the sync window and the prune, so the two can never
     * disagree about what should be on disk.
     */
    private suspend fun guideAheadMs(): Long =
        settings.guideDaysToKeep.first().toLong() * 24 * 60 * 60 * 1000

    /**
     * How far back the guide is fetched and kept (owner 3.12: «сколько дней хранить телепрограмму»):
     * 3 / 7 / 14 days, or «as the provider» = the full [WINDOW_BACK_MS] for channels that can replay it.
     */
    private suspend fun pastWindowMs(): Long {
        val days = settings.guidePastDays.first()
        return if (days == tv.own.owntv.core.settings.GuideRetention.PAST_AS_PROVIDER) WINDOW_BACK_MS else days * DAY_MS
    }

    /** The user changed «сколько дней хранить»: drop what is now beyond it and give the space back at once. */
    suspend fun applyPastDays() = withContext(Dispatchers.IO) {
        checkup("past-days-before")
        runCatching { pruneFinishedProgrammes(System.currentTimeMillis()) }
        runCatching { compactIfBloated(force = true) }
        checkup("past-days-after")
        runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.live.LiveEpgReader>().clearCache() }
    }

    private suspend fun neededEpgIds(): Set<String>? {
        val ids = HashSet<String>()
        try {
            channelDao.allEpgChannelIds().forEach { ids.add(it) } // already lower+trim from SQL
        } catch (c: CancellationException) {
            throw c
        } catch (e: NoProgrammesInWindowException) {
            throw e
        } catch (e: Exception) {
            Log.w("EpgRepository", "Unable to read channel EPG ids — using unfiltered guide sync", e)
        }
        try {
            // EVERY profile's matches, not just the one that happens to be signed in. The sync filters
            // the feed down to this set, so reading only the active profile silently dropped every
            // other profile's hand-matched channels out of the download — their guide then emptied on
            // the next sync, and switching profile was the only way to notice.
            for (profile in db.profileDao().getAllOnce()) {
                customize.observe(profile.id, MediaType.LIVE).first().epgMatches.values
                    .forEach { ids.add(it.trim().lowercase()) }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w("EpgRepository", "Unable to read custom EPG matches — using unfiltered guide sync", e)
        }
        return ids.ifEmpty { null }
    }

    /**
     * The guide ids whose **past** is worth keeping: every catch-up channel's own id, plus whatever a
     * hand-made match points it at.
     *
     * The match half is the part that is easy to get wrong and expensive to get wrong. A matched
     * catch-up channel reads its guide under a *different* id from its own `epgChannelId`, so a prune
     * that consulted only the column would delete exactly the history that channel needs, and the
     * user would find their archive empty on the channels they had bothered to fix by hand. Every
     * profile's matches are consulted, for the same reason [neededEpgIds] consults them all.
     *
     * Resolved through [tv.own.owntv.core.customize.EpgMatchResolver], not the raw map, so a match
     * made before a playlist was deleted and re-added still protects its history.
     */
    private suspend fun catchupGuideIds(): Set<String>? {
        val ids = HashSet<String>()
        val catchupChannels = runCatching { channelDao.allCatchupChannels() }.getOrElse {
            Log.w("EpgRepository", "Unable to read catch-up channels — keeping all history this run", it)
            return null
        }
        if (catchupChannels.isEmpty()) return emptySet()
        catchupChannels.forEach { ch ->
            ch.epgChannelId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let(ids::add)
        }
        try {
            for (profile in db.profileDao().getAllOnce()) {
                val resolver = customize.observe(profile.id, MediaType.LIVE).first().epgMatchResolver
                catchupChannels.forEach { ch ->
                    resolver.epgIdFor(ch)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let(ids::add)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            // A hand-matched catch-up channel reads its guide under an id that is NOT its own column,
            // so without the matches this set is incomplete — and pruning against an incomplete set
            // deletes exactly the archive the user bothered to fix by hand. Decline to prune instead.
            Log.w("EpgRepository", "Unable to read EPG matches — keeping all history this run", e)
            return null
        }
        return ids
    }

    /**
     * Drop finished programmes, keeping a full archive **only for channels that can replay it**.
     *
     * Seven days of history used to be kept for every channel. On a 7,083-channel lineup where a few
     * hundred have catch-up, that is overwhelmingly history nobody can watch — and it is not free: it
     * inflates every scan, every DISTINCT, the ANALYZE, the backup, and the prune itself, which was
     * measured at 38.9 s of a 112 s sync on the maintainer's television.
     *
     * Everything else keeps [RECENT_PAST_MS], which is what the player overlay's "Before" slot and a
     * just-finished programme need, and nothing more.
     *
     * The keep-set goes into a temporary table rather than an `IN (...)` list: it can run to thousands
     * of ids, and SQLite rejects a statement with more than 999 bound parameters on older Android.
     */
    private suspend fun pruneFinishedProgrammes(now: Long) = withContext(Dispatchers.IO) {
        val pastMs = pastWindowMs()
        val archiveCutoff = now - pastMs
        // Channels that cannot replay keep a few days only — and never more than the chosen window.
        val recentCutoff = now - minOf(RECENT_PAST_MS, pastMs, 3L * DAY_MS)
        // Anything beyond the horizon the user asked for is dropped as well, so lowering "Guide days
        // to keep" actually frees the space rather than leaving orphaned rows the sync stops touching.
        runCatching { epgDao.pruneFuture(now + guideAheadMs()) }
            .onFailure { Log.w("EpgRepository", "Unable to prune beyond the guide horizon", it) }
        // Beyond the archive window nothing is replayable, whatever the channel is.
        epgDao.prune(archiveCutoff)

        val keep = catchupGuideIds()
        if (keep == null) {
            // Could not work out which channels can replay their past. Deleting on a guess would take
            // archives that cannot be re-downloaded, so this run keeps everything inside the archive
            // window and tries again on the next sync. Costs disk; cannot cost data.
            CorePerf.log { "epg_retention skipped=unknown-catchup archiveH=${WINDOW_BACK_MS / 3_600_000}" }
            return@withContext
        }
        if (keep.isEmpty()) {
            // No catch-up anywhere: nothing can replay anything, so keep only the recent past.
            epgDao.prune(recentCutoff)
            CorePerf.log { "epg_retention catchupIds=0 recentPastH=${RECENT_PAST_MS / 3_600_000}" }
            return@withContext
        }
        db.useWriterConnection { connection ->
            connection.execSQL("CREATE TEMP TABLE IF NOT EXISTS `epg_keep_history` (`epgChannelId` TEXT PRIMARY KEY NOT NULL)")
            connection.execSQL("DELETE FROM `epg_keep_history`")
            // Room's own transaction helper rather than hand-written BEGIN/COMMIT: this runs on a
            // pooled connection that Room may already have in a transaction, and immediateTransaction
            // handles the nesting.
            connection.immediateTransaction {
                usePrepared("INSERT OR IGNORE INTO `epg_keep_history` VALUES (?)") { statement ->
                    keep.forEach {
                        statement.clearBindings()
                        statement.bindText(1, it)
                        statement.step()
                        statement.reset()
                    }
                }
            }
            connection.usePrepared(
                "DELETE FROM `epg_programmes` WHERE `stopMs` < ? " +
                    "AND `epgChannelId` NOT IN (SELECT `epgChannelId` FROM `epg_keep_history`)",
            ) { statement ->
                statement.bindLong(1, recentCutoff)
                statement.step()
            }
            connection.execSQL("DROP TABLE IF EXISTS `epg_keep_history`")
        }
        CorePerf.log { "epg_retention catchupIds=${keep.size} recentPastH=${RECENT_PAST_MS / 3_600_000} archiveH=${WINDOW_BACK_MS / 3_600_000}" }
    }

    /**
     * One line on what the guide table holds after a sync: rows per source (and how many of them are
     * already over), how many distinct time slots that is across sources, and the oldest row. Tells
     * whether a big table is history, the future, or the same programmes stored once per source.
     */
    private suspend fun logGuideStorage(now: Long) {
        // These counts read the whole guide on the writer connection (10+ s on a box), after every sync, only for the log.
        if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) logGuideStorageNow(now)
    }

    private suspend fun logGuideStorageNow(now: Long) = withContext(Dispatchers.IO) {
        runCatching {
            db.useWriterConnection { connection ->
                val perSource = StringBuilder()
                connection.usePrepared(GUIDE_STORAGE_PER_SOURCE_SQL) { st ->
                    st.bindLong(1, now)
                    while (st.step()) perSource.append(" s").append(st.getLong(0)).append('=').append(st.getLong(1))
                        .append("/past=").append(st.getLong(2)).append("/ch=").append(st.getLong(3))
                }
                val slots = connection.usePrepared(GUIDE_STORAGE_SLOTS_SQL) { st -> if (st.step()) st.getLong(0) else -1L }
                val oldest = connection.usePrepared(GUIDE_STORAGE_OLDEST_SQL) { st -> if (st.step()) st.getLong(0) else now }
                CorePerf.log { "epg_storage slots=$slots oldestH=${(now - oldest) / 3_600_000}$perSource" }
            }
        }.onFailure { Log.w("EpgRepository", "guide storage stats failed", it) }
        checkup("guide-sync")
    }

    /**
     * Owner 3.12: «полный чекап приставки» in the exported log — free space on the box, what the app takes
     * (database, WAL, image cache, other cache, files), what the database holds (rows per table, free pages)
     * and memory. Written at the points where it matters: start, after each sync, around deleting the guide,
     * after changing «сколько дней хранить». One line per group, so a log can be read without guessing.
     */
    suspend fun checkup(reason: String) = withContext(Dispatchers.IO) {
        runCatching {
            // Owner 14.12: this ran at every start and scanned the whole guide (16 s on the VS KM6) while the home
            // screen was loading. The light part (free space, database and WAL size) stays; the table scans and the
            // directory walks run only for a reason that asks for them ([HEAVY_CHECKUP_REASONS]).
            val heavy = reason in HEAVY_CHECKUP_REASONS
            fun mb(f: java.io.File?): Long = if (!heavy) -1L else (f?.takeIf { it.exists() }?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L) / (1024 * 1024)
            val dbFile = context.getDatabasePath(tv.own.owntv.core.database.OwnTVDatabase.NAME)
            fun fileMb(f: java.io.File): Long = if (f.exists()) f.length() / (1024 * 1024) else 0L
            val stat = android.os.StatFs(context.filesDir.absolutePath)
            val freeMb = stat.availableBytes / (1024 * 1024)
            val totalMb = stat.totalBytes / (1024 * 1024)
            CorePerf.log {
                "checkup[$reason] box freeMb=$freeMb totalMb=$totalMb | app dataMb=${mb(context.filesDir.parentFile)} " +
                    "dbMb=${fileMb(dbFile)} walMb=${fileMb(java.io.File(dbFile.path + "-wal"))} " +
                    "imagesMb=${mb(java.io.File(context.cacheDir, IMAGE_CACHE_DIR))} cacheMb=${mb(context.cacheDir)} filesMb=${mb(context.filesDir)}"
            }
            if (!heavy) {
                val rt = Runtime.getRuntime()
                CorePerf.log { "checkup[$reason] heapUsedMb=${(rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)} heapMaxMb=${rt.maxMemory() / (1024 * 1024)}" }
                return@runCatching
            }
            val rows = StringBuilder()
            val pages = StringBuilder()
            db.useWriterConnection { connection ->
                for (table in CHECKUP_TABLES) {
                    val n = runCatching { connection.usePrepared("SELECT COUNT(*) FROM $table") { st -> if (st.step()) st.getLong(0) else -1L } }.getOrDefault(-1L)
                    rows.append(' ').append(table).append('=').append(n)
                }
                suspend fun pragma(name: String): Long =
                    runCatching { connection.usePrepared("PRAGMA $name") { st -> if (st.step()) st.getLong(0) else 0L } }.getOrDefault(-1L)
                val page = pragma("page_size")
                pages.append(" pageKb=").append(page / 1024).append(" totalMb=").append(pragma("page_count") * page / (1024 * 1024))
                    .append(" freeMb=").append(pragma("freelist_count") * page / (1024 * 1024))
            }
            CorePerf.log { "checkup[$reason] rows$rows | pages$pages" }
            // Owner 9.12 (п.188): the real size of the guide, of the app, of pictures, what could be saved, and when the guide
            // was last cleared completely — so the log shows the whole picture.
            if (reason in REPORT_REASONS) runCatching { storageReport(reason, dbFile) }
            val rt = Runtime.getRuntime()
            CorePerf.log { "checkup[$reason] heapUsedMb=${(rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)} heapMaxMb=${rt.maxMemory() / (1024 * 1024)}" }
        }.onFailure { Log.w("EpgRepository", "checkup failed", it) }
    }

    /**
     * Owner 9.12 (п.188): sizes by bytes of text actually stored (SQLite keeps no per-table size without a special build),
     * plus the estimates of what each way to shrink the guide would give. The ways overlap, so they are NOT additive.
     */
    private suspend fun storageReport(reason: String, dbFile: java.io.File) {
        fun mbOf(bytes: Long) = bytes / (1024 * 1024)
        fun dirBytes(f: java.io.File?): Long = f?.takeIf { it.exists() }?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val now = System.currentTimeMillis()
        val farBefore = now - DAY_MS
        val farAfter = now + 2 * DAY_MS
        var rows = 0L; var titleB = 0L; var descB = 0L; var chanB = 0L; var catB = 0L; var farDescB = 0L; var distinctDescB = 0L; var channels = 0L
        db.useWriterConnection { connection ->
            suspend fun longs(sql: String, n: Int): LongArray =
                runCatching { connection.usePrepared(sql) { st -> if (st.step()) LongArray(n) { st.getLong(it) } else LongArray(n) } }.getOrDefault(LongArray(n))
            fun len(col: String) = "SUM(LENGTH(CAST(IFNULL($col,'') AS BLOB)))"
            val a = longs("SELECT COUNT(*), ${len("title")}, ${len("description")}, ${len("epgChannelId")}, ${len("categories")}, COUNT(DISTINCT epgChannelId) FROM epg_programmes", 6)
            rows = a[0]; titleB = a[1]; descB = a[2]; chanB = a[3]; catB = a[4]; channels = a[5]
            farDescB = longs("SELECT ${len("description")} FROM epg_programmes WHERE stopMs < $farBefore OR startMs > $farAfter", 1)[0]
            distinctDescB = longs("SELECT ${len("d")} FROM (SELECT DISTINCT description AS d FROM epg_programmes WHERE description IS NOT NULL)", 1)[0]
        }
        // Row = ~40 bytes of numbers + the texts; four indexes carry the times, two of them also the channel id.
        val tableB = rows * 40 + titleB + descB + chanB + catB
        val indexB = rows * 80 + 2 * chanB
        val guideB = tableB + indexB
        val dbB = dbFile.length() + java.io.File(dbFile.path + "-wal").let { if (it.exists()) it.length() else 0L }
        val imagesB = dirBytes(java.io.File(context.cacheDir, IMAGE_CACHE_DIR))
        val appB = dirBytes(context.filesDir.parentFile) + dirBytes(context.externalCacheDir)
        CorePerf.log {
            "storage[$reason] appMb=${mbOf(appB)} dbMb=${mbOf(dbB)} guideEstMb=${mbOf(guideB)} (table=${mbOf(tableB)} indexes=${mbOf(indexB)}) " +
                "imagesMb=${mbOf(imagesB)} otherInDbMb=${mbOf((dbB - guideB).coerceAtLeast(0L))} | guide rows=$rows channels=$channels " +
                "titleMb=${mbOf(titleB)} descMb=${mbOf(descB)} chanIdMb=${mbOf(chanB)} categoriesMb=${mbOf(catB)}"
        }
        val farSave = farDescB
        val dedupeSave = (descB - distinctDescB).coerceAtLeast(0L)
        val chanIntSave = (3 * chanB - 3 * rows * 4).coerceAtLeast(0L)
        val deflateSave = (descB - farDescB) / 2
        val dropIndexSave = chanB + rows * 16
        CorePerf.log {
            "storage[$reason] couldSaveMb (estimates, they overlap): descriptionsOnlyNear(±1d..+2d)=${mbOf(farSave)} " +
                "sameDescriptionStoredOnce=${mbOf(dedupeSave)} channelIdAsNumber=${mbOf(chanIntSave)} " +
                "deflateDescriptions≈${mbOf(deflateSave)} dropRedundantIndex≈${mbOf(dropIndexSave)}"
        }
        val prefs = context.getSharedPreferences(STORAGE_PREFS, android.content.Context.MODE_PRIVATE)
        val lastAt = prefs.getLong(KEY_LAST_CLEAR_AT, 0L)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        CorePerf.log {
            if (lastAt == 0L) "storage[$reason] lastFullGuideClear=never since this log exists"
            else "storage[$reason] lastFullGuideClear=${fmt.format(java.util.Date(lastAt))} (${(now - lastAt) / 3_600_000} h ago) " +
                "removedRows=${prefs.getLong(KEY_LAST_CLEAR_ROWS, -1L)} tookMs=${prefs.getLong(KEY_LAST_CLEAR_MS, -1L)}"
        }
    }

    private fun rememberFullClear(rows: Long, tookMs: Long) {
        context.getSharedPreferences(STORAGE_PREFS, android.content.Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_CLEAR_AT, System.currentTimeMillis()).putLong(KEY_LAST_CLEAR_ROWS, rows).putLong(KEY_LAST_CLEAR_MS, tookMs).apply()
    }

    /**
     * Per guide id, the earliest stop time a sync accepts — [pruneFinishedProgrammes]' rule, applied
     * before writing instead of after. Unknown catch-up set: the whole window, as retention does.
     */
    private suspend fun pastCutoff(now: Long, archiveFrom: Long): (String) -> Long {
        val keep = catchupGuideIds() ?: return { archiveFrom }
        val recent = now - RECENT_PAST_MS
        return { key -> if (key in keep) archiveFrom else recent }
    }

    /** The guide URL for a source, or null if it has no EPG feed. A manual EPG URL always wins. */
    fun guideUrl(source: SourceEntity): String? = when (source.type) {
        SourceType.XTREAM -> source.epgUrl?.takeIf { it.isNotBlank() } ?: xtream.xmltvUrl(source)
        SourceType.M3U -> source.epgUrl?.takeIf { it.isNotBlank() }
        SourceType.LOCAL_BACKUP -> null
        // Stalker: user-pasted XMLTV, or the portal-advertised one adopted into epgUrl at sync
        // (StalkerSyncer.adoptPortalXmltvUrl) — and failing both, the portal's OWN
        // guide, addressed by the marker URL below — unless the user has switched that off for this
        // playlist. A portal that offers no XMLTV is the common case, and it used to mean no guide and
        // no catch-up at all.
        SourceType.STALKER -> source.epgUrl?.takeIf { it.isNotBlank() }
            ?: stalkerGuideUrl(source.id).takeIf { source.importPortalEpg }
    }

    /**
     * Every guide feed a source offers. An M3U header may advertise several XMLTV feeds in one
     * comma-separated `url-tvg` (a provider covering two countries, say), and the whole string used to
     * be stored — and requested — as one address, which can only 404. Splitting here rather than at
     * import means playlists that already stored a joined value are fixed without a migration.
     */
    fun guideUrls(source: SourceEntity): List<String> = splitGuideUrls(guideUrl(source))

    /** Who uses one guide and since when it keeps programmes (owner 14.12, п.215). */
    data class SourceUsage(
        /** Each playlist or portal that loads this guide, with the profiles that have it. Empty: nobody does. */
        val users: List<Pair<String, List<String>>>,
        val oldestStartMs: Long?,
    )

    suspend fun sourceUsage(guide: tv.own.owntv.core.epg.EpgSource): SourceUsage = withContext(Dispatchers.IO) {
        fun norm(u: String) = u.trim().trimEnd('/').lowercase()
        val key = norm(guide.url)
        val portalId = stalkerSourceIdOf(guide.url)
        val users = sourceDao.getAllOnce().filter { s -> s.id == portalId || guideUrls(s).any { norm(it) == key } }
        val profiles = db.profileDao().getAllOnce().map { p -> p.name to sourceDao.sourceIdsForProfile(p.id).toSet() }
        val named = users.map { s -> s.name to profiles.filter { s.id in it.second }.map { it.first } }
        val oldest = runCatching { epgDao.oldestStart(guide.id) }.getOrNull()
        SourceUsage(named, oldest)
    }

    fun hasGuide(source: SourceEntity): Boolean = guideUrl(source) != null

    /**
     * Owner 30.11: a portal's guide is registered as an EPG source `stalker://<playlist id>`. When that
     * playlist is deleted the entry and its programmes stayed behind, and the next refresh kept loading a
     * guide nobody can see. Removes every such guide whose playlist is gone; returns how many.
     */
    suspend fun purgeOrphanPortalGuides(): Int {
        val store = epgSourceStore ?: return 0
        val alive = sourceDao.getAllOnce().map { it.id }.toSet()
        var purged = 0
        for (guide in store.getAll()) {
            val portalId = stalkerSourceIdOf(guide.url) ?: continue
            if (portalId in alive) continue
            deleteSourceInSlices(guide.id)
            epgDao.clearChannelsForSource(guide.id)
            store.remove(guide.id)
            purged++
        }
        // Owner 30.11: «Американский пирог» stayed on a channel whose current feed has no such programme. A guide
        // that is no longer on the EPG list is never refreshed, yet its rows are still read next to the live
        // ones. Negative ids belong to the EPG-source list; a positive id is a playlist (on-demand rows).
        val listed = store.getAll().map { it.id }.toSet()
        for (id in epgDao.programmeSourceIds()) {
            val orphan = if (id < 0) id !in listed else id !in alive
            if (!orphan) continue
            deleteSourceInSlices(id)
            epgDao.clearChannelsForSource(id)
            purged++
        }
        return purged
    }

    /**
     * Refresh one playlist source's guide (used by the one-time migration). Returns programmes written.
     * Only the first feed of a comma-separated header is synced *here*: everything stored under one id
     * is one feed's worth of guide, and a second download would prune the first one's programmes as
     * stale. The further feeds are registered as EPG sources of their own, each with its own id, and
     * refreshed through [refreshUrl] like any other feed.
     */
    suspend fun refresh(source: SourceEntity, onProgress: (channels: Int, programmes: Int) -> Unit = { _, _ -> }): Int {
        val urls = guideUrls(source)
        if (urls.isEmpty()) return 0
        val store = epgSourceStore
        var total = 0
        var anySucceeded = false
        var failure: Exception? = null
        for ((index, url) in urls.withIndex()) {
            // The first feed keeps writing under the playlist's own id, exactly as one feed always has: the
            // guide already stored there stays valid and a portal's marker URL still resolves against it.
            // Further feeds are registered in the EPG list and stored under their own ids.
            val extraId = if (index == 0) null else store?.ensure(source.name, url, source.userAgent)?.id
            val storeId = if (index == 0) source.id else extraId ?: -(source.id * 1000 + index)
            val now = System.currentTimeMillis()
            try {
                val written = refreshUrl(storeId, url, source.userAgent, onProgress = onProgress)
                if (extraId != null) store?.setSynced(extraId, now, null)
                total += written
                anySucceeded = true
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (extraId != null) store?.setSynced(extraId, now, e.message)
                failure = e
            }
        }
        if (failure != null && !anySucceeded) throw failure
        return total
    }

    /**
     * Download [url] (XMLTV, gzip-aware) into the guide tables keyed by [storeId], keeping only the
     * rolling window. Used for standalone EPG sources (negative ids). Throws on network/parse failure.
     */
    private val guideSyncLocks = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.sync.Mutex>()

    suspend fun refreshUrl(
        storeId: Long,
        url: String,
        userAgent: String?,
        programmeIds: Set<String>? = null,
        onProgress: (channels: Int, programmes: Int) -> Unit = { _, _ -> },
        /** 0..1 where the source can tell how far it is (a portal's own guide); never called for plain XMLTV. */
        onFraction: (Float) -> Unit = {},
        /** The portal's guide itself is stored; what follows (archive days, tidying) is extra. */
        onStored: suspend () -> Unit = {},
    ): Int = guideSyncLocks.getOrPut(storeId) { kotlinx.coroutines.sync.Mutex() }.withLock {
        refreshUrlLocked(storeId, url, userAgent, programmeIds, onProgress, onFraction, onStored)
    }

    private suspend fun refreshUrlLocked(
        storeId: Long,
        url: String,
        userAgent: String?,
        programmeIds: Set<String>?,
        onProgress: (channels: Int, programmes: Int) -> Unit,
        onFraction: (Float) -> Unit = {},
        onStored: suspend () -> Unit = {},
    ): Int = withContext(tv.own.owntv.core.util.BackgroundWork.dispatcher) {
        // A portal guide is not a download, so it cannot go through the XMLTV path below — but it is
        // stored, pruned, matched and read exactly like one, which is why it is addressed as a URL
        // and lives in the same EPG-source list with the same "sync now" button and error line.
        stalkerSourceIdOf(url)?.let { portalSourceId ->
            return@withContext refreshFromPortal(storeId, portalSourceId, onProgress, onFraction, onStored)
        }
        val now = System.currentTimeMillis()
        val startedAt = SystemClock.elapsedRealtime()
        val from = now - pastWindowMs()
        val aheadMs = guideAheadMs()
        val to = now + aheadMs
        val sourceEmpty = epgDao.countForSources(listOf(storeId)) == 0
        val freshSource = sourceEmpty || programmeIds != null

        // Filter programmes to the channels the user actually has (tvg-ids + persisted matches). Public
        // feeds carry far more channels than the user owns, so this is the single biggest sync speedup —
        // ~10–20× fewer rows. We still store ALL <channel> entries (cheap, needed as smart-match candidates).
        // Null = couldn't determine any ids → don't filter (never reduce the guide to empty).
        val needed = programmeIds ?: neededEpgIds()
        Log.d("EpgRepository", "EPG channel filter sourceId=$storeId ids=${needed?.size ?: 0} active=${needed != null}")
        // miptv refreshes at every switch-on: a guide file that is the same as last time is not downloaded and read again
        // (once a day it is, so the far end of the stored days keeps moving on).
        val stamps = context.getSharedPreferences("guide_file_stamps", android.content.Context.MODE_PRIVATE)
        val stamp = if (tv.own.owntv.core.CoreBuildInfo.operatorEdition && programmeIds == null) {
            http.fileStamp(url, userAgent)?.let { "$it|$aheadMs|${needed?.hashCode() ?: 0}" }
        } else null
        if (stamp != null && !sourceEmpty && stamps.getString("stamp_$storeId", null) == stamp &&
            now - stamps.getLong("at_$storeId", 0L) in 0 until SAME_FILE_MS
        ) {
            Log.i("EpgRepository", "guide file unchanged sourceId=$storeId: not downloaded")
            return@withContext 0
        }
        val chunkSize = if (freshSource) BulkInsertHelper.CHUNK_FRESH else BulkInsertHelper.CHUNK
        val channels = LinkedHashMap<String, EpgChannelEntity>()
        val channelsWithProgrammes = HashSet<String>()
        val buffer = ArrayList<EpgProgrammeEntity>(chunkSize)
        // Per-channel, lazily-loaded and capped hash tracker: huge guides (millions of programme rows)
        // must never be mirrored into one giant in-memory map on a low-RAM TV box. Channels beyond the
        // cap degrade to write-through (REPLACE on the natural-key unique index keeps that correct).
        val hashTracker = ProgrammeHashTracker(epgDao, storeId, freshSource, MAX_TRACKED_PROGRAMMES)
        val preloadStartedAt = SystemClock.elapsedRealtime()
        hashTracker.preload(db)
        Log.d("EpgRepository", "EPG hash preload sourceId=$storeId ms=${SystemClock.elapsedRealtime() - preloadStartedAt}")
        var processedCount = 0
        var parsedCount = 0
        var writtenCount = 0
        var inserted = 0
        var updated = 0
        var skipped = 0
        var parseCompleted = false
        var removedProgrammes = 0
        var removedChannels = 0
        // Timing trace: the download/parse and the DB writes are interleaved, so "write" is summed as
        // it happens and "parse" is what is left of the wall clock once it is taken out.
        var writeMs = 0L
        var pruneMs = 0L

        // Stream the feed: parse it as it downloads (no waiting for the whole file) while ALSO teeing the raw
        // bytes into a local cache file. The retained file lets a later smart-match top up just that channel's
        // programmes without another network round-trip — without slowing the live sync. The first
        // replacement batch is committed atomically so readers keep seeing the old guide until the new rows
        // are ready.
        // …tee'd to a temp name and promoted only on a clean parse: a truncated file would otherwise be
        // indistinguishable from a complete one for a full day, and a smart-match reading it would
        // conclude the missing channels simply have no schedule.
        val file = cacheFile(storeId)
        val tmpFile = tempCacheFile(storeId)
        sweepOrphanedTempCaches(now)
        suspend fun storeProgrammes(batch: List<EpgProgrammeEntity>) {
            if (batch.isEmpty()) return
            val startedAt = SystemClock.elapsedRealtime()
            writeProgrammes(batch)
            val batchMs = SystemClock.elapsedRealtime() - startedAt
            writeMs += batchMs
            Log.d(
                "EpgRepository",
                "EPG batch store sourceId=$storeId rows=${batch.size} writeMs=$batchMs",
            )
        }
        // One per sync: drops a feed's second copy of a programme before it is written (FeedDedupe).
        val feedDedupe = FeedDedupe()
        // The past is accepted only where retention would keep it: the recent past everywhere, the
        // whole archive window for catch-up channels. Accepting a week of history for every channel
        // and deleting it after the sync meant re-inserting all of it on every sync.
        val pastCutoffFor = pastCutoff(now, from)
        try {
            bulkInsertHelper.withOptimizedBulkInsert(
                "epg_programmes",
                ftsTable = null,
                eligible = false,
                ftsOnly = false,
            ) {
                tmpFile.outputStream().use { out ->
                    // Owner 30.11: a refresh must fetch a fresh guide, never a copy an intermediate cache kept.
                    http.get(url, userAgent, maxAttempts = EPG_DOWNLOAD_ATTEMPTS, headers = EPG_FRESH_HEADERS) { input ->
                        XmltvParser.parse(
                            TeeInputStream(input, out),
                            onChannel = { id, name, icon ->
                                // Ids are stored normalized (trim+lowercase) so guide lookups can use the
                                // (epgChannelId, startMs) index directly — XMLTV ids often differ from the
                                // panel's epg_channel_id only in case.
                                val key = id.trim().lowercase()
                                channels.getOrPut(key) {
                                    // Normalized here, once per sync, instead of on every keystroke
                                    // of the "Match EPG" search and every auto-match run.
                                    EpgChannelEntity(
                                        sourceId = storeId,
                                        epgChannelId = key,
                                        displayName = name,
                                        iconUrl = icon,
                                        normName = name?.let(EpgMatcher::normalizeForEpg),
                                        normId = EpgMatcher.normalizeForEpg(key),
                                    )
                                }
                            },
                            onProgramme = { channelId, startMs, stopMs, title, desc, details ->
                                // «Остановить» must stop a guide that has nothing new to write, too.
                                if (++parsedCount % 1_000 == 0) currentCoroutineContext().ensureActive()
                                val key = channelId.trim().lowercase()
                                if (stopMs > pastCutoffFor(key) && startMs < to && (needed == null || key in needed) &&
                                    feedDedupe.accept(key, startMs, stopMs, title)
                                ) {
                                    channelsWithProgrammes.add(key)
                                    val programme = EpgProgrammeEntity(
                                        sourceId = storeId,
                                        epgChannelId = key,
                                        startMs = startMs,
                                        stopMs = stopMs,
                                        title = title,
                                        description = desc,
                                    ).withDetails(details)
                                    val hash = programme.computeContentHash()
                                    when (val decision = hashTracker.observe(key, startMs, hash)) {
                                        is ProgrammeDecision.New -> {
                                            buffer.add(programme.copy(contentHash = hash))
                                            inserted++
                                        }
                                        is ProgrammeDecision.Changed -> {
                                            buffer.add(programme.copy(id = decision.id, contentHash = hash))
                                            updated++
                                        }
                                        ProgrammeDecision.Unchanged -> skipped++
                                        // Over the memory cap (or duplicate-in-feed fallback): write through —
                                        // the unique (sourceId, epgChannelId, startMs) index + REPLACE dedupe.
                                        ProgrammeDecision.WriteThrough -> {
                                            buffer.add(programme.copy(contentHash = hash))
                                            inserted++
                                        }
                                    }
                                    processedCount++
                                    if (buffer.size >= chunkSize) {
                                        val batchSize = buffer.size
                                        storeProgrammes(buffer.toList())
                                        writtenCount += batchSize
                                        buffer.clear()
                                        onProgress(channelsWithProgrammes.size, processedCount)
                                    } else if (processedCount == 1 || processedCount % PROGRESS_PROGRAMME_STEP == 0) {
                                        onProgress(channelsWithProgrammes.size, processedCount)
                                    }
                                }
                            },
                            channelFilter = needed,
                        )
                    }
                }
                if (buffer.isNotEmpty()) {
                    val batchSize = buffer.size
                    storeProgrammes(buffer.toList())
                    writtenCount += batchSize
                    buffer.clear()
                }
                if (channels.isNotEmpty()) {
                    val channelsStartedAt = SystemClock.elapsedRealtime()
                    writeChannels(storeId, channels.values)
                    val channelsMs = SystemClock.elapsedRealtime() - channelsStartedAt
                    writeMs += channelsMs
                    Log.d(
                        "EpgRepository",
                        "EPG channels store sourceId=$storeId rows=${channels.size} ms=$channelsMs",
                    )
                }
                parseCompleted = true
            }
            if (programmeIds == null && parseCompleted && channels.isNotEmpty() && processedCount == 0) {
                // Filtered to the playlists' channels and none of the feed's is one of them: the guide
                // has programmes, just for channels no playlist links to yet.
                if (needed != null && channels.keys.none { it in needed }) throw GuideMatchesNoChannelException()
                throw NoProgrammesInWindowException()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: NoProgrammesInWindowException) {
            throw e
        } catch (e: Exception) {
            if (programmeIds != null) throw e
            // Network drop or an unrecoverable parse position. Keep whatever we already pulled — a partial
            // guide beats none — and only fail outright if we got nothing at all.
            if (writtenCount == 0 && buffer.isEmpty() && channels.isEmpty()) throw e
            if (buffer.isNotEmpty()) {
                val batchSize = buffer.size
                storeProgrammes(buffer.toList())
                writtenCount += batchSize
                buffer.clear()
            }
            if (channels.isNotEmpty()) {
                val channelsStartedAt = SystemClock.elapsedRealtime()
                writeChannels(storeId, channels.values)
                val channelsMs = SystemClock.elapsedRealtime() - channelsStartedAt
                writeMs += channelsMs
                Log.d(
                    "EpgRepository",
                    "EPG channels store sourceId=$storeId rows=${channels.size} ms=$channelsMs",
                )
            }
            Log.w("EpgRepository", "EPG sync incomplete — keeping partial (written=$writtenCount accepted=$processedCount inserted=$inserted updated=$updated skipped=$skipped)", e)
        } finally {
            // The rows already written stay (a partial guide still beats none) — only the *cache file*
            // is held to a completeness bar, because unlike the rows it gets re-read later as if it were
            // the whole feed. Anything short of a clean parse leaves the previous good cache in place.
            if (parseCompleted && tmpFile.length() > 0) {
                if (!(file.delete() || !file.exists()) || !tmpFile.renameTo(file)) {
                    Log.w("EpgRepository", "EPG cache promote failed storeId=$storeId — cache skipped this run")
                }
            }
            if (tmpFile.exists()) tmpFile.delete() // no-op after a successful rename
        }
        if (programmeIds != null) return@withContext 0
        // Everything above is download + parse + the writes interleaved with it; everything below is
        // retention. Splitting the wall clock here is what makes parseMs and pruneMs mean something.
        val parsedAt = SystemClock.elapsedRealtime()
        if (parseCompleted) {
            removedProgrammes = pruneRemovedProgrammes(storeId, hashTracker)
            removedChannels = pruneRemovedChannels(storeId, channels.keys)
            if (stamp != null) stamps.edit().putString("stamp_$storeId", stamp).putLong("at_$storeId", now).apply()
        }
        val pruneStartedAt = SystemClock.elapsedRealtime()
        pruneFinishedProgrammes(now)
        logGuideStorage(now)
        Log.d("EpgRepository", "EPG prune sourceId=$storeId ms=${SystemClock.elapsedRealtime() - pruneStartedAt}")
        // No collapse after the sync any more. Deleting one feed's copy of a programme another feed also
        // carries made it "missing" to that feed's next sync, which wrote it again — every row, every
        // sync. Copies inside one feed are now dropped while reading (FeedDedupe); copies across feeds
        // are left for EpgDedupe, which hides them on read as it always has.
        pruneMs = SystemClock.elapsedRealtime() - parsedAt
        ensureEpgIndexes() // new/refreshed EPG → make sure the Guide read-index exists (no-op if already there)
        // Owner 28.12 (п.397): a playlist's guide gives its space back too, as a portal's does — but never by
        // rewriting the file while something is being watched.
        if (watching()) truncateWal() else compactIfBloated()
        val analyzeStartedAt = SystemClock.elapsedRealtime()
        tv.own.owntv.core.util.UserActivity.awaitQuiet()
        runCatching { bulkInsertHelper.analyzeTables("epg_programmes", "epg_channels") }
            .onSuccess {
                Log.d("EpgRepository", "EPG analyze sourceId=$storeId ms=${SystemClock.elapsedRealtime() - analyzeStartedAt}")
            }
            .onFailure { Log.w("EpgRepository", "Unable to analyze EPG tables", it) }
        onProgress(channelsWithProgrammes.size, processedCount)
        Log.i(
            "EpgRepository",
            "EPG incremental sync sourceId=$storeId inserted=$inserted updated=$updated skipped=$skipped removedProgrammes=$removedProgrammes removedChannels=$removedChannels " +
                "accepted=$processedCount written=$writtenCount ms=${SystemClock.elapsedRealtime() - startedAt}",
        )
        CorePerf.log {
            val totalMs = SystemClock.elapsedRealtime() - startedAt
            "epg_sync sourceId=$storeId fresh=$freshSource filteredIds=${needed?.size ?: -1} " +
                "channelsIn=${channels.size} accepted=$processedCount written=$writtenCount " +
                "inserted=$inserted updated=$updated skipped=$skipped " +
                "removedProgrammes=$removedProgrammes removedChannels=$removedChannels " +
                "windowBackH=${WINDOW_BACK_MS / 3_600_000} windowAheadH=${aheadMs / 3_600_000} " +
                "parseMs=${parsedAt - startedAt - writeMs} writeMs=$writeMs pruneMs=$pruneMs " +
                "analyzeMs=${totalMs - (parsedAt - startedAt) - pruneMs} totalMs=$totalMs min=${"%.1f".format(totalMs / 60_000.0)}"
        }
        writtenCount
    }

    /**
     * Crawl a Stalker portal's own guide into the tables keyed by [storeId] (bulk `get_epg_info`
     * is still never used). Written in batches as it parses, so the payload is never
     * held; rows are keyed by the portal's channel id, which is what `StalkerSyncer` gives a portal
     * channel that has no XMLTV id of its own.
     *
     * A failed crawl throws with the guide left as it was. A crawl that returns nothing throws
     * [NoProgrammesInWindowException], the same answer the XMLTV path gives for a feed that carries
     * no programmes we can use — the apps already explain that one.
     */
    private suspend fun refreshFromPortal(
        storeId: Long,
        portalSourceId: Long,
        onProgress: (channels: Int, programmes: Int) -> Unit,
        onFraction: (Float) -> Unit = {},
        onStored: suspend () -> Unit = {},
    ): Int {
        val startedAt = SystemClock.elapsedRealtime()
        val source = sourceDao.getById(portalSourceId)
            ?: throw PortalGuideSourceGoneException(portalSourceId)
        // "Portal guide" switched off in Settings → Guide: nothing is asked of the portal.
        if (!source.importPortalEpg) throw NoProgrammesInWindowException()
        val now = System.currentTimeMillis()
        val from = now - pastWindowMs()
        val to = now + guideAheadMs()
        var written = 0
        val channels = LinkedHashSet<String>()
        // The portal keys its guide by its OWN channel id, but a channel that came with an `xmltv_id`
        // is stored under that instead — so the two disagree on exactly the channels most likely to
        // have a guide. Translate every row into the key its channel is actually stored under; a
        // portal id with no channel of its own keeps the portal id, which is what the fallback in
        // StalkerSyncer gives those channels anyway.
        val guideKeys = channelDao.guideKeysForSource(portalSourceId)
            .associate { it.remoteId.trim().lowercase() to it.epgChannelId.trim().lowercase() }
        val channelIds = channelDao.remoteIdsForSource(portalSourceId)
        var bulkDoneAt = 0L
        // Owner 25.12 (п.323: «очень долго грузила»): the portal's guide used to be written whole on every refresh —
        // hundreds of thousands of rows deleted and inserted again though hardly any had changed. Like an XMLTV feed
        // it now compares each programme with the stored one and writes only the new and the changed.
        val tracker = ProgrammeHashTracker(epgDao, storeId, epgDao.countForSources(listOf(storeId)) == 0, MAX_TRACKED_PROGRAMMES)
        tracker.preload(db)
        var rewritten = 0
        suspend fun store(batch: List<tv.own.owntv.core.stalker.StalkerEpgLoader.Row>) {
            val changed = ArrayList<EpgProgrammeEntity>(batch.size)
            for (row in batch) {
                val key = guideKeys[row.epgChannelId] ?: row.epgChannelId
                val programme = EpgProgrammeEntity(
                    sourceId = storeId, epgChannelId = key, startMs = row.startMs, stopMs = row.stopMs,
                    title = row.title, description = row.description,
                )
                val hash = programme.computeContentHash()
                when (val decision = tracker.observe(key, row.startMs, hash)) {
                    ProgrammeDecision.Unchanged -> Unit
                    is ProgrammeDecision.Changed -> changed.add(programme.copy(id = decision.id, contentHash = hash))
                    is ProgrammeDecision.New, ProgrammeDecision.WriteThrough -> changed.add(programme.copy(contentHash = hash))
                }
                channels.add(key)
            }
            if (changed.isNotEmpty()) writeProgrammes(changed)
            rewritten += changed.size
            written += batch.size
        }
        val outcome = stalkerEpg.crawl(
            source = source,
            from = from,
            to = to,
            cacheDir = context.cacheDir,
            channelIds = channelIds,
            // Straight through to the EPG screen, so a portal guide counts up like any other feed
            // instead of sitting on "Connecting…" until it finishes.
            onProgress = { seenChannels, programmes ->
                onProgress(seenChannels, programmes)
                onFraction(BULK_SHARE * (seenChannels.toFloat() / channelIds.size.coerceAtLeast(1)).coerceAtMost(1f))
            },
            onAnswered = onStored,
        ) { batch -> store(batch) }
        if (written > 0) onStored()
        // "Update hidden categories" off (owner 12.11): channels of a category hidden in every profile of this
        // portal are not asked for their day tables (the slow per-channel part); what they already have stays.
        val frozenLive = runCatching {
            tv.own.owntv.core.sync.HiddenCategorySync.frozenCategoryIds(
                settings, sourceDao, db.categoryDao(), customize, portalSourceId, tv.own.owntv.core.model.MediaType.LIVE,
            )
        }.getOrDefault(emptySet())
        // Owner 12.11 (v3.0.53): asking every channel of a 4,800-channel portal for its day tables meant tens of
        // thousands of requests, 15+ minutes of a slow box and a 1 GB guide. The background pass now asks only
        // the channels someone uses (favourites, history); any other channel loads its days when opened.
        val used = runCatching { channelDao.usedChannelIdsForSource(portalSourceId, DAY_TABLE_CHANNELS) }
            .getOrDefault(emptyList()).toHashSet()
        val portalChannels = channelDao.allForSources(listOf(portalSourceId), Int.MAX_VALUE)
            .filter { it.id in used && (it.categoryId == null || it.categoryId !in frozenLive) }
        val pastCoverage = guideKeys.values.distinct().chunked(400).flatMap {
            epgDao.programmeSummariesForChannels(it, from, now)
        }.filter { it.sourceId == storeId }.groupBy { it.epgChannelId }
        val missingPast = portalChannels.mapNotNull { channel ->
            val remote = channel.remoteId ?: return@mapNotNull null
            val key = guideKeys[remote.trim().lowercase()] ?: remote.trim().lowercase()
            // Owner 12.11: every channel shows at least 3 days back (its archive length when longer, up to a week).
            val days = tv.own.owntv.core.stalker.StalkerEpgLoader.pastDaysFor(channel.catchup, channel.catchupDays)
            val earliest = pastCoverage[key]?.minOfOrNull { it.startMs }
            if (earliest != null && earliest <= now - days * 86_400_000L) null else remote to days
        }
        bulkDoneAt = SystemClock.elapsedRealtime()
        onFraction(BULK_SHARE)
        stalkerEpg.loadDayTables(
            source, missingPast, from, to,
            onChannelDone = { done, total -> onFraction(BULK_SHARE + (1f - BULK_SHARE) * done / total.coerceAtLeast(1)) },
        ) { batch ->
            store(batch)
            onProgress(channels.size, written)
        }
        if (written == 0) throw NoProgrammesInWindowException()
        // A guide channel row per channel we saw, so the EPG matcher and the "guide channels" counts
        // treat a portal guide like any other. The portal's EPG payload carries no display name, so
        // the id doubles as the label — the matcher keys on the id regardless.
        writeChannels(
            storeId,
            channels.map {
                EpgChannelEntity(
                    sourceId = storeId,
                    epgChannelId = it,
                    displayName = it,
                    iconUrl = null,
                    normName = EpgMatcher.normalizeForEpg(it),
                    normId = EpgMatcher.normalizeForEpg(it),
                )
            },
        )
        // Programmes this crawl did not replace and the window no longer covers. The portal is the
        // whole truth for this store, so anything outside the window it just served is stale.
        epgDao.pruneOutsideWindow(storeId, from, to)
        pruneFinishedProgrammes(now)
        logGuideStorage(now)
        ensureEpgIndexes()
        tv.own.owntv.core.util.UserActivity.awaitQuiet()
        runCatching { bulkInsertHelper.analyzeTables("epg_programmes", "epg_channels") }
            .onFailure { Log.w("EpgRepository", "Unable to analyze EPG tables", it) }
        onProgress(channels.size, written)
        compactIfBloated()
        Log.i(
            "EpgRepository",
            "EPG portal sync storeId=$storeId portalSourceId=$portalSourceId method=${outcome.method} " +
                "period=${outcome.periodDays} channels=${channels.size} accepted=$written written=$rewritten dayTables=${missingPast.size} " +
                "bulkMs=${bulkDoneAt - startedAt} dayTablesAndWriteMs=${SystemClock.elapsedRealtime() - bulkDoneAt} " +
                "ms=${SystemClock.elapsedRealtime() - startedAt}",
        )
        // Into the error log the owner sends: where the time of a portal's guide goes.
        tv.own.owntv.core.util.GuideTrace.add(
            "guide: $written read, $rewritten written; portal ${(bulkDoneAt - startedAt) / 1000}s, " +
                "archive days of ${missingPast.size} channels and tidying ${(SystemClock.elapsedRealtime() - bulkDoneAt) / 1000}s",
        )
        return written
    }

    /** What to call the guide [url] on screen: a portal's guide goes by its playlist's name of today, not of the day it was added. */
    suspend fun shownName(url: String, stored: String): String =
        stalkerSourceIdOf(url)?.let { runCatching { sourceDao.getById(it)?.name }.getOrNull() }?.takeIf { it.isNotBlank() } ?: stored

    /**
     * The feed downloaded and parsed in full, and carried no programme for the days we keep.
     *
     * A definitive answer, not a failure: the server did everything right, so repeating the request
     * produces the same nothing. See [tv.own.owntv.core.sync.work.shouldRetryEpgSync].
     *
     * The message is a stable English comparison key, not user-facing wording — it is stored per
     * source and classified for display by [tv.own.owntv.core.util.classifySyncFailure]. It used to
     * have none at all, which left the EPG screen with nothing to show and the row reading "Not
     * synced yet" as though the sync had never run.
     */
    open class NoProgrammesInWindowException(
        message: String = "Guide has no programmes in the guide window",
    ) : java.io.IOException(message)

    /**
     * The feed carried channels, but not one of them is a channel the playlists use (by tvg-id or a
     * saved match), so the sync kept none of its programmes. Not an empty guide: Auto-match pairs the
     * channels by name, and the next sync keeps theirs. Still definitive, like its parent — syncing
     * again unchanged gives the same answer. The message is a stable comparison key, as above.
     */
    class GuideMatchesNoChannelException :
        NoProgrammesInWindowException("Guide channels match no playlist channel")

    /**
     * A portal guide whose playlist has since been deleted. Definitive for the same reason — the
     * row it points at is gone, and waiting does not bring it back.
     */
    class PortalGuideSourceGoneException(portalSourceId: Long) :
        java.io.IOException("Portal guide source $portalSourceId no longer exists")

    /**
     * Writes [batch] in one plain transaction through one statement, rather than the DAO's insert inside
     * [tv.own.owntv.core.database.transaction]: that nests Room's own transaction as a SAVEPOINT, and the
     * bundled SQLite then re-walks the savepoint's whole in-memory journal after every row — 7 ms a row on
     * a TV for a 10,000-row batch, against microseconds without it. Same SQL as the generated insert.
     */
    private suspend fun writeProgrammes(batch: List<EpgProgrammeEntity>, onlyChanged: Boolean = false) {
        val watch = runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.live.WatchSession>() }.getOrNull()
        // Owner 20.11: 250 rows a commit meant ~1 000 commits for a reserve guide on a Chromecast — minutes of
        // fixed per-commit cost. 1 000 rows a commit is still short enough for the screens' reads (WAL).
        // Beside a playing channel the guide is written with rests between the portions (п.344).
        // His log 25.12: 1 000 rows a commit took up to 4.7 s on a Chromecast HD that was opening a channel.
        for (part in batch.chunked(if (tv.own.owntv.core.util.UserActivity.watching()) WRITE_CHUNK / 4 else WRITE_CHUNK)) {
            tv.own.owntv.core.util.UserActivity.awaitQuiet()
            if (tv.own.owntv.core.util.UserActivity.watching()) kotlinx.coroutines.delay(WATCHING_REST_MS)
            val started = SystemClock.elapsedRealtime()
            db.useWriterConnection { connection ->
                connection.immediateTransaction {
                    if (onlyChanged) usePrepared(UPSERT_CHANGED_SQL) { statement ->
                        for (p in part) {
                            statement.bindLong(1, p.sourceId)
                            statement.bindText(2, p.epgChannelId)
                            statement.bindLong(3, p.startMs)
                            statement.bindLong(4, p.stopMs)
                            statement.bindText(5, p.title)
                            p.description?.let { statement.bindText(6, it) } ?: statement.bindNull(6)
                            statement.step()
                            statement.reset()
                        }
                    } else usePrepared(UPSERT_PROGRAMME_SQL) { statement ->
                        for (p in part) {
                            statement.bindLong(1, p.id)
                            statement.bindLong(2, p.sourceId)
                            statement.bindText(3, p.epgChannelId)
                            statement.bindLong(4, p.startMs)
                            statement.bindLong(5, p.stopMs)
                            statement.bindText(6, p.title)
                            p.description?.let { statement.bindText(7, it) } ?: statement.bindNull(7)
                            statement.bindLong(8, p.contentHash.toLong())
                            p.categories?.let { statement.bindText(9, it) } ?: statement.bindNull(9)
                            p.year?.let { statement.bindLong(10, it.toLong()) } ?: statement.bindNull(10)
                            p.rating?.let { statement.bindText(11, it) } ?: statement.bindNull(11)
                            p.lengthMin?.let { statement.bindLong(12, it.toLong()) } ?: statement.bindNull(12)
                            p.episode?.let { statement.bindText(13, it) } ?: statement.bindNull(13)
                            statement.step()
                            statement.reset()
                        }
                    }
                }
            }
            CorePerf.log { "epg_commit atMs=${SystemClock.elapsedRealtime()} rows=${part.size} ms=${SystemClock.elapsedRealtime() - started}" }
            // The refresh now also runs under a playing channel: after each commit the box gets a short breath, so the
            // player and the remote's own reads and writes are not starved.
            if (watch?.watching?.value?.isNotEmpty() == true) {
                kotlinx.coroutines.delay(((SystemClock.elapsedRealtime() - started) / 2).coerceIn(MIN_BREATH_MS, MAX_BREATH_MS))
            } else kotlinx.coroutines.yield()
        }
    }

    /**
     * Owner 25.12 (п.335): the guide's channel list was replaced whole on every refresh though it hardly ever changes,
     * and each portion made every screen rebuild its logo tables. Only new and changed channels are written now.
     */
    private suspend fun writeChannels(storeId: Long, channels: Collection<EpgChannelEntity>) {
        val stored = epgDao.fallbackChannels(storeId).associateBy { it.epgChannelId }
        changedGuideChannels(stored, channels).chunked(250).forEach {
            tv.own.owntv.core.util.UserActivity.awaitQuiet()
            epgDao.upsertChannels(it)
            kotlinx.coroutines.yield()
        }
    }

    private suspend fun pruneRemovedProgrammes(sourceId: Long, tracker: ProgrammeHashTracker): Int {
        val startedAt = SystemClock.elapsedRealtime()
        val staleIds = tracker.staleTrackedIds() + tracker.staleUntrackedIds()
        staleIds.chunked(QUERY_CHUNK).forEach {
            tv.own.owntv.core.util.UserActivity.awaitQuiet()
            epgDao.deleteProgrammesByIds(it)
        }
        Log.d("EpgRepository", "EPG programme prune sourceId=$sourceId stale=${staleIds.size} overflowed=${tracker.overflowed} ms=${SystemClock.elapsedRealtime() - startedAt}")
        return staleIds.size
    }

    private suspend fun pruneRemovedChannels(sourceId: Long, seenChannelIds: Set<String>): Int {
        val startedAt = SystemClock.elapsedRealtime()
        val existingChannelIds = epgDao.epgChannelIdsForSource(sourceId)
        val staleIds = if (seenChannelIds.isEmpty()) {
            if (existingChannelIds.isNotEmpty()) {
                epgDao.clearChannelsForSource(sourceId)
                epgDao.clearSource(sourceId)
            }
            existingChannelIds
        } else {
            existingChannelIds.filterNot(seenChannelIds::contains).also { stale ->
                stale.chunked(QUERY_CHUNK).forEach {
                    epgDao.deleteChannelsByEpgIds(sourceId, it)
                    // The per-channel hash tracker never loads channels absent from the feed, so
                    // their leftover programmes must be dropped here rather than by the id prune.
                    epgDao.deleteProgrammesForChannels(sourceId, it)
                }
            }
        }
        Log.d("EpgRepository", "EPG channel prune sourceId=$sourceId stale=${staleIds.size} ms=${SystemClock.elapsedRealtime() - startedAt}")
        return staleIds.size
    }

    /**
     * Top up programmes for newly-matched [epgIds] from the **cached** XMLTV file(s) — no network. Used right
     * after a smart-match so the channels' guide fills in instantly (the bulk sync filters to the channels you
     * have, so a freshly-matched id wasn't stored). Parses each cache file ONCE for the whole id set. Returns
     * false if there's no fresh (≤24h) cache to read — the caller then does a full network re-sync.
     */
    suspend fun storeProgrammesForIdsFromCache(epgIds: Set<String>): Boolean = withContext(tv.own.owntv.core.util.BackgroundWork.dispatcher) {
        val keys = epgIds.map { it.trim().lowercase() }.filterTo(HashSet()) { it.isNotBlank() }
        if (keys.isEmpty()) return@withContext true
        val now = System.currentTimeMillis()
        val from = now - pastWindowMs(); val to = now + guideAheadMs()
        val pastCutoffFor = pastCutoff(now, from)
        // Only promoted (complete) caches are eligible — an in-flight or abandoned `.xmltv.tmp` is
        // excluded by name, so a truncated download can't be mistaken for the whole feed.
        val files = context.cacheDir.listFiles()
            ?.filter { isUsableEpgCache(it.name, it.length(), it.lastModified(), now, CACHE_TTL_MS) }
            ?: emptyList<java.io.File>()
        if (files.isEmpty()) return@withContext false // no fresh cache → caller falls back to a network re-sync
        Log.d("EpgRepository", "Cached EPG channel filter ids=${keys.size} files=${files.size}")

        val storeFiles = files.mapNotNull { f ->
            epgCacheStoreId(f.name)?.let { it to f }
        }
        val storeIds = storeFiles.map { it.first }
        val collected = HashMap<String, MutableList<EpgProgrammeEntity>>()
        for ((storeId, file) in storeFiles) {
            var foundHere = 0
            val feedDedupe = FeedDedupe()
            runCatching {
                file.inputStream().use { input ->
                    XmltvParser.parse(
                        input,
                        onChannel = { _, _, _ -> },
                        onProgramme = { channelId, startMs, stopMs, title, desc, details ->
                            val key = channelId.trim().lowercase()
                            if (key in keys && stopMs > pastCutoffFor(key) && startMs < to && feedDedupe.accept(key, startMs, stopMs, title)) {
                                collected.getOrPut(key) { ArrayList() }
                                    .add(EpgProgrammeEntity(sourceId = storeId, epgChannelId = key, startMs = startMs, stopMs = stopMs, title = title, description = desc).withDetails(details))
                                foundHere++
                            }
                        },
                        channelFilter = keys,
                    )
                }
            }.onFailure { Log.w("EpgRepository", "cacheFill parse failed storeId=$storeId (other sources unaffected)", it) }
        }

        var insertedTotal = 0
        for ((key, rows) in collected) {
            if (rows.isEmpty()) continue
            epgDao.clearChannelForSources(key, storeIds)
            rows.chunked(QUERY_CHUNK).forEach { epgDao.upsertProgrammes(it) }
            insertedTotal += rows.size
        }
        // Report handled ONLY if the cache actually yielded programmes for a requested id. A fresh cache
        // that contains none of them (stale file, or a channel whose programmes weren't in the earlier
        // tee'd download) must fall through to a network re-sync — the match is now persisted, so the
        // re-sync's channel filter includes it and will fetch the missing schedule. Returning true here
        // used to leave a just-matched channel permanently empty with no fallback.
        insertedTotal > 0
    }

    /**
     * Fill guide gaps left by a catalog sync that finished after the guide sync started.
     *
     * [refreshUrl] filters the feed down to the channels the user owns, and reads that set **once**,
     * at the start. Sync a playlist and a guide at the same time and every channel the playlist
     * hadn't written yet is treated as "not mine" and skipped — the sync still reports success, and
     * the missing programmes stay missing until the user happens to re-sync EPG. (Observed: a guide
     * synced alongside a Stalker import stored 130k programmes; the same feed re-synced afterwards
     * stored 220k.) The same hole opens whenever a later resync adds channels.
     *
     * This runs after a catalog sync and repairs it **from the cached feed — no network**. Only
     * channels with no guide data at all are considered, so a normal resync finds nothing and does no
     * work beyond one indexed query. Returns the number of channels it filled.
     *
     * Deliberately never starts a download: EPG is opt-in, and no cache means the user hasn't synced
     * a guide for this feed yet.
     */
    suspend fun fillFallbackCache(storeId: Long, aliases: Map<String, Set<String>>,
        windows: Map<String, List<Pair<Long, Long>>>): Set<String> = withContext(tv.own.owntv.core.util.BackgroundWork.dispatcher) {
        val file = cacheFile(storeId)
        if (!file.exists() || aliases.isEmpty()) return@withContext emptySet()
        val now = System.currentTimeMillis()
        val from = now - pastWindowMs()
        val to = now + guideAheadMs()
        val buffer = ArrayList<EpgProgrammeEntity>(WRITE_CHUNK)
        val filled = HashSet<String>()
        suspend fun flush() {
            if (buffer.isEmpty()) return
            writeProgrammes(buffer.toList())
            buffer.clear()
        }
        file.inputStream().use { input ->
            XmltvParser.parse(input,
                onChannel = { _, _, _ -> },
                onProgramme = { channelId, start, stop, title, desc, details ->
                    for (key in aliases[channelId.trim().lowercase()].orEmpty()) {
                        if (stop > from && start < to && tv.own.owntv.core.epg.EpgGapPlan.inWindow(start, stop, windows[key].orEmpty())) {
                            buffer.add(EpgProgrammeEntity(sourceId = storeId, epgChannelId = key,
                                startMs = start, stopMs = stop, title = title, description = desc).withDetails(details))
                            filled.add(key)
                            if (buffer.size >= WRITE_CHUNK) flush()
                        }
                    }
                }, channelFilter = aliases.keys)
        }
        flush()
        filled
    }

    suspend fun fillGuideGapsForSource(sourceId: Long): Int = withContext(Dispatchers.IO) {
        // Nothing to repair before the user has ever synced a guide — and without this the query
        // below would return every channel the source has.
        if (bulkInsertHelper.tableIsEmpty("epg_programmes")) return@withContext 0
        val missing = channelDao.epgChannelIdsWithoutProgrammes(sourceId)
            .filterTo(HashSet()) { it.isNotBlank() }
        if (missing.isEmpty()) return@withContext 0

        // Most channels without guide data are not a gap at all — their tvg-id simply isn't in any
        // feed the user subscribes to (observed in the field: 760 of 11,527). Parsing the whole
        // cached XMLTV for those takes ~14s and will never find anything, so don't repeat an attempt
        // that already came up empty against the same missing set and the same cache files. Held in
        // memory only: one wasted pass per process is a fair price for never persisting a decision
        // that could go stale.
        val fingerprint = "${missing.size}|${missing.hashCode()}|${cacheFingerprint()}"
        if (futileGapFills[sourceId] == fingerprint) {
            Log.d("EpgRepository", "guide gap fill sourceId=$sourceId skipped — same gap and same cache as the last empty attempt")
            return@withContext 0
        }
        Log.i("EpgRepository", "guide gap fill sourceId=$sourceId channelsWithoutProgrammes=${missing.size}")
        val filled = runCatching { storeProgrammesForIdsFromCache(missing) }
            .onFailure { Log.w("EpgRepository", "guide gap fill failed sourceId=$sourceId", it) }
            .getOrDefault(false)
        // A false return means no fresh cache, or the cache genuinely carries nothing for these ids
        // (they may simply not be in this feed) — either way there is nothing more to do offline.
        val remaining = if (filled) channelDao.epgChannelIdsWithoutProgrammes(sourceId).size else missing.size
        val repaired = (missing.size - remaining).coerceAtLeast(0)
        Log.i("EpgRepository", "guide gap fill done sourceId=$sourceId repaired=$repaired stillMissing=$remaining")
        if (repaired == 0) futileGapFills[sourceId] = fingerprint else futileGapFills.remove(sourceId)
        repaired
    }

    /**
     * Owner 3.12 («сделать, чтобы телепрограмма грузилась молниеносно»): the backup guide from our own
     * server. For the playlist's channels that no guide has a programme for — and those it filled before,
     * so their days stay fresh — fetch each one's small file from the server ([ServerGuidePlan]) and store
     * it under a store of its own, which ranks below every guide the provider or the user subscribed to.
     * Nothing is downloaded when the switch is off or no channel lacks a guide. Returns channels filled.
     */
    suspend fun fillGuideFromServer(sourceId: Long): Int = withContext(Dispatchers.IO) {
        if (!settings.serverGuideEnabled.first()) return@withContext 0
        val store = tv.own.owntv.core.epg.ServerGuidePlan.storeId(sourceId)
        val missing = channelDao.channelsWithoutProgrammes(sourceId)
        val refill = epgDao.programmeChannelIdsForStore(store)
        if (missing.isEmpty() && refill.isEmpty()) return@withContext 0
        val startedAt = SystemClock.elapsedRealtime()
        try {
            val normalize = tv.own.owntv.core.epg.EpgMatcher::normalizeForEpg
            val index = tv.own.owntv.core.epg.ServerGuidePlan.buildIndex(
                tv.own.owntv.core.epg.ServerGuidePlan.parseChannels(
                    http.get(tv.own.owntv.core.epg.ServerGuidePlan.channelsUrl(), maxAttempts = 2) { it.readBytes().toString(Charsets.UTF_8) },
                ),
                normalize,
            )
            // server id → the guide keys of this playlist's channels that read it.
            val wanted = LinkedHashMap<String, MutableSet<String>>()
            for (m in missing) index.match(m.epgId, m.name, normalize)?.let { wanted.getOrPut(it) { LinkedHashSet() }.add(m.epgId) }
            for (key in refill) index.match(key, null, normalize)?.let { wanted.getOrPut(it) { LinkedHashSet() }.add(key) }
            if (wanted.isEmpty()) {
                Log.i("EpgRepository", "server guide sourceId=$sourceId missing=${missing.size} matched=0")
                return@withContext 0
            }
            val from = System.currentTimeMillis() - pastWindowMs()
            val gate = kotlinx.coroutines.sync.Semaphore(SERVER_GUIDE_PARALLEL)
            var filled = 0
            var bytes = 0L
            kotlinx.coroutines.coroutineScope {
                wanted.entries.chunked(SERVER_GUIDE_BATCH).forEach { batch ->
                    val loaded = batch.map { (serverId, keys) ->
                        async {
                            gate.withPermit {
                                val text = runCatching {
                                    http.get(tv.own.owntv.core.epg.ServerGuidePlan.channelUrl(serverId), maxAttempts = 2) { it.readBytes().toString(Charsets.UTF_8) }
                                }.getOrNull()
                                Triple(keys, text?.let { tv.own.owntv.core.epg.ServerGuidePlan.parseProgrammes(it) }, text?.length ?: 0)
                            }
                        }
                    }.awaitAll()
                    val rows = ArrayList<EpgProgrammeEntity>()
                    val replaced = ArrayList<String>()
                    for ((keys, programmes, size) in loaded) {
                        bytes += size
                        if (programmes == null) continue // not fetched: what is stored stays
                        replaced += keys
                        val inWindow = programmes.filter { it.stopMs > from }
                        if (inWindow.isNotEmpty()) filled += keys.size
                        for (key in keys) for (p in inWindow) {
                            rows += EpgProgrammeEntity(
                                sourceId = store, epgChannelId = key, startMs = p.startMs, stopMs = p.stopMs,
                                title = p.title, description = p.description.takeIf { it.isNotBlank() },
                            ).let { e -> e.copy(contentHash = e.computeContentHash()) }
                        }
                    }
                    replaced.chunked(QUERY_CHUNK).forEach { epgDao.deleteProgrammesForChannels(store, it) }
                    writeProgrammes(rows)
                }
            }
            Log.i(
                "EpgRepository",
                "server guide sourceId=$sourceId missing=${missing.size} refill=${refill.size} matched=${wanted.size} " +
                    "filled=$filled kb=${bytes / 1024} sec=${(SystemClock.elapsedRealtime() - startedAt) / 1000}",
            )
            filled
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w("EpgRepository", "server guide failed sourceId=$sourceId: ${e.javaClass.simpleName}")
            0
        }
    }

    /** Per-source fingerprint of the last gap fill that found nothing — see [fillGuideGapsForSource]. */
    private val futileGapFills = java.util.concurrent.ConcurrentHashMap<Long, String>()

    /** When each channel's archive schedule was last asked for — see [fillArchiveGuide]. Memory only. */
    private val archiveTries = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    // Room for a whole queue of fills (ArchiveGuideFiller), so a slow collector misses no channel.
    private val _archiveGuideAdded = MutableSharedFlow<Long>(extraBufferCapacity = 32)

    /** Ids of channels whose past programmes [fillArchiveGuide] just changed, so an open guide can re-read them. */
    internal val archiveGuideAdded: SharedFlow<Long> = _archiveGuideAdded.asSharedFlow()

    /**
     * Add the past of a catch-up Xtream [channel] that its guide feed does not carry, from the
     * provider's own schedule of that channel ([XtreamClient.getArchiveSchedule]).
     *
     * Many `xmltv.php` feeds stop about a day back while the archive keeps up to a week, so most of
     * what catch-up could replay never shows in the guide. One API call for one channel, at most once
     * every few hours per channel ([ArchiveGuidePlan]). The rows only ever end where the feeds' own
     * rows begin, and are stored under a guide store of their own ([ArchiveGuidePlan.storeId]): not
     * the playlist's id, whose guide sync would delete them as missing from its feed. Being no EPG
     * source, that store ranks below all of them ([tv.own.owntv.core.epg.GuidePriority]). Each fill
     * replaces the channel's rows there as a whole. Retention keeps them, as the past of every
     * catch-up channel is kept.
     *
     * Returns how many programmes the channel now has from its archive when they changed, 0 when
     * they did not (or the request failed), and null when the provider was not asked at all (not a
     * catch-up Xtream channel, or asked too recently), so a caller pacing its requests can skip ahead.
     */
    internal suspend fun fillArchiveGuide(channel: ChannelEntity, cust: SectionCustomizations): Int? = withContext(Dispatchers.IO) {
        if (!channel.catchup) return@withContext null
        val streamId = channel.remoteId?.takeIf { it.isNotBlank() } ?: return@withContext null
        // Trimmed and lower-cased, the way the guide stores and reads its ids.
        val key = epgKeyOf(channel, cust) ?: return@withContext null
        val now = System.currentTimeMillis()
        synchronized(archiveTries) {
            if (!ArchiveGuidePlan.due(archiveTries[channel.id], now)) return@withContext null
            archiveTries[channel.id] = now
        }
        val stored = try {
            val source = sourceDao.getById(channel.sourceId)?.takeIf { it.type == SourceType.XTREAM }
                ?: return@withContext null
            val listings = xtream.getArchiveSchedule(source, streamId)
            val from = ArchiveGuidePlan.windowStart(now, channel.catchupDays, pastWindowMs())
            val store = ArchiveGuidePlan.storeId(channel.sourceId)
            val (own, feeds) = epgDao.programmeSummariesForChannel(key, from, Long.MAX_VALUE)
                .partition { it.sourceId == store }
                .let { (own, all) -> own to tv.own.owntv.core.epg.GuideScope.current().of(channel, cust, all) }
            val keep = ArchiveGuidePlan.toStore(
                listings,
                guideStartMs = feeds.minOfOrNull { it.startMs },
                windowStartMs = from,
                nowMs = now,
            )
            val changed = ArchiveGuidePlan.changed(keep, own.map { it.startMs })
            if (changed) {
                own.map { it.id }.chunked(QUERY_CHUNK).forEach { epgDao.deleteProgrammesByIds(it) }
                writeProgrammes(
                    keep.map {
                        EpgProgrammeEntity(
                            sourceId = store,
                            epgChannelId = key,
                            startMs = it.startMs,
                            stopMs = it.stopMs,
                            title = it.title,
                            description = it.description,
                        ).let { p -> p.copy(contentHash = p.computeContentHash()) }
                    },
                )
            }
            Log.i("EpgRepository", "archive guide channelId=${channel.id} listed=${listings.size} kept=${keep.size} changed=$changed")
            if (changed) _archiveGuideAdded.tryEmit(channel.id)
            if (changed) keep.size else 0
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            // A provider that hiccuped is asked again sooner than one that answered.
            archiveTries[channel.id] = ArchiveGuidePlan.failedAt(now)
            Log.w("EpgRepository", "archive guide failed channelId=${channel.id}: ${e.javaClass.simpleName}")
            0
        }
        stored
    }

    /** Identifies the current set of usable cache files, so a new/refreshed guide invalidates a skip. */
    private fun cacheFingerprint(): String {
        val now = System.currentTimeMillis()
        return context.cacheDir.listFiles()
            ?.filter { isUsableEpgCache(it.name, it.length(), it.lastModified(), now, CACHE_TTL_MS) }
            ?.sortedBy { it.name }
            ?.joinToString(",") { "${it.name}:${it.length()}:${it.lastModified()}" }
            .orEmpty()
    }

    /** An InputStream that mirrors every byte it reads into [out] — lets us parse a download while caching it. */
    private class TeeInputStream(
        private val src: java.io.InputStream,
        private val out: java.io.OutputStream,
    ) : java.io.InputStream() {
        override fun read(): Int { val b = src.read(); if (b >= 0) out.write(b); return b }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = src.read(b, off, len); if (n > 0) out.write(b, off, n); return n
        }
        override fun close() = src.close() // the caller owns [out] (closed by its own use{})
    }

    /** Drop a removed EPG source's stored programmes. */
    /**
     * Owner 16.11: wrong programmes stayed on channels after a fix, and there was no way to start the guide over.
     * Every stored programme goes; every guide source counts as never loaded, so entering the profile (or
     * «Обновить телепрограмму») loads it from scratch. Channels, favourites, matches and settings stay.
     */
    suspend fun clearAllGuides() = withContext(Dispatchers.IO) {
        // Owner 3.12: deleting took 2–3 minutes with nothing on screen. Slice by slice, with a percent in the pill.
        val tracker = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.sync.EpgActivityTracker>()
        tracker.clearingStarted()
        val clearStartedAt = SystemClock.elapsedRealtime()
        var clearedRows = 0L
        checkup("clear-before")
        try {
            val total = epgDao.countAllProgrammes().coerceAtLeast(1L)
            clearedRows = total
            var removed = 0L
            while (true) {
                val n = epgDao.deleteProgrammeSlice(CLEAR_SLICE)
                if (n <= 0) break
                removed += n
                tracker.fraction(tv.own.owntv.core.sync.EpgActivityTracker.CLEARING_ID, (removed.toFloat() / total).coerceAtMost(1f))
            }
            epgDao.clearAllProgrammes() // whatever was written meanwhile
        } finally {
            // finished() also tells the live screens the guide changed: they drop what they remembered
            // (owner 3.12: the side panel kept showing a programme the list had, until «Обновить»).
            runCatching { tracker.finished(tv.own.owntv.core.sync.EpgActivityTracker.CLEARING_ID) }
            runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.live.LiveEpgReader>().clearCache() }
        }
        runCatching { compactIfBloated(force = true) } // the freed pages go back to the box at once
        CorePerf.log { "clear_all_guides ms=${SystemClock.elapsedRealtime() - clearStartedAt}" }
        rememberFullClear(clearedRows, SystemClock.elapsedRealtime() - clearStartedAt)
        checkup("clear-after")
        val store = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.epg.EpgSourceStore>()
        // Own guides count as never loaded (they load again on entry). The reserve keeps its date, so it is
        // not fetched by itself — it is offered again, as for any channels without a programme.
        store.getAll().filterNot { it.builtin }.forEach { runCatching { store.update(it.copy(lastSyncAt = null, lastError = null)) } }
        futileGapFills.clear()
    }

    /** Same as [clearAllGuides], started from a menu that closes at once; a toast says when it is done. */
    fun clearAllGuidesInBackground(context: android.content.Context) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
            runCatching { clearAllGuides() }
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(app, app.getString(tv.own.owntv.core.R.string.guide_cleared), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Deletes one guide a slice at a time, so the screens and the player's own writes get their turn in between. */
    private suspend fun deleteSourceInSlices(storeId: Long) {
        while (epgDao.deleteSourceSlice(storeId, SOURCE_SLICE) > 0) kotlinx.coroutines.yield()
    }

    suspend fun clear(storeId: Long) = withContext(Dispatchers.IO) {
        deleteSourceInSlices(storeId)
        epgDao.clearChannelsForSource(storeId)
    }

    companion object {
        /** Programmes per database commit (owner 20.11: was 250). */
        private const val WRITE_CHUNK = 1_000
        /**
         * How a Stalker portal's own guide is addressed where a URL is expected. Not a real scheme and
         * never fetched: the EPG machinery — the sources list, the sync worker, the staleness check,
         * the error line — is all keyed by a source's URL, so giving the portal guide one lets it reuse
         * every bit of that instead of growing a parallel path with its own screen and its own bugs.
         */
        private const val STALKER_GUIDE_SCHEME = "stalker://"

        fun stalkerGuideUrl(sourceId: Long): String = "$STALKER_GUIDE_SCHEME$sourceId"

        /** Share of a portal guide's progress bar taken by the bulk call; the per-channel day tables fill the rest. */
        private const val BULK_SHARE = 0.6f
        /** Most channels the background pass reads whole days for (see usedChannelIdsForSource). */
        private const val DAY_TABLE_CHANNELS = 40
        private const val CLEAR_SLICE = 20_000
        private const val SOURCE_SLICE = 5_000
        private const val IMAGE_CACHE_DIR = "image_cache"
        private val CHECKUP_TABLES = listOf("epg_programmes", "epg_channels", "channels", "movies", "series", "episodes", "categories")
        private const val DAY_MS = 24L * 60 * 60 * 1000
        // Owner 9.12 (п.188): which checkups also print the storage report, and where the last full clear is remembered.
        private val REPORT_REASONS = setOf("manual")
        /** Reasons that scan the tables and walk the folders; never the start or a sync (owner 14.12: it made the start lag). */
        private val HEAVY_CHECKUP_REASONS = setOf("manual")
        private const val STORAGE_PREFS = "yai_storage_report"
        private const val KEY_LAST_CLEAR_AT = "last_clear_at"
        private const val KEY_LAST_CLEAR_ROWS = "last_clear_rows"
        private const val KEY_LAST_CLEAR_MS = "last_clear_ms"
        private const val COMPACT_FREE_BYTES = 64L * 1024 * 1024
        private const val COMPACT_HEADROOM_BYTES = 200L * 1024 * 1024

        /** The playlist id inside a [stalkerGuideUrl], or null when this is an ordinary feed URL. */
        fun stalkerSourceIdOf(url: String): Long? =
            url.takeIf { it.startsWith(STALKER_GUIDE_SCHEME) }?.removePrefix(STALKER_GUIDE_SCHEME)?.trim()?.toLongOrNull()

        // Keep up to ~14 days of just-aired programmes so the Guide can browse a long catch-up archive
        // (still bounded, and ultimately limited by how much past data the EPG feed actually provides —
        // many xmltv.php feeds only return 1–2 days of past programmes, so storage rarely reaches 7 days).
        private val EPG_FRESH_HEADERS = mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache")

        private const val WINDOW_BACK_MS = 14L * 24 * 60 * 60 * 1000

        /**
         * How much finished guide a channel that cannot replay it keeps: a week (26.11 — the owner wants
         * the past schedule on every channel, archive or not, never less than 7 days).
         *
         * It exists for the player overlay's "Before" slot and for a programme that has only just
         * ended, so it needs to cover a long film and nothing more. Everything past this is history
         * no user of that channel has any way to watch.
         */
        private const val RECENT_PAST_MS = 7L * 24 * 60 * 60 * 1000
        // WINDOW_AHEAD_MS used to be a hard-coded 48h here. It is now [SettingsRepository.guideDaysToKeep],
        // because two days was throwing away most of what providers actually send: the grid could only
        // scroll two days, and two days after a sync the guide was empty. See [guideAheadMs].
        private const val QUERY_CHUNK = 500
        private const val SERVER_GUIDE_PARALLEL = 4
        private const val SERVER_GUIDE_BATCH = 40
        private const val GUIDE_STORAGE_PER_SOURCE_SQL =
            "SELECT sourceId, COUNT(*), SUM(stopMs < ?), COUNT(DISTINCT epgChannelId) FROM epg_programmes GROUP BY sourceId"
        private const val GUIDE_STORAGE_SLOTS_SQL =
            "SELECT COUNT(*) FROM (SELECT 1 FROM epg_programmes GROUP BY epgChannelId, startMs)"
        private const val GUIDE_STORAGE_OLDEST_SQL = "SELECT MIN(startMs) FROM epg_programmes"
        private const val SAME_FILE_MS = 20L * 60 * 60 * 1000
        private const val MIN_BREATH_MS = 40L
        private const val MAX_BREATH_MS = 400L
        /**
         * A portal serves its whole guide every time, and REPLACE deleted and re-inserted every row (with all four
         * indexes) even when nothing had changed: ~300-400 thousand rows, ten minutes on a box, every day. This one
         * leaves an identical row alone and rewrites only a changed one.
         */
        private const val UPSERT_CHANGED_SQL =
            "INSERT INTO `epg_programmes` (`sourceId`,`epgChannelId`,`startMs`,`stopMs`,`title`,`description`,`contentHash`) " +
                "VALUES (?,?,?,?,?,?,0) ON CONFLICT(`sourceId`,`epgChannelId`,`startMs`) DO UPDATE SET " +
                "`stopMs`=excluded.`stopMs`,`title`=excluded.`title`,`description`=excluded.`description` " +
                "WHERE `stopMs`<>excluded.`stopMs` OR `title`<>excluded.`title` OR `description` IS NOT excluded.`description`"
        private const val UPSERT_PROGRAMME_SQL =
            "INSERT OR REPLACE INTO `epg_programmes` (`id`,`sourceId`,`epgChannelId`,`startMs`,`stopMs`,`title`,`description`," +
                "`contentHash`,`categories`,`year`,`rating`,`lengthMin`,`episode`) VALUES (nullif(?, 0),?,?,?,?,?,?,?,?,?,?,?,?)"
        private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000 // reuse a cached XMLTV for incremental matches up to 24h
        private const val PROGRESS_PROGRAMME_STEP = 500
        private const val EPG_DOWNLOAD_ATTEMPTS = 3

        // Upper bound on programme (id, hash) entries kept in memory during an incremental EPG sync.
        // ~20 bytes a tracked programme (ProgrammeHashTracker's primitive arrays), so 400k is ≈8 MB —
        // the same heap the old 100k boxed cap took. Channels beyond it fall back to write-through
        // (correct via the natural-key unique index + REPLACE), losing skip-unchanged for this run.
        private const val MAX_TRACKED_PROGRAMMES = 400_000
        private const val WATCHING_REST_MS = 200L
    }
}

/** Decision for one parsed programme, from [ProgrammeHashTracker.observe]. */
private sealed interface ProgrammeDecision {
    data object New : ProgrammeDecision
    data class Changed(val id: Long) : ProgrammeDecision
    data object Unchanged : ProgrammeDecision
    data object WriteThrough : ProgrammeDecision
}

/**
 * Memory-bounded replacement for the old whole-source programme hash map. Hashes are loaded lazily
 * per EPG channel (an indexed point query on the natural key) and only while the total entry count
 * stays under [maxEntries]; channels first seen after that are handled write-through. For a fresh
 * source nothing is loaded — the per-channel state only dedupes repeats inside the feed itself.
 *
 * Stored rows are kept as three primitive arrays per channel, sorted by start time (≈20 bytes a
 * programme). The old boxed `HashMap<Long, Pair<Long, Int>>` cost ≈100, which is why the cap had to
 * be 100,000 — and a 135,000-programme guide then rewrote everything past the cap on every sync.
 */
private class ProgrammeHashTracker(
    private val dao: tv.own.owntv.core.database.dao.EpgDao,
    private val sourceId: Long,
    private val freshSource: Boolean,
    private val maxEntries: Int,
) {
    /** One channel's stored rows (sorted by start) plus what this run has seen and added. */
    private class ChannelState(val starts: LongArray, val ids: LongArray, val hashes: IntArray) {
        val seen = BooleanArray(starts.size)
        /** Start times first met in this run (new rows) — a repeat of one is the feed's own duplicate. */
        val added = HashSet<Long>()
        /** The feed delivered at least one programme for this channel this run. */
        var reached = false
    }

    private val byChannel = HashMap<String, ChannelState>()
    private val untrackedChannels = HashSet<String>()
    /**
     * Start times the feed delivered for channels past the cap (≈8 bytes a programme): a feed that moved a
     * channel's schedule left its old rows behind there, so the stale ones are dropped by start time after
     * the parse. Owner 30.11: «Американский пирог» stayed on air-time that «Полицейская история» now held.
     */
    private val untrackedStarts = HashMap<String, HashSet<Long>>()
    private var entries = 0
    var overflowed = false
        private set

    /**
     * Loads the source's stored rows in one ordered read, straight into the per-channel arrays.
     * Asking channel by channel as the feed reaches each one was thousands of queries — on a TV about
     * ten seconds of a re-sync. Stops before [maxEntries]; a channel it did not reach is still loaded
     * on its own by [observe].
     */
    suspend fun preload(db: tv.own.owntv.core.database.OwnTVDatabase) {
        if (freshSource) return
        db.useReaderConnection { connection ->
            connection.usePrepared(
                "SELECT epgChannelId, startMs, id, contentHash FROM epg_programmes WHERE sourceId = ? ORDER BY epgChannelId, startMs",
            ) { statement ->
                statement.bindLong(1, sourceId)
                var channel: String? = null
                var starts = LongArray(64)
                var ids = LongArray(64)
                var hashes = IntArray(64)
                var n = 0
                fun flush() {
                    val key = channel ?: return
                    byChannel[key] = ChannelState(starts.copyOf(n), ids.copyOf(n), hashes.copyOf(n))
                    entries += n
                    n = 0
                }
                while (statement.step()) {
                    val key = statement.getText(0)
                    if (key != channel) {
                        flush()
                        if (entries >= maxEntries) return@usePrepared
                        channel = key
                    }
                    if (n == starts.size) {
                        starts = starts.copyOf(n * 2)
                        ids = ids.copyOf(n * 2)
                        hashes = hashes.copyOf(n * 2)
                    }
                    starts[n] = statement.getLong(1)
                    ids[n] = statement.getLong(2)
                    hashes[n] = statement.getLong(3).toInt()
                    n++
                }
                flush()
            }
        }
    }

    suspend fun observe(channel: String, startMs: Long, hash: Int): ProgrammeDecision {
        if (channel in untrackedChannels) {
            untrackedStarts.getOrPut(channel) { HashSet() }.add(startMs)
            return ProgrammeDecision.WriteThrough
        }
        val state = byChannel[channel] ?: run {
            if (entries >= maxEntries) {
                untrackedChannels.add(channel)
                if (!overflowed) {
                    overflowed = true
                    Log.w("EpgRepository", "EPG hash tracker cap ($maxEntries) reached for sourceId=$sourceId — further channels sync write-through")
                }
                untrackedStarts.getOrPut(channel) { HashSet() }.add(startMs)
                return ProgrammeDecision.WriteThrough
            }
            val rows = if (freshSource) emptyList() else dao.epgHashesForChannel(sourceId, channel).sortedBy { it.startMs }
            ChannelState(
                LongArray(rows.size) { rows[it].startMs },
                LongArray(rows.size) { rows[it].id },
                IntArray(rows.size) { rows[it].contentHash },
            ).also {
                entries += rows.size
                byChannel[channel] = it
            }
        }
        state.reached = true
        // A second programme at the same start on the same channel in THIS feed (feeds list e.g.
        // "Mass" and "Live: Mass" at one start time): the first wins. Letting the later one overwrite
        // it made the stored row alternate between the two, so it was rewritten on every sync.
        val i = state.starts.binarySearch(startMs)
        if (i < 0) {
            if (!state.added.add(startMs)) return ProgrammeDecision.Unchanged
            entries++
            return ProgrammeDecision.New
        }
        if (state.seen[i]) return ProgrammeDecision.Unchanged
        state.seen[i] = true
        return if (state.hashes[i] == hash) ProgrammeDecision.Unchanged else ProgrammeDecision.Changed(state.ids[i])
    }

    /**
     * Row ids of tracked programmes that existed before this run but never appeared in the feed. Only
     * channels the feed reached: a preloaded channel it sent nothing for keeps its guide, as it did when
     * channels were only loaded on arrival.
     */
    suspend fun staleUntrackedIds(): List<Long> {
        if (freshSource) return emptyList()
        val stale = ArrayList<Long>()
        for ((channel, seen) in untrackedStarts) {
            for (row in dao.epgHashesForChannel(sourceId, channel)) if (row.startMs !in seen) stale.add(row.id)
        }
        return stale
    }

    fun staleTrackedIds(): List<Long> {
        if (freshSource) return emptyList()
        val stale = ArrayList<Long>()
        for (state in byChannel.values) {
            if (!state.reached) continue
            for (i in state.starts.indices) if (!state.seen[i]) stale.add(state.ids[i])
        }
        return stale
    }
}

/**
 * Split a stored guide address into the feeds it actually names. Commas are legal inside a URL, so a
 * value is only treated as a list when every part is itself an absolute http(s) address — which also
 * keeps the Stalker portal marker URL intact. Whitespace is trimmed and duplicates dropped.
 */
fun splitGuideUrls(raw: String?): List<String> {
    val text = raw?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
    if (text.startsWith("[") && text.endsWith("]")) {
        val parsed = runCatching {
            val array = org.json.JSONArray(text)
            (0 until array.length()).mapNotNull {
                array.optString(it)?.trim()?.takeIf { s -> s.isNotBlank() }
            }
        }.getOrNull()
        if (parsed != null && parsed.isNotEmpty()) {
            return parsed.distinct()
        }
    }
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    val results = mutableListOf<String>()
    for (line in lines) {
        if (',' in line) {
            val parts = line.split(',').map { it.trim() }
            if (parts.all { it.startsWith("http://", true) || it.startsWith("https://", true) }) {
                results.addAll(parts.filter { it.isNotBlank() })
            } else {
                results.add(line)
            }
        } else {
            results.add(line)
        }
    }
    return results.distinct()
}

/**
 * Join multiple guide URLs into a single newline-delimited string for persistence.
 */
fun joinGuideUrls(urls: List<String>): String =
    urls.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")

/**
 * Validate that an EPG URL has an acceptable scheme (http, https, stalker, owntv-stalker).
 */
fun isValidEpgUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("stalker://", ignoreCase = true) ||
        trimmed.startsWith("owntv-stalker://", ignoreCase = true)
}

/** Of the [parsed] channels of a guide, those not [stored] yet or stored differently; a changed one keeps its row. */
internal fun changedGuideChannels(stored: Map<String, EpgChannelEntity>, parsed: Collection<EpgChannelEntity>): List<EpgChannelEntity> =
    parsed.mapNotNull { new ->
        val old = stored[new.epgChannelId] ?: return@mapNotNull new
        new.copy(id = old.id).takeIf { it != old }
    }
