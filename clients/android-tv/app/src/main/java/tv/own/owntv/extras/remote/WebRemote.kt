// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.remote

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import tv.own.owntv.BuildConfig
import tv.own.owntv.R
import tv.own.owntv.core.companion.CompanionController
import tv.own.owntv.core.companion.CompanionPayload
import tv.own.owntv.core.companion.CompanionServerState
import tv.own.owntv.core.companion.WebRemoteApi
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.customize.CustomizeKeys
import tv.own.owntv.core.database.dao.CategoryDao
import tv.own.owntv.core.database.dao.ChannelDao
import tv.own.owntv.core.database.dao.ContentOrderDao
import tv.own.owntv.core.database.dao.FavoriteDao
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.resolveExistingProfileId
import tv.own.owntv.core.database.entity.CategoryEntity
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.ContentOrderEntity
import tv.own.owntv.core.database.entity.FavoriteEntity
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.epg.EpgSourceStore
import tv.own.owntv.core.i18n.LocaleStore
import tv.own.owntv.core.backup.UserDataWriter
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.repository.SourceRepository
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.QuickActionsSync
import tv.own.owntv.core.sync.SyncActivityTracker
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import tv.own.owntv.core.sync.work.EpgSyncScheduler
import tv.own.owntv.ui.components.StageCompanionStatus
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.theme.mpx

/**
 * The web remote (owner 24.12, п.253): a page any phone on the same Wi-Fi opens by QR — remote keys, channels (watch,
 * star, reorder), playlists (refresh, add by link, portal or a FILE from the phone, п.254), guide sources, settings.
 * It has a server of its own, apart from the «add a playlist» QR pages, so opening one of those does not end it: once
 * switched on it works until switched off or the app closes, and the page itself can be closed and opened again.
 * Nothing secret is ever sent to the page: no playlist addresses, logins, MACs, nor the built-in guide.
 */
class WebRemote private constructor(private val context: Context) : WebRemoteApi, KoinComponent {
    private val localeStore: LocaleStore by inject()
    private val controller by lazy { CompanionController(context, localeStore) }
    private val settings: SettingsRepository by inject()
    private val profileDao: ProfileDao by inject()
    private val sources: SourceRepository by inject()
    private val sourceDao: tv.own.owntv.core.database.dao.SourceDao by inject()
    private val channelDao: ChannelDao by inject()
    private val categoryDao: CategoryDao by inject()
    private val orderDao: ContentOrderDao by inject()
    private val favoriteDao: FavoriteDao by inject()
    private val userData: UserDataWriter by inject()
    private val customize: CustomizationStore by inject()
    private val epgStore: EpgSourceStore by inject()
    private val epgSync: EpgSyncScheduler by inject()
    private val catalogSync: CatalogSyncScheduler by inject()
    private val quick: QuickActionsSync by inject()
    private val activity: SyncActivityTracker by inject()

    val state get() = controller.state

    fun start() { if (state.value !is CompanionServerState.Listening) controller.startForWebRemote(PORT, this) }
    fun stop() = controller.stop()

    // ---------- what the page asks ----------
    override suspend fun get(path: String, query: Map<String, String>): String? = when (path) {
        "/state" -> stateJson().toString()
        "/categories" -> JSONArray(categories().map { JSONObject().put("id", it.id).put("name", it.name) }).toString()
        "/channels" -> channels(query["cat"].orEmpty(), query["q"].orEmpty()).toString()
        else -> null
    }

