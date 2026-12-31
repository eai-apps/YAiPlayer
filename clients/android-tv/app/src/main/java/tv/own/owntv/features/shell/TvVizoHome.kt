package tv.own.owntv.features.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.VizoAction
import app.yai.shells.vizo.VizoCategory
import app.yai.shells.vizo.VizoCategoryKind
import app.yai.shells.vizo.VizoHome
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoSource
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.live.serialize
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.features.live.LiveViewModel
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.stageAccent

@Composable
internal fun tvVizoPalette(): VizoPalette {
    val stage = LocalStagePalette.current
    val accent = stageAccent
    return VizoPalette(
        stage.page, stage.ink.copy(alpha = 0.085f).compositeOver(stage.page),
        stage.text, stage.muted, accent.accent, accent.focus, tv.own.owntv.ui.theme.LocalMainFontFamily.current,
    )
}

@Composable
internal fun TvVizoHome(
    live: LiveViewModel,
    hasSources: Boolean,
    canContinue: Boolean,
    available: Set<VizoAction>,
    firstFocus: FocusRequester,
    onAppearance: () -> Unit,
    onCategory: (LiveKey) -> Unit,
    onAction: (VizoAction) -> Unit,
    onAddSource: (SourceType) -> Unit,
    modifier: Modifier = Modifier,
    /** Holding OK on a category: the Live TV category menu (rename, hide, lock, move). */
    onCategoryMenu: ((LiveKey) -> Unit)? = null,
    /** The playlist in use is a Stalker portal: its films and series get tiles (п.304). */
    portalLibrary: Boolean = false,
) {
    val operator = tv.own.owntv.features.mip.rememberMipExtras()
    val groups by live.railItems.collectAsStateWithLifecycle()
    val counts by live.railCounts.collectAsStateWithLifecycle()
    val categories = groups.mapNotNull { group ->
        val title = when (group.key) {
            LiveKey.All -> stringResource(VizoR.string.vizo_all)
            LiveKey.History -> stringResource(VizoR.string.vizo_history)
            LiveKey.Favorites -> stringResource(VizoR.string.vizo_favorites)
            LiveKey.Catchup -> stringResource(VizoR.string.vizo_archive)
            else -> group.title
        } ?: return@mapNotNull null
        // Behind the PIN: shown with a lock, as in the other themes; the channels ask for the PIN.
        val kind = if (group.sealed) VizoCategoryKind.LOCKED else when (group.key) {
            LiveKey.All -> VizoCategoryKind.ALL
            LiveKey.History -> VizoCategoryKind.HISTORY
            LiveKey.Favorites -> VizoCategoryKind.FAVORITES
            LiveKey.Catchup -> VizoCategoryKind.ARCHIVE
            else -> VizoCategoryKind.GROUP
        }
        VizoCategory(group.key.serialize(), title, counts[group.key].takeUnless { group.sealed }, kind)
    }
    VizoHome(
        palette = tvVizoPalette(),
        television = true,
        categories = categories,
        hasSources = hasSources,
        canContinue = canContinue,
        available = available,
        onAppearance = onAppearance,
        onCategory = { id -> groups.firstOrNull { it.key.serialize() == id }?.let { onCategory(it.key) } },
        onAction = onAction,
        onAddSource = {
            onAddSource(when (it) {
                VizoSource.M3U -> SourceType.M3U
                VizoSource.XTREAM -> SourceType.XTREAM
                VizoSource.STALKER -> SourceType.STALKER
            })
        },
        modifier = modifier,
        firstFocus = firstFocus,
        portalLibrary = portalLibrary,
        ownSources = operator == null,
        menuExtras = operator?.menu.orEmpty(),
        settingsExtras = operator?.settings.orEmpty(),
        onCategoryMenu = onCategoryMenu?.let { menu -> { id -> groups.firstOrNull { it.key.serialize() == id }?.let { menu(it.key) } } },
    )
}
