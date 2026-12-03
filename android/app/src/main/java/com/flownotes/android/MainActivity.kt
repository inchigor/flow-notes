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
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.flownotes.android.data.DraftSlot
import com.flownotes.android.data.LocalPreferences
import com.flownotes.android.data.ThemeMode
import com.flownotes.android.reminder.ReminderCoordinator
import com.flownotes.android.ui.FlowNotesApp
import com.flownotes.android.ui.FlowNotesTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class Page { TIMELINE, SETTINGS, CAPTURE }

class MainActivity : ComponentActivity() {
    private val model by viewModels<NotesViewModel>()
    private val prefs by lazy { (application as FlowNotesApplication).preferences }
    private var page by mutableStateOf(Page.TIMELINE)
    private var focusNote by mutableStateOf<String?>(null)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshReminders()
    }

    private var cameraFile: String? = null
    private var cameraSlot: DraftSlot? = null
    private var pickerSlot: DraftSlot? = null
    private var imageSaves by mutableIntStateOf(0)
    private val savingImage get() = imageSaves > 0
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraFile?.let { File(captureDir(), it) }
        val slot = cameraSlot
        cameraFile = null
        cameraSlot = null
        if (file != null && slot != null && success) {
            saveImages(listOf(captureUri(file)), slot, onFinished = { file.delete() })
        } else {
            file?.delete()
        }
    }
    private val gallery = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val slot = pickerSlot
        pickerSlot = null
        if (uri != null && slot != null) saveImages(listOf(uri), slot)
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
            cameraFile = savedInstanceState.getString("cameraFile")
            cameraSlot = savedInstanceState.getString("cameraSlot")?.let(DraftSlot::valueOf)
            pickerSlot = savedInstanceState.getString("pickerSlot")?.let(DraftSlot::valueOf)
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
                    onCamera = ::takePhoto,
                    onGallery = ::pickPhoto,
                    savingImage = savingImage,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.sync.opened()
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
        outState.putString("cameraFile", cameraFile)
        outState.putString("cameraSlot", cameraSlot?.name)
        outState.putString("pickerSlot", pickerSlot?.name)
        super.onSaveInstanceState(outState)
    }

    private fun open(incoming: Intent) {
        when (incoming.action) {
            ACTION_CAPTURE -> page = Page.CAPTURE
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                if (incoming.type == "text/plain" && incoming.action == Intent.ACTION_SEND) {
                    incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf(String::isNotBlank)
                        ?.let(model::appendToCapture)
                    page = Page.CAPTURE
                } else if (incoming.type?.startsWith("image/") == true) {
                    val photos = runCatching { sharedImages(incoming) }.getOrElse {
                        imageError()
                        emptyList()
                    }
                    if (photos.isNotEmpty()) {
                        val caption = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                        saveImages(photos, caption = caption)
                    }
                }
            }
            ACTION_VIEW_NOTE -> if (incoming.data?.scheme == NOTE_SCHEME) {
                focusNote = incoming.data?.schemeSpecificPart
                page = Page.TIMELINE
            }
            Intent.ACTION_MAIN -> page = Page.TIMELINE
        }
    }

    private fun draftSlot() = if (page == Page.CAPTURE) DraftSlot.CAPTURE else DraftSlot.TIMELINE

    private fun captureDir() = File(cacheDir, "camera")
    private fun captureUri(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.camera", file)

    private fun takePhoto() {
        if (savingImage || cameraFile != null) return
        val directory = captureDir()
        directory.mkdirs()
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        directory.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
        val file = File(directory, "${UUID.randomUUID()}.jpg")
        try {
            check(file.createNewFile())
            cameraFile = file.name
            cameraSlot = draftSlot()
            camera.launch(captureUri(file))
        } catch (_: Exception) {
            cameraFile = null
            cameraSlot = null
            file.delete()
            imageError()
        }
    }

    private fun pickPhoto() {
        if (savingImage || pickerSlot != null) return
        pickerSlot = draftSlot()
        try {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            pickerSlot = null
            imageError()
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedImages(incoming: Intent): List<Uri> {
        val extras = if (incoming.action == Intent.ACTION_SEND_MULTIPLE) {
            if (Build.VERSION.SDK_INT >= 33) incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else {
            val uri = if (Build.VERSION.SDK_INT >= 33) incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            listOfNotNull(uri)
        }
        val clips = incoming.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
        return (extras + clips).distinct().filter { it.scheme == "content" }
    }

    private fun saveImages(
        photos: List<Uri>, slot: DraftSlot? = null, caption: String? = null, onFinished: () -> Unit = {},
    ) {
        lifecycleScope.launch {
            imageSaves += 1
            try {
                for ((index, photo) in photos.withIndex()) {
                    try {
                        val id = model.saveImage(slot, photo, caption.takeIf { index == 0 })
                        if (slot == DraftSlot.CAPTURE && page == Page.CAPTURE) closePage()
                        else {
                            focusNote = id
                            page = Page.TIMELINE
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        imageError()
                    }
                }
            } finally {
                imageSaves -= 1
                onFinished()
            }
        }
    }

    private fun imageError() {
        android.widget.Toast.makeText(this, R.string.image_save_error, android.widget.Toast.LENGTH_SHORT).show()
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
