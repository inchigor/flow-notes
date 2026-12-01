package com.flownotes.android

import android.Manifest
import android.app.LocaleManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.flownotes.android.data.LocalPreferences
import com.flownotes.android.data.ThemeMode
import com.flownotes.android.reminder.ReminderCoordinator
import com.flownotes.android.ui.FlowNotesApp
import com.flownotes.android.ui.FlowNotesTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class Page { TIMELINE, SETTINGS, CAPTURE }

class MainActivity : ComponentActivity() {
    private val model by viewModels<NotesViewModel>()
    private val prefs by lazy { (application as FlowNotesApplication).preferences }
    private var page by mutableStateOf(Page.TIMELINE)
    private var focusNote by mutableStateOf<String?>(null)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshReminders()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocalPreferences(newBase).localizedContext())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            open(intent)
        } else {
            page = Page.valueOf(savedInstanceState.getString("page") ?: Page.TIMELINE.name)
            focusNote = savedInstanceState.getString("focus")
        }
        enableEdgeToEdge()
        setContent {
            val theme by model.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent)
                    else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(style, style)
            }
            FlowNotesTheme(dark) {
                FlowNotesApp(
                    model = model,
                    page = page,
                    focusNote = focusNote,
                    onFocusConsumed = { focusNote = null },
                    onSettings = { page = Page.SETTINGS },
                    onBack = ::closePage,
                    language = prefs.language,
                    onLanguage = ::setLanguage,
                    onAskForNotifications = ::askForNotifications,
                    onOpenNotificationSettings = ::openNotificationSettings,
                    onAllowExact = ::openExactAlarmSettings,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshReminders()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page.name)
        outState.putString("focus", focusNote)
        super.onSaveInstanceState(outState)
    }

    private fun open(incoming: Intent) {
        when (incoming.action) {
            ACTION_CAPTURE -> page = Page.CAPTURE
            Intent.ACTION_SEND -> if (incoming.type == "text/plain") {
                incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf(String::isNotBlank)
                    ?.let(model::appendToCapture)
                page = Page.CAPTURE
            }
            ACTION_VIEW_NOTE -> if (incoming.data?.scheme == NOTE_SCHEME) {
                focusNote = incoming.data?.schemeSpecificPart
                page = Page.TIMELINE
            }
            Intent.ACTION_MAIN -> page = Page.TIMELINE
        }
    }

    private fun closePage() {
        val wasCapture = page == Page.CAPTURE
        page = Page.TIMELINE
        if (wasCapture) moveTaskToBack(true)
    }

    private fun setLanguage(tag: String) {
        if (tag == prefs.language) return
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            prefs.setLegacyLanguage(tag)
            recreate()
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun openNotificationSettings() {
        val enabled = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val intent = if (enabled) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, ReminderCoordinator.CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            val target = Uri.fromParts("package", packageName, null)
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, target))
            } catch (_: ActivityNotFoundException) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target))
            }
        }
    }

    private fun refreshReminders() {
        lifecycleScope.launch {
            try {
                model.refreshReminders()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("FlowNotes", "Could not refresh reminders: ${error.javaClass.simpleName}")
            }
        }
    }

    companion object {
        const val ACTION_CAPTURE = "com.flownotes.android.CAPTURE"
        const val ACTION_VIEW_NOTE = "com.flownotes.android.VIEW_NOTE"
        const val NOTE_SCHEME = "flow-notes"
    }
}
