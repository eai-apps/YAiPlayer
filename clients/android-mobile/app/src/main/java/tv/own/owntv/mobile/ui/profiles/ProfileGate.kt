package tv.own.owntv.mobile.ui.profiles

import tv.own.owntv.mobile.ui.stage.StageTagTone
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import tv.own.owntv.mobile.ui.components.BrandMark
import tv.own.owntv.mobile.ui.components.Wordmark
import tv.own.owntv.mobile.ui.components.rememberAppliedIcon
import tv.own.owntv.mobile.ui.shell.ShellAvatar
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageIcon
import tv.own.owntv.mobile.ui.stage.StageTag
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.stage.stageBackground
import tv.own.owntv.mobile.ui.stage.stageClickable
import tv.own.owntv.mobile.ui.stage.stageText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tv.own.owntv.extras.tvoptimizer.TvOptimizerScreen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.screens.settings.StageConfirmSheet
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StageSheetHeader

private val AVATAR_SIZE = 104.dp

/**
 * "Who's watching?" — the chooser the app opens with when more than one person uses it, or when the
 * only profile is PIN-locked.
 *
 * There is no way past it: it is shown instead of the app, not over it, so there is no back gesture
 * that reveals somebody else's library behind it. Choosing an unlocked profile enters immediately;
 * a locked one asks for its PIN first.
 */
