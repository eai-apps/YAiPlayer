package tv.own.owntv.features.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.mate.MateNow
import app.yai.shells.mate.MateNowPane
import app.yai.shells.vizo.FogSource
import app.yai.shells.vizo.LocalFogSource
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.VizoFog
import app.yai.shells.vizo.vizoBackdrop
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.features.home.timeLeftText
import tv.own.owntv.features.shell.LocalBrowseHidden
import tv.own.owntv.features.shell.tvVizoPalette
import tv.own.owntv.player.ExoPreviewSurface
import tv.own.owntv.player.LivePreviewEngine
import tv.own.owntv.ui.format.rememberSystemTimeFormatter
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.overFog

/**
 * Owner 24.12 (п.250): the playing channel in fog behind the channel list. The picture is the preview's own; the views
 * without a preview (tiles, grid, posters) give the stream a small surface here, covered by the background.
 */
@Composable
internal fun LiveFog(source: FogSource, engine: LivePreviewEngine, show: Boolean, ownSurface: Boolean) {
    val state by engine.state.collectAsStateWithLifecycle()
    val active = show && !LocalBrowseHidden.current &&
        state != LivePreviewEngine.State.ERROR && state != LivePreviewEngine.State.IDLE
    val palette = tvVizoPalette()
    if (ownSurface && active) {
        CompositionLocalProvider(LocalFogSource provides source) {
            ExoPreviewSurface(engine = engine, modifier = Modifier.size(128.dp, 72.dp), useTextureView = true)
        }
        Box(Modifier.fillMaxSize().vizoBackdrop(palette))
    }
    VizoFog(source, palette.background, active, Modifier.fillMaxSize())
}

/** The channel section with its quiet texts lifted while the fog is on; without the fog nothing changes. */
@Composable
internal fun OverFog(content: @Composable () -> Unit) {
    val palette = LocalStagePalette.current
    val fog = LocalShellModes.current.fog
    CompositionLocalProvider(LocalStagePalette provides remember(palette, fog) { if (fog) palette.overFog() else palette }, content)
}

/** Mate's pane under the picture (п.249), fed from the channel's guide and the history. */
@Composable
internal fun MateFooter(
    vm: LiveViewModel,
    channel: ChannelEntity,
    programme: XtEpgEntry?,
    onAir: Boolean,
    favorite: Boolean,
    focus: FocusRequester,
    onWatch: (ChannelEntity, List<ChannelEntity>?) -> Unit,
    onMore: () -> Unit,
) {
    val watched by vm.recentlyWatched.collectAsStateWithLifecycle()
    val recent = remember(watched, channel.id) { watched.filter { it.id != channel.id }.take(8) }
    val time = rememberSystemTimeFormatter()
    MateNowPane(
        palette = tvVizoPalette(),
        channel = listOfNotNull(channel.number?.takeIf { it > 0 }?.toString(), ProviderTags.parse(channel.name).name).joinToString(stringResource(R.string.content_epg_bits_separator)),
        now = programme?.let {
            MateNow(
                it.title, stringResource(R.string.content_live_time_range_plain, time(it.startMs), time(it.stopMs)), if (onAir) timeLeftText(minutesLeft(it)) else null,
                if (onAir) progressOf(it) else null, it.description,
            )
        },
        favorite = favorite,
        recent = remember(recent) { recent.map { it.id to ProviderTags.parse(it.name).name } },
        logo = { LivePlate(channel.displayLogoUrl, 104.mpx, 80.mpx, name = channel.name) },
        recentLogo = { id, _ -> recent.firstOrNull { it.id == id }?.let { LivePlate(it.displayLogoUrl, 92.mpx, 54.mpx, name = it.name) } },
        onWatch = { onWatch(channel, null) },
        onFavorite = { vm.toggleFavorite(channel) },
        onMore = onMore,
        onRecent = { id -> recent.firstOrNull { it.id == id }?.let { onWatch(it, watched) } },
        firstFocus = focus,
    )
}
