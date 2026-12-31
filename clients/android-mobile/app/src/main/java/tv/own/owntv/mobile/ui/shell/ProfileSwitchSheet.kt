package tv.own.owntv.mobile.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.ui.stage.PlaylistMark
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StagePlaylistMark
import tv.own.owntv.mobile.ui.stage.StageSheetHeader

/**
 * Owner 28.12 (п.418): the header's source switch. Each sub-profile holds one source, so picking a
 * source is picking the sub-profile; [onAll] opens the full «Who's watching?» chooser.
 */
@Composable
internal fun ProfileSwitchSheet(
    profiles: List<ProfileEntity>,
    activeId: Long,
    onPick: (ProfileEntity) -> Unit,
    onAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(R.string.header_source_title)
    MobileBottomSheet(onDismissRequest = onDismiss, title = title) {
        StageSheetHeader(title = title, subtitle = stringResource(R.string.header_source_subtitle))
        profiles.forEachIndexed { i, profile ->
            val current = profile.id == activeId
            StageMenuItem(
                label = profile.name,
                onClick = { if (current) onDismiss() else onPick(profile) },
                leading = { StagePlaylistMark(PlaylistMark.of(profile.name, i)) },
                filled = current,
                checked = current,
            )
        }
        StageMenuItem(label = stringResource(R.string.header_source_all), onClick = onAll, icon = MobileIcons.Layers)
    }
}
