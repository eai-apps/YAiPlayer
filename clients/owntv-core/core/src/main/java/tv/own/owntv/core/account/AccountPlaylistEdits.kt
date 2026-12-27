// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.PerfJournal
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.database.OwnTVDatabase
import tv.own.owntv.core.database.entity.ContentOrderEntity
import tv.own.owntv.core.model.MediaType

/**
 * Record kind `playlist_edit` (п.385, п.386): categories and channels hidden in the cabinet and their order, applied
 * to the profile's own customizations. One way, cabinet → device.
 */
class AccountPlaylistEdits(
    context: Context,
    private val database: OwnTVDatabase,
    private val customize: CustomizationStore,
) {
    private val prefs = context.getSharedPreferences("account_playlist_edits", Context.MODE_PRIVATE)

    fun clear() = prefs.edit().clear().apply()

    suspend fun apply(record: JSONObject, profileLid: Long, sourceLid: Long) {
        val id = record.getString("id")
        val data = record.optJSONObject("data") ?: return
        val state = prefs.getString(id, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val applied = state.optJSONObject("data") ?: JSONObject()
        val orders = state.optJSONObject("orders") ?: JSONObject()
        val fresh = applied.toString() != data.toString()
        for ((section, type) in SECTIONS) {
            val before = applied.optJSONObject(section) ?: JSONObject()
            val now = data.optJSONObject(section) ?: JSONObject()
            if (fresh) applyHidden(profileLid, sourceLid, type, before, now)
            // Order is kept against local ids, which a playlist refresh may renew: looked at on every sync.
            applyOrder(profileLid, sourceLid, type, section, before, now, orders)
        }
        if (fresh) PerfJournal.add("account_edit apply source=$sourceLid")
        prefs.edit().putString(id, JSONObject().put("data", data).put("orders", orders).toString()).apply()
    }

    private suspend fun applyHidden(profileLid: Long, sourceLid: Long, type: MediaType, before: JSONObject, now: JSONObject) {
        fun keys(o: JSONObject, name: String) = o.optJSONArray(name).strings().map { "$sourceLid:$it" }
        val catsBefore = keys(before, "hiddenCats").toSet()
        val catsNow = keys(now, "hiddenCats").toSet()
        val itemsBefore = keys(before, "hidden").toSet()
        val itemsNow = keys(now, "hidden").toSet()
        val orderBefore = keys(before, "catOrder")
        val orderNow = keys(now, "catOrder")
        if (catsBefore.isEmpty() && catsNow.isEmpty() && itemsBefore.isEmpty() && itemsNow.isEmpty() &&
            orderBefore.isEmpty() && orderNow.isEmpty()
        ) return
        // The hidden list shows names: an Xtream channel is stored by number, so they are looked up here.
        val names = HashMap<String, String>()
        for (chunk in now.optJSONArray("hidden").strings().chunked(500)) {
            if (type == MediaType.LIVE) database.channelDao().findByRemoteIds(sourceLid, chunk).forEach { names[it.remoteId.orEmpty()] = it.name }
            else database.movieDao().findByRemoteIds(sourceLid, chunk).forEach { names[it.remoteId.orEmpty()] = it.name }
        }
        customize.update(profileLid, type) { c ->
            val items = EditMerge.hidden(c.hiddenItems.keys, itemsBefore, itemsNow)
            c.copy(
                hiddenCategories = EditMerge.hidden(c.hiddenCategories, catsBefore, catsNow),
                hiddenItems = items.associateWith { key ->
                    c.hiddenItems[key] ?: key.substringAfter(':').let { rid -> names[rid] ?: rid.substringBefore('\u0001') }
                },
                categoryPositions = if (orderBefore == orderNow) c.categoryPositions
                else EditMerge.positions(c.categoryPositions, orderBefore, orderNow),
            )
        }
    }

    private suspend fun applyOrder(
        profileLid: Long, sourceLid: Long, type: MediaType, section: String,
        before: JSONObject, now: JSONObject, orders: JSONObject,
    ) {
        val was = before.optJSONObject("order") ?: JSONObject()
        val order = now.optJSONObject("order") ?: JSONObject()
        val dao = database.contentOrderDao()
        for (cat in was.keys()) if (!order.has(cat)) {
            dao.clearContext(profileLid, type, "$sourceLid:$cat")
            orders.remove("$section:$cat")
        }
        for (cat in order.keys()) {
            val rids = order.optJSONArray(cat).strings()
            val byRid = HashMap<String, Long>()
            for (chunk in rids.chunked(500)) {
                if (type == MediaType.LIVE) database.channelDao().findByRemoteIds(sourceLid, chunk).forEach { byRid[it.remoteId.orEmpty()] = it.id }
                else database.movieDao().findByRemoteIds(sourceLid, chunk).forEach { byRid[it.remoteId.orEmpty()] = it.id }
            }
            val ids = rids.mapNotNull { byRid[it] }
            if (ids.isEmpty()) continue // not loaded yet: the next sync
            val mark = "${ids.size}:${ids.hashCode()}"
            // Unchanged since last time: a move made on the device afterwards stays.
            if (orders.optString("$section:$cat") == mark) continue
            val context = "$sourceLid:$cat"
            dao.replaceContext(profileLid, type, context, ids.mapIndexed { i, itemId ->
                ContentOrderEntity(profileId = profileLid, mediaType = type, contextKey = context, itemId = itemId, position = i)
            })
            orders.put("$section:$cat", mark)
        }
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }

    private companion object { val SECTIONS = listOf("live" to MediaType.LIVE, "movie" to MediaType.MOVIE) }
}