    override suspend fun post(path: String, body: JSONObject): Boolean = when (path) {
        "/key" -> RemoteCommand.fromJson(body.toString())?.takeIf { it !is RemoteCommand.Tune }?.let { RemoteTvManager.get(context).execute(it) } ?: false
        "/tune" -> channel(body)?.let { c -> withContext(Dispatchers.Main) { RemoteTvManager.get(context).onTuneChannel?.invoke(c.id) } != null } ?: false
        "/favorite" -> channel(body)?.let { c ->
            val profile = profile()
            if (body.optBoolean("on")) favoriteDao.add(FavoriteEntity(profileId = profile, mediaType = MediaType.LIVE, itemId = c.id))
            else userData.removeFavorite(profile, MediaType.LIVE, c.id)
            true
        } ?: false
        "/move" -> move(body.optString("cat"), body.optLong("id"), body.optInt("to", -1))
        "/refresh" -> source(body.optLong("source"))?.let {
            if (body.optString("what") == "all") quick.refreshChannelsAndEpg(it) else quick.refreshPlaylist(it)
            true
        } ?: false
        "/epg" -> addGuide(body.optString("name").trim(), body.optString("url").trim())
        "/epg-refresh" -> epgStore.getAll().firstOrNull { !it.builtin && it.id == body.optLong("id") }?.let { epgSync.enqueueSync(it.id, "manual_resync"); true } ?: false
        "/setting" -> SWITCHES.firstOrNull { it.key == body.optString("key") }?.let { it.set(settings, body.optBoolean("value")); true }
            ?: if (body.optString("key") == SEEK && body.optInt("value") in SEEK_STEPS) { settings.setSeekStepSec(body.optInt("value")); true } else false
        else -> false
    }

    override suspend fun playlist(payload: CompanionPayload): Boolean {
        fun host(u: String) = runCatching { URI(u.trim()).host }.getOrNull()
        val added = when (payload.type) {
            SourceType.STALKER -> {
                val mac = payload.mac.uppercase().replace('-', ':')
                if (!MAC.matches(mac) || host(payload.portalUrl) == null) return false
                sources.addStalkerSource(profileForNewSource() ?: return false, payload.name.ifBlank { host(payload.portalUrl)!! }, payload.portalUrl, mac)
            }
            SourceType.XTREAM -> {
                if (host(payload.server) == null) return false
                sources.addXtreamSource(profileForNewSource() ?: return false, payload.name.ifBlank { host(payload.server)!! }, payload.server, payload.user, payload.pass)
            }
            else -> {
                // A file sent from the phone is on this device by now and arrives as its path.
                if (!payload.server.startsWith("/") && host(payload.server) == null) return false
                sources.addM3uSource(profileForNewSource() ?: return false, payload.name.ifBlank { host(payload.server) ?: "M3U" }, payload.server)
            }
        }
        catalogSync.enqueueSync(added.id, reason = "web_remote")
        // A guest made for this playlist is what is shown now.
        newGuest?.let { (from, to) ->
            newGuest = null
            tv.own.owntv.core.profile.GuestSlots.handOver(from, to)
            settings.setActiveProfile(to)
        }
        return true
    }

    // ---------- pieces ----------
    private suspend fun profile(): Long = profileDao.resolveExistingProfileId(settings.activeProfileId.first()) ?: error("no profile")

    /** Where a new source goes: a guest that has one already gets a further guest (п.445). */
    private suspend fun profileForNewSource(): Long? {
        val current = profile()
        if (current in settings.guestProfileIds.first() && settings.isGuestFull.first() &&
            sourceDao.sourceIdsForProfile(current).isNotEmpty()) return null
        val target = tv.own.owntv.core.profile.GuestSlots.targetFor(profileDao, sourceDao, settings, current)
        newGuest = if (target != current) current to target else null
        return target
    }
    private var newGuest: Pair<Long, Long>? = null
    private suspend fun mySources(): List<SourceEntity> = sources.observeSources(profile()).first()
    private suspend fun source(id: Long) = mySources().firstOrNull { it.id == id }

    /** The categories the viewer sees: hidden ones and those locked by the PIN are not offered to the page either. */
    private suspend fun categories(): List<CategoryEntity> {
        val hidden = customize.observeVisible(profile(), MediaType.LIVE).first()
        return mySources().filter { it.syncLive }.flatMap { categoryDao.forSource(it.id) }
            .filter { it.mediaType == MediaType.LIVE && CustomizeKeys.category(it) !in hidden.hiddenCategories }
            .map { c -> hidden.categoryNames[CustomizeKeys.category(c)]?.let { c.copy(name = it) } ?: c }
    }

