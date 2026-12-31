/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One line to fill in on [VizoAddSource]. */
class VizoField(
    val label: String,
    val value: String,
    val placeholder: String = "",
    val secret: Boolean = false,
    val address: Boolean = false,
    val onChange: (String) -> Unit,
)

/**
 * Owner 26.12 (п.351–355): adding a playlist or a portal, simply — what is needed to watch and nothing else, in big
 * letters: the address, «Сохранить», «Ввести с телефона», a file, everything else behind one more row.
 */
@Composable
fun VizoAddSource(
    palette: VizoPalette,
    kinds: List<String>,
    kind: Int,
    onKind: (Int) -> Unit,
    fields: List<VizoField>,
    help: String,
    canSave: Boolean,
    onSave: () -> Unit,
    onPhone: (() -> Unit)?,
    onFile: (() -> Unit)?,
    onAll: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** The lines were filled in from the phone. */
    arrived: Boolean = false,
    /** The app watches when the television's keyboard is up. */
    onTyping: (Boolean) -> Unit = {},
    status: (@Composable () -> Unit)? = null,
) {
    val first = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    // What came from the phone needs one more press only: «Сохранить» is then under the cursor.
    LaunchedEffect(arrived) {
        repeat(6) {
            withFrameNanos { }
            if (runCatching { (if (arrived && canSave) save else first).requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    BackHandler(onBack = onBack)
    Row(
        modifier.fillMaxSize().vizoBackdrop(palette).padding(horizontal = 44.dp, vertical = 26.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        Column(
            Modifier.weight(1.25f).fillMaxHeight().verticalScroll(rememberScrollState()).focusGroup().padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VizoText(stringResource(R.string.vizo_add), palette.text, size = 30, strong = true, font = palette.font, maxLines = 1)
            if (kinds.size > 1) Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEachIndexed { i, name -> VizoButton(name, palette, { onKind(i) }, accent = i == kind, textSize = 15) }
            }
            fields.forEachIndexed { i, field ->
                androidx.compose.runtime.key(kind, i) {
                    VizoInput(
                        field, palette, if (i == 0) Modifier.focusRequester(first) else Modifier,
                        // The last line filled in: straight to «Сохранить».
                        onDone = { if (i == fields.lastIndex) runCatching { save.requestFocus() } }, onTyping = onTyping,
                    )
                }
            }
            // Close together: all five are in sight at once, «Назад» included.
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                VizoBigRow(stringResource(R.string.vizo_save), palette, { if (canSave) onSave() else runCatching { first.requestFocus() } },
                    Modifier.focusRequester(save), VizoIcon.DOWNLOAD, accent = canSave)
                if (onPhone != null) VizoBigRow(stringResource(R.string.vizo_from_phone), palette, onPhone, icon = VizoIcon.REMOTE)
                if (onFile != null) VizoBigRow(stringResource(R.string.vizo_from_folder), palette, onFile, icon = VizoIcon.FOLDER)
                VizoBigRow(stringResource(R.string.vizo_all_fields), palette, onAll, icon = VizoIcon.SETTINGS)
                VizoBigRow(stringResource(R.string.vizo_back), palette, onBack, icon = VizoIcon.BACK)
            }
        }
        Column(Modifier.weight(1f).padding(top = 58.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (status != null) status()
            else AnimatedContent(
                help, label = "vizoAddHelp",
                transitionSpec = { (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 8 }) togetherWith fadeOut(tween(120)) },
            ) { text ->
                Column(Modifier.fillMaxWidth().vizoGlass(palette, 24.dp).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    VizoIconChip(VizoIcon.INFO, palette, lit = false, side = 44.dp)
                    VizoText(text, palette.text, size = 17, font = palette.font, maxLines = 14)
                }
            }
        }
    }
}

/** A row of a page with a few choices: big letters, an icon, the neon light under the cursor. */
@Composable
fun VizoBigRow(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: VizoIcon? = null,
    accent: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).vizoLift(lit, 1.02f)
            .then(if (lit || accent) Modifier.vizoGlass(palette, 18.dp, lit = lit, selected = accent) else Modifier)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (icon != null) VizoGlyph(icon, if (lit) palette.text else palette.accent, Modifier.size(26.dp))
        VizoText(label, palette.text, Modifier.weight(1f), size = 20, strong = true, font = palette.font, maxLines = 1)
    }
}

/** A line to type in: OK opens the television's keyboard, ▲ / ▼ or «Готово» leaves it. */
@Composable
private fun VizoInput(field: VizoField, palette: VizoPalette, modifier: Modifier, onDone: () -> Unit, onTyping: (Boolean) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    val row = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction) || typing
    LaunchedEffect(typing) {
        if (typing) {
            typed = true
            finished = false
            onTyping(true)
            withFrameNanos { }
            runCatching { input.requestFocus() }
            keyboard?.show()
        } else if (typed) {
            typed = false
            onTyping(false)
            keyboard?.hide()
            withFrameNanos { }
            runCatching { row.requestFocus() }
            if (finished) onDone()
        }
    }
    BackHandler(typing) { typing = false }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        VizoText(field.label, palette.muted, Modifier.padding(start = 4.dp), size = 15, strong = true, font = palette.font, maxLines = 1)
        Box(
            modifier.focusRequester(row).fillMaxWidth().heightIn(min = 62.dp).vizoGlass(palette, 18.dp, lit = lit)
                .clickable(enabled = !typing, interactionSource = interaction, indication = null, role = Role.Button) { typing = true }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (!typing) {
                val shown = if (field.secret) "•".repeat(field.value.length.coerceAtMost(16)) else field.value
                VizoText(shown.ifEmpty { field.placeholder }, if (field.value.isEmpty()) palette.muted else palette.text,
                    size = 22, strong = field.value.isNotEmpty(), font = palette.font, maxLines = 2)
            } else {
                var text by remember { mutableStateOf(TextFieldValue(field.value, TextRange(field.value.length))) }
                BasicTextField(
                    text, { text = it; field.onChange(it.text) },
                    Modifier.fillMaxWidth().focusRequester(input).onPreviewKeyEvent {
                        val leave = it.key == Key.DirectionDown || it.key == Key.DirectionUp
                        if (leave && it.type == KeyEventType.KeyDown) typing = false
                        leave
                    },
                    textStyle = TextStyle(color = palette.text, fontSize = 22.sp, fontFamily = palette.font, fontWeight = FontWeight.Bold),
                    singleLine = true, cursorBrush = SolidColor(palette.focus),
                    visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = if (field.secret) KeyboardType.Password else if (field.address) KeyboardType.Uri else KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { finished = field.value.isNotBlank(); typing = false }),
                )
            }
        }
    }
}

