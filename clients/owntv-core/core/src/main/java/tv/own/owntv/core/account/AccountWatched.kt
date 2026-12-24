// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.backup.UserDataResolver
import java.security.MessageDigest

/**
 * Watch history and «where I stopped» between the account's devices (owner 24.12, п.257–258): one record per profile +
 * source and kind (`history`, `progress`), items by the same stable keys as favorites (docs/SYNC_API.md §15). For every
 * item the newer time wins; what was removed travels as `gone`, so clearing the history clears it everywhere. An item this
 * device cannot place yet (an episode of a show never opened here) is never dropped from the account by this device.
 */
class AccountWatched(context: Context, private val resolver: UserDataResolver) {
    enum class Kind(val record: String, val local: String) { HISTORY("history", "his"), PROGRESS("progress", "prog") }

    private val prefs = context.getSharedPreferences("yai_account_watched_v1", Context.MODE_PRIVATE)

    fun clear() = prefs.edit().clear().apply()

    fun recordId(kind: Kind, profileSid: String, sourceRid: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("$profileSid|$sourceRid".toByteArray())
        return kind.record.take(3) + "_" + h.take(16).joinToString("") { "%02x".format(it) }
    }

    /** This device's rows of one source, by profile and kind — one query for all of them. */
    suspend fun localRows(sourceLid: Long): Map<Pair<Long, Kind>, List<JSONObject>> {
        val rows = resolver.exportForSource(sourceLid, Kind.entries.map { it.local }.toSet())
        return (0 until rows.length()).map { rows.getJSONObject(it) }
            .groupBy({ r -> r.getLong("p") to Kind.entries.first { it.local == r.getString("kind") } }, ::travelling)
    }

    /** Deletions made or learned on this device, read once per sync and only when something changed. */
    suspend fun localGone(): List<JSONObject> {
        val rows = resolver.exportTombstones(Kind.entries.map { it.local }.toSet())
        return (0 until rows.length()).map { rows.getJSONObject(it) }
    }

    /**
     * Brings one record and this device together. Returns the change to send, or null when the account already has it all.
     * [server] is the record as pulled (null = none yet); [gone] is asked only when there is something to compare.
     */
    suspend fun sync(
        kind: Kind, profileSid: String, profileLid: Long, sourceRid: String, sourceLid: Long,
        server: JSONObject?, local: List<JSONObject>, gone: suspend () -> List<JSONObject>,
    ): JSONObject? {
        val id = recordId(kind, profileSid, sourceRid)
        val rev = server?.optInt("rev") ?: 0
        val seen = prefs.getString(id, null)
        if (seen == "$rev|${WatchedMerge.fingerprint(local)}") return null
        if (server == null && local.isEmpty()) return null
        val data = server?.optJSONObject("data")
        val serverItems = data.list("items")
        val serverGone = data.list("gone")
        val merged = WatchedMerge.merge(
            serverItems, serverGone, local,
            gone().filter { it.optString("kind") == kind.local && it.optLong("p") == profileLid && it.optLong("src") == sourceLid }.map(::travelling),
            System.currentTimeMillis(),
        )
        if (seen?.substringBefore('|') != rev.toString()) {
            fun here(i: JSONObject) = JSONObject(i.toString()).put("src", sourceLid).put("p", profileLid).put("kind", kind.local)
            if (serverGone.isNotEmpty()) resolver.applyTombstones(JSONArray(serverGone.map(::here)))
            val mine = local.associateBy(WatchedMerge::key)
            val fresh = serverItems.filter { (mine[WatchedMerge.key(it)]?.optLong("at") ?: -1L) < it.optLong("at") }
            if (fresh.isNotEmpty()) resolver.importAll(JSONArray(fresh.map(::here)))
        }
        // What is on this device after the import is compared next time: one more pass, nothing sent twice.
        if (!merged.changed) { prefs.edit().putString(id, "$rev|${WatchedMerge.fingerprint(local)}").apply(); return null }
        return JSONObject().put("id", id).put("profileId", profileSid).put("kind", kind.record).put("baseRev", rev)
            .put("data", JSONObject().put("source", sourceRid).put("items", JSONArray(merged.items)).put("gone", JSONArray(merged.gone)))
    }

    private fun JSONObject?.list(name: String): List<JSONObject> {
        val a = this?.optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** Only what identifies the item and when; no local ids. */
    private fun travelling(r: JSONObject) = JSONObject().apply {
        for (k in WatchedMerge.KEYS + listOf("at", "pos", "dur")) if (r.has(k) && !r.isNull(k)) put(k, r.get(k))
    }
}

/** The merge itself, apart from Android so that it is tested on its own. */
object WatchedMerge {
    val KEYS = listOf("t", "rid", "name", "srid", "sname", "season", "ep")
    const val MAX_ITEMS = 200
    const val MAX_GONE = 100
    private const val GONE_KEEP_MS = 90L * 24 * 3_600_000

    class Result(val items: List<JSONObject>, val gone: List<JSONObject>, val changed: Boolean)

    fun key(i: JSONObject): String = KEYS.joinToString("\u0001") { i.opt(it)?.toString() ?: "" }

    fun fingerprint(items: List<JSONObject>): String =
        items.map { "${key(it)}\u0002${it.optLong("at")}\u0002${it.optLong("pos")}" }.sorted().joinToString("\u0003").hashCode().toString(16)

    private fun newest(vararg lists: List<JSONObject>): Map<String, JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        for (l in lists) for (i in l) out[key(i)].let { old -> if (old == null || old.optLong("at") < i.optLong("at")) out[key(i)] = i }
        return out
    }

    fun merge(serverItems: List<JSONObject>, serverGone: List<JSONObject>, local: List<JSONObject>, localGone: List<JSONObject>, now: Long): Result {
        val known = (serverItems + serverGone).mapTo(HashSet(), ::key)
        val gone = newest(serverGone, localGone.filter { key(it) in known }).filterValues { now - it.optLong("at") < GONE_KEEP_MS }
        val items = newest(serverItems, local).filter { (k, i) -> (gone[k]?.optLong("at") ?: -1L) < i.optLong("at") }
            .values.sortedByDescending { it.optLong("at") }.take(MAX_ITEMS)
        val kept = gone.values.sortedByDescending { it.optLong("at") }.take(MAX_GONE)
        // Deletions that only grew old are not worth a push of their own.
        val newGone = kept.any { g -> serverGone.none { key(it) == key(g) && it.optLong("at") >= g.optLong("at") } }
        return Result(items, kept, newGone || fingerprint(items) != fingerprint(serverItems))
    }
}
