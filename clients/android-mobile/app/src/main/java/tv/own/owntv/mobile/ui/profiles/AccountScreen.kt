// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.R
import tv.own.owntv.core.account.AccountConfig
import tv.own.owntv.core.account.AccountErrors
import tv.own.owntv.core.account.AccountService
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.stageBackground
import tv.own.owntv.mobile.ui.stage.stageText

private enum class Mode { SIGN_IN, REGISTER, RECOVER }

/** Owner 24.12 (п.260): opens the bot and waits for its answer; [onAnswer] gets a yes, [onRefused] the reason otherwise. */
@Composable
private fun TelegramQuestion(
    account: AccountService,
    purpose: AccountService.TelegramPurpose,
    onRefused: (String) -> Unit,
    onAnswer: (AccountService.TelegramAnswer) -> Unit,
) {
    val ctx = LocalContext.current
    val palette = LocalStagePalette.current
    var link by remember { mutableStateOf<String?>(null) }
    fun open(url: String) = runCatching {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    LaunchedEffect(purpose) {
        runCatching { account.askTelegram(purpose, android.os.Build.MODEL ?: "Phone", "phone") { link = it; open(it) } }
            .onSuccess { a ->
                when (a.status) {
                    "ok" -> onAnswer(a)
                    "denied" -> onRefused(ctx.getString(R.string.account_tg_denied))
                    else -> onRefused(ctx.getString(R.string.account_tg_expired))
                }
            }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; onRefused(ctx.getString(AccountErrors.messageRes(it))) }
    }
    Text(stringResource(R.string.account_tg_go), style = stageText(14f, 600), color = palette.text)
    if (purpose != AccountService.TelegramPurpose.LINK) Text(stringResource(R.string.account_tg_must_be_linked), style = stageText(13f, 500), color = palette.muted)
    link?.let { url -> OutlinedButton(onClick = { open(url) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_tg_open), color = palette.text) } }
    Text(stringResource(R.string.account_tg_wait), style = stageText(13f, 500), color = palette.muted)
}

/**
 * The main account on the phone (owner 13.11): sign in / sign up / recover; when signed in — the account's profiles
 * (entering one opens the app in it), «New profile», sync, unlocking the source passwords, confirming a TV by its code,
 * and signing out. Next to it on the chooser stay Guest (no server), Radio and Remote.
 */
