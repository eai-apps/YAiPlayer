package tv.own.owntv.features.live

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.yai.shells.mate.MateEntry
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.VizoIcon
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.live.serialize

/** The profile's categories as rows of Mate's panel: its own lists first, the provider's folders under a heading. */
@Composable
internal fun mateCategories(
    entries: List<LiveCategoryEntry>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onLongSelect: (Int) -> Unit,
): List<MateEntry> {
    val heading = stringResource(VizoR.string.shell_categories_view)
    return buildList {
        var headed = false
        entries.forEachIndexed { index, entry ->
            val key = entry.item.key
            val folder = key is LiveKey.Folder || key is LiveKey.Custom
            if (folder && !headed) {
                headed = true
                add(MateEntry("__folders__", heading, heading = true))
            }
            add(
                MateEntry(
                    key.serialize(), entry.label,
                    icon = when {
                        entry.item.locked -> VizoIcon.LOCK
                        key == LiveKey.Favorites -> VizoIcon.HEART
                        key == LiveKey.History -> VizoIcon.CLOCK
                        key == LiveKey.Catchup -> VizoIcon.REWIND
                        key == LiveKey.All -> VizoIcon.TV
                        else -> VizoIcon.forCategory(entry.label)
                    },
                    value = entry.count?.toString(),
                    selected = index == selected,
                    onLongClick = if (folder) ({ onLongSelect(index) }) else null,
                    onClick = { onSelect(index) },
                ),
            )
        }
    }
}
