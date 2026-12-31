/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal val ShellMode.shortName: Int get() = when (this) {
    ShellMode.CLASSIC -> R.string.theme_card_classic
    ShellMode.VIZO -> R.string.theme_card_vizo
    ShellMode.MATE -> R.string.theme_card_mate
}

/**
 * Owner 27.12: the themes as cards in one row — on «Кто смотрит?» and in the theme chooser. [first] goes to the
 * selected card. The row is centred; on a phone too narrow for it, it scrolls sideways.
 */
@Composable
fun ThemeCards(
    modes: ShellModes,
    palette: VizoPalette,
    selected: ShellMode,
    onPick: (ShellMode) -> Unit,
    modifier: Modifier = Modifier,
    first: FocusRequester? = null,
) {
    val television = modes.television
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The television's row never scrolls (three cards fit), so nothing clips the focus ring around a card.
        Row(
            (if (television) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (television) 12.dp else 10.dp),
        ) {
            modes.available.forEach { mode ->
                ThemeCard(mode, palette, mode == selected, television, { onPick(mode) },
                    if (first != null && mode == selected) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
}

@Composable
private fun ThemeCard(mode: ShellMode, palette: VizoPalette, selected: Boolean, television: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !television) 0.95f else 1f, tween(120), label = "themeCard")
    Column(
        modifier.width(if (television) 150.dp else 140.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .drawWithContent {
                val radius = 24.dp.toPx()
                val card = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
                // The soft shadow only outside the card: under the see-through glass it would look dirty.
                clipPath(card, ClipOp.Difference) {
                    for (i in 1..4) {
                        val grow = i * 2.dp.toPx()
                        drawRoundRect(Color.Black.copy(alpha = 0.07f), Offset(-grow, -grow + 4.dp.toPx()),
                            Size(size.width + grow * 2, size.height + grow * 2), CornerRadius(radius + grow))
                    }
                }
                drawRoundRect(palette.text.copy(alpha = 0.07f), cornerRadius = CornerRadius(radius))
                if (selected) drawRoundRect(palette.accent.copy(alpha = 0.12f), cornerRadius = CornerRadius(radius))
                drawContent()
                val edge = if (selected) 2.dp.toPx() else 1.dp.toPx()
                drawRoundRect(if (selected) palette.accent else palette.text.copy(alpha = 0.16f), Offset(edge / 2, edge / 2),
                    Size(size.width - edge, size.height - edge), CornerRadius(radius - edge / 2), style = Stroke(edge))
                // The cursor: a bright ring a step away from the card, unlike the theme's own accent frame.
                if (focused && television) {
                    val gap = 5.dp.toPx()
                    drawRoundRect(Color.White, Offset(-gap, -gap), Size(size.width + gap * 2, size.height + gap * 2),
                        CornerRadius(radius + gap), style = Stroke(3.dp.toPx()))
                }
            }
            .selectable(selected, interaction, null, role = Role.RadioButton, onClick = onClick)
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))) { themeSketch(mode, palette) }
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selected) Box(Modifier.size(8.dp).drawBehind { drawCircle(palette.accent) }.clip(CircleShape))
            VizoText(stringResource(mode.shortName), if (selected) palette.accent else palette.text, size = 14,
                strong = selected, font = palette.font, maxLines = 1)
        }
        // Owner 28.12 (п.400): on a phone VIZO is the recommended one.
        if (!television && mode == ShellMode.VIZO) {
            VizoText(stringResource(R.string.theme_recommended), palette.accent, Modifier.padding(start = 4.dp), size = 11, font = palette.font, maxLines = 1)
        }
    }
}

/** A sketch of the theme's home screen out of rectangles, on a 132×74 grid. */
private fun DrawScope.themeSketch(mode: ShellMode, palette: VizoPalette) {
    val unit = size.width / 132f
    fun rect(x: Float, y: Float, w: Float, h: Float, color: Color, corner: Float = 2f) =
        drawRoundRect(color, Offset(x * unit, y * unit), Size(w * unit, h * unit), CornerRadius(corner * unit))
    val strong = Color.White.copy(alpha = 0.75f)
    val soft = Color.White.copy(alpha = 0.3f)
    val tile = Color.White.copy(alpha = 0.13f)
    drawRect(Color(0xFF05090A))
    when (mode) {
        ShellMode.CLASSIC -> {
            rect(4f, 9f, 8f, 56f, palette.surface)
            rect(6f, 22f, 4f, 5f, palette.accent, 1f)
            rect(20f, 9f, 60f, 7f, strong)
            rect(20f, 19f, 42f, 6f, soft)
            rect(20f, 28f, 50f, 3f, soft)
            rect(20f, 35f, 21f, 7f, palette.accent)
            listOf(Color(0xFF3B6FD8), Color(0xFF2BB673), Color(0xFF8A4FE0), Color(0xFF2BB673)).forEachIndexed { i, c ->
                rect(20f + i * 28f, 49f, 25f, 18f, c)
            }
        }
        ShellMode.VIZO -> {
            rect(8f, 8f, 34f, 6f, strong)
            for (row in 0..1) for (column in 0..3) {
                rect(8f + column * 30f, 22f + row * 24f, 26f, 20f, if (row == 0 && column == 0) palette.accent else tile, 4f)
            }
        }
        ShellMode.MATE -> {
            for (i in 0..5) rect(5f, 8f + i * 10f, 34f, 7f, if (i == 1) Color.White else tile)
            rect(44f, 6f, 26f, 4f, soft)
            for (i in 0..3) rect(44f, 13f + i * 13f, 26f, 9f, if (i == 1) palette.accent.copy(alpha = 0.75f) else tile)
            rect(76f, 6f, 51f, 30f, palette.accent.copy(alpha = 0.3f), 4f)
            rect(76f, 41f, 43f, 4f, strong)
            rect(76f, 49f, 48f, 3f, soft)
        }
    }
}
