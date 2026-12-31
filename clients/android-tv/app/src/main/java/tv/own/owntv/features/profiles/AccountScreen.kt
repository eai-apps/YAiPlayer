// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.profiles

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.R
import tv.own.owntv.core.account.AccountConfig
import tv.own.owntv.core.account.AccountErrors
import tv.own.owntv.core.account.AccountService
import tv.own.owntv.core.companion.CompanionLink
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.stageText

/**
 * The main account on the TV box (owner 13.11): sign in by a code/QR confirmed on the phone or site (default — no
 * typing with the remote), or by login and password, or sign up right here. Signed in: the account's profiles,
 * «New profile», sync, unlocking the source passwords, sign out. Text is typed in the box's own keyboard dialog, which
 * works with any remote.
 */
@Composable
fun AccountScreen(profiles: List<ProfileEntity>, onEnter: (ProfileEntity) -> Unit, onBack: () -> Unit, onRadio: (() -> Unit)? = null) {
    BackHandler(onBack = onBack)
    val account: AccountService = koinInject()
    val session by account.session.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(tv.own.owntv.ui.theme.LocalStagePalette.current.page)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 96.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.account_title), style = stageText(44, 800), color = StageColors.Text)
            if (session == null) SignedOutTv(account) else SignedInTv(account, session!!.login, profiles, onEnter, onBack, onRadio)
        }
    }
}

/** Somebody is signed in on this device; true as well in a build without accounts. */
@Composable
internal fun accountSignedIn(): Boolean {
    if (!AccountConfig.ENABLED) return true
    val account: AccountService = koinInject()
    return account.session.collectAsStateWithLifecycle().value != null
}

/** The box's own text dialog: D-pad and IME friendly on every Android TV. */
private fun askText(ctx: Context, title: String, password: Boolean, initial: String = "", onResult: (String) -> Unit) {
    val input = EditText(ctx).apply {
        setText(initial)
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine()
    }
    AlertDialog.Builder(ctx).setTitle(title).setView(input)
        .setPositiveButton(android.R.string.ok) { _, _ -> onResult(input.text.toString()) }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
    input.requestFocus()
}

private enum class TvMode { CODE, SIGN_IN, REGISTER, TELEGRAM, FORGOT }

/** The bot's address as a QR while its answer is awaited (owner 24.12, п.260). */
@Composable
private fun TelegramQr(url: String, purpose: AccountService.TelegramPurpose) {
    val qr = remember(url) { CompanionLink.renderQr(url, 360)?.asImageBitmap() }
    Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
        qr?.let { Image(it, contentDescription = null, modifier = Modifier.size(240.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp)) }
        Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.account_tg_scan), style = stageText(24, 600), color = StageColors.Text)
            if (purpose != AccountService.TelegramPurpose.LINK) {
                Text(stringResource(R.string.account_tg_must_be_linked), style = stageText(20, 500), color = StageColors.Body)
            }
            Text(stringResource(R.string.account_tg_wait), style = stageText(20, 500), color = StageColors.Muted)
        }
    }
}

/** What a finished question means on screen; null when it was a yes. */
private fun telegramRefusal(status: String): Int? = when (status) {
    "ok" -> null
    "denied" -> R.string.account_tg_denied
    else -> R.string.account_tg_expired
}