@Composable
fun AccountScreen(
    profiles: List<ProfileEntity>,
    onEnter: (ProfileEntity) -> Unit,
    onBack: () -> Unit,
    onRadio: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val account: AccountService = koinInject()
    val session by account.session.collectAsStateWithLifecycle()
    val palette = LocalStagePalette.current
    Column(
        Modifier.fillMaxSize().stageBackground().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.account_back), color = palette.muted) }
        Text(stringResource(R.string.account_title), style = stageText(26f, 800), color = palette.text)
        if (session == null) SignedOut(account) else SignedIn(account, session!!.login, profiles, onEnter, onRadio)
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, password: Boolean = false, hint: String? = null) {
    val palette = LocalStagePalette.current
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Ascii, autoCorrectEnabled = false),
        supportingText = hint?.let { { Text(it, color = palette.muted) } },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SignedOut(account: AccountService) {
    val palette = LocalStagePalette.current
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(Mode.SIGN_IN) }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var telegramReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { telegramReady = account.serverKnowsTelegram() } }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var recovery by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    val deviceName = android.os.Build.MODEL ?: "Phone"

    recovery?.let { rc ->
        Text(stringResource(R.string.account_code_title), style = stageText(18f, 700), color = palette.text)
        Text(stringResource(R.string.account_code_text), style = stageText(14f, 500), color = palette.body)
        Text(rc, fontFamily = FontFamily.Monospace, fontSize = 20.sp, color = palette.text,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.ink.copy(alpha = 0.08f)).padding(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = saved, onCheckedChange = { saved = it })
            Text(stringResource(R.string.account_code_saved), color = palette.text)
        }
        Button(onClick = { recovery = null }, enabled = saved, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_continue)) }
        return
    }

    Text(stringResource(R.string.account_intro), style = stageText(14f, 500), color = palette.body)
    var question by remember { mutableStateOf<AccountService.TelegramPurpose?>(null) }
    var reset by remember { mutableStateOf<AccountService.TelegramAnswer?>(null) }
    reset?.let { a ->
        Text(a.login.orEmpty(), style = stageText(16f, 700), color = palette.text)
        Field(password, { password = it }, stringResource(R.string.account_new_password), password = true, hint = stringResource(R.string.account_password_hint))
        Field(code, { code = it }, stringResource(R.string.account_tg_code_optional))
        error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFEF4444)) }
        Button(enabled = !busy && password.length >= 8, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; error = null
            scope.launch {
                runCatching { account.resetByTelegram(a, password, code, deviceName, "phone") }.onFailure { error = ctx.getString(AccountErrors.messageRes(it)) }
                busy = false
            }
        }) { Text(stringResource(R.string.account_continue)) }
        return
    }
    question?.let { q ->
        TelegramQuestion(account, q, onRefused = { error = it; question = null }) { a -> question = null; if (a.resetToken != null) { password = ""; code = ""; reset = a } }
        TextButton(onClick = { question = null }) { Text(stringResource(R.string.account_back)) }
        return
    }
    Field(login, { login = it.trim() }, stringResource(R.string.account_login), hint = if (mode == Mode.REGISTER) stringResource(R.string.account_login_hint) else null)
    if (mode == Mode.RECOVER) Field(code, { code = it }, stringResource(R.string.account_recovery_code))
    Field(password, { password = it }, stringResource(if (mode == Mode.RECOVER) R.string.account_new_password else R.string.account_password), password = true,
        hint = if (mode != Mode.SIGN_IN) stringResource(R.string.account_password_hint) else null)
    if (mode == Mode.REGISTER) Field(password2, { password2 = it }, stringResource(R.string.account_password2), password = true)
    error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFEF4444)) }
    Button(
        enabled = !busy && login.isNotBlank() && password.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            if (mode == Mode.REGISTER && password != password2) { error = ctx.getString(R.string.account_err_mismatch); return@Button }
            busy = true; error = null
            scope.launch {
                runCatching {
                    when (mode) {
                        Mode.SIGN_IN -> account.login(login, password, deviceName, "phone")
                        Mode.REGISTER -> recovery = account.register(login, password, deviceName, "phone")
                        Mode.RECOVER -> account.recover(login, code, password, deviceName, "phone")
                    }
                }.onFailure { error = ctx.getString(AccountErrors.messageRes(it)) }
                busy = false
            }
        },
    ) { Text(stringResource(when (mode) { Mode.SIGN_IN -> R.string.account_sign_in; Mode.REGISTER -> R.string.account_register; Mode.RECOVER -> R.string.account_continue })) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mode != Mode.SIGN_IN) TextButton(onClick = { mode = Mode.SIGN_IN; error = null }) { Text(stringResource(R.string.account_sign_in)) }
        if (mode != Mode.REGISTER) TextButton(onClick = { mode = Mode.REGISTER; error = null }) { Text(stringResource(R.string.account_register)) }
        if (mode != Mode.RECOVER) TextButton(onClick = { mode = Mode.RECOVER; error = null }) { Text(stringResource(R.string.account_recover)) }
    }
    if (telegramReady && mode != Mode.REGISTER) OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
        error = null
        question = if (mode == Mode.RECOVER) AccountService.TelegramPurpose.RECOVER else AccountService.TelegramPurpose.LOGIN
    }) { Text(stringResource(if (mode == Mode.RECOVER) R.string.account_tg_new_password else R.string.account_tg_sign_in), color = palette.text) }
}

