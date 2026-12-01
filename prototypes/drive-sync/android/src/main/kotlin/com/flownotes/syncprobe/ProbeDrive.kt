package com.flownotes.syncprobe

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
private val driveIdPattern = Regex("[A-Za-z0-9_-]{1,256}")

internal class DriveHttpException(val operation: String, val status: Int) :
    Exception("Drive $operation HTTP $status")

internal class ProbeDrive(private val token: String, private val runId: UUID) {
    fun verify(writer: Writer): Boolean {
        val id = find(writer) ?: return false
        val raw = request("$FILES_URL/$id?alt=media", "download")
        verifyDocument(JSONObject(raw), runId, writer)
        return true
    }

    fun writeAndroidReply() {
        if (verify(Writer.ANDROID)) return
        val name = fileName(runId, Writer.ANDROID)
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
        val document = probeDocument(runId, Writer.ANDROID)
        val boundary = "probe-${UUID.randomUUID()}"
        val body = (
            "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$document\r\n" +
            "--$boundary--\r\n"
        ).toByteArray(Charsets.UTF_8)
        val url = "$UPLOAD_URL?uploadType=multipart&fields=id%2Cname"
        val response = request(url, "upload", "multipart/related; boundary=$boundary", body)
        checkFile(JSONObject(response), name)
    }

    private fun find(writer: Writer): String? {
        val name = fileName(runId, writer)
        val url = Uri.parse(FILES_URL).buildUpon()
            .appendQueryParameter("spaces", "appDataFolder")
            .appendQueryParameter("q", "name = '$name' and trashed = false")
            .appendQueryParameter("fields", "nextPageToken,files(id,name)")
            .appendQueryParameter("pageSize", "10")
            .build().toString()
        val response = JSONObject(request(url, "list"))
        val files = response.getJSONArray("files")
        check(!response.has("nextPageToken") && files.length() <= 1) { "Ambiguous probe name" }
        return if (files.length() == 1) checkFile(files.getJSONObject(0), name) else null
    }

    private fun checkFile(file: JSONObject, expectedName: String): String {
        val id = file.getString("id")
        check(file.getString("name") == expectedName && driveIdPattern.matches(id)) {
            "Unexpected Drive file metadata"
        }
        return id
    }

    private fun request(url: String, operation: String, type: String? = null, body: ByteArray? = null): String {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw DriveHttpException(operation, status)
            return connection.inputStream.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 4096) { "Unexpected Drive response size" }
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }
}
