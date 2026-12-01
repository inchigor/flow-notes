package com.flownotes.syncprobe

import org.json.JSONObject
import java.util.UUID

internal const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

internal enum class Writer(val label: String, val text: String) {
    MACOS("macos", "Synthetic message from macOS"),
    ANDROID("android", "Synthetic reply from Android"),
}

internal fun parseRunId(input: String): UUID? {
    val parsed = runCatching { UUID.fromString(input) }.getOrNull()
    return parsed?.takeIf { it.toString() == input && it.version() == 4 && it.variant() == 2 }
}

internal fun fileName(id: UUID, writer: Writer): String = "sync-probe-$id-${writer.label}.json"

internal fun probeDocument(id: UUID, writer: Writer): JSONObject = JSONObject()
    .put("version", 1)
    .put("runId", id.toString())
    .put("writer", writer.label)
    .put("text", writer.text)

internal fun verifyDocument(document: JSONObject, id: UUID, writer: Writer) {
    val expected = probeDocument(id, writer)
    require(document.length() == expected.length() && expected.keys().asSequence().all { key ->
        document.opt(key) == expected.get(key)
    }) { "Synthetic payload did not match" }
}
