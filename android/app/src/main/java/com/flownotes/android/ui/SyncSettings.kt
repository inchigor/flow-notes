package com.flownotes.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flownotes.android.R
import com.flownotes.android.sync.SyncManager
import com.flownotes.android.sync.SyncSetup
import com.flownotes.android.sync.syncAuthorization
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SyncSettings(manager: SyncManager, message: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by manager.status.collectAsStateWithLifecycle()
    var setup by remember { mutableStateOf<SyncSetup?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var join by remember { mutableStateOf(false) }
    var shownKey by remember { mutableStateOf<String?>(null) }

    fun launchAction(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message(context.getString(R.string.sync_error))
            }
        }
    }

    fun consume(authorization: AuthorizationResult) {
        val mode = setup ?: return
        val entered = keyInput.takeIf { mode == SyncSetup.JOIN }
        setup = null
        keyInput = ""
        launchAction {
            manager.configure(mode, entered, authorization)
            if (mode == SyncSetup.NEW) shownKey = manager.recoveryKey()
        }
    }

    fun authFailed() {
        setup = null
        keyInput = ""
        message(context.getString(R.string.sync_auth_error))
    }

    val authorizationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        try {
            consume(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data))
        } catch (_: Exception) {
            authFailed()
        }
    }

    fun authorize(mode: SyncSetup) {
        setup = mode
        Identity.getAuthorizationClient(context).authorize(syncAuthorization(selectAccount = true))
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pending = result.pendingIntent
                    if (pending == null) authFailed()
                    else authorizationLauncher.launch(IntentSenderRequest.Builder(pending).build())
                } else {
                    consume(result)
                }
            }
            .addOnFailureListener { authFailed() }
    }

    SettingsGroup(stringResource(R.string.sync_title)) {
        SettingsDescription(stringResource(R.string.sync_description))
        SettingsDescription(stringResource(
            when {
                status.busy -> R.string.sync_running
                status.enabled -> R.string.sync_enabled
                status.linked -> R.string.sync_paused
                else -> R.string.sync_off
            },
        ))
        status.lastSuccess?.let {
            SettingsDescription(stringResource(R.string.sync_last, DateFormat.getDateTimeInstance().format(Date(it))))
        }
        status.error?.let { SettingsDescription(it) }
        val available = !status.busy && setup == null
        if (!status.linked) {
            TextButton({ authorize(SyncSetup.NEW) }, enabled = available) {
                Text(stringResource(R.string.sync_create))
            }
            TextButton({ join = true }, enabled = available) {
                Text(stringResource(R.string.sync_join))
            }
        } else {
            if (status.enabled) {
                TextButton({ launchAction { manager.syncNow() } }, enabled = available) {
                    Text(stringResource(R.string.sync_now))
                }
            }
            TextButton({ launchAction { manager.setEnabled(!status.enabled) } }, enabled = available) {
                Text(stringResource(if (status.enabled) R.string.sync_pause else R.string.sync_resume))
            }
            TextButton({ launchAction { shownKey = manager.recoveryKey() } }, enabled = available) {
                Text(stringResource(R.string.sync_show_key))
            }
            TextButton({ authorize(SyncSetup.RECONNECT) }, enabled = available) {
                Text(stringResource(R.string.sync_reconnect))
            }
        }
    }

    if (join) {
        AlertDialog(
            onDismissRequest = { join = false; keyInput = "" },
            title = { Text(stringResource(R.string.sync_join)) },
            text = {
                Column {
                    Text(stringResource(R.string.sync_same_account))
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        label = { Text(stringResource(R.string.sync_key)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { join = false; authorize(SyncSetup.JOIN) },
                    enabled = keyInput.isNotBlank(),
                ) { Text(stringResource(R.string.sync_join)) }
            },
            dismissButton = {
                TextButton({ join = false; keyInput = "" }) { Text(stringResource(android.R.string.cancel)) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }

    shownKey?.let { key ->
        AlertDialog(
            onDismissRequest = { shownKey = null },
            title = { Text(stringResource(R.string.sync_key)) },
            text = {
                Column {
                    Text(stringResource(R.string.sync_key_description))
                    SelectionContainer { Text(key, Modifier.padding(top = 12.dp)) }
                }
            },
            confirmButton = {
                TextButton({ shownKey = null }) { Text(stringResource(android.R.string.ok)) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
