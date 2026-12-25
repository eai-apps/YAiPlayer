/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp

/** One setting: [about] says in plain words what it does and what changes when it is on or off. */
class VizoSetting(
    val id: String, val icon: VizoIcon, val title: String, val value: String?, val about: String,
    val selected: Boolean = false, val onClick: () -> Unit,
)

class VizoSettingGroup(val title: String, val items: List<VizoSetting>)

/**
 * «Настройки» of the main menu (owner 25.12, п.298–300): large glass lines. On a television the explanation of the line
 * under the cursor stands beside the list in a pane of its own; on a phone it is under the name of each setting.
 */
@Composable
fun VizoSettingsPage(
    title: String,
    hint: String?,
    groups: List<VizoSettingGroup>,
    palette: VizoPalette,
    television: Boolean,
    backLabel: String,
    changeHint: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    focus: FocusRequester? = null,
    /** The line that takes [focus]: the one opened last; else the first. */
    focusId: String? = null,
) {
    val all = groups.flatMap { it.items }
    var focused by remember { mutableStateOf(all.firstOrNull()?.id) }
    val shown = all.firstOrNull { it.id == focused } ?: all.firstOrNull()
    Column(
        Modifier.fillMaxSize().vizoBackdrop(palette).then(modifier).padding(horizontal = if (television) 40.dp else 14.dp).padding(top = if (television) 26.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (television) VizoIconChip(VizoIcon.SETTINGS, palette, lit = true, side = 50.dp)
            else VizoIconButton(VizoIcon.BACK, backLabel, palette, onBack)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                VizoText(title, palette.text, size = if (television) 30 else 25, strong = true, font = palette.font, maxLines = 1)
                if (hint != null && television) VizoText(hint, palette.muted, size = 15, font = palette.font, maxLines = 1)
            }
        }
        if (hint != null && !television) VizoText(hint, palette.muted, Modifier.padding(horizontal = 4.dp), size = 14, font = palette.font, maxLines = 3)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            Column(
                Modifier.weight(1.32f).verticalScroll(rememberScrollState()).then(if (television) Modifier.focusGroup() else Modifier)
                    .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(if (television) 9.dp else 11.dp),
            ) {
                groups.forEach { group ->
                    VizoText(group.title, palette.accent, Modifier.padding(start = 6.dp, top = 10.dp), size = if (television) 17 else 16, strong = true, font = palette.font, maxLines = 1)
                    group.items.forEach { item ->
                        SettingLine(item, palette, television, Modifier.fillMaxWidth()
                            .then(if (focus != null && item === (all.firstOrNull { it.id == focusId } ?: all.first())) Modifier.focusRequester(focus) else Modifier)
                            .onFocusChanged { if (it.isFocused || it.hasFocus) focused = item.id })
                    }
                }
            }
            if (television && shown != null) Column(
                Modifier.weight(1f).fillMaxHeight().padding(top = 16.dp, bottom = 34.dp).vizoGlass(palette, 30.dp, selected = true)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                VizoIconChip(shown.icon, palette, lit = true, side = 68.dp)
                VizoText(shown.title, palette.text, size = 25, strong = true, font = palette.font, maxLines = 3)
                if (shown.value != null) VizoText(shown.value, palette.focus, size = 20, strong = true, font = palette.font)
                VizoText(shown.about, palette.text.copy(alpha = 0.86f), size = 18, font = palette.font, maxLines = 14)
                Spacer(Modifier.height(2.dp))
                VizoText(changeHint, palette.muted, size = 15, font = palette.font, maxLines = 2)
            }
        }
    }
}

@Composable
private fun SettingLine(item: VizoSetting, palette: VizoPalette, television: Boolean, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier.heightIn(min = 66.dp).vizoLift(lit, 1.02f)
            .vizoGlass(palette, 22.dp, lit = lit, selected = item.selected)
            .vizoClick(interaction, item.onClick, null)
            .padding(horizontal = 14.dp, vertical = if (television) 10.dp else 13.dp),
        verticalAlignment = if (television) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VizoIconChip(item.icon, palette, lit, side = 42.dp)
        if (television) {
            VizoText(item.title, palette.text, Modifier.weight(1f), size = 19, strong = true, font = palette.font)
            if (item.value != null) VizoText(item.value, if (lit) palette.text else palette.focus, Modifier.widthIn(max = 190.dp), size = 17, strong = true, font = palette.font)
            VizoGlyph(VizoIcon.CHEVRON, if (lit) palette.text else palette.muted, Modifier.size(18.dp))
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                VizoText(item.title, palette.text, size = 18, strong = true, font = palette.font, maxLines = 3)
                if (item.value != null) VizoText(item.value, palette.focus, size = 16, strong = true, font = palette.font)
                VizoText(item.about, palette.text.copy(alpha = 0.72f), size = 14, font = palette.font, maxLines = 12)
            }
            Box(Modifier.height(42.dp), contentAlignment = Alignment.Center) { VizoGlyph(VizoIcon.CHEVRON, palette.muted, Modifier.size(18.dp)) }
        }
    }
}
