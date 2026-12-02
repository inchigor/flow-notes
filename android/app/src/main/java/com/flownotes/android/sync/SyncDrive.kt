package com.flownotes.android.sync

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

private const val FILES = "https://www.googleapis.com/drive/v3/files"
private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
private val fileIdPattern = Regex("[A-Za-z0-9_-]{1,256}")

internal data class RemoteFile(val id: String, val name: String)
internal class SyncFailure(message: String, val retryable: Boolean = false, val unauthorized: Boolean = false) : Exception(message)

internal interface SyncStorage {
    fun list(prefix: String): List<RemoteFile>
    fun download(file: RemoteFile): ByteArray
    fun upload(name: String, data: ByteArray): String
}

internal class SyncDrive(private val token: String) : SyncStorage {
    override fun list(prefix: String): List<RemoteFile> {
        val result = mutableListOf<RemoteFile>()
        val pageTokens = mutableSetOf<String>()
        var page: String? = null
        do {
            val url = Uri.parse(FILES).buildUpon()
                .appendQueryParameter("spaces", "appDataFolder")
                .appendQueryParameter("q", "name contains '$prefix' and trashed = false")
                .appendQueryParameter("fields", "nextPageToken,files(id,name)")
                .appendQueryParameter("pageSize", "1000")
            page?.let { url.appendQueryParameter("pageToken", it) }
            val list = json(request(url.build().toString(), "list"))
            val files = list.optJSONArray("files") ?: JSONArray()
            for (i in 0 until files.length()) {
                val file = file(files.getJSONObject(i))
                if (!file.name.startsWith(prefix) || !operationIdPattern.matches(file.name.removePrefix(prefix))) {
                    throw SyncFailure("Unexpected file in sync vault")
                }
                result.add(file)
            }
            page = list.optString("nextPageToken").takeIf(String::isNotEmpty)
            if (page != null && !pageTokens.add(page)) throw SyncFailure("Drive repeated a page token")
        } while (page != null)
        return result
    }

    override fun download(file: RemoteFile): ByteArray {
        require(fileIdPattern.matches(file.id))
        return request("$FILES/${file.id}?alt=media", "download")
    }

    override fun upload(name: String, data: ByteArray): String {
        val boundary = "flownotes-${UUID.randomUUID()}"
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
        val head = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
        val body = head + data + "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val response = request("$UPLOAD?uploadType=multipart&fields=id%2Cname", "upload",
            "multipart/related; boundary=$boundary", body)
        val uploaded = file(json(response))
        if (uploaded.name != name) throw SyncFailure("Unexpected Drive upload metadata")
        return uploaded.id
    }

    private fun file(data: JSONObject): RemoteFile {
        val id = data.getString("id")
        if (!fileIdPattern.matches(id)) throw SyncFailure("Invalid Drive identifier")
        return RemoteFile(id, data.getString("name"))
    }

    private fun json(body: ByteArray) = JSONObject(body.decodeToString(throwOnInvalidSequence = true))

    private fun request(url: String, action: String, type: String? = null, body: ByteArray? = null): ByteArray {
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type)
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            if (status !in 200..299) {
                throw SyncFailure("Google Drive $action failed (HTTP $status)", status == 429 || status >= 500, status == 401)
            }
            return conn.inputStream.use { stream ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (data.size() + count > MAX_DOCUMENT + 29) throw SyncFailure("Drive response exceeds the size limit")
                    data.write(buffer, 0, count)
                }
                data.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}
