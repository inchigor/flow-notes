package com.flownotes.android

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.data.ImportResult
import com.flownotes.android.data.Note
import com.flownotes.android.data.NoteJson
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class NoteStoreTest {
    private lateinit var database: NotesDatabase
    private lateinit var store: NoteStore

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, NotesDatabase::class.java,
        ).build()
        store = NoteStore(database)
    }

    @After fun close() { database.close() }

    @Test fun matchesMacExportAndDeduplicatesAnEditedNote() = runBlocking {
        val notes = NoteJson.read(macExport.byteInputStream(), now)
        assertEquals(ImportResult(2, 0), store.import(notes))
        val first = store.snapshot().first()
        assertEquals("Проверить список\nReview the list", first.text)
        assertTrue(first.favorite)
        assertNotNull(first.pendingReminder)
        assertNull(store.snapshot().last().pendingReminder)
        store.edit(first.id, "Local edit")
        assertEquals(ImportResult(0, 2), store.import(notes))
        assertEquals("Local edit", store.snapshot().first().text)

        val encoded = ByteArrayOutputStream().also { NoteJson.write(it, store.snapshot(), now) }.toString("UTF-8")
        val exported = JSONArray(encoded)
        assertEquals(1, exported.getJSONObject(0).getInt("favorite"))
        assertEquals("2030-01-02T09:00:00.000Z", exported.getJSONObject(0).getString("remind_at"))
        assertTrue(exported.getJSONObject(1).isNull("remind_at"))
        val decoded = NoteJson.read(encoded.byteInputStream(), now)
        assertEquals(store.snapshot().map { it.id }, decoded.map { it.id })
    }

    @Test fun overduePendingReminderIsExportedAndFinishedOnImport() {
        val note = Note("overdue", "Call back", now - 2000, now - 2000, remindAt = now - 1000)
        val encoded = ByteArrayOutputStream().also { NoteJson.write(it, listOf(note), now) }.toString("UTF-8")
        assertEquals("2030-01-01T08:59:59.000Z", JSONArray(encoded).getJSONObject(0).getString("remind_at"))

        val restored = NoteJson.read(encoded.byteInputStream(), now).single()
        assertEquals(note.remindAt, restored.remindAt)
        assertEquals(now, restored.reminderFinishedAt)
        assertNull(restored.pendingReminder)
    }

    @Test fun readsBackupEnvelopeAndRejectsABrokenFileBeforeImport() = runBlocking {
        val backup = """{"format":"flow-notes-backup","version":1,"notes":$macExport,"settings":{"automatic_backups":"true"}}"""
        assertEquals(ImportResult(2, 0), store.import(NoteJson.read(backup.byteInputStream(), now)))
        val before = store.snapshot()
        val broken = macExport.replace("2029-12-31T09:00:00Z", "not-a-date")
        val reading = runCatching { NoteJson.read(broken.byteInputStream(), now) }
        assertFalse(reading.isSuccess)
        assertEquals(before, store.snapshot())
    }

    @Test fun retryingCaptureAndUndoingDeletePreserveOneIdentity() = runBlocking {
        store.create("draft-id", "  Original  ", now)
        store.create("draft-id", "Retried value", now + 1)
        val note = requireNotNull(store.delete("draft-id"))
        assertTrue(store.snapshot().isEmpty())
        store.restore(note)
        assertEquals(listOf("Original"), store.snapshot().map { it.text })
        assertEquals(listOf("draft-id"), store.snapshot().map { it.id })
    }

    private companion object {
        val now = Instant.parse("2030-01-01T09:00:00Z").toEpochMilli()
        val macExport: String
            get() = InstrumentationRegistry.getInstrumentation().context.assets
                .open("notes.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
