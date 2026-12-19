package com.flownotes.android.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flownotes.android.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val WEBSITE = "https://inchigor.com/flow-notes/"
private val aboutLinks = listOf(
    R.string.about_site to WEBSITE,
    R.string.about_source to FLOW_NOTES_REPOSITORY,
    R.string.about_changes to "$FLOW_NOTES_REPOSITORY/blob/main/docs/android/CHANGELOG.md",
    R.string.about_issues to "$FLOW_NOTES_REPOSITORY/issues/new",
    R.string.about_privacy to "${WEBSITE}privacy/",
    R.string.about_license to "$FLOW_NOTES_REPOSITORY/blob/main/LICENSE",
    R.string.about_star to FLOW_NOTES_REPOSITORY,
    R.string.about_support to "https://inchigor.com/support/",
)

@Composable
internal fun appVersionName(): String {
    val context = LocalContext.current
    return remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
}

@Composable
internal fun AboutSettings(message: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = appVersionName()
    var guideOpen by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<AppVersion?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }

    fun open(url: String) {
        try {
            context.startActivity(browserIntent(Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            message(context.getString(R.string.about_link_error))
        }
    }

    SettingsCard {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.flow_mark), null, Modifier.size(36.dp))
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.about_version, version), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.about_free), style = MaterialTheme.typography.bodySmall)
            }
        }
        AboutButton(stringResource(R.string.about_guide)) { guideOpen = true }
        for ((label, url) in aboutLinks) {
            AboutButton(stringResource(label)) { open(url) }
        }
        AboutButton(stringResource(R.string.about_check), enabled = !checking) {
            checking = true
            update = null
            status = R.string.about_checking
            scope.launch {
                try {
                    update = checkForAndroidUpdate(version)
                    status = if (update == null) R.string.about_current else null
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    status = R.string.about_check_error
                } finally {
                    checking = false
                }
            }
        }
        status?.let { SettingsDescription(stringResource(it)) }
        update?.let { release ->
            SettingsDescription(stringResource(R.string.about_available, release.toString()))
            AboutButton(stringResource(R.string.about_release)) {
                open("$FLOW_NOTES_REPOSITORY/releases/tag/android-v$release")
            }
        }
        SettingsDescription(stringResource(R.string.about_credits))
    }

    if (guideOpen) UserGuide { guideOpen = false }
}

@Composable
private fun AboutButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(start = 4.dp), enabled = enabled) {
        Text(label)
    }
}

@Composable
private fun UserGuide(onClose: () -> Unit) {
    val language = if (LocalConfiguration.current.locales[0].language == "ru") "ru" else "en"
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                PageHeader(stringResource(R.string.about_guide), onClose)
                AndroidView(
                    modifier = Modifier.weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            settings.blockNetworkLoads = true
                            settings.allowContentAccess = false
                            settings.allowFileAccess = false
                            loadUrl("file:///android_asset/index.html#$language")
                        }
                    },
                    onRelease = WebView::destroy,
                )
            }
        }
    }
}
