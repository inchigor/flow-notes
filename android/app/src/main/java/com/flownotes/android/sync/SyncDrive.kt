package com.flownotes.android.sync

import android.net.Uri
import com.flownotes.android.data.MAX_IMAGE
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

private const val FILES = "https://www.googleapis.com/drive/v3/files"
private const val MULTIPART_LIMIT = 5_000_000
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
        val limit = if (file.name.startsWith("fnb1-")) MAX_IMAGE else MAX_DOCUMENT
        return request("$FILES/${file.id}?alt=media", "download", limit = limit)
    }

    override fun upload(name: String, data: ByteArray): String {
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
        val isImage = name.startsWith("fnb1-") || name.startsWith("fni1-")
        val response = if (isImage && data.size > MULTIPART_LIMIT) {
            uploadLarge(metadata, data)
        } else {
            val boundary = "flownotes-${UUID.randomUUID()}"
            val head = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
                "--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
            val body = listOf(head, data, "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            request("$UPLOAD?uploadType=multipart&fields=id%2Cname", "upload", "multipart/related; boundary=$boundary", body)
        }
        val uploaded = file(json(response))
        if (uploaded.name != name) throw SyncFailure("Unexpected Drive upload metadata")
        return uploaded.id
    }

    private fun uploadLarge(metadata: JSONObject, data: ByteArray): ByteArray {
        val conn = connection("$UPLOAD?uploadType=resumable&fields=id%2Cname")
        val session = try {
            conn.setRequestProperty("X-Upload-Content-Type", "application/octet-stream")
            conn.setRequestProperty("X-Upload-Content-Length", data.size.toString())
            write(conn, "POST", "application/json; charset=UTF-8", listOf(metadata.toString().toByteArray(Charsets.UTF_8)))
            checkStatus(conn, "start upload")
            val location = conn.getHeaderField("Location") ?: throw SyncFailure("Missing Drive upload session")
            val uri = URI(location)
            val hasUploadId = uri.rawQuery?.split('&')?.any {
                it.startsWith("upload_id=") && it.length > "upload_id=".length
            } == true
            if (uri.scheme != "https" || uri.host != "www.googleapis.com" || uri.port !in setOf(-1, 443) ||
                uri.userInfo != null || uri.fragment != null || uri.rawPath != "/upload/drive/v3/files" ||
                !hasUploadId
            ) throw SyncFailure("Invalid Drive upload session")
            location
        } finally {
            conn.disconnect()
        }
        // A failed PUT leaves the note queued. On retry the original may
        // already be listed if Drive finished the upload before losing the response.
        return request(session, "upload", "application/octet-stream", listOf(data), method = "PUT")
    }

    private fun file(data: JSONObject): RemoteFile {
        val id = data.getString("id")
        if (!fileIdPattern.matches(id)) throw SyncFailure("Invalid Drive identifier")
        return RemoteFile(id, data.getString("name"))
    }

    private fun json(body: ByteArray) = JSONObject(body.decodeToString(throwOnInvalidSequence = true))

    private fun connection(url: String): HttpsURLConnection = (URL(url).openConnection() as HttpsURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("Authorization", "Bearer $token")
    }

    private fun write(conn: HttpsURLConnection, method: String, type: String?, body: List<ByteArray>) {
        conn.requestMethod = method
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", type)
        conn.setFixedLengthStreamingMode(body.sumOf { it.size })
        conn.outputStream.use { output -> body.forEach(output::write) }
    }

    private fun checkStatus(conn: HttpsURLConnection, action: String) {
        val status = conn.responseCode
        if (status !in 200..299) {
            throw SyncFailure("Google Drive $action failed (HTTP $status)", status == 429 || status >= 500, status == 401)
        }
    }

    private fun request(
        url: String, action: String, type: String? = null, body: List<ByteArray>? = null,
        limit: Int = MAX_DOCUMENT, method: String = "POST",
    ): ByteArray {
        val conn = connection(url)
        try {
            if (body != null) write(conn, method, type, body)
            checkStatus(conn, action)
            return conn.inputStream.use { stream ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (data.size() + count > limit + 29) throw SyncFailure("Drive response exceeds the size limit")
                    data.write(buffer, 0, count)
                }
                data.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}
