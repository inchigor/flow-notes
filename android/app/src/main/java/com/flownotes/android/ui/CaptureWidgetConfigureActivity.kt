package com.flownotes.android.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.flownotes.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CaptureWidgetConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // The launcher owns the pending ID and releases it on a canceled placement.
        setResult(RESULT_CANCELED, result)
        val manager = AppWidgetManager.getInstance(this)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID ||
            manager.getAppWidgetInfo(id)?.provider != ComponentName(this, CaptureWidgetProvider::class.java)
        ) {
            finish()
            return
        }

        setContent {
            var choice by rememberSaveable { mutableStateOf(CaptureWidgetProvider.appearance(this, id)) }
            var saving by remember { mutableStateOf(false) }
            var failed by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            FlowNotesTheme(isSystemInDarkTheme()) {
                AlertDialog(
                    onDismissRequest = { if (!saving) finish() },
                    title = { Text(stringResource(R.string.capture_widget_appearance)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                            for (option in WidgetAppearance.entries) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .selectable(choice == option, enabled = !saving, role = Role.RadioButton) {
                                            choice = option
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = choice == option, onClick = null)
                                    Text(stringResource(option.label), Modifier.padding(start = 16.dp))
                                }
                            }
                            if (failed) Text(stringResource(R.string.save_error), color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(enabled = !saving, onClick = { finish() }) { Text(stringResource(R.string.cancel)) }
                    },
                    confirmButton = {
                        Button(enabled = !saving, onClick = {
                            saving = true
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    CaptureWidgetProvider.saveAppearance(applicationContext, id, choice)
                                }
                                if (saved) {
                                    CaptureWidgetProvider.update(applicationContext, manager, id)
                                    setResult(RESULT_OK, result)
                                    finish()
                                } else {
                                    failed = true
                                    saving = false
                                }
                            }
                        }) { Text(stringResource(R.string.save)) }
                    },
                )
            }
        }
    }
}
