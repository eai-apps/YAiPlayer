package tv.own.owntv.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import tv.own.owntv.core.database.entity.EpgHashProjection
import tv.own.owntv.core.database.entity.EpgChannelEntity
import tv.own.owntv.core.database.entity.EpgChannelIcon
import tv.own.owntv.core.database.entity.EpgChannelNameIcon
import tv.own.owntv.core.database.entity.EpgChannelName
import tv.own.owntv.core.database.entity.EpgGuideSpan
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.database.entity.EpgProgrammeLite
import tv.own.owntv.core.database.entity.EpgProgrammeText

internal const val PROGRAMME_DESCRIPTION =
    "COALESCE(epg_programmes.description, (SELECT t.body FROM epg_texts t WHERE t.id = epg_programmes.descId))"

/**
 * Every column of a programme with its synopsis resolved: from the row itself (written before v56) or from `epg_texts`.
 * A read that returns whole programmes must use this and not `*`, or it returns them without a synopsis.
 */
internal const val PROGRAMME_COLUMNS =
    "id, sourceId, epgChannelId, startMs, stopMs, title, " + PROGRAMME_DESCRIPTION + " AS description, contentHash, " +
        "categories, year, rating, lengthMin, episode, descId"

/** EPG storage + now/next lookups. Programmes are kept to a rolling window and pruned. */
@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_channels WHERE sourceId = :sourceId")
    suspend fun fallbackChannels(sourceId: Long): List<EpgChannelEntity>

    @Query("SELECT DISTINCT epgChannelId FROM epg_programmes WHERE epgChannelId IN (:keys) AND startMs < :to AND stopMs > :from")
    suspend fun keysWithGuide(keys: List<String>, from: Long, to: Long): List<String>

    /** Owner 20.11: where the stored guide of one channel ends (its latest stop), for «ещё на N дн.». */
    @Query("SELECT MAX(stopMs) FROM epg_programmes WHERE epgChannelId = :epgChannelId")
    suspend fun guideUntil(epgChannelId: String): Long?

    /** Owner 20.11: how far ahead the guide reaches for most channels — the later of the keys' ends is
     *  not useful, so the caller takes a low percentile of these per-key ends. */
    @Query("SELECT MAX(stopMs) FROM epg_programmes WHERE epgChannelId IN (:keys) GROUP BY epgChannelId")
    suspend fun guideEnds(keys: List<String>): List<Long>

    /** What each guide holds of one guide id: its first start and last stop. */
    @Query("SELECT sourceId, MIN(startMs) AS startMs, MAX(stopMs) AS stopMs FROM epg_programmes " +
        "WHERE epgChannelId = :epgChannelId GROUP BY sourceId")
    suspend fun guideSpans(epgChannelId: String): List<EpgGuideSpan>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannels(channels: List<EpgChannelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgrammes(programmes: List<EpgProgrammeEntity>)

    /** Whether [sourceId]'s own guide holds anything still to come — "the playlist's url-tvg loaded". */
    @Query("SELECT EXISTS(SELECT 1 FROM epg_programmes WHERE sourceId = :sourceId AND stopMs > :after LIMIT 1)")
    suspend fun hasProgrammesAfter(sourceId: Long, after: Long): Boolean

    @Query("DELETE FROM epg_programmes WHERE sourceId = :sourceId")
    suspend fun clearSource(sourceId: Long)

    /** Every store id that holds programmes — used to find guides nobody refreshes any more. */
    @Query("SELECT DISTINCT sourceId FROM epg_programmes")
    suspend fun programmeSourceIds(): List<Long>

    /** Hash snapshot for one channel — an indexed prefix query on the natural key, loaded lazily per channel. */
    @Query("SELECT id, epgChannelId, startMs, contentHash FROM epg_programmes WHERE sourceId = :sourceId AND epgChannelId = :epgChannelId")
    suspend fun epgHashesForChannel(sourceId: Long, epgChannelId: String): List<EpgHashProjection>

    /** «Удалить всю загруженную телепрограмму» (owner 16.11). */
    @Query("DELETE FROM epg_programmes")
    suspend fun clearAllProgrammes()

    @Query("SELECT COUNT(*) FROM epg_programmes")
    suspend fun countAllProgrammes(): Long

    /** Owner 3.12: the whole guide goes in slices so the pill can show a percent (one DELETE took 2–3 minutes in silence). */
    @Query("DELETE FROM epg_programmes WHERE id IN (SELECT id FROM epg_programmes LIMIT :limit)")
    suspend fun deleteProgrammeSlice(limit: Int): Int

    @Query("DELETE FROM epg_programmes WHERE id IN (:ids)")
    suspend fun deleteProgrammesByIds(ids: List<Long>)

    /** Channels that have programmes stored under [sourceId] — what the guide from our server filled before. */
    @Query("SELECT DISTINCT epgChannelId FROM epg_programmes WHERE sourceId = :sourceId")
    suspend fun programmeChannelIdsForStore(sourceId: Long): List<String>

    @Query("DELETE FROM epg_programmes WHERE sourceId = :sourceId AND epgChannelId IN (:epgChannelIds)")
    suspend fun deleteProgrammesForChannels(sourceId: Long, epgChannelIds: List<String>)

    /** The start of the oldest programme one guide keeps (owner 14.12, п.215: «с какой даты хранится»). */
    @Query("SELECT startMs FROM epg_programmes WHERE sourceId = :sourceId ORDER BY startMs LIMIT 1")
    suspend fun oldestStart(sourceId: Long): Long?

    /** Drop programmes that have already finished, to bound storage. */
    @Query("DELETE FROM epg_programmes WHERE stopMs < :before")
    suspend fun prune(before: Long)

    /** Drop programmes beyond the stored horizon — what lowering "Guide days to keep" frees. */
    @Query("DELETE FROM epg_programmes WHERE startMs > :after")
    suspend fun pruneFuture(after: Long)

    /** Rows of one store outside the window a full re-crawl just served — i.e. ones it did not replace.
     *  Used by the Stalker portal guide, where the portal's answer is the whole truth for that store. */
    @Query("DELETE FROM epg_programmes WHERE sourceId = :sourceId AND (stopMs <= :from OR startMs >= :to)")
    suspend fun pruneOutsideWindow(sourceId: Long, from: Long, to: Long)

    /**
     * Drop programmes for one EPG channel id only within the given sources. Used by the cache re-fill so
     * we delete only what we're about to repopulate — a source whose cache isn't fresh keeps its data
     * instead of being wiped and left empty (which would drop the channel out of the guide).
     */
    @Query("DELETE FROM epg_programmes WHERE epgChannelId = :epgChannelId AND sourceId IN (:sourceIds)")
    suspend fun clearChannelForSources(epgChannelId: String, sourceIds: List<Long>)

    /** The most recently FINISHED programme on a channel (the "Before" slot in the player overlay). */
    @Query("SELECT " + PROGRAMME_COLUMNS + " FROM epg_programmes WHERE epgChannelId = :epgChannelId AND stopMs <= :now ORDER BY stopMs DESC LIMIT 1")
    suspend fun previousProgramme(epgChannelId: String, now: Long): EpgProgrammeEntity?

    /** Now + upcoming programmes for a channel (now/next and a short guide); Now is read from these too. */
    @Query("SELECT " + PROGRAMME_COLUMNS + " FROM epg_programmes WHERE epgChannelId = :epgChannelId AND stopMs > :now ORDER BY startMs ASC LIMIT :limit")
    fun upcoming(epgChannelId: String, now: Long, limit: Int): Flow<List<EpgProgrammeEntity>>

    /** Total guide coverage for a channel, in whole days (latest stop − earliest start). Null when there
     *  is no stored guide for the channel. Used for the "EPG · Nd" hint in the Live preview metadata. */
    @Query("SELECT (MAX(stopMs) - MIN(startMs)) / 86400000 FROM epg_programmes WHERE epgChannelId = :epgChannelId")
    suspend fun coverageDays(epgChannelId: String): Int?

    // --- Guide reads: keyed by epgChannelId ALONE ------------------------------------------------
    //
    // None of the four queries below filters by sourceId, and that is the fix for a bug that outlived
    // two attempts at it. A channel's guide is identified by its `epgChannelId`; which playlist or EPG
    // feed happened to deliver a row is not part of that identity. Filtering on it meant that a row
    // whose source had since been deleted, or re-added and given a new id, became invisible — while
    // `upcoming` above, which never filtered, still found it. So the preview pane showed a
    // full guide and the grid and the channel row beside it stayed blank, permanently, for every
    // affected channel.
    //
    // The list had already been widened once (playlists PLUS EPG feeds) after the same class of report.
    // Widening it a third time would only move the boundary; removing it is what makes all three reads
    // answer identically. Two feeds carrying one channel now both come back, which is what
    // [tv.own.owntv.core.epg.GuidePriority] settles: the feed higher in the EPG Sources list wins, and
    // [tv.own.owntv.core.epg.EpgDedupe] collapses what is left.

    // `programmesInWindowPage` used to live here — the keyset-paged read behind GuideReader.window().
    // Both are gone. It could never use an index: keysetting on `id` walks the table in rowid order,
    // so drawing eight rows examined every programme in the database. See the note in GuideReader.

    // Every windowed read below carries `startMs > :from - 86400000` as well as the obvious
    // `stopMs > :from`. Without it there is no lower bound on startMs, so SQLite cannot seek into the
    // (epgChannelId, startMs) index — it walks every row the channel has ever had and tests each one.
    // With it the read becomes a range seek over exactly the span asked for.
    //
    // 86400000 is twenty-four hours, and it is an assumption, stated here so it can be found: a
    // programme that started MORE than a day before the window and is still running would be missed.
    // Nothing in a television schedule runs that long; a feed that claims otherwise is malformed.

    /** One programme's synopsis, loaded on demand for the detail dialog (the grid load drops it). */
    @Query("SELECT " + PROGRAMME_DESCRIPTION + " FROM epg_programmes WHERE id = :programmeId LIMIT 1")
    suspend fun programmeDescription(programmeId: Long): String?

    /** One whole programme — synopsis and XMLTV details — for the TV Guide's programme block. */
    @Query("SELECT " + PROGRAMME_COLUMNS + " FROM epg_programmes WHERE id = :programmeId LIMIT 1")
    suspend fun programmeById(programmeId: Long): EpgProgrammeEntity?

    /**
     * One guide row's programmes, loaded lazily when the row scrolls into view. [epgKey] must be the
     * normalized (trim+lowercase) id — programmes are stored normalized, so this hits the
     * (epgChannelId, startMs) index and stays instant even with 100k+ stored programmes.
     */
    @Query("SELECT " + PROGRAMME_COLUMNS + " FROM epg_programmes WHERE epgChannelId = :epgKey " +
            "AND startMs > :from - 86400000 AND stopMs > :from AND startMs < :to ORDER BY startMs ASC")
    suspend fun programmesForChannel(epgKey: String, from: Long, to: Long): List<EpgProgrammeEntity>

    /** Lightweight version for Guide row rendering; avoids CursorWindow pressure from descriptions. */
    @Query(
        "SELECT id, sourceId, epgChannelId, startMs, stopMs, title, NULL AS description, 0 AS contentHash, " +
            "NULL AS categories, NULL AS year, NULL AS rating, NULL AS lengthMin, NULL AS episode, NULL AS descId " +
            "FROM epg_programmes WHERE epgChannelId = :epgKey " +
            "AND startMs > :from - 86400000 AND stopMs > :from AND startMs < :to ORDER BY startMs ASC",
    )
    suspend fun programmeSummariesForChannel(epgKey: String, from: Long, to: Long): List<EpgProgrammeEntity>

    /** Lightweight rows for several Home On Now channels at once. */
    @Query(
        "SELECT id, sourceId, epgChannelId, startMs, stopMs, title, NULL AS description, 0 AS contentHash, " +
            "NULL AS categories, NULL AS year, NULL AS rating, NULL AS lengthMin, NULL AS episode, NULL AS descId " +
            "FROM epg_programmes WHERE epgChannelId IN (:epgKeys) " +
            "AND startMs > :from - 86400000 AND stopMs > :from AND startMs < :to ORDER BY epgChannelId ASC, startMs ASC",
    )
    suspend fun programmeSummariesForChannels(epgKeys: List<String>, from: Long, to: Long): List<EpgProgrammeEntity>

    /** Programmes currently on air for a list of channels, with categories preserved for genre classification. */
    @Query(
        "SELECT id, sourceId, epgChannelId, startMs, stopMs, title, NULL AS description, 0 AS contentHash, " +
            "categories, year, rating, lengthMin, episode, NULL AS descId " +
            "FROM epg_programmes WHERE epgChannelId IN (:epgKeys) " +
            "AND stopMs > :now AND startMs <= :now",
    )
    suspend fun programmesOnAirForChannels(epgKeys: List<String>, now: Long): List<EpgProgrammeEntity>

    /**
     * Programmes whose title contains [query] and that are on between [from] and [to] — what Search's
     * "On TV" group is drawn from. Bounded by start time, so it reads through the `(startMs, stopMs)`
     * index rather than the whole guide.
     */
    @Query(
        "SELECT id, sourceId, epgChannelId, startMs, stopMs, title, NULL AS description, 0 AS contentHash, " +
            "NULL AS categories, NULL AS year, NULL AS rating, NULL AS lengthMin, NULL AS episode, NULL AS descId " +
            "FROM epg_programmes WHERE startMs > :from - 86400000 AND startMs < :to AND stopMs > :from " +
            "AND title LIKE '%' || :query || '%' ORDER BY startMs ASC LIMIT :limit",
    )
    suspend fun searchTitles(query: String, from: Long, to: Long, limit: Int): List<EpgProgrammeEntity>

    /**
     * Flexible title search matching any of the query variations, bounded by start and stop time.
     */
    @Query(
        "SELECT id, sourceId, epgChannelId, startMs, stopMs, title, NULL AS description, 0 AS contentHash, " +
            "NULL AS categories, NULL AS year, NULL AS rating, NULL AS lengthMin, NULL AS episode, NULL AS descId " +
            "FROM epg_programmes WHERE startMs > :from - 86400000 AND startMs < :to AND stopMs > :from " +
            "AND (title LIKE '%' || :query1 || '%' OR title LIKE '%' || :query2 || '%' OR title LIKE '%' || :query3 || '%' OR title LIKE '%' || :query4 || '%') " +
            "ORDER BY startMs ASC LIMIT :limit",
    )
    suspend fun searchTitlesFlexible(
        query1: String,
        query2: String,
        query3: String,
        query4: String,
        from: Long,
        to: Long,
        limit: Int,
    ): List<EpgProgrammeEntity>

    /**
     * Every programme *starting* in `[from, to)` and still running after [minStop] — the Sports hub's
     * one read per kick-off slot, and its "on now" read with `minStop = now`.
     *
     * A range seek on the `(startMs, stopMs)` index. The stop condition is written `+stopMs` on
     * purpose: the unary plus stops SQLite from choosing the single-column `stopMs` index instead,
     * which for "still running after kick-off" would walk every future programme in the guide.
     * No synopsis — [programmeDescriptions] reads those only for the rows the title did not match.
     */
    @Query(
        "SELECT id, epgChannelId, startMs, stopMs, title, categories, sourceId FROM epg_programmes " +
            "WHERE startMs >= :from AND startMs < :to AND +stopMs > :minStop LIMIT :limit",
    )
    suspend fun sportsProgrammes(from: Long, to: Long, minStop: Long, limit: Int): List<EpgProgrammeLite>

    /**
     * The newest programme row id — one primary-key lookup. Every guide write (an EPG sync, a re-fill
     * after a smart match) inserts rows with new ids, so the Sports hub knows its cached channel
     * matches are stale when this moves, without a sync event of its own.
     */
    @Query("SELECT MAX(id) FROM epg_programmes")
    suspend fun newestProgrammeId(): Long?

    /** The synopses of [ids] (by primary key) — at most a few hundred, chunked by the caller. */
    @Query("SELECT id, " + PROGRAMME_DESCRIPTION + " AS description FROM epg_programmes " +
        "WHERE id IN (:ids) AND (epg_programmes.description IS NOT NULL OR descId IS NOT NULL)")
    suspend fun programmeDescriptions(ids: List<Long>): List<EpgProgrammeText>

    /** How many programmes are stored for these sources (to tell "no guide yet" from "empty window"). */
    @Query("SELECT COUNT(*) FROM epg_programmes WHERE sourceId IN (:sourceIds)")
    suspend fun countForSources(sourceIds: List<Long>): Int

    /** Current/upcoming programmes for one (normalized) EPG channel id — 0 means the feed has nothing
     *  scheduled from now on, so a freshly-matched channel would show an empty guide row. */
    @Query("SELECT COUNT(*) FROM epg_programmes WHERE epgChannelId = :epgChannelId AND stopMs > :now")
    suspend fun countUpcomingForChannel(epgChannelId: String, now: Long): Int


    /** Live programme count for one source — drives the EPG status shown on the source row. */
    @Query("SELECT COUNT(*) FROM epg_programmes WHERE sourceId = :sourceId")
    fun countForSource(sourceId: Long): Flow<Int>

    /** How many distinct channels actually have guide data (for the Guide's status line). */
    /** How many of the playlists' channels this one guide source supplies programmes for (live, for the settings rows). */
    @Query("SELECT COUNT(DISTINCT epgChannelId) FROM epg_programmes WHERE sourceId = :sourceId")
    fun channelsWithProgrammesFlow(sourceId: Long): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT COUNT(DISTINCT epgChannelId) FROM epg_programmes WHERE sourceId IN (:sourceIds)")
    suspend fun countGuideChannels(sourceIds: List<Long>): Int

    // --- Guide candidates: also keyed by epgChannelId alone -------------------------------------
    //
    // The two queries below are the picker's and auto-match's half of the same decision the block
    // above records, and they are read together by [tv.own.owntv.core.epg.GuideCandidates].
    //
    // Neither filters by sourceId. The guide reads stopped doing so; these did not, which left the
    // grid drawing programmes for channels the picker would not list — reported, correctly, as "EPG
    // matching stopped working". Neither is enough on its own either: `epg_channels` is empty for a
    // feed that carries `<programme>` without `<channel>`, and `epg_programmes` has no display name,
    // so a candidate list needs both.
    //
    // No ORDER BY. The caller ranks by name similarity, which is the order that matters, and an
    // `ORDER BY displayName` here would make [limit] truncate the end of the alphabet — silently
    // losing every candidate from some letter onwards.

    /** Every named guide channel across every feed. Duplicates are expected: two feeds, one channel. */
    @Query("SELECT epgChannelId, displayName, normName, normId FROM epg_channels LIMIT :limit")
    suspend fun guideChannelNames(limit: Int): List<EpgChannelName>

    /** Every guide id that actually has programmes stored — including ids no `<channel>` entry names. */
    @Query("SELECT DISTINCT epgChannelId FROM epg_programmes LIMIT :limit")
    suspend fun guideProgrammeChannelIds(limit: Int): List<String>

    /**
     * Channel `<icon src>` logos from the EPG sources the user enabled "Use this guide's logos" on.
     * Only rows with an icon are returned, so a feed without icons costs nothing. Ids are already
     * stored normalized (trim+lowercase), which is the key the override map is looked up by.
     */
    @Query("SELECT epgChannelId, iconUrl FROM epg_channels WHERE sourceId IN (:sourceIds) AND iconUrl IS NOT NULL AND iconUrl != ''")
    fun observeChannelIcons(sourceIds: List<Long>): Flow<List<EpgChannelIcon>>

    /** Guide channels by display name (aliases joined) with their icon, for logo-by-name lookups. */
    @Query("SELECT displayName, iconUrl FROM epg_channels WHERE sourceId IN (:sourceIds) AND displayName IS NOT NULL AND iconUrl IS NOT NULL AND iconUrl != ''")
    fun observeChannelNameIcons(sourceIds: List<Long>): Flow<List<EpgChannelNameIcon>>

    /** Every stored guide icon, for channels whose playlist carries no logo at all (automatic fallback). */
    @Query("SELECT epgChannelId, iconUrl FROM epg_channels WHERE iconUrl IS NOT NULL AND iconUrl != ''")
    fun observeAllChannelIcons(): Flow<List<EpgChannelIcon>>

    /** Every guide channel name with an icon, for the same fallback by name. */
    @Query("SELECT displayName, iconUrl FROM epg_channels WHERE displayName IS NOT NULL AND iconUrl IS NOT NULL AND iconUrl != ''")
    fun observeAllChannelNameIcons(): Flow<List<EpgChannelNameIcon>>

    /** The EPG sources that carry an icon for any of [epgChannelIds] (normalized ids). */
    @Query("SELECT DISTINCT sourceId FROM epg_channels WHERE epgChannelId IN (:epgChannelIds) AND iconUrl IS NOT NULL AND iconUrl != ''")
    suspend fun sourcesWithIconsFor(epgChannelIds: List<String>): List<Long>

    @Query("SELECT epgChannelId FROM epg_channels WHERE sourceId = :sourceId")
    suspend fun epgChannelIdsForSource(sourceId: Long): List<String>

    @Query("DELETE FROM epg_channels WHERE sourceId = :sourceId AND epgChannelId IN (:epgChannelIds)")
    suspend fun deleteChannelsByEpgIds(sourceId: Long, epgChannelIds: List<String>)

    @Query("DELETE FROM epg_channels WHERE sourceId = :sourceId")
    suspend fun clearChannelsForSource(sourceId: Long)
}
