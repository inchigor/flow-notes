package com.flownotes.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flownotes.android.NotesViewModel
import com.flownotes.android.R
import com.flownotes.android.data.ThemeMode
import com.flownotes.android.reminder.ReminderAccess
import com.flownotes.android.sync.SyncStatus
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

private enum class SettingsCategory(val title: Int) {
    APPEARANCE(R.string.appearance),
    REMINDERS(R.string.reminders),
    SYNC(R.string.sync_title),
    DATA(R.string.data),
    ABOUT(R.string.about_title),
}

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

    val themes = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.theme_system),
        ThemeMode.LIGHT to stringResource(R.string.theme_light),
        ThemeMode.DARK to stringResource(R.string.theme_dark),
    )
    var category by rememberSaveable { mutableStateOf<SettingsCategory?>(null) }
    val showCategories = { category = null }
    BackHandler(enabled = category != null, onBack = showCategories)
    val listScroll = rememberScrollState()

    Column(Modifier.fillMaxSize()) {
        PageHeader(
            stringResource(category?.title ?: R.string.settings),
            if (category == null) onBack else showCategories,
        )
        val scroll = if (category == null) listScroll else rememberScrollState()
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp)) {
            when (category) {
                null -> {
                    val sync by model.sync.status.collectAsStateWithLifecycle()
                    CategoryList(themes.first { it.first == theme }.second, access, sync) { category = it }
                }
                SettingsCategory.APPEARANCE -> SettingsCard {
                    val languages = listOf(
                        "" to stringResource(R.string.theme_system),
                        "en" to stringResource(R.string.language_en),
                        "ru" to stringResource(R.string.language_ru),
                    )
                    ChoiceRow(stringResource(R.string.theme), theme, themes, model::setTheme)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    ChoiceRow(stringResource(R.string.language), language.substringBefore(','), languages, onLanguage)
                }

                SettingsCategory.REMINDERS -> SettingsCard {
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

                SettingsCategory.SYNC -> SyncSettings(model.sync, message)

                SettingsCategory.DATA -> SettingsCard {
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

                SettingsCategory.ABOUT -> AboutSettings(message)
            }
        }
    }
}

@Composable
private fun CategoryList(theme: String, access: ReminderAccess, sync: SyncStatus, onOpen: (SettingsCategory) -> Unit) {
    SettingsCard {
        SettingsCategory.entries.forEachIndexed { index, category ->
            if (index > 0) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            val summary = when (category) {
                SettingsCategory.APPEARANCE -> stringResource(R.string.settings_theme, theme)
                SettingsCategory.REMINDERS -> stringResource(
                    when {
                        !access.notifications -> R.string.settings_notifications_off
                        access.exact -> R.string.settings_exact
                        else -> R.string.settings_approximate
                    },
                )
                SettingsCategory.SYNC -> syncSummary(sync)
                SettingsCategory.DATA -> stringResource(R.string.settings_data)
                SettingsCategory.ABOUT -> stringResource(R.string.about_version, appVersionName())
            }
            Row(
                Modifier.settingsRow(stringResource(R.string.settings_open_category), summary) { onOpen(category) },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(category.title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        summary,
                        Modifier.clearAndSetSemantics {},
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun syncSummary(sync: SyncStatus): String {
    val state = stringResource(
        when {
            sync.busy -> R.string.sync_running
            sync.enabled -> R.string.settings_sync_on
            sync.linked -> R.string.settings_sync_paused
            else -> R.string.settings_sync_off
        },
    )
    val last = sync.lastSuccess ?: return state
    val locale = LocalConfiguration.current.locales[0]
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(last))
    return stringResource(R.string.settings_sync_last, state, date)
}

private fun Modifier.settingsRow(action: String, value: String, onClick: () -> Unit) =
    fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { stateDescription = value }
        .padding(horizontal = 16.dp, vertical = 14.dp)

@Composable
internal fun SettingsCard(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { content() }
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
    val current = choices.find { it.first == selected }?.second ?: choices.first().second
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.settingsRow(stringResource(R.string.settings_choose_value), current) { expanded = true },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(
                current,
                Modifier.clearAndSetSemantics {},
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
