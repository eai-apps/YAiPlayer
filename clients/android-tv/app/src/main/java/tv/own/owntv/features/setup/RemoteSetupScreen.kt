package tv.own.owntv.features.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import app.yai.shells.vizo.VizoPhoneEntry
import kotlinx.coroutines.flow.Flow
import tv.own.owntv.R
import tv.own.owntv.core.companion.CompanionLink
import tv.own.owntv.core.companion.CompanionPayload
import tv.own.owntv.core.companion.CompanionServerState
import tv.own.owntv.features.shell.tvVizoPalette
import tv.own.owntv.ui.components.companionLockedText
import tv.own.owntv.ui.components.displayText

/**
 * Add a source › From your phone: the small LAN web server starts as the page opens;
 * the panel shows the QR, the address and the PIN. A submission hands off to the Type it here
 * form, pre-filled, where the user presses Start import ([onPayloadReceived]). New PIN restarts the server
 * with a fresh PIN. The listener stops when this page leaves composition.
 *
 * Editing a playlist uses the same page with its own [note]; the submission then
 * pre-fills the edit form, where the user presses Save.
 */
@Composable
fun RemoteSetupScreen(
    state: CompanionServerState,
    payloads: Flow<CompanionPayload>,
    onStartListener: (port: Int) -> Unit,
    onStopListener: () -> Unit,
    onPayloadReceived: (CompanionPayload) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    note: String = stringResource(tv.own.owntv.core.R.string.add_simple_phone),
) {
    LaunchedEffect(Unit) { if (state == CompanionServerState.Idle) onStartListener(CompanionLink.DEFAULT_PORT) }
    // A submission hands off to the form; the host navigates away (which stops the server).
    LaunchedEffect(payloads) { payloads.collect(onPayloadReceived) }
    DisposableEffect(Unit) { onDispose { onStopListener() } }

    val (line, problem) = when (state) {
        CompanionServerState.Idle, CompanionServerState.Starting -> stringResource(R.string.setup_opening) to false
        is CompanionServerState.Listening -> stringResource(R.string.settings_remote_nothing_yet) to false
        is CompanionServerState.Failed -> state.failure.displayText() to true
        CompanionServerState.Locked -> companionLockedText() to true
    }
    val listening = state as? CompanionServerState.Listening
    // Owner 26.12 (п.352–354): one big code instead of a settings page with a small one.
    VizoPhoneEntry(
        palette = tvVizoPalette(),
        qr = remember(listening?.qr) { listening?.qr?.asImageBitmap() },
        urls = listening?.urls.orEmpty(),
        pin = listening?.pin,
        text = note,
        state = line,
        problem = problem,
        // Restarting mints a fresh PIN — also the way out of a failed or locked server.
        onNewCode = { onStopListener(); onStartListener(CompanionLink.DEFAULT_PORT) },
        onBack = onBack,
        modifier = modifier,
    )
}
