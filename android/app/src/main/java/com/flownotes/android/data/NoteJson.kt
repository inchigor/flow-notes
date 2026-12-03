package com.flownotes.android.data

import android.util.JsonWriter
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatterBuilder

object NoteJson {
    private const val maxBytes = 32 * 1024 * 1024
    private val timestamp = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

    fun read(input: InputStream, now: Long, withImages: Boolean = false): List<Note> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            require(bytes.size() + count <= maxBytes)
            bytes.write(buffer, 0, count)
        }

        val document = JSONTokener(bytes.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF"))
        val entries = when (val value = document.nextValue()) {
            is JSONArray -> {
                require(!withImages)
                value
            }
            is JSONObject -> {
                val version = if (withImages) 2 else 1
                require(value.get("format") == "flow-notes-backup" && value.get("version") == version)
                value.getJSONArray("notes")
            }
            else -> error("Invalid Flow Notes file")
        }
        require(document.nextClean() == '\u0000')

        return List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val id = entry.get("id") as String
            val text = entry.get("text") as String
            val image = if (withImages && !entry.isNull("image")) entry.get("image") as String else null
            require(id.isNotBlank() && (text.isNotBlank() || image != null))
            require(image == null || imageIdPattern.matches(image))
            require(withImages || entry.isNull("image"))
            val favorite = entry.get("favorite")
            require(favorite == 0 || favorite == 1)
            val remindAt = if (entry.isNull("remind_at")) null else parseTime(entry.get("remind_at") as String)
            Note(
                id = id,
                text = text,
                createdAt = parseTime(entry.get("created_at") as String),
                updatedAt = parseTime(entry.get("updated_at") as String),
                favorite = favorite == 1,
                remindAt = remindAt,
                reminderFinishedAt = now.takeIf { remindAt != null && remindAt <= now },
                image = image,
            )
        }
    }

    fun write(output: OutputStream, notes: List<Note>, now: Long, withImages: Boolean = false) {
        JsonWriter(output.writer(Charsets.UTF_8)).use { writer ->
            writer.setIndent("  ")
            if (withImages) writer.beginObject()
                .name("format").value("flow-notes-backup")
                .name("version").value(2)
                .name("created_at").value(formatTime(now))
                .name("settings").beginObject().endObject()
                .name("notes")
            writer.beginArray()
            for (note in notes) {
                writer.beginObject()
                    .name("id").value(note.id)
                    .name("text").value(note.text)
                    .name("created_at").value(formatTime(note.createdAt))
                    .name("updated_at").value(formatTime(note.updatedAt))
                    .name("favorite").value(if (note.favorite) 1L else 0L)
                    .name("remind_at").value(note.pendingReminder?.takeIf { it > now }?.let(::formatTime))
                if (withImages && note.image != null) writer.name("image").value(note.image)
                writer.endObject()
            }
            writer.endArray()
            if (withImages) writer.endObject()
        }
    }

    private fun parseTime(value: String): Long = OffsetDateTime.parse(value).toInstant().toEpochMilli()
    private fun formatTime(value: Long): String = timestamp.format(Instant.ofEpochMilli(value))
}
