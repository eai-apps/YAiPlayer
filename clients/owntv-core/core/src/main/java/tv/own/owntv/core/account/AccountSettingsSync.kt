// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Settings between the account's devices (owner 24.12, п.256): one record `kind:"setting"` in the account's main profile.
 * For every setting the newer change wins. Off until switched on: a box set up for a living room must not suddenly take a
 * phone's look. Only the person's taste travels ([KEYS]); what belongs to the device (decoders, sizes, network) and every
 * key or password stays where it is.
 */
class AccountSettingsSync(context: Context, private val settings: SettingsRepository?) {
    private val prefs = context.getSharedPreferences("yai_account_settings_v1", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("on", false)
        set(v) { prefs.edit().clear().putBoolean("on", v).apply() }

    fun clear() = prefs.edit().clear().apply()

    private fun read(name: String) = runCatching { JSONObject(prefs.getString(name, "{}") ?: "{}") }.getOrElse { JSONObject() }

    /** Applies what is newer in the account; returns the change to send, if this device has something newer. */
    suspend fun sync(mainProfileSid: String, server: JSONObject?): JSONObject? {
        val repo = settings ?: return null
        if (!enabled) return null
        val all = repo.exportSettings()
        val local = JSONObject().apply { KEYS.forEach { k -> all.opt(k)?.let { put(k, it) } } }
        val data = server?.optJSONObject("data")
        val r = SettingsMerge.merge(
            KEYS, local, if (prefs.contains("values")) read("values") else null, read("at"),
            data?.optJSONObject("values") ?: JSONObject(), data?.optJSONObject("at") ?: JSONObject(), System.currentTimeMillis(),
        )
        if (r.apply.length() > 0) repo.importSettings(r.apply, keepDeviceSettings = true)
        prefs.edit().putString("values", r.values.toString()).putString("at", r.at.toString()).apply()
        if (!r.push) return null
        return JSONObject().put("id", "set_" + mainProfileSid.filter { it.isLetterOrDigit() }.take(40)).put("profileId", mainProfileSid)
            .put("kind", "setting").put("baseRev", server?.optInt("rev") ?: 0)
            .put("data", JSONObject().put("values", r.values).put("at", r.at))
    }

    companion object {
        val KEYS = setOf(
            "theme_mode", "accent_color", "accent_custom", "focus_highlight_color", "main_font_family", "popup_font_family",
            "animation_level", "ambient_glow_enabled", "ambient_glow_pulse", "brand_accent_triangle",
            "auto_play_next", "resume_mode", "seek_step_sec", "live_rewind_step_sec", "live_left_right_rewinds", "default_zoom",
            "pref_audio_lang", "pref_sub_lang", "sub_font", "sub_color", "sub_position", "sub_bg_opacity", "sub_search_langs",
            "sort_live", "sort_guide", "sort_movies", "sort_series", "guide_show_empty", "guide_days_to_keep", "guide_past_days",
            "catchup_timezone", "catchup_offset_minutes", "epg_offset_minutes", "playlist_auto_refresh", "epg_auto_refresh",
            "reminder_mode", "reminder_lead_min", "episode_view_mode",
            "remember_last_live", "remember_last_movies", "remember_last_series", "remember_cat_live", "remember_cat_movies", "remember_cat_series",
            "weather_enabled", "weather_location", "weather_fahrenheit", "metadata_enabled", "metadata_language",
        )
    }
}

/** Per setting: the newer change wins. Apart from Android so that it is tested on its own. */
object SettingsMerge {
    class Result(val apply: JSONObject, val values: JSONObject, val at: JSONObject, val push: Boolean)

    private fun same(a: Any?, b: Any?) = a?.toString() == b?.toString()

    /** [last] = values at the previous sync (null = the first one: then the account's values win), [lastAt] their times. */
    fun merge(
        keys: Set<String>, local: JSONObject, last: JSONObject?, lastAt: JSONObject,
        server: JSONObject, serverAt: JSONObject, now: Long,
    ): Result {
        val apply = JSONObject(); val values = JSONObject(); val at = JSONObject()
        var push = false
        for (k in keys) {
            val mine = local.opt(k)
            val theirs = server.opt(k)
            val theirAt = serverAt.optLong(k)
            val myAt = when {
                mine == null -> -1L
                last == null -> if (theirs == null) now else -1L
                !same(mine, last.opt(k)) -> now
                else -> lastAt.optLong(k)
            }
            when {
                theirs != null && (theirAt > myAt || same(mine, theirs)) -> {
                    if (!same(mine, theirs)) apply.put(k, theirs)
                    values.put(k, theirs); at.put(k, theirAt)
                }
                mine != null -> { values.put(k, mine); at.put(k, myAt); push = true }
            }
        }
        // Settings of a newer build pass through untouched.
        for (k in server.keys()) if (k !in keys) { values.put(k, server.get(k)); at.put(k, serverAt.optLong(k)) }
        return Result(apply, values, at, push)
    }
}
