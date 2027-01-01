package tv.own.owntv.features.profiles

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import androidx.tv.material3.Text
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.ui.components.OwnTVAvatar
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StageConfirm
import tv.own.owntv.ui.stage.stageBackground
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.stage.StagePopupOption
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx

/**
 * The "Who's watching?" launch gate. Shown when more than one profile exists. Picking a
 * profile makes it active (and prompts for a PIN if it's locked); [onEnter] records the selected
 * profile id and proceeds into the shell.
 */
@Composable
fun ProfileGate(onEnter: (Long) -> Unit, onAddProfile: () -> Unit, modifier: Modifier = Modifier) {
    val vm: ProfilesViewModel = koinViewModel()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val hiddenProfileIds by vm.hiddenProfileIds.collectAsStateWithLifecycle()

    val guestId by vm.guestProfileId.collectAsStateWithLifecycle()

    val guestIds by vm.guestProfileIds.collectAsStateWithLifecycle()
    val guestName = stringResource(R.string.profiles_guest_name)

    // Main account (owner 13.11): its profiles live inside the account tile, next to Guest and Radio.
    val accountService: tv.own.owntv.core.account.AccountService? =
        if (tv.own.owntv.core.account.AccountConfig.ENABLED) org.koin.compose.koinInject() else null
    val accountSession = accountService?.session?.collectAsStateWithLifecycle()?.value
    val accountProfileIds = remember(accountSession, profiles) { accountService?.accountProfileIds() ?: emptySet() }
    LaunchedEffect(accountSession != null) { if (accountSession != null) accountService?.syncQuietly() }
    val emptyLocalIds by androidx.compose.runtime.produceState(emptySet<Long>(), profiles, accountProfileIds) {
        value = accountService?.emptyLocalProfileIds(profiles.map { it.id }, guestId) ?: emptySet()
    }
    var showAccount by remember { mutableStateOf(false) }
    val lastProfileId by org.koin.compose.koinInject<tv.own.owntv.core.settings.SettingsRepository>().activeProfileId
        .collectAsStateWithLifecycle(initialValue = -1L)
    val resumeProfile = profiles.firstOrNull { it.id == lastProfileId && lastProfileId >= 0 }

    val visibleProfiles = remember(profiles, hiddenProfileIds, guestId, accountProfileIds, emptyLocalIds) {
        profiles.filter { it.id == guestId || (it.id !in hiddenProfileIds && it.id !in accountProfileIds && it.id !in emptyLocalIds) }
    }

    // Owner 17.11 (v4.0.2): with the account on, profiles made on THIS device (before 4.0 or without an account)
    // are no longer on «Кто смотрит?» — they open from Guest: Guest → «Гость» + those profiles to pick from.
    val grouped = accountService != null
    val localProfiles = if (grouped) visibleProfiles.filter { it.id != guestId } else emptyList()
    val mainProfiles = if (grouped) visibleProfiles.filter { it.id == guestId } else visibleProfiles
    var guestGroupOpen by remember { mutableStateOf(false) }
    // The guest's own screen (п.506): its playlists, what can still be added, and an account.
    val sourceDao = org.koin.compose.koinInject<tv.own.owntv.core.database.dao.SourceDao>()
    val guestFilled by androidx.compose.runtime.produceState(emptyList<Long>(), guestIds, profiles) {
        value = guestIds.filter { sourceDao.sourceIdsForProfile(it).isNotEmpty() }
    }
    androidx.activity.compose.BackHandler(enabled = guestGroupOpen) { guestGroupOpen = false }

    var menuProfile by remember { mutableStateOf<ProfileEntity?>(null) }
    var deleteConfirmProfile by remember { mutableStateOf<ProfileEntity?>(null) }
    var pinForEnter by remember { mutableStateOf<ProfileEntity?>(null) }
    var pinForDelete by remember { mutableStateOf<ProfileEntity?>(null) }
    var pinError by remember { mutableStateOf(false) }
    // «Настройки» of the main menu (owner 25.12, п.285).
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        GateSettings(
            profiles = profiles.filter { it.id == guestId || (it.id !in hiddenProfileIds && it.id !in emptyLocalIds) },
            current = profiles.firstOrNull { it.id == lastProfileId },
            guestId = guestId,
            onBack = { showSettings = false },
        )
        return
    }
    // The radio from «Ваш аккаунт» (owner 25.12, п.316); Back returns there.
    var showRadio by remember { mutableStateOf(false) }
    if (showRadio) {
        tv.own.owntv.features.radio.RadioFeature.Screen(onBack = { showRadio = false })
        return
    }
    if (showAccount) {
        AccountScreen(
            onRadio = if (tv.own.owntv.features.radio.RadioFeature.AVAILABLE) ({ showRadio = true }) else null,
            profiles = profiles,
            onEnter = { p ->
                tv.own.owntv.core.settings.ResumeRequest.consume()
                showAccount = false
                if (p.pinHash != null) { pinError = false; pinForEnter = p } else vm.switchTo(p) { onEnter(p.id) }
            },
            onBack = { showAccount = false },
        )
        return
    }

    val profileFocus = remember { mutableMapOf<Long, FocusRequester>() }
    val addFocus = remember { FocusRequester() }
    var lastFocusedId by remember { mutableStateOf<Long?>(null) }
    var returnFocusTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(mainProfiles.isEmpty()) {
        if (mainProfiles.isEmpty()) { kotlinx.coroutines.delay(50); runCatching { addFocus.requestFocus() } }
    }
    LaunchedEffect(mainProfiles.isNotEmpty()) {
        if (mainProfiles.isNotEmpty()) {
            val target = lastFocusedId?.let { profileFocus[it] } ?: profileFocus.getOrPut(mainProfiles.first().id) { FocusRequester() }
            runCatching { target.requestFocus() }
        }
    }

    LaunchedEffect(returnFocusTrigger) {
        if (returnFocusTrigger > 0) {
            val target = lastFocusedId?.takeIf { id -> mainProfiles.any { it.id == id } }?.let { profileFocus[it] }
                ?: mainProfiles.firstOrNull()?.let { profileFocus[it.id] }
                ?: addFocus
            runCatching { target.requestFocus() }
        }
    }

    // Owner 27.12 (п.377): no profile is open here, so no guide loads.
    androidx.compose.runtime.DisposableEffect(Unit) {
        tv.own.owntv.core.sync.GuideHold.gate.value = true
        onDispose { tv.own.owntv.core.sync.GuideHold.gate.value = false }
    }

    // Owner 27.12: entering as the guest with another theme than VIZO first says that VIZO is the easy one.
    val modes = app.yai.shells.vizo.LocalShellModes.current
    var guestHint by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun asGuest(enter: () -> Unit) {
        if (modes.guestTheme(guestId) == app.yai.shells.vizo.ShellMode.VIZO) enter() else guestHint = enter
    }

    fun enterGuestProfile(p: ProfileEntity) = asGuest {
        if (p.pinHash != null) { pinError = false; pinForEnter = p } else vm.switchTo(p) { onEnter(p.id) }
    }

    // Into an empty guest when there is one, otherwise into the first: the add then makes the second (GuestSlots).
    fun addAsGuest() = asGuest {
        tv.own.owntv.core.settings.ResumeRequest.consume()
        val target = (guestIds.firstOrNull { it !in guestFilled } ?: guestFilled.firstOrNull())
            ?.let { id -> profiles.firstOrNull { it.id == id } }
        tv.own.owntv.core.settings.AddSourceRequest.request()
        when {
            target == null -> vm.enterGuest(guestName, onEnter)
            target.pinHash != null -> { pinError = false; pinForEnter = target }
            else -> vm.switchTo(target) { onEnter(target.id) }
        }
    }

    fun choose(p: ProfileEntity) {
        tv.own.owntv.core.settings.ResumeRequest.consume() // a plain pick is not «Продолжить»
        lastFocusedId = p.id
        if (p.id == guestId && !guestGroupOpen) {
            guestGroupOpen = true
        } else if (p.id == guestId) {
            asGuest {
                if (p.pinHash != null) {
                    pinError = false
                    pinForEnter = p
                } else {
                    vm.switchTo(p) { onEnter(p.id) }
                }
            }
        } else {
            menuProfile = p
        }
    }

    Box(
        // Owner 27.12: not black, but the Classic theme's own page — the same wash and soft lights.
        modifier = modifier.fillMaxSize()
            .background(if (tv.own.owntv.ui.theme.LocalGlass.current.enabled) androidx.compose.ui.graphics.Color.Transparent else tv.own.owntv.ui.theme.LocalStagePalette.current.page)
            .stageBackground(tv.own.owntv.ui.theme.stageAccent.accent),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            tv.own.owntv.ui.components.BrandLockup(markSize = 48)
            Spacer(Modifier.height(16.dp))
            Text(
                if (guestGroupOpen) guestName else stringResource(R.string.profiles_gate_title),
                style = tv.own.owntv.ui.theme.stageText(54, 700), color = StageColors.Text,
            )
            // Owner 9.12 (п.182): nobody knew a profile can be deleted — say where the menu is.
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(tv.own.owntv.core.R.string.profiles_gate_menu_hint),
                style = tv.own.owntv.ui.theme.stageText(22, 500), color = StageColors.Muted,
            )
            Spacer(Modifier.height(18.dp))
            if (guestGroupOpen) {
                // Guest's own tile first, then the profiles made on this device; Back returns to «Кто смотрит?».
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    modifier = Modifier.focusGroup().padding(horizontal = 48.dp),
                ) {
                    items(guestFilled.mapNotNull { id -> profiles.firstOrNull { it.id == id } }, key = { it.id }) { p ->
                        ProfileTile(
                            profile = p,
                            isGuest = true,
                            modifier = Modifier.focusRequester(profileFocus.getOrPut(p.id) { FocusRequester() }),
                            onClick = { enterGuestProfile(p) },
                        )
                    }
                    if (guestFilled.isEmpty()) item(key = "add1") {
                        AddTile(onClick = { addAsGuest() }, label = stringResource(tv.own.owntv.core.R.string.guest_add_first),
                            modifier = Modifier.focusRequester(addFocus))
                    }
                    if (guestFilled.size < tv.own.owntv.core.profile.GuestPolicy.MAX_GUESTS) item(key = "add2") {
                        AddTile(onClick = { addAsGuest() }, label = stringResource(tv.own.owntv.core.R.string.guest_add_second),
                            modifier = if (guestFilled.isEmpty()) Modifier else Modifier.focusRequester(addFocus))
                    }
                    if (accountService != null && accountSession == null) item(key = "register") {
                        AddTile(onClick = { showAccount = true }, label = stringResource(tv.own.owntv.core.R.string.guest_create_account),
                            icon = OwnTVIcon.PERSON)
                    }
                    items(localProfiles.filter { it.id !in guestIds }, key = { it.id }) { p ->
                        ProfileTile(
                            profile = p,
                            modifier = Modifier.focusRequester(profileFocus.getOrPut(p.id) { FocusRequester() }),
                            onClick = { choose(p) },
                        )
                    }
                }
                LaunchedEffect(guestFilled) {
                    kotlinx.coroutines.delay(50)
                    val target = guestFilled.firstOrNull()?.let { profileFocus[it] } ?: addFocus
                    runCatching { target.requestFocus() }
                }
            } else LazyRow(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                modifier = Modifier.focusGroup().padding(horizontal = 48.dp),
            ) {
                if (accountService != null) {
                    item {
                        AddTile(
                            onClick = { showAccount = true },
                            label = accountSession?.login ?: stringResource(tv.own.owntv.core.R.string.account_tile_sign_in),
                            icon = OwnTVIcon.PERSON,
                            modifier = Modifier.focusRequester(addFocus),
                        )
                    }
                }
                items(mainProfiles, key = { it.id }) { p ->
                    val requester = profileFocus.getOrPut(p.id) { FocusRequester() }
                    ProfileTile(
                        profile = p,
                        isGuest = p.id in guestIds,
                        modifier = Modifier.focusRequester(requester),
                        onClick = { choose(p) },
                    )
                }
                // With the account on, new profiles are made INSIDE the account (owner 13.11): no «Add profile» here.
                if (accountService == null) item { AddTile(onClick = onAddProfile, modifier = Modifier.focusRequester(addFocus)) }
                // "No registration, no profile": shown until the guest profile exists (then it is a tile above).
                if (visibleProfiles.none { it.id == guestId }) {
                    item {
                        AddTile(
                            onClick = { guestGroupOpen = true },
                            label = guestName,
                            icon = OwnTVIcon.PERSON,
                        )
                    }
                }
                item {
                    AddTile(
                        onClick = { showSettings = true },
                        label = stringResource(tv.own.owntv.core.R.string.gate_settings),
                        icon = OwnTVIcon.SETTINGS,
                    )
                }
                // «Продолжить» (owner 15.11): the last profile, straight back into its last channel.
                resumeProfile?.let { p ->
                    item {
                        AddTile(
                            onClick = {
                                tv.own.owntv.core.settings.ResumeRequest.request()
                                lastFocusedId = p.id
                                if (p.pinHash != null) { pinError = false; pinForEnter = p } else vm.switchTo(p) { onEnter(p.id) }
                            },
                            label = stringResource(tv.own.owntv.core.R.string.gate_continue),
                            icon = OwnTVIcon.PLAY,
                        )
                    }
                }
            }
            // Owner 27.12: the themes as cards under the profiles.
            Spacer(Modifier.height(14.dp))
            val themePalette = tv.own.owntv.features.shell.tvVizoPalette()
            Text(stringResource(app.yai.shells.vizo.R.string.shell_appearance), style = tv.own.owntv.ui.theme.stageText(26, 600), color = StageColors.Muted)
            app.yai.shells.vizo.ThemeCards(modes, themePalette, modes.gateTheme(accountSession != null, guestId),
                { modes.pickFromGate(it, guestId) }, Modifier.focusGroup())
        }
        GateVersionCorner(Modifier.align(Alignment.TopEnd).padding(top = 36.mpx, end = 48.mpx))
        GatePhoneQr(Modifier.align(Alignment.BottomStart).padding(start = 48.mpx, bottom = 36.mpx))
        // Beta build (owner 23.11): the «BETA VERSION» seal in the middle-bottom of the profile screen.
        if (tv.own.owntv.BuildConfig.BETA) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(tv.own.owntv.core.R.drawable.yai_beta_badge),
                contentDescription = null,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.mpx, bottom = 36.mpx).size(200.mpx),
            )
        }
    }

    guestHint?.let { enter ->
        app.yai.shells.vizo.GuestThemeDialog(tv.own.owntv.features.shell.tvVizoPalette(), guestId,
            onContinue = { guestHint = null; enter() },
            onDismiss = { guestHint = null; returnFocusTrigger++ })
    }

    menuProfile?.let { p ->
        StagePopup(
            onDismiss = {
                menuProfile = null
                returnFocusTrigger++
            },
            title = p.name,
            eyebrow = stringResource(R.string.profiles_gate_title),
            width = 560.mpx,
        ) {
            StagePopupOption(
                title = stringResource(R.string.profiles_menu_enter),
                leading = { OwnTVIcon(OwnTVIcon.PLAY, tint = StageColors.Text, modifier = Modifier.size(20.mpx)) },
                onClick = {
                    menuProfile = null
                    if (p.pinHash != null) {
                        pinError = false
                        pinForEnter = p
                    } else {
                        vm.switchTo(p) { onEnter(p.id) }
                    }
                },
            )
            StagePopupOption(
                title = stringResource(R.string.profiles_menu_hide),
                leading = { OwnTVIcon(OwnTVIcon.EYE_OFF, tint = StageColors.Text, modifier = Modifier.size(20.mpx)) },
                onClick = {
                    menuProfile = null
                    vm.hideProfile(p.id)
                    returnFocusTrigger++
                },
            )
            StagePopupOption(
                title = stringResource(R.string.common_delete),
                danger = true,
                leading = { OwnTVIcon(OwnTVIcon.TRASH, tint = StageColors.Danger, modifier = Modifier.size(20.mpx)) },
                onClick = {
                    menuProfile = null
                    deleteConfirmProfile = p
                },
            )
        }
    }

    deleteConfirmProfile?.let { p ->
        StageConfirm(
            title = stringResource(R.string.profiles_delete_confirm_title, p.name),
            body = stringResource(R.string.profiles_delete_confirm_message),
            confirm = stringResource(R.string.common_delete),
            cancel = stringResource(R.string.common_cancel),
            focusCancel = true,
            onConfirm = {
                deleteConfirmProfile = null
                if (p.pinHash != null) {
                    pinError = false
                    pinForDelete = p
                } else {
                    vm.delete(p)
                    returnFocusTrigger++
                }
            },
            onCancel = {
                deleteConfirmProfile = null
                returnFocusTrigger++
            },
        )
    }

    pinForEnter?.let { p ->
        PinDialog(
            title = if (pinError) stringResource(R.string.profiles_wrong_pin) else stringResource(R.string.profiles_enter_pin, p.name),
            onSubmit = { pin ->
                if (vm.verifyPin(p, pin)) {
                    pinForEnter = null
                    vm.switchTo(p) { onEnter(p.id) }
                } else pinError = true
            },
            onDismiss = {
                pinForEnter = null
                tv.own.owntv.core.settings.AddSourceRequest.consume()
                returnFocusTrigger++
            },
        )
    }

    pinForDelete?.let { p ->
        PinDialog(
            title = if (pinError) stringResource(R.string.profiles_wrong_pin) else stringResource(R.string.profiles_enter_pin, p.name),
            onSubmit = { pin ->
                if (vm.verifyPin(p, pin)) {
                    pinForDelete = null
                    vm.delete(p)
                    returnFocusTrigger++
                } else pinError = true
            },
            onDismiss = {
                pinForDelete = null
                returnFocusTrigger++
            },
        )
    }
}

