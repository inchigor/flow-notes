package com.flownotes.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flownotes.android.NotesViewModel
import com.flownotes.android.R
import com.flownotes.android.data.ThemeMode
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun SettingsScreen(
    model: NotesViewModel,
    language: String,
    onLanguage: (String) -> Unit,
    onBack: () -> Unit,
    onAskForNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onAllowExact: () -> Unit,
    message: (String) -> Unit,
) {
    val theme by model.theme.collectAsStateWithLifecycle()
    val access by model.reminderAccess.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                try {
                    perform(context, message, R.string.import_error) {
                        val result = model.import(uri)
                        message(context.getString(R.string.import_result, result.added, result.skipped))
                    }
                } finally {
                    busy = false
                }
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                try {
                    perform(context, message, R.string.export_error) {
                        message(context.getString(R.string.export_result, model.export(uri)))
                    }
                } finally {
                    busy = false
                }
            }
        }
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                try {
                    perform(context, message, R.string.export_error) {
                        message(context.getString(R.string.export_result, model.export(uri, includeImages = true)))
                    }
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.settings), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            SettingsGroup(stringResource(R.string.appearance)) {
                val themes = listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                    ThemeMode.LIGHT to stringResource(R.string.theme_light),
                    ThemeMode.DARK to stringResource(R.string.theme_dark),
                )
                val languages = listOf(
                    "" to stringResource(R.string.theme_system),
                    "en" to stringResource(R.string.language_en),
                    "ru" to stringResource(R.string.language_ru),
                )
                ChoiceRow(stringResource(R.string.theme), theme, themes, model::setTheme)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ChoiceRow(stringResource(R.string.language), language.substringBefore(','), languages, onLanguage)
            }

            SettingsGroup(stringResource(R.string.reminders)) {
                val description = when {
                    !access.notifications -> R.string.notifications_off
                    access.exact -> R.string.reminders_exact
                    else -> R.string.reminders_approximate
                }
                SettingsDescription(stringResource(description))
                if (!access.notifications) {
                    TextButton(onAskForNotifications, Modifier.padding(start = 4.dp)) {
                        Text(stringResource(R.string.enable_notifications))
                    }
                }
                if (access.notifications && !access.exact) {
                    TextButton(onAllowExact, Modifier.padding(start = 4.dp)) {
                        Text(stringResource(R.string.enable_exact))
                    }
                }
                TextButton(onOpenNotificationSettings, Modifier.padding(start = 4.dp)) {
                    Text(stringResource(R.string.notification_settings))
                }
                if (access.notifications) {
                    TextButton(
                        onClick = {
                            message(context.getString(
                                if (model.testNotification()) R.string.test_sent else R.string.notifications_off,
                            ))
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.test_notification)) }
                }
            }

            SyncSettings(model.sync, message)

            SettingsGroup(stringResource(R.string.data)) {
                SettingsDescription(stringResource(R.string.export_details))
                TextButton(
                    onClick = { import.launch(arrayOf("*/*")) },
                    modifier = Modifier.padding(start = 4.dp),
                    enabled = !busy,
                ) { Text(stringResource(R.string.import_json)) }
                TextButton(
                    onClick = { export.launch("flow-notes-${LocalDate.now()}.json") },
                    modifier = Modifier.padding(start = 4.dp),
                    enabled = !busy,
                ) { Text(stringResource(R.string.export_json)) }
                TextButton(
                    onClick = { exportBackup.launch("flow-notes-backup-${LocalDate.now()}.zip") },
                    enabled = !busy,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(stringResource(R.string.export_images)) }
            }

            AboutSettings(message)
        }
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, Modifier.padding(start = 3.dp), style = MaterialTheme.typography.titleMedium)
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { content() }
        }
    }
}

@Composable
internal fun SettingsDescription(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun <T> ChoiceRow(label: String, selected: T, choices: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(
                choices.find { it.first == selected }?.second ?: choices.first().second,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (value, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}