@Composable
fun ProfileGate(
    profiles: List<ProfileEntity>,
    onEntered: (ProfileEntity) -> Unit,
    modifier: Modifier = Modifier,
    vm: ProfilesViewModel,
    onOpenTvOptimizer: (() -> Unit)? = null,
    onOpenRemote: (() -> Unit)? = null,
) {
    var pinFor by remember { mutableStateOf<ProfileEntity?>(null) }
    var menuFor by remember { mutableStateOf<ProfileEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<ProfileEntity?>(null) }
    var pinForDelete by remember { mutableStateOf<ProfileEntity?>(null) }
    var addProfile by remember { mutableStateOf(false) }
    var showTvOptimizer by remember { mutableStateOf(false) }
    var showRemote by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    val fallbackName = stringResource(R.string.profiles_default_name)

    if (showRemote) {
        tv.own.owntv.extras.remote.RemoteHubScreen(onBack = { showRemote = false })
        return
    }


    fun enter(profile: ProfileEntity) = vm.switchTo(profile) { onEntered(profile) }

    // Main account (owner 13.11): its profiles live inside the account tile, not next to Guest.
    val accountService: tv.own.owntv.core.account.AccountService? =
        if (tv.own.owntv.core.account.AccountConfig.ENABLED) org.koin.compose.koinInject() else null
    val accountSession = accountService?.session?.collectAsStateWithLifecycle()?.value
    val accountProfileIds = remember(accountSession, profiles) { accountService?.accountProfileIds() ?: emptySet() }
    LaunchedEffect(accountSession != null) { if (accountSession != null) accountService?.syncQuietly() }
    val emptyLocalIds by androidx.compose.runtime.produceState(emptySet<Long>(), profiles, accountProfileIds) {
        value = accountService?.emptyLocalProfileIds(profiles.map { it.id }, vm.guestProfileId.value) ?: emptySet()
    }
    // The radio from «Ваш аккаунт» (owner 25.12, п.316); Back returns there.
    var showRadio by remember { mutableStateOf(false) }
    if (showRadio) {
        tv.own.owntv.extras.radio.RadioFeature.Screen(onBack = { showRadio = false })
        return
    }
    if (showAccount) {
        AccountScreen(
            onRadio = if (tv.own.owntv.extras.radio.RadioFeature.AVAILABLE) ({ showRadio = true }) else null,
            profiles = profiles,
            onEnter = { p -> showAccount = false; if (p.pinHash == null) enter(p) else pinFor = p },
            onBack = { showAccount = false },
        )
        return
    }

    // The brand on top, the question and its line, then two columns of 104 dp avatars — the
    // current profile ringed — and the outlined Add profile, on the Stage background.
    val palette = LocalStagePalette.current
    val activeProfileId by vm.activeProfileId.collectAsStateWithLifecycle()
    val hiddenProfileIds by vm.hiddenProfileIds.collectAsStateWithLifecycle()
    val guestId by vm.guestProfileId.collectAsStateWithLifecycle()
    val guestIds by vm.guestProfileIds.collectAsStateWithLifecycle()

    val visibleProfiles = remember(profiles, hiddenProfileIds, guestId, accountProfileIds, emptyLocalIds) {
        profiles.filter { it.id == guestId || (it.id !in hiddenProfileIds && it.id !in accountProfileIds && it.id !in emptyLocalIds) }
    }
    // Owner 21.11 (as on the TV since 4.0.2): with the account on, profiles made on THIS phone (before 4.0 or
    // without an account) are no longer on «Кто смотрит?» — they open from Guest: Guest → Guest + those profiles.
    val grouped = accountService != null
    val localProfiles = if (grouped) visibleProfiles.filter { it.id != guestId } else emptyList()
    val mainProfiles = if (grouped) visibleProfiles.filter { it.id == guestId } else visibleProfiles
    // «Настройки» of the main menu (owner 25.12, п.285, as on the TV).
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        GateSettings(
            profiles = profiles.filter { it.id == guestId || (it.id !in hiddenProfileIds && it.id !in emptyLocalIds) },
            current = profiles.firstOrNull { it.id == activeProfileId },
            guestId = guestId,
            onBack = { showSettings = false },
        )
        return
    }
    var guestGroupOpen by remember { mutableStateOf(false) }
    // The guest's own screen (п.506): its playlists, what can still be added, and an account.
    val sourceDao = org.koin.compose.koinInject<tv.own.owntv.core.database.dao.SourceDao>()
    val guestFilled by androidx.compose.runtime.produceState(emptyList<Long>(), guestIds, profiles) {
        value = guestIds.filter { sourceDao.sourceIdsForProfile(it).isNotEmpty() }
    }
    androidx.activity.compose.BackHandler(enabled = guestGroupOpen) { guestGroupOpen = false }

    // Owner 27.12 (п.377): no profile is open here, so no guide loads.
    androidx.compose.runtime.DisposableEffect(Unit) {
        tv.own.owntv.core.sync.GuideHold.gate.value = true
        onDispose { tv.own.owntv.core.sync.GuideHold.gate.value = false }
    }

    // Owner 27.12: entering as the guest with another theme than VIZO first says that VIZO is the easy one.
    val modes = app.yai.shells.vizo.LocalShellModes.current
    var guestHint by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun asGuest(action: () -> Unit) {
        if (modes.guestTheme(guestId) == app.yai.shells.vizo.ShellMode.VIZO) action() else guestHint = action
    }

    fun enterGuestProfile(profile: ProfileEntity) = asGuest { if (profile.pinHash == null) enter(profile) else pinFor = profile }

    // Into an empty guest when there is one, otherwise into the first: the add then makes the second (GuestSlots).
    fun addAsGuest() = asGuest {
        tv.own.owntv.core.settings.ResumeRequest.consume()
        val target = (guestIds.firstOrNull { it !in guestFilled } ?: guestFilled.firstOrNull())
            ?.let { id -> profiles.firstOrNull { it.id == id } }
        tv.own.owntv.core.settings.AddSourceRequest.request()
        when {
            target == null -> vm.enterGuest(onEntered)
            target.pinHash != null -> pinFor = target
            else -> enter(target)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .stageBackground()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 34.dp, end = 34.dp, top = 72.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GateVersionLine(Modifier.align(Alignment.End).padding(bottom = 18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B1216)),
                contentAlignment = Alignment.Center,
            ) { BrandMark(rememberAppliedIcon(), 28.dp) }
            Wordmark(110.dp)
        }
        // Beta build (owner 23.11): the «BETA VERSION» seal under the logo.
        if (tv.own.owntv.mobile.BuildConfig.BETA) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(tv.own.owntv.core.R.drawable.yai_beta_badge),
                contentDescription = null,
                modifier = Modifier.padding(top = 14.dp).size(150.dp),
            )
        }
        Text(
            text = if (guestGroupOpen) stringResource(R.string.profiles_guest_name) else stringResource(R.string.profiles_gate_title),
            style = stageText(28f, 800),
            color = palette.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 44.dp),
        )
        Text(
            text = stringResource(R.string.profiles_gate_subtitle),
            style = stageText(12.5f, 500),
            color = palette.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp, bottom = 48.dp),
        )
        // The guest ("no registration, no profile") is a tile of its own until its profile exists.
        val guestMissing = visibleProfiles.none { it.id == guestId }
        // «Продолжить» (owner 16.11, as on the TV): the last profile straight to its last channel.
        val resumeProfile = profiles.firstOrNull { it.id == activeProfileId }
        val tiles: List<Any> = if (guestGroupOpen) {
            // The guest's playlists, what can be added, an account, then this phone's profiles; Back returns.
            emptyList<Any>() + guestFilled.mapNotNull { id -> profiles.firstOrNull { it.id == id } } +
                (if (guestFilled.isEmpty()) listOf("guest_add1") else emptyList()) +
                (if (guestFilled.size < tv.own.owntv.core.profile.GuestPolicy.MAX_GUESTS) listOf("guest_add2") else emptyList()) +
                (if (accountService != null && accountSession == null) listOf("guest_register") else emptyList()) +
                localProfiles.filter { it.id !in guestIds }
        } else {
            (if (resumeProfile != null) listOf("continue") else emptyList()) +
                (if (accountService != null) listOf("account") else emptyList()) + mainProfiles + (if (accountService == null) listOf("add") else emptyList()) + (if (guestMissing) listOf("guest") else emptyList()) + (if (TV_OPTIMIZER_READY) listOf("tv_optimizer") else emptyList()) +
                listOf("remote", ShellSettingsTile)
        }
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(bottom = 26.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                pair.forEach { tile ->
                    val profile = tile as? ProfileEntity
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (tile == "continue" && resumeProfile != null) {
                            AddProfileTile(
                                onClick = {
                                    tv.own.owntv.core.settings.ResumeRequest.request()
                                    if (resumeProfile.pinHash == null) enter(resumeProfile) else pinFor = resumeProfile
                                },
                                label = stringResource(tv.own.owntv.core.R.string.gate_continue),
                                icon = MobileIcons.PlayArrow,
                            )
                        } else if (tile == "account") {
                            AddProfileTile(
                                onClick = { showAccount = true },
                                label = accountSession?.login ?: stringResource(tv.own.owntv.core.R.string.account_tile_sign_in),
                                icon = MobileIcons.Person,
                            )
                        } else if (tile == "guest_add1" || tile == "guest_add2") {
                            AddProfileTile(
                                onClick = { addAsGuest() },
                                label = stringResource(if (tile == "guest_add1") tv.own.owntv.core.R.string.guest_add_first
                                    else tv.own.owntv.core.R.string.guest_add_second),
                            )
                        } else if (tile == "guest_register") {
                            AddProfileTile(
                                onClick = { showAccount = true },
                                label = stringResource(tv.own.owntv.core.R.string.guest_create_account),
                                icon = MobileIcons.Person,
                            )
                        } else if (tile == "guest") {
                            AddProfileTile(
                                onClick = { guestGroupOpen = true },
                                label = stringResource(R.string.profiles_guest_name),
                                icon = MobileIcons.Person,
                            )
                        } else if (tile == "tv_optimizer") {
                            AddProfileTile(
                                onClick = { onOpenTvOptimizer?.invoke() ?: run { showTvOptimizer = true } },
                                label = stringResource(tv.own.owntv.core.R.string.tv_optimizer_tile),
                                icon = MobileIcons.AutoAwesome,
                            )
                        } else if (tile == "remote") {
                            AddProfileTile(
                                onClick = { onOpenRemote?.invoke() ?: run { showRemote = true } },
                                label = stringResource(tv.own.owntv.core.R.string.remote_tile),
                                icon = MobileIcons.Tv,
                            )
                        } else if (tile == ShellSettingsTile) {
                            AddProfileTile(
                                onClick = { showSettings = true },
                                label = stringResource(tv.own.owntv.core.R.string.gate_settings),
                                icon = MobileIcons.Settings,
                            )
                        } else if (profile == null) {
                            AddProfileTile(onClick = { addProfile = true })
                        } else {
                            ProfileTile(
                                profile = profile,
                                current = profile.id == activeProfileId,
                                isGuest = profile.id in guestIds,
                                onClick = {
                                    if (profile.id == guestId && !guestGroupOpen) {
                                        guestGroupOpen = true
                                    } else if (profile.id == guestId || (guestGroupOpen && profile.id in guestIds)) {
                                        enterGuestProfile(profile)
                                    } else {
                                        menuFor = profile
                                    }
                                },
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        // Owner 27.12: the themes as cards under the profiles.
        Text(stringResource(app.yai.shells.vizo.R.string.shell_appearance), style = stageText(15f, 700), color = palette.muted,
            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
        app.yai.shells.vizo.ThemeCards(modes, tv.own.owntv.mobile.ui.nav.mobileVizoPalette(), modes.gateTheme(accountSession != null, guestId),
            { modes.pickFromGate(it, guestId) })
    }

    guestHint?.let { action ->
        app.yai.shells.vizo.GuestThemeDialog(tv.own.owntv.mobile.ui.nav.mobileVizoPalette(), guestId,
            onContinue = { guestHint = null; action() }, onDismiss = { guestHint = null })
    }

    menuFor?.let { p ->
        MobileBottomSheet(onDismissRequest = { menuFor = null }) {
            StageSheetHeader(title = p.name)
            StageMenuItem(
                label = stringResource(R.string.profiles_menu_enter),
                onClick = {
                    val target = p
                    menuFor = null
                    if (target.pinHash == null) enter(target) else pinFor = target
                },
                icon = MobileIcons.PlayArrow,
            )
            StageMenuItem(
                label = stringResource(R.string.profiles_menu_hide),
                onClick = {
                    val targetId = p.id
                    menuFor = null
                    vm.hideProfile(targetId)
                },
                icon = MobileIcons.VisibilityOff,
            )
            StageMenuItem(
                label = stringResource(R.string.common_delete),
                onClick = {
                    val target = p
                    menuFor = null
                    confirmDelete = target
                },
                icon = MobileIcons.Delete,
                danger = true,
            )
        }
    }

    confirmDelete?.let { p ->
        StageConfirmSheet(
            title = stringResource(R.string.profiles_delete_confirm_title, p.name),
            text = stringResource(R.string.profiles_delete_confirm_message),
            confirm = stringResource(R.string.common_delete),
            confirmIcon = MobileIcons.Delete,
            danger = true,
            onConfirm = {
                val target = p
                confirmDelete = null
                if (target.pinHash != null) {
                    pinForDelete = target
                } else {
                    vm.delete(target)
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }

    if (showTvOptimizer) {
        Dialog(
            onDismissRequest = { showTvOptimizer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            TvOptimizerScreen(onDismiss = { showTvOptimizer = false })
        }
    }

    pinForDelete?.let { locked ->
        ProfilePinSheet(
            profileName = locked.name,
            onSubmit = { pin ->
                if (vm.verifyPin(locked, pin)) {
                    pinForDelete = null
                    vm.delete(locked)
                    true
                } else false
            },
            onDismiss = { pinForDelete = null },
        )
    }

    pinFor?.let { locked ->
        ProfilePinSheet(
            profileName = locked.name,
            onSubmit = { pin ->
                vm.verifyPin(locked, pin).also { if (it) { pinFor = null; enter(locked) } }
            },
            onDismiss = {
                pinFor = null
                tv.own.owntv.core.settings.ResumeRequest.consume()
                tv.own.owntv.core.settings.AddSourceRequest.consume()
            },
        )
    }
    if (addProfile) {
        ProfileEditorSheet(
            initial = null,
            takenNames = profiles.map { it.name.lowercase() }.toSet(),
            onConfirm = { name, avatarId, isKids, pin, picture ->
                vm.create(name, avatarId, isKids, pin, fallbackName, picture)
            },
            onDismiss = { addProfile = false },
        )
    }
}

/** One person's tile: the 104 dp avatar (ringed when it is the current profile), the name, KIDS or 🔒 PIN. */
@Composable
private fun ProfileTile(profile: ProfileEntity, current: Boolean, isGuest: Boolean = false, onClick: () -> Unit) {
    val palette = LocalStagePalette.current
    val accent = stageAccent
    val interaction = remember { MutableInteractionSource() }
    val amber = androidx.compose.ui.graphics.Color(0xFFF59E0B)
    Column(Modifier.stageClickable(interaction, onClick, null), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.then(
                if (current) {
                    Modifier.drawBehind {
                        val r = size.minDimension / 2
                        val ringColor = if (isGuest) amber else accent.accent
                        drawCircle(ringColor.copy(alpha = 0.3f), r + 7.dp.toPx())
                        drawCircle(if (isGuest) amber else accent.focus, r + 3.dp.toPx())
                    }
                } else Modifier,
            ),
        ) {
            ShellAvatar(profile, onClick = null, diameter = AVATAR_SIZE)
        }
        Text(
            text = profile.name,
            style = stageText(15f, 700),
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
        when {
            isGuest -> StageTag(stringResource(R.string.profiles_guest_name), Modifier.padding(top = 4.dp), tone = StageTagTone.WARN)
            profile.isKids -> StageTag(stringResource(R.string.profiles_kids_badge), Modifier.padding(top = 4.dp))
            profile.pinHash != null -> StageTag(stringResource(R.string.profiles_pin), Modifier.padding(top = 4.dp), icon = MobileIcons.Lock)
        }
    }
}

/** The outlined circle with + and Add profile in the muted colour. */
@Composable
private fun AddProfileTile(onClick: () -> Unit, label: String = stringResource(R.string.profiles_add), icon: androidx.compose.ui.graphics.vector.ImageVector = MobileIcons.Add) {
    val palette = LocalStagePalette.current
    val interaction = remember { MutableInteractionSource() }
    Column(Modifier.stageClickable(interaction, onClick, null), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(AVATAR_SIZE)
                .clip(CircleShape)
                .drawBehind { drawCircle(palette.ink.copy(alpha = 0.2f), size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx())) },
            contentAlignment = Alignment.Center,
        ) {
            StageIcon(icon, 30.dp, palette.muted)
        }
        Text(
            text = label,
            style = stageText(15f, 700),
            color = palette.muted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

// Debug builds (the CI test APK) show the tile so the owner can check it on his TV; release builds only after that check.
internal val TV_OPTIMIZER_READY: Boolean = tv.own.owntv.mobile.BuildConfig.DEBUG

/**
 * Version and update state on «Кто смотрит?» (owner 16.11, as on the TV): which beta this is, whether a newer
 * one exists, and «Обновить сейчас» right here.
 */
@Composable
private fun GateVersionLine(modifier: Modifier = Modifier) {
    val manager = runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.update.UpdateManager>() }.getOrNull()
    val current = tv.own.owntv.mobile.BuildConfig.VERSION_NAME
    val state = manager?.state?.collectAsStateWithLifecycle()?.value
    var checkedOnce by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(manager) {
        if (!checkedOnce && manager?.state?.value == tv.own.owntv.core.update.UpdateManager.State.Idle) { checkedOnce = true; manager.check() }
    }
    var showWhatsNew by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val palette = tv.own.owntv.mobile.ui.stage.LocalStagePalette.current
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text("v$current", style = stageText(13f, 700), color = palette.text)
        val line = when (state) {
            tv.own.owntv.core.update.UpdateManager.State.Checking -> stringResource(tv.own.owntv.core.R.string.update_checking)
            tv.own.owntv.core.update.UpdateManager.State.UpToDate -> stringResource(tv.own.owntv.core.R.string.update_latest, current)
            is tv.own.owntv.core.update.UpdateManager.State.Downloading -> stringResource(tv.own.owntv.core.R.string.update_downloading, state.percent)
            is tv.own.owntv.core.update.UpdateManager.State.Available -> stringResource(tv.own.owntv.core.R.string.update_available_version, tv.own.owntv.core.update.UpdateManager.shown(state.info.version), tv.own.owntv.core.update.UpdateManager.shown(current))
            else -> null
        }
        line?.let { Text(it, style = stageText(11f, 500), color = palette.muted, textAlign = TextAlign.End) }
        tv.own.owntv.mobile.ui.stage.StageButton(
            text = stringResource(tv.own.owntv.core.R.string.update_check_now),
            onClick = { manager?.check() },
            modifier = Modifier.padding(top = 6.dp),
        )
        tv.own.owntv.mobile.ui.stage.StageButton(
            text = stringResource(tv.own.owntv.core.R.string.update_whats_new),
            onClick = { showWhatsNew = true },
            modifier = Modifier.padding(top = 6.dp),
        )
        if (showWhatsNew) tv.own.owntv.mobile.ui.screens.settings.UpdateSheet(onDismiss = { showWhatsNew = false }, checkOnOpen = true)
        if (state is tv.own.owntv.core.update.UpdateManager.State.Available) {
            tv.own.owntv.mobile.ui.stage.StageButton(
                text = stringResource(tv.own.owntv.core.R.string.update_now),
                onClick = { manager.downloadAndInstall() },
                style = tv.own.owntv.mobile.ui.stage.StageButtonStyle.PRIMARY,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private data object ShellSettingsTile