    private suspend fun visible(list: List<ChannelEntity>): List<ChannelEntity> {
        val shown = categories().mapTo(HashSet()) { it.id }
        val hidden = customize.observeVisible(profile(), MediaType.LIVE).first().hiddenItems
        return list.filter { (it.categoryId == null || it.categoryId in shown) && CustomizeKeys.channel(it) !in hidden }
    }

    private suspend fun channel(body: JSONObject): ChannelEntity? {
        val c = channelDao.getById(body.optLong("id")) ?: return null
        return c.takeIf { mySources().any { s -> s.id == c.sourceId } && visible(listOf(c)).isNotEmpty() }
    }

    private suspend fun list(cat: String): List<ChannelEntity> {
        val profile = profile()
        if (cat == "fav") return channelDao.snapshotFavoritesManual(profile, ContentOrderEntity.FAV_CONTEXT, mySources().map { it.id }.ifEmpty { listOf(-1L) }, MOVE_LIMIT)
        val c = categories().firstOrNull { it.id.toString() == cat } ?: return emptyList()
        val alpha = settings.sortLive.first() == SettingsRepository.SortMode.ALPHA
        return channelDao.snapshotByCategoryManual(c.id, profile, CustomizeKeys.category(c), alpha, MOVE_LIMIT)
    }

    private suspend fun channels(cat: String, q: String): JSONArray {
        val ids = mySources().map { it.id }.ifEmpty { listOf(-1L) }
        val found = when {
            q.isNotBlank() -> channelDao.searchList(q.trim().take(80), ids, SHOW_LIMIT)
                .let { all -> if (cat.isBlank()) all else list(cat).mapTo(HashSet()) { it.id }.let { inCat -> all.filter { it.id in inCat } } }
            else -> list(cat)
        }
        val stars = channelDao.snapshotFavoritesManual(profile(), ContentOrderEntity.FAV_CONTEXT, ids, MOVE_LIMIT).mapTo(HashSet()) { it.id }
        return JSONArray(visible(found).take(SHOW_LIMIT).map { JSONObject().put("id", it.id).put("n", it.number ?: 0).put("name", it.name).put("fav", it.id in stars) })
    }

    /** [to] counts in the list the page shows; hidden channels between keep their place. */
    private suspend fun move(cat: String, id: Long, to: Int): Boolean {
        val all = list(cat)
        val shown = visible(all)
        val from = all.indexOfFirst { it.id == id }
        val target = shown.getOrNull(to)?.let { t -> all.indexOfFirst { it.id == t.id } } ?: return false
        if (from < 0 || from == target) return from >= 0
        val order = all.map { it.id }.toMutableList().apply { add(target, removeAt(from)) }
        val key = if (cat == "fav") ContentOrderEntity.FAV_CONTEXT else CustomizeKeys.category(categories().first { it.id.toString() == cat })
        orderDao.saveMove(profile(), MediaType.LIVE, key, order, setOf(id))
        return true
    }

    private suspend fun addGuide(name: String, url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull()
        if (u?.scheme?.startsWith("http") != true || u.host.isNullOrBlank() || url.length > 4000) return false
        epgSync.enqueueSync(epgStore.add(name.take(120).ifBlank { u.host }, url).id, "add")
        return true
    }