@Composable
private fun ProfileTile(profile: ProfileEntity, isGuest: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val amber = androidx.compose.ui.graphics.Color(0xFFF59E0B)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        tv.own.owntv.ui.stage.StageSurface(
            onClick = onClick,
            radius = 24.dp,
            modifier = modifier.size(132.dp),
            focusStyle = tv.own.owntv.ui.stage.StageFocus.FX,
            contentAlignment = Alignment.Center,
        ) { _ ->
            Box(contentAlignment = Alignment.TopEnd) {
                val avatarModifier = if (isGuest) {
                    Modifier.size(104.dp).clip(CircleShape).border(2.5.dp, amber, CircleShape)
                } else {
                    Modifier.size(104.dp)
                }
                OwnTVAvatar(avatarId = profile.avatarId, imagePath = profile.avatarPath.orEmpty(), modifier = avatarModifier)
                if (profile.pinHash != null) {
                    Box(Modifier.size(26.dp).clip(CircleShape).background(tv.own.owntv.ui.theme.StageColors.Ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        OwnTVIcon(OwnTVIcon.SETTINGS, tint = tv.own.owntv.ui.theme.StageColors.Text, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(profile.name, style = tv.own.owntv.ui.theme.stageText(32, 600), color = tv.own.owntv.ui.theme.StageColors.Text, textAlign = TextAlign.Center)
        if (isGuest) {
            Text(stringResource(R.string.profiles_guest_name), style = tv.own.owntv.ui.theme.stageText(20, 600), color = amber)
        } else if (profile.isKids) {
            Text(stringResource(R.string.profiles_kids_badge), style = tv.own.owntv.ui.theme.stageText(20, 500), color = tv.own.owntv.ui.theme.stageAccent.accent)
        }
    }
}

@Composable
private fun AddTile(onClick: () -> Unit, label: String = stringResource(R.string.profiles_add), icon: OwnTVIcon = OwnTVIcon.ADD, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        tv.own.owntv.ui.stage.StageSurface(
            onClick = onClick,
            radius = 24.dp,
            modifier = modifier.size(132.dp),
            focusStyle = tv.own.owntv.ui.stage.StageFocus.FX,
            contentAlignment = Alignment.Center,
        ) { _ ->
            Box(
                modifier = Modifier.size(104.dp).clip(CircleShape).background(tv.own.owntv.ui.theme.StageColors.Ink.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                OwnTVIcon(icon, tint = tv.own.owntv.ui.theme.StageColors.Muted, modifier = Modifier.size(40.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        // A long label («Добавить второй плейлист или Stalker-портал») wraps under its own tile.
        Text(label, style = tv.own.owntv.ui.theme.stageText(32, 600), color = tv.own.owntv.ui.theme.StageColors.Muted,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 220.dp))
    }
}

/**
 * Owner 14.11: the version in the top-right corner of «Кто смотрит?», with the update check beside it,
 * and «Обновить сейчас» when a newer build is out (the beta's own channel on the beta).
 */
@Composable
private fun GateVersionCorner(modifier: Modifier = Modifier) {
    val manager = runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.update.UpdateManager>() }.getOrNull()
    val current = tv.own.owntv.BuildConfig.VERSION_NAME
    val state = manager?.state?.collectAsStateWithLifecycle()?.value
    // One automatic check per visit; a re-entry into composition must not flip the line back to «Проверка…».
    var checkedOnce by remember { mutableStateOf(false) }
    LaunchedEffect(manager) {
        if (!checkedOnce && manager?.state?.value == tv.own.owntv.core.update.UpdateManager.State.Idle) { checkedOnce = true; manager.check() }
    }
    var showWhatsNew by remember { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(if (tv.own.owntv.BuildConfig.BETA) tv.own.owntv.core.CoreBuildInfo.displayVersion else "v$current", style = tv.own.owntv.ui.theme.stageText(22, 700), color = StageColors.Text)
        val line = when (state) {
            tv.own.owntv.core.update.UpdateManager.State.Checking -> stringResource(tv.own.owntv.core.R.string.update_checking)
            tv.own.owntv.core.update.UpdateManager.State.UpToDate -> stringResource(tv.own.owntv.core.R.string.update_latest, current)
            is tv.own.owntv.core.update.UpdateManager.State.Downloading -> stringResource(tv.own.owntv.core.R.string.update_downloading, state.percent)
            is tv.own.owntv.core.update.UpdateManager.State.Available -> stringResource(tv.own.owntv.core.R.string.update_available_version, tv.own.owntv.core.update.UpdateManager.shown(state.info.version), tv.own.owntv.core.update.UpdateManager.shown(current))
            else -> null
        }
        line?.let {
            Spacer(Modifier.height(6.mpx))
            Text(it, style = tv.own.owntv.ui.theme.stageText(17, 500), color = StageColors.Text.copy(alpha = 0.7f), textAlign = TextAlign.End)
        }
        Spacer(Modifier.height(10.mpx))
        tv.own.owntv.ui.stage.StageButton(
            text = stringResource(tv.own.owntv.core.R.string.update_check_now),
            onClick = { manager?.check() },
            height = 48.mpx,
            textSize = 18,
        )
        Spacer(Modifier.height(8.mpx))
        tv.own.owntv.ui.stage.StageButton(
            text = stringResource(tv.own.owntv.core.R.string.update_whats_new),
            onClick = { showWhatsNew = true },
            height = 48.mpx,
            textSize = 18,
        )
        if (showWhatsNew) tv.own.owntv.features.update.UpdateDialog(onDismiss = { showWhatsNew = false }, checkOnOpen = true)
        if (state is tv.own.owntv.core.update.UpdateManager.State.Available) {
            Spacer(Modifier.height(10.mpx))
            // Owner 26.11: «Обновить сейчас» here used to install at once, without the notes. Now one button opens the
            // same dialog as Settings (Added / Fixed / Improved of THIS version, then «Позже» / «Обновить сейчас»).
            var showNotes by remember { mutableStateOf(false) }
            tv.own.owntv.ui.stage.StageButton(
                text = stringResource(tv.own.owntv.core.R.string.update_now),
                onClick = { showNotes = true },
                height = 52.mpx,
                textSize = 19,
                tinted = true,
            )
            if (showNotes) tv.own.owntv.features.update.UpdateDialog(onDismiss = { showNotes = false }, checkOnOpen = false)
        }
    }
}

/** Owner 30.11: a QR code on «Кто смотрит?» — scan it with the phone to download the phone app (beta → beta build). */
@Composable
private fun GatePhoneQr(modifier: Modifier = Modifier) {
    val url = if (tv.own.owntv.BuildConfig.BETA) PHONE_APK_BETA else PHONE_APK_RELEASE
    val qr = remember(url) { tv.own.owntv.core.companion.CompanionLink.renderQr(url, 360)?.asImageBitmap() } ?: return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(
            bitmap = qr,
            contentDescription = null,
            modifier = Modifier.size(120.mpx).clip(RoundedCornerShape(8.mpx)),
        )
        Spacer(Modifier.width(14.mpx))
        Text(
            stringResource(tv.own.owntv.core.R.string.gate_phone_qr),
            style = tv.own.owntv.ui.theme.stageText(17, 500),
            color = StageColors.Text.copy(alpha = 0.7f),
            modifier = Modifier.widthIn(max = 220.mpx),
        )
    }
}

private const val PHONE_APK_RELEASE = "https://github.com/eai-apps/YAiPlayer/releases/latest/download/YAiPlayer-Mobile.apk"
private const val PHONE_APK_BETA = "https://github.com/eai-apps/YAiPlayer/releases/download/beta/YAiPlayer-Mobile-beta.apk"
