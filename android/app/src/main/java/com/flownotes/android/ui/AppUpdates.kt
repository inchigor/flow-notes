package com.flownotes.android.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal const val FLOW_NOTES_REPOSITORY = "https://github.com/inchigor/flow-notes"
private const val RELEASES = "https://api.github.com/repos/inchigor/flow-notes/releases"
private const val PAGE_SIZE = 30
private val stableVersion = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")

internal data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        fun parse(text: String): AppVersion? {
            val match = stableVersion.matchEntire(text) ?: return null
            val (major, minor, patch) = match.destructured
            return AppVersion(
                major.toIntOrNull() ?: return null,
                minor.toIntOrNull() ?: return null,
                patch.toIntOrNull() ?: return null,
            )
        }
    }
}

internal fun newestAndroidRelease(releases: JSONArray): AppVersion? =
    (0 until releases.length()).asSequence().map(releases::getJSONObject).mapNotNull { release ->
        val tag = release.getString("tag_name")
        if (release.getBoolean("draft") || release.getBoolean("prerelease") || !tag.startsWith("android-v")) {
            null
        } else {
            AppVersion.parse(tag.removePrefix("android-v"))
        }
    }.maxOrNull()

internal suspend fun checkForAndroidUpdate(current: String): AppVersion? = withContext(Dispatchers.IO) {
    val installed = requireNotNull(AppVersion.parse(current))
    var latest = installed
    for (page in 1..10) {
        val connection = URI("$RELEASES?per_page=$PAGE_SIZE&page=$page")
            .toURL().openConnection() as HttpsURLConnection
        val releases = try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Flow Notes/$current")
            check(connection.responseCode == HttpsURLConnection.HTTP_OK)
            val limit = 2 * 1024 * 1024
            val body = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var read = input.read(buffer)
                while (read != -1) {
                    check(output.size() + read <= limit)
                    output.write(buffer, 0, read)
                    read = input.read(buffer)
                }
                output.toString(Charsets.UTF_8.name())
            }
            JSONArray(body)
        } finally {
            connection.disconnect()
        }
        latest = maxOf(latest, newestAndroidRelease(releases) ?: installed)
        if (releases.length() < PAGE_SIZE) return@withContext latest.takeIf { it > installed }
    }
    error("GitHub Releases page limit reached")
}
