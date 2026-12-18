package tv.own.owntv.features.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.core.companion.CompanionController
import tv.own.owntv.core.companion.CompanionLink
import tv.own.owntv.core.companion.CompanionServerState
import tv.own.owntv.ui.components.StageCompanionStatus
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.theme.mpx

/**
 * "Enter from phone" for one text field: opens the LAN companion server in text mode, shows the QR and
 * PIN, and hands the line typed or pasted on the phone to [onText]. Owner 18.12 (п.236): a phone is
 * the quick way to put in a playlist, portal or guide address without the remote's keyboard.
 */
@Composable
fun RemoteTextDialog(
    fieldLabel: String,
    onText: (String) -> Unit,
    onDismiss: () -> Unit,
    companion: CompanionController = koinInject(),
) {
    val state by companion.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { companion.startForTextInput(CompanionLink.DEFAULT_PORT) }
    LaunchedEffect(Unit) { companion.textInputs.collect { text -> if (text.isNotBlank()) onText(text) } }
    DisposableEffect(Unit) { onDispose { companion.stop() } }
    val restart = { companion.startForTextInput(CompanionLink.DEFAULT_PORT) }
    StagePopup(
        onDismiss = onDismiss,
        title = fieldLabel,
        body = stringResource(R.string.companion_text_description),
        width = 820.mpx,
        buttons = {
            when (state) {
                is CompanionServerState.Failed, CompanionServerState.Locked ->
                    StageButton(stringResource(R.string.setup_try_again), onClick = restart, height = 56.mpx, textSize = 19)
                else -> Unit
            }
            StageButton(stringResource(R.string.common_cancel), onClick = onDismiss, height = 56.mpx, textSize = 19)
        },
    ) {
        StageCompanionStatus(state)
    }
}
