package com.flownotes.android

import android.app.NotificationManager
import android.content.Intent
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.data.Note
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import com.flownotes.android.ui.browserIntent
import com.flownotes.android.ui.noteLinks
import com.flownotes.android.ui.shareNoteIntent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NoteActionsTest {
    private val app get() =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FlowNotesApplication

    @Test fun httpLinksExcludeSurroundingPunctuationAndUseTheBrowserSelector() {
        val text = "Читайте (https://example.org/a_(b)), HTTP://localhost:8080/x! ftp://example.org xhttps://bogus"
        val links = noteLinks(text)
        assertEquals(
            listOf("https://example.org/a_(b)", "http://localhost:8080/x"),
            links.map { it.uri.toString() },
        )
        assertEquals("HTTP://localhost:8080/x", text.substring(links[1].start, links[1].end))
        val intent = browserIntent(links[1].uri)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(links[1].uri, intent.data)
        val selector = requireNotNull(intent.selector)
        assertEquals("http", selector.data?.scheme)
        assertTrue(selector.data?.host.isNullOrEmpty())
        assertTrue(selector.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test fun sharesExactlyTheNoteTextThroughTheSystemChooser() {
        val body = "Пример\nhttps://example.org"
        val chooser = shareNoteIntent(body)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(body, send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun bulkDeleteRollsBackAllChunksAndUndoRestoresTheSnapshot() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(app, NotesDatabase::class.java).build()
        try {
            val store = NoteStore(database)
            val notes = (1..905).map { Note(it.toString(), "Note $it", it.toLong(), it.toLong(), it % 2 == 0) }
            store.import(notes)
            val ids = notes.map(Note::id)
            val sqlite = database.openHelper.writableDatabase
            sqlite.execSQL("""
                CREATE TRIGGER reject_delete BEFORE DELETE ON notes
                WHEN OLD.id = '905' BEGIN SELECT RAISE(ABORT, 'fixture'); END
            """.trimIndent())
            assertTrue(runCatching { store.deleteAll(ids) }.isFailure)
            assertEquals(notes, store.snapshot())
            sqlite.execSQL("DROP TRIGGER reject_delete")
            val removed = store.deleteAll(ids + ids.first())
            assertEquals(notes.toSet(), removed.toSet())
            assertTrue(store.snapshot().isEmpty())
            store.restoreAll(removed)
            assertEquals(notes, store.snapshot())
        } finally {
            database.close()
        }
    }

    @Test fun bulkDeleteCancelsCardsAndUndoPreservesReminderState() = runBlocking {
        val now = System.currentTimeMillis()
        val due = id()
        val future = id()
        val ids = listOf(due, future)
        val app = app
        val manager = app.getSystemService(NotificationManager::class.java)
        try {
            assertTrue(app.reminders.access().notifications)
            app.reminders.mutate {
                app.notes.import(listOf(
                    Note(due, "Delivered fixture", now, now, remindAt = now - 1_000),
                    Note(future, "Pending fixture", now, now, remindAt = now + 3_600_000),
                ))
            }
            assertTrue(manager.activeNotifications.any { it.tag == due })
            val removed = app.reminders.mutate(ids) { app.notes.deleteAll(ids) }
            assertEquals(2, removed.size)
            assertFalse(manager.activeNotifications.any { it.tag == due })
            assertTrue(app.notes.snapshot().none { it.id in ids })
            app.reminders.mutate { app.notes.restoreAll(removed) }
            val restored = app.notes.snapshot().filter { it.id in ids }
            assertEquals(removed.toSet(), restored.toSet())
            assertFalse(manager.activeNotifications.any { it.tag == due })
        } finally {
            app.reminders.mutate(ids) { app.notes.deleteAll(ids) }
        }
        Unit
    }

    private fun id() = UUID.randomUUID().toString()
}