    private suspend fun stateJson(): JSONObject {
        val busy = activity.active.value.keys
        val now = withContext(Dispatchers.Main) { RemoteTvManager.get(context).getState() }
        return JSONObject()
            .put("version", BuildConfig.VERSION_NAME).put("device", Build.MODEL)
            .put("now", now.channelName ?: now.title ?: JSONObject.NULL)
            .put("sources", JSONArray(mySources().map { s ->
                JSONObject().put("id", s.id).put("name", s.name).put("type", s.type.name).put("channels", channelDao.countForSourceOnce(s.id))
                    .put("lastSync", s.lastSyncAt ?: 0L).put("busy", s.id in busy)
            }))
            .put("epg", JSONArray(epgStore.getAll().filter { !it.builtin }.map { s ->
                JSONObject().put("id", s.id).put("name", s.name).put("host", runCatching { URI(s.url).host }.getOrNull().orEmpty())
                    .put("lastSync", s.lastSyncAt ?: 0L).put("error", s.lastError ?: "")
            }))
            .put("settings", JSONArray(SWITCHES.map { JSONObject().put("key", it.key).put("value", it.get(settings).first()) })
                .put(JSONObject().put("key", SEEK).put("value", settings.seekStepSec.first()).put("options", JSONArray(SEEK_STEPS))))
    }

    private class Switch(val key: String, val get: (SettingsRepository) -> Flow<Boolean>, val set: suspend (SettingsRepository, Boolean) -> Unit)

    companion object {
        /** Not [tv.own.owntv.core.companion.CompanionLink.DEFAULT_PORT]: the QR pages of the setup come and go beside it. */
        private const val PORT = 8090
        private const val SHOW_LIMIT = 500
        private const val MOVE_LIMIT = 5000
        private const val SEEK = "seek_step_sec"
        private val SEEK_STEPS = listOf(5, 10, 15, 20, 30, 60)
        private val MAC = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")
        private val SWITCHES = listOf(
            Switch("live_preview", { it.livePreviewEnabled }, { s, v -> s.setLivePreviewEnabled(v) }),
            Switch("live_preview_audio", { it.livePreviewAudio }, { s, v -> s.setLivePreviewAudio(v) }),
            Switch("hero_preview", { it.heroPreviewEnabled }, { s, v -> s.setHeroPreviewEnabled(v) }),
            Switch("auto_play_next", { it.autoPlayNext }, { s, v -> s.setAutoPlayNext(v) }),
            Switch("auto_refresh_on_startup", { it.autoRefreshOnStartup }, { s, v -> s.setAutoRefreshOnStartup(v) }),
            Switch("guide_show_empty", { it.guideShowEmpty }, { s, v -> s.setGuideShowEmpty(v) }),
            Switch("timeshift_enabled", { it.timeshiftEnabled }, { s, v -> s.setTimeshiftEnabled(v) }),
            Switch("night_mode", { it.nightMode }, { s, v -> s.setNightMode(v) }),
            Switch("volume_levelling", { it.volumeLevelling }, { s, v -> s.setVolumeLevelling(v) }),
            Switch("weather_enabled", { it.weatherEnabled }, { s, v -> s.setWeatherEnabled(v) }),
        )

        @Volatile private var instance: WebRemote? = null
        fun get(context: Context): WebRemote = instance ?: synchronized(this) { instance ?: WebRemote(context.applicationContext).also { instance = it } }
    }
}

/** Shows the QR and the PIN. Closing the window leaves the web remote on. */
@Composable
fun WebRemoteDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val remote = remember { WebRemote.get(context) }
    val state by remote.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { remote.start() }
    StagePopup(
        onDismiss = onDismiss,
        title = stringResource(tv.own.owntv.core.R.string.web_remote_title),
        body = stringResource(tv.own.owntv.core.R.string.web_remote_body),
        width = 900.mpx,
        buttons = {
            if (state is CompanionServerState.Failed || state == CompanionServerState.Locked) {
                StageButton(stringResource(R.string.setup_try_again), onClick = { remote.start() }, height = 56.mpx, textSize = 19)
            }
            StageButton(stringResource(tv.own.owntv.core.R.string.web_remote_keep), onClick = onDismiss, height = 56.mpx, textSize = 19)
            StageButton(stringResource(tv.own.owntv.core.R.string.web_remote_stop), onClick = { remote.stop(); onDismiss() }, height = 56.mpx, textSize = 19)
        },
    ) { StageCompanionStatus(state) }
}