@Composable
private fun SignedIn(account: AccountService, login: String, profiles: List<ProfileEntity>, onEnter: (ProfileEntity) -> Unit, onRadio: (() -> Unit)?) {
    val modes = app.yai.shells.vizo.LocalShellModes.current
    val palette = LocalStagePalette.current
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(account.unlocked) }
    var unlockText by remember { mutableStateOf("") }
    var unlockByCode by remember { mutableStateOf(false) }
    var newProfile by remember { mutableStateOf("") }
    var tvCode by remember { mutableStateOf("") }
    var linkedIds by remember { mutableStateOf(account.accountProfileIds()) }
    val mine = profiles.filter { it.id in linkedIds }

    fun run(block: suspend () -> Unit) {
        busy = true; status = null
        scope.launch {
            runCatching { block() }.onFailure { status = ctx.getString(AccountErrors.messageRes(it)) }
            linkedIds = account.accountProfileIds(); unlocked = account.unlocked
            busy = false
        }
    }

    Text(login, style = stageText(16f, 700), color = tv.own.owntv.mobile.ui.stage.stageAccent.accent)
    // Owner 24.12: other devices asking to open the playlists (п.260).
    var asking by remember { mutableStateOf<List<AccountService.KeyRequest>>(emptyList()) }
    LaunchedEffect(Unit) { while (true) { runCatching { asking = account.keyRequests() }; kotlinx.coroutines.delay(5_000) } }
    asking.forEach { r ->
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            run { account.grantKey(r); asking = asking - r; status = ctx.getString(R.string.account_allowed) }
        }) { Text(stringResource(R.string.account_allow_device, r.deviceName)) }
    }

    if (!unlocked) {
        Text(stringResource(R.string.account_locked_title), style = stageText(16f, 700), color = androidx.compose.ui.graphics.Color(0xFFF59E0B))
        Text(stringResource(R.string.account_locked_text), style = stageText(13f, 500), color = palette.body)
        Field(unlockText, { unlockText = it }, stringResource(if (unlockByCode) R.string.account_recovery_code else R.string.account_password), password = !unlockByCode)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = unlockByCode, onCheckedChange = { unlockByCode = it })
            Text(stringResource(R.string.account_use_code), color = palette.text)
        }
        Button(enabled = !busy && unlockText.isNotBlank(), onClick = {
            run { if (!account.unlock(unlockText, unlockByCode)) status = ctx.getString(R.string.account_err_wrong_unlock) else unlockText = "" }
        }) { Text(stringResource(R.string.account_unlock)) }
        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            // Apart from [run]: the wait lasts minutes and must not block the other buttons.
            status = ctx.getString(R.string.account_ask_device_wait)
            scope.launch {
                runCatching { account.requestDataKey() }.onSuccess { ok -> status = if (ok) null else ctx.getString(R.string.account_tg_expired) }
                    .onFailure { status = ctx.getString(AccountErrors.messageRes(it)) }
                unlocked = account.unlocked
            }
        }) { Text(stringResource(R.string.account_ask_device), color = palette.text) }
    }

    Text(stringResource(R.string.account_profiles), style = stageText(18f, 700), color = palette.text, modifier = Modifier.padding(top = 8.dp))
    // Owner 13.12 (п.192): «Удалить профили» → галочки → удалить выбранные (и на других устройствах).
    var deleteMode by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<Long>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    mine.forEach { p ->
        if (deleteMode) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = p.id in picked, onCheckedChange = { picked = if (it) picked + p.id else picked - p.id })
                Text(p.name, color = palette.text)
            }
        } else {
            OutlinedButton(onClick = { onEnter(p) }, modifier = Modifier.fillMaxWidth()) { Text(p.name, color = palette.text) }
        }
    }
    // Owner 25.12 (п.316–317): the radio beside the profiles, and whether the themes show it.
    if (onRadio != null && !deleteMode) {
        app.yai.shells.vizo.VizoRadioTile(
            stringResource(app.yai.shells.vizo.R.string.vizo_radio_brand), tv.own.owntv.mobile.ui.nav.mobileVizoPalette(), onRadio,
            Modifier.fillMaxWidth().height(76.dp), textSize = 17, animate = true,
        )
        OutlinedButton(onClick = modes::toggleRadio, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (modes.radioInThemes) app.yai.shells.vizo.R.string.vizo_radio_in_themes_on else app.yai.shells.vizo.R.string.vizo_radio_in_themes_off), color = palette.text)
        }
    }
    if (mine.size > 1 || deleteMode) {
        if (deleteMode) {
            Text(stringResource(R.string.account_delete_pick_hint), style = stageText(13f, 500), color = palette.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && picked.isNotEmpty(), onClick = { confirmDelete = true }) {
                    Text(stringResource(R.string.account_delete_selected, picked.size))
                }
                OutlinedButton(onClick = { deleteMode = false; picked = emptySet() }) { Text(stringResource(R.string.account_delete_cancel)) }
            }
        } else {
            OutlinedButton(enabled = !busy, onClick = { deleteMode = true; picked = emptySet() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.account_delete_profiles), color = androidx.compose.ui.graphics.Color(0xFFEF4444))
            }
        }
    }
    if (confirmDelete) {
        tv.own.owntv.mobile.ui.screens.settings.StageConfirmSheet(
            title = stringResource(R.string.account_delete_confirm_title, picked.size),
            text = stringResource(R.string.account_delete_confirm_text),
            confirm = stringResource(R.string.common_delete),
            danger = true,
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) { Field(newProfile, { newProfile = it }, stringResource(R.string.account_profile_name)) }
        Button(enabled = !busy && newProfile.isNotBlank(), onClick = { run { account.createProfile(newProfile); newProfile = "" } }) {
            Text(stringResource(R.string.account_new_profile))
        }
    }
    OutlinedButton(enabled = !busy, onClick = {
        run { val r = account.sync(); status = ctx.getString(R.string.account_synced, r.added, r.updated, r.removed, r.pushed) }
    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_sync)) }
    // Owner 24.12 (п.256): settings travel only when asked to; history and positions always do.
    account.settingsSync?.let { s ->
        var on by remember { mutableStateOf(s.enabled) }
        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { s.enabled = !on; on = s.enabled; if (on) run { account.sync() } }) {
            Text(stringResource(if (on) R.string.account_sync_settings_on else R.string.account_sync_settings_off), color = palette.text)
        }
        Text(stringResource(R.string.account_sync_settings_hint), style = stageText(13f, 500), color = palette.muted)
    }
    // Owner 24.12 (п.259–261): Telegram — the bot as a second cabinet, sign-in and a new password.
    var telegram by remember { mutableStateOf<String?>(null) }
    var telegramKnown by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<AccountService.TelegramPurpose?>(null) }
    var reset by remember { mutableStateOf<AccountService.TelegramAnswer?>(null) }
    var newPassword by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { runCatching { if (account.serverKnowsTelegram()) { telegram = account.telegramLabel(); telegramKnown = true } } }
    val asked = question
    val toReset = reset
    if (toReset != null) {
        Field(newPassword, { newPassword = it }, stringResource(R.string.account_new_password), password = true, hint = stringResource(R.string.account_password_hint))
        Button(enabled = !busy && newPassword.length >= 8, modifier = Modifier.fillMaxWidth(), onClick = {
            run {
                account.resetByTelegram(toReset, newPassword, null, android.os.Build.MODEL ?: "Phone", "phone")
                reset = null; newPassword = ""; status = ctx.getString(R.string.account_tg_password_set)
            }
        }) { Text(stringResource(R.string.account_continue)) }
    } else if (asked != null) {
        TelegramQuestion(account, asked, onRefused = { status = it; question = null }) { a ->
            question = null
            if (a.resetToken != null) reset = a else run { telegram = account.telegramLabel(); status = ctx.getString(R.string.account_tg_linked) }
        }
        TextButton(onClick = { question = null }) { Text(stringResource(R.string.account_back)) }
    } else if (telegramKnown) {
        val label = telegram
        if (label == null) Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { question = AccountService.TelegramPurpose.LINK }) { Text(stringResource(R.string.account_tg_link)) }
        else {
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { question = AccountService.TelegramPurpose.RECOVER }) { Text(stringResource(R.string.account_tg_new_password), color = palette.text) }
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { run { account.unlinkTelegram(); telegram = null } }) { Text(stringResource(R.string.account_tg_unlink, label), color = palette.text) }
        }
    }
    // Owner 16.11: show when the server is reached through a relay (Cloudflare blocked).
    val route by tv.own.owntv.core.account.ApiRoutes.apiRoute.collectAsState()
    route?.let { n ->
        Text(
            if (n == 0) stringResource(R.string.account_route_direct) else stringResource(R.string.account_route_relay, n),
            style = stageText(13f, 500), color = palette.muted,
        )
    }

    Text(stringResource(R.string.account_confirm_tv), style = stageText(18f, 700), color = palette.text, modifier = Modifier.padding(top = 8.dp))
    Text(stringResource(R.string.account_confirm_tv_hint), style = stageText(13f, 500), color = palette.muted)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) { Field(tvCode, { tvCode = it.uppercase() }, "ABC-123") }
        Button(enabled = !busy && tvCode.length >= 6, onClick = {
            run { account.confirmPairing(tvCode, null); tvCode = ""; status = ctx.getString(R.string.account_confirmed) }
        }) { Text(stringResource(R.string.account_confirm)) }
    }

    status?.let { Text(it, color = palette.body) }

    Text(stringResource(R.string.account_sign_out_text), style = stageText(13f, 500), color = palette.muted, modifier = Modifier.padding(top = 12.dp))
    OutlinedButton(enabled = !busy, onClick = { run { account.signOut() } }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.account_sign_out), color = androidx.compose.ui.graphics.Color(0xFFEF4444))
    }
}

/** Somebody is signed in on this device; true as well in a build without accounts. */
@Composable
internal fun accountSignedIn(): Boolean {
    if (!tv.own.owntv.core.account.AccountConfig.ENABLED) return true
    val account: AccountService = koinInject()
    return account.session.collectAsStateWithLifecycle().value != null
}