@Composable
private fun SignedOutTv(account: AccountService) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(TvMode.CODE) }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf<AccountService.Pairing?>(null) }
    val first = remember { FocusRequester() }
    var telegramReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { telegramReady = account.serverKnowsTelegram() } }
    val deviceName = (android.os.Build.MODEL ?: "TV").take(60)

    recovery?.let { rc ->
        Text(stringResource(R.string.account_code_title), style = stageText(30, 700), color = StageColors.Text)
        Text(stringResource(R.string.account_code_text), style = stageText(22, 500), color = StageColors.Body)
        Text(rc, style = stageText(36, 700).copy(fontFamily = FontFamily.Monospace), color = StageColors.Text,
            modifier = Modifier.background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).padding(24.dp))
        StageButton(stringResource(R.string.account_code_saved), onClick = { recovery = null }, modifier = Modifier.focusRequester(first))
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        return
    }

    Text(stringResource(R.string.account_intro), style = stageText(22, 500), color = StageColors.Body)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StageButton(stringResource(R.string.account_by_code), onClick = { mode = TvMode.CODE; error = null }, tinted = mode == TvMode.CODE,
            modifier = Modifier.focusRequester(first))
        StageButton(stringResource(R.string.account_sign_in), onClick = { mode = TvMode.SIGN_IN; error = null }, tinted = mode == TvMode.SIGN_IN)
        StageButton(stringResource(R.string.account_register), onClick = { mode = TvMode.REGISTER; error = null }, tinted = mode == TvMode.REGISTER)
        if (telegramReady) {
            StageButton(stringResource(R.string.account_tg_sign_in), onClick = { mode = TvMode.TELEGRAM; error = null }, tinted = mode == TvMode.TELEGRAM)
            StageButton(stringResource(R.string.account_recover), onClick = { mode = TvMode.FORGOT; error = null }, tinted = mode == TvMode.FORGOT)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    when (mode) {
        TvMode.TELEGRAM, TvMode.FORGOT -> {
            val purpose = if (mode == TvMode.FORGOT) AccountService.TelegramPurpose.RECOVER else AccountService.TelegramPurpose.LOGIN
            var link by remember(mode) { mutableStateOf<String?>(null) }
            var answer by remember(mode) { mutableStateOf<AccountService.TelegramAnswer?>(null) }
            LaunchedEffect(mode) {
                runCatching { account.askTelegram(purpose, deviceName, "tv") { link = it } }
                    .onSuccess { a -> link = null; telegramRefusal(a.status)?.let { error = ctx.getString(it) } ?: run { answer = a } }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; link = null; error = ctx.getString(AccountErrors.messageRes(it)) }
            }
            link?.let { TelegramQr(it, purpose) }
            answer?.takeIf { it.resetToken != null }?.let { a ->
                val newLabel = stringResource(R.string.account_new_password)
                val codeLabel = stringResource(R.string.account_tg_code_optional)
                var code by remember { mutableStateOf("") }
                Text(a.login.orEmpty(), style = stageText(28, 700), color = tv.own.owntv.ui.theme.stageAccent.accent)
                StageButton("$newLabel: ${if (password.isEmpty()) "—" else "•".repeat(password.length)}", onClick = { askText(ctx, newLabel, true) { password = it } })
                StageButton("$codeLabel: ${code.ifBlank { "—" }}", onClick = { askText(ctx, codeLabel, false, code) { code = it } })
                Text(stringResource(R.string.account_password_hint), style = stageText(18, 500), color = StageColors.Muted)
                StageButton(stringResource(R.string.account_continue), tinted = true, onClick = {
                    if (busy || password.length < 8) { error = ctx.getString(R.string.account_err_weak_password); return@StageButton }
                    busy = true; error = null
                    scope.launch {
                        runCatching { account.resetByTelegram(a, password, code, deviceName, "tv") }
                            .onFailure { error = ctx.getString(AccountErrors.messageRes(it)) }
                        busy = false
                    }
                })
            }
        }
        TvMode.CODE -> {
            // A fresh code on entry and whenever one expires; poll every 3 s (docs/SYNC_API.md §6).
            LaunchedEffect(mode) {
                while (true) {
                    val p = runCatching { account.startPairing(deviceName) }.onFailure { error = ctx.getString(AccountErrors.messageRes(it)) }.getOrNull()
                    if (p == null) { delay(10_000); continue }
                    pairing = p; error = null
                    val until = System.currentTimeMillis() + p.expiresInSec * 1000L
                    var status = "waiting"
                    while (status == "waiting" && System.currentTimeMillis() < until) {
                        delay(3_000)
                        status = runCatching { account.pollPairing(p) }.getOrDefault("waiting")
                    }
                    if (status == "ok") return@LaunchedEffect
                }
            }
            pairing?.let { p ->
                val qr = remember(p.url) { CompanionLink.renderQr(p.url, 360)?.asImageBitmap() }
                Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    qr?.let { Image(it, contentDescription = null, modifier = Modifier.size(240.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp)) }
                    Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(p.code, style = stageText(72, 800).copy(fontFamily = FontFamily.Monospace), color = StageColors.Text)
                        Text(stringResource(R.string.account_code_screen_text, AccountConfig.SITE_URL.removePrefix("https://")),
                            style = stageText(22, 500), color = StageColors.Body)
                        Text(stringResource(R.string.account_code_waiting), style = stageText(20, 500), color = StageColors.Muted)
                    }
                }
            }
        }
        TvMode.SIGN_IN, TvMode.REGISTER -> {
            val loginLabel = stringResource(R.string.account_login)
            val passLabel = stringResource(R.string.account_password)
            val pass2Label = stringResource(R.string.account_password2)
            StageButton("$loginLabel: ${login.ifBlank { "—" }}", onClick = { askText(ctx, loginLabel, false, login) { login = it.trim().lowercase() } })
            StageButton("$passLabel: ${if (password.isEmpty()) "—" else "•".repeat(password.length)}", onClick = { askText(ctx, passLabel, true) { password = it } })
            if (mode == TvMode.REGISTER) {
                StageButton("$pass2Label: ${if (password2.isEmpty()) "—" else "•".repeat(password2.length)}", onClick = { askText(ctx, pass2Label, true) { password2 = it } })
                Text(stringResource(R.string.account_login_hint) + " · " + stringResource(R.string.account_password_hint), style = stageText(18, 500), color = StageColors.Muted)
            }
            StageButton(
                stringResource(if (mode == TvMode.REGISTER) R.string.account_register else R.string.account_sign_in),
                tinted = true,
                onClick = {
                    if (busy || login.isBlank() || password.isBlank()) return@StageButton
                    if (mode == TvMode.REGISTER && password != password2) { error = ctx.getString(R.string.account_err_mismatch); return@StageButton }
                    busy = true; error = null
                    scope.launch {
                        runCatching {
                            if (mode == TvMode.REGISTER) recovery = account.register(login, password, deviceName, "tv")
                            else account.login(login, password, deviceName, "tv")
                        }.onFailure { error = ctx.getString(AccountErrors.messageRes(it)) }
                        busy = false
                    }
                },
            )
        }
    }
    error?.let { Text(it, style = stageText(22, 600), color = Color(0xFFEF4444)) }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun SignedInTv(
    account: AccountService, login: String, profiles: List<ProfileEntity>, onEnter: (ProfileEntity) -> Unit, onBack: () -> Unit, onRadio: (() -> Unit)?,
) {
    val modes = app.yai.shells.vizo.LocalShellModes.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(account.unlocked) }
    var linked by remember { mutableStateOf(account.accountProfileIds()) }
    val first = remember { FocusRequester() }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true; status = null
        scope.launch {
            runCatching { block() }.onFailure { status = ctx.getString(AccountErrors.messageRes(it)) }
            linked = account.accountProfileIds(); unlocked = account.unlocked; busy = false
        }
    }
    LaunchedEffect(Unit) { run { account.sync() } }
    // Owner 24.12: Telegram, other devices asking to open the playlists, settings sync (п.256–261).
    var telegram by remember { mutableStateOf<String?>(null) }
    var telegramKnown by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<AccountService.TelegramPurpose?>(null) }
    var questionLink by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<List<AccountService.KeyRequest>>(emptyList()) }
    val deviceName = (android.os.Build.MODEL ?: "TV").take(60)
    LaunchedEffect(Unit) {
        runCatching { if (account.serverKnowsTelegram()) { telegram = account.telegramLabel(); telegramKnown = true } }
        while (true) { runCatching { asking = account.keyRequests() }; delay(5_000) }
    }
    val newPasswordLabel = stringResource(R.string.account_new_password)
    LaunchedEffect(question) {
        val purpose = question ?: return@LaunchedEffect
        runCatching { account.askTelegram(purpose, deviceName, "tv") { questionLink = it } }
            .onSuccess { a ->
                val no = telegramRefusal(a.status)
                when {
                    no != null -> status = ctx.getString(no)
                    a.resetToken != null -> askText(ctx, newPasswordLabel, true) { p ->
                        if (p.length < 8) status = ctx.getString(R.string.account_err_weak_password)
                        else run { account.resetByTelegram(a, p, null, deviceName, "tv"); status = ctx.getString(R.string.account_tg_password_set) }
                    }
                    else -> { telegram = account.telegramLabel(); status = ctx.getString(R.string.account_tg_linked) }
                }
            }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; status = ctx.getString(AccountErrors.messageRes(it)) }
        questionLink = null; question = null
    }

    Text(login, style = stageText(28, 700), color = tv.own.owntv.ui.theme.stageAccent.accent)
    if (!unlocked) {
        Text(stringResource(R.string.account_locked_title), style = stageText(24, 700), color = Color(0xFFF59E0B))
        Text(stringResource(R.string.account_locked_text), style = stageText(20, 500), color = StageColors.Body)
        val passLabel = stringResource(R.string.account_password)
        val codeLabel = stringResource(R.string.account_recovery_code)
        val wrong = stringResource(R.string.account_err_wrong_unlock)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StageButton(stringResource(R.string.account_unlock), tinted = true, onClick = {
                askText(ctx, passLabel, true) { v -> run { if (!account.unlock(v, false)) status = wrong } }
            })
            StageButton(stringResource(R.string.account_use_code), onClick = {
                askText(ctx, codeLabel, false) { v -> run { if (!account.unlock(v, true)) status = wrong } }
            })
            val askWait = stringResource(R.string.account_ask_device_wait)
            val askLate = stringResource(R.string.account_tg_expired)
            StageButton(stringResource(R.string.account_ask_device), onClick = {
                // Apart from [run]: the wait lasts minutes and must not block the other buttons.
                status = askWait
                scope.launch {
                    runCatching { account.requestDataKey() }.onSuccess { ok -> status = if (ok) null else askLate }
                        .onFailure { status = ctx.getString(AccountErrors.messageRes(it)) }
                    unlocked = account.unlocked
                }
            })
        }
    }
    Text(stringResource(R.string.account_profiles), style = stageText(30, 700), color = StageColors.Text, modifier = Modifier.padding(top = 8.dp))
    val mine = profiles.filter { it.id in linked }
    // Owner 13.12 (п.192): «Удалить профили» → галочки → удалить выбранные (и на других устройствах).
    var deleteMode by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<Long>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Many profiles go on to the next line instead of off the screen.
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        mine.forEachIndexed { i, p ->
            val mark = if (p.id in picked) "☑ " else "☐ "
            StageButton(
                if (deleteMode) mark + p.name else p.name,
                onClick = { if (deleteMode) picked = if (p.id in picked) picked - p.id else picked + p.id else onEnter(p) },
                tinted = deleteMode && p.id in picked,
                modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
            )
        }
        val nameLabel = stringResource(R.string.account_profile_name)
        if (!deleteMode) {
            StageButton("＋ " + stringResource(R.string.account_new_profile), onClick = {
                askText(ctx, nameLabel, false) { name -> if (name.isNotBlank()) run { account.createProfile(name) } }
            })
            // Owner 25.12 (п.316): the radio beside the profiles, lit in a colour of its own.
            if (onRadio != null) app.yai.shells.vizo.VizoRadioTile(
                stringResource(app.yai.shells.vizo.R.string.vizo_radio_brand), tv.own.owntv.features.shell.tvVizoPalette(), onRadio,
                Modifier.width(210.dp).height(62.dp), textSize = 16, animate = true, radius = 18.dp,
            )
        }
    }
    if (onRadio != null && !deleteMode) StageButton(
        stringResource(if (modes.radioInThemes) app.yai.shells.vizo.R.string.vizo_radio_in_themes_on else app.yai.shells.vizo.R.string.vizo_radio_in_themes_off),
        onClick = modes::toggleRadio, tinted = modes.radioInThemes,
    )
    if (mine.size > 1 || deleteMode) {
        if (deleteMode) Text(stringResource(R.string.account_delete_pick_hint), style = stageText(18, 500), color = StageColors.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!deleteMode) {
                StageButton(stringResource(R.string.account_delete_profiles), onClick = { deleteMode = true; picked = emptySet() })
            } else {
                StageButton(stringResource(R.string.account_delete_selected, picked.size), tinted = picked.isNotEmpty(),
                    onClick = { if (picked.isNotEmpty()) confirmDelete = true })
                StageButton(stringResource(R.string.account_delete_cancel), onClick = { deleteMode = false; picked = emptySet() })
            }
        }
    }
    if (confirmDelete) {
        tv.own.owntv.features.settings.ConfirmDialog(
            title = stringResource(R.string.account_delete_confirm_title, picked.size),
            message = stringResource(R.string.account_delete_confirm_text),
            onConfirm = {
                confirmDelete = false
                val ids = picked
                deleteMode = false; picked = emptySet()
                run {
                    val r = account.deleteProfiles(ids)
                    status = if (r.main > 0) ctx.getString(R.string.account_delete_main_kept)
                    else ctx.getString(R.string.account_deleted_done, r.deleted)
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
    LaunchedEffect(mine.isNotEmpty()) { if (mine.isNotEmpty()) runCatching { first.requestFocus() } }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StageButton(stringResource(R.string.account_sync), onClick = {
            run { val r = account.sync(); status = ctx.getString(R.string.account_synced, r.added, r.updated, r.removed, r.pushed) }
        })
        account.settingsSync?.let { s ->
            var on by remember { mutableStateOf(s.enabled) }
            StageButton(stringResource(if (on) R.string.account_sync_settings_on else R.string.account_sync_settings_off), tinted = on, onClick = {
                s.enabled = !on; on = s.enabled
                if (on) run { account.sync() }
            })
        }
        StageButton(stringResource(R.string.account_sign_out), onClick = { run { account.signOut(); onBack() } })
    }
    Text(stringResource(R.string.account_sync_settings_hint), style = stageText(18, 500), color = StageColors.Muted, modifier = Modifier.width(1100.dp))
    asking.forEach { r ->
        val allowed = stringResource(R.string.account_allowed)
        StageButton(stringResource(R.string.account_allow_device, r.deviceName), tinted = true, onClick = {
            run { account.grantKey(r); asking = asking - r; status = allowed }
        })
    }
    if (telegramKnown) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val label = telegram
        if (label == null) StageButton(stringResource(R.string.account_tg_link), tinted = true, onClick = { question = AccountService.TelegramPurpose.LINK })
        else {
            StageButton(stringResource(R.string.account_tg_unlink, label), onClick = { run { account.unlinkTelegram(); telegram = null } })
            StageButton(stringResource(R.string.account_tg_new_password), onClick = { question = AccountService.TelegramPurpose.RECOVER })
        }
    }
    questionLink?.let { TelegramQr(it, question ?: AccountService.TelegramPurpose.LINK) }
    Text(stringResource(R.string.account_sign_out_text), style = stageText(18, 500), color = StageColors.Muted)
    status?.let { Text(it, style = stageText(22, 600), color = StageColors.Body) }
    // Owner 16.11: show when the server is reached through a relay (Cloudflare blocked).
    val route by tv.own.owntv.core.account.ApiRoutes.apiRoute.collectAsState()
    route?.let { n ->
        Text(
            if (n == 0) stringResource(R.string.account_route_direct) else stringResource(R.string.account_route_relay, n),
            style = stageText(18, 500), color = StageColors.Muted,
        )
    }
}
