// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.mobile.ui.mip

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.mip.MipException
import tv.own.owntv.core.mip.MipService
import androidx.compose.ui.res.stringResource
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.mobile.R

private const val DEVICE = "Phone"

/** The only way into miptv: the login and password the operator created in the panel. */
@Composable
fun MipLoginScreen(modifier: Modifier = Modifier) {
    val mip: MipService = koinInject()
    val scope = rememberCoroutineScope()
    // Owner 28.11: the login and the password are remembered on the device — not typed again after «Выход».
    var login by remember { mutableStateOf(mip.savedLogin) }
    var password by remember { mutableStateOf(mip.savedPassword) }
    var error by remember { mutableStateOf<String?>(mip.takeLastError()) }
    var busy by remember { mutableStateOf(false) }
    val errEmpty = stringResource(CoreR.string.mip_err_empty)
    val errNetwork = stringResource(CoreR.string.mip_err_network)
    val errFailed = stringResource(CoreR.string.mip_err_failed)

    fun submit() {
        if (busy) return
        if (login.isBlank() || password.isBlank()) { error = errEmpty; return }
        busy = true; error = null
        scope.launch {
            runCatching { mip.login(login, password, (android.os.Build.MODEL ?: DEVICE).take(60)) }
                .onFailure {
                    error = if (it is MipException && it.network) errNetwork
                    else (it as? MipException)?.panelText?.ifBlank { null } ?: errFailed
                }
            busy = false
        }
    }

    Box(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.mip_logo), contentDescription = stringResource(CoreR.string.mip_app_name), modifier = Modifier.height(96.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            Text(stringResource(CoreR.string.mip_app_name), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(CoreR.string.mip_login_hint), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = login, onValueChange = { login = it.trim() }, singleLine = true,
                label = { Text(stringResource(CoreR.string.mip_login_label)) }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it }, singleLine = true,
                label = { Text(stringResource(CoreR.string.mip_password_label)) }, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = ::submit, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (busy) CoreR.string.mip_signing_in else CoreR.string.mip_sign_in))
            }
        }
        // Owner 28.11: the version and the update check (with the notes) on the sign-in screen, as in YAiPlayer.
        // Not while the keyboard is open: the logo moves up and the buttons would lie on it.
        val keyboard = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (!keyboard) tv.own.owntv.mobile.ui.profiles.GateVersionLine(
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 12.dp, end = 16.dp),
        )
    }
}

private fun Modifier.statusBarsPadding(): Modifier = this.then(Modifier.statusBarsPadding())