/**
 * «Ввести с телефона»: one big code to point the camera at, the address and the number for those without a camera.
 * [problem]: the page could not be opened; what to do is in [state].
 */
@Composable
fun VizoPhoneEntry(
    palette: VizoPalette,
    qr: ImageBitmap?,
    urls: List<String>,
    pin: String?,
    text: String,
    state: String,
    problem: Boolean,
    onNewCode: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { repeat(6) { withFrameNanos { }; if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect } }
    BackHandler(onBack = onBack)
    Box(modifier.fillMaxSize().vizoBackdrop(palette).padding(horizontal = 48.dp, vertical = 28.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.vizoGlass(palette, 32.dp).padding(28.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(300.dp).clip(RoundedCornerShape(22.dp)).background(Color.White).padding(16.dp), contentAlignment = Alignment.Center) {
                // Squares, not a photo: scaled without smoothing, so the camera reads them at once.
                if (qr != null) Image(qr, stringResource(R.string.vizo_from_phone), Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            }
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VizoText(stringResource(R.string.vizo_from_phone), palette.text, size = 28, strong = true, font = palette.font)
                VizoText(text, palette.text, size = 18, font = palette.font, maxLines = 6)
                urls.forEach { VizoText(it, palette.accent, size = 18, strong = true, font = palette.font, maxLines = 1) }
                if (pin != null) VizoText(stringResource(R.string.vizo_phone_code, pin), palette.text, size = 20, strong = true, font = palette.font, maxLines = 1)
                VizoText(state, if (problem) palette.focus else palette.muted, size = 15, font = palette.font, maxLines = 4)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VizoButton(stringResource(R.string.vizo_back), palette, onBack, Modifier.focusRequester(first), accent = true, icon = VizoIcon.BACK, textSize = 17)
                    VizoButton(stringResource(R.string.vizo_new_code), palette, onNewCode, icon = VizoIcon.SYNC, textSize = 17)
                }
            }
        }
    }
}
