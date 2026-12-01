package com.flownotes.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.flownotes.android.R
import com.flownotes.android.data.Note
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

private enum class PickStep { OPTIONS, DATE, TIME }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderDialogs(note: Note, onClose: () -> Unit, onSave: (Long?) -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val now = remember { ZonedDateTime.now(zone) }
    val initial = remember(note.pendingReminder) {
        val pending = note.pendingReminder?.let { Instant.ofEpochMilli(it).atZone(zone) }
        pending?.takeIf { it.isAfter(now) } ?: now.plusMinutes(5)
    }
    var step by rememberSaveable { mutableStateOf(PickStep.OPTIONS) }
    var day by rememberSaveable { mutableLongStateOf(initial.toLocalDate().toEpochDay()) }
    when (step) {
        PickStep.OPTIONS -> AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.reminder_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    note.pendingReminder?.let { Text(dateTimeLabel(context, locale, it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    TextButton({ onSave(System.currentTimeMillis() + 600_000L) }) { Text(stringResource(R.string.in_ten_minutes)) }
                    TextButton({ onSave(System.currentTimeMillis() + 3_600_000L) }) { Text(stringResource(R.string.in_one_hour)) }
                    TextButton({
                        onSave(LocalDate.now(zone).plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli())
                    }) { Text(stringResource(R.string.tomorrow_morning)) }
                    TextButton({ step = PickStep.DATE }) { Text(stringResource(R.string.pick_date_time)) }
                    if (note.pendingReminder != null) {
                        TextButton({ onSave(null) }) {
                            Text(stringResource(R.string.remove_reminder), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        )

        PickStep.DATE -> {
            val todayUtc = LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val date = rememberDatePickerState(
                initialSelectedDateMillis = LocalDate.ofEpochDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                selectableDates = remember(todayUtc) {
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayUtc
                    }
                },
            )
            DatePickerDialog(
                onDismissRequest = { step = PickStep.OPTIONS },
                confirmButton = {
                    TextButton(
                        onClick = {
                            date.selectedDateMillis?.let {
                                day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                                step = PickStep.TIME
                            }
                        },
                        enabled = date.selectedDateMillis != null,
                    ) { Text(stringResource(R.string.done)) }
                },
                dismissButton = { TextButton({ step = PickStep.OPTIONS }) { Text(stringResource(R.string.back)) } },
            ) { DatePicker(date, Modifier.verticalScroll(rememberScrollState())) }
        }

        PickStep.TIME -> {
            val time = rememberTimePickerState(
                initialHour = initial.hour,
                initialMinute = initial.minute,
                is24Hour = android.text.format.DateFormat.is24HourFormat(context),
            )
            var invalid by rememberSaveable { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { step = PickStep.DATE },
                title = { Text(stringResource(R.string.reminder_title)) },
                text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                        TimePicker(time)
                        if (invalid) Text(stringResource(R.string.reminder_past), color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    TextButton({
                        val at = LocalDate.ofEpochDay(day).atTime(LocalTime.of(time.hour, time.minute))
                            .atZone(zone).toInstant().toEpochMilli()
                        invalid = at <= System.currentTimeMillis()
                        if (!invalid) onSave(at)
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton({ step = PickStep.DATE }) { Text(stringResource(R.string.back)) } },
            )
        }
    }
}
