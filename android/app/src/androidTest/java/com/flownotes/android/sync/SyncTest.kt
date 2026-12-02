package com.flownotes.android.sync

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class SyncTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun sharedWireAuthenticatesFilenameAndBody() {
        val wire = fixture("sync-v1.json")
        val key = wire.getString("recoveryKey")
        val vault = SyncVault.parse(key)
        val operation = SyncOperation.decode(wire.getJSONObject("operation"))
        assertEquals(wire.getString("vault"), vault.id)
        assertEquals(wire.getString("markerId"), vault.marker().id)
        assertEquals(wire.getString("conflictOpId"), operation.conflictCopy().id)
        val name = wire.getString("filename")
        val envelope = Base64.getUrlDecoder().decode(wire.getString("envelope"))
        assertEquals(operation, vault.decrypt(name, envelope))
        assertArrayEquals(envelope, vault.encrypt(operation, envelope.copyOfRange(1, 13)))
        val changed = envelope.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertTrue(runCatching { vault.decrypt(name, changed) }.isFailure)
        val wrongName = vault.prefix + "f".repeat(32)
        assertTrue(runCatching { vault.decrypt(wrongName, envelope) }.isFailure)
    }

    @Test
    fun sharedHistoryKeepsConflictsAndValidatesCausality() = runBlocking {
        val data = fixture("sync-history-v1.json")
        fun op(name: String) = SyncOperation.decode(data.getJSONObject(name))
        database().useDatabase { db ->
            val journal = SyncJournal(db)
            val notes = NoteStore(db)
            journal.enable("a".repeat(32))
            val shuffled = listOf("concurrentEdit", "concurrentFavoriteReminder", "original", "concurrentDelete")
            journal.apply(shuffled.map { it to op(it) })
            val id = op("original").noteId
            val note = notes.snapshot().single { it.id == id }
            assertEquals("Edited on macOS", note.text)
            assertTrue(note.favorite)
            assertEquals(1796115600000L, note.pendingReminder)
            val conflictId = op("concurrentEdit").conflictCopy().noteId
            assertEquals("Edited on Android", notes.snapshot().single { it.id == conflictId }.text)
            val tracked = op("tombstone")
            val deletion = tracked.copy(parents = (tracked.parents + op("concurrentDelete").id).sorted())
            journal.apply(listOf("tombstone" to deletion))
            assertFalse(notes.snapshot().any { it.id == id })
            assertTrue(notes.snapshot().any { it.id == conflictId })
            journal.apply(listOf("undo" to op("undo")))
            assertTrue(notes.snapshot().any { it.id == id })
            assertTrue(runCatching { journal.apply(listOf("missing" to op("missingParent"))) }.isFailure)
            assertTrue(runCatching { journal.apply(listOf("other" to op("differentNote"))) }.isFailure)
            assertFalse(journal.seen().containsKey("missing"))
            assertTrue(notes.snapshot().any { it.id == id })
        }
    }

    @Test
    fun transactionalWritesAndOfflineUndoUseTheSameJournal() = runBlocking {
        database().useDatabase { db ->
            val notes = NoteStore(db)
            val journal = SyncJournal(db)
            notes.create("local", "First synthetic")
            notes.create("gone", "Removed before setup")
            notes.delete("gone")
            assertFalse(journal.state().enabled)
            assertTrue(journal.pending().isEmpty())
            journal.enable("a".repeat(32))
            assertEquals(1, journal.pending().size)
            try {
                db.withTransaction {
                    notes.create("abort", "Rolled back")
                    error("rollback")
                }
            } catch (_: IllegalStateException) {
                assertFalse(notes.snapshot().any { it.id == "abort" })
            }
            assertEquals(1, journal.pending().size)
            journal.disable()
            val old = notes.deleteAll(listOf("local"))
            var pending = journal.pending()
            assertNull(pending[1].note)
            assertEquals(listOf(pending[0].id), pending[1].parents)
            notes.restoreAll(old)
            notes.setReminder("local", Long.MAX_VALUE / 100_000)
            val at = notes.snapshot().single().pendingReminder!!
            db.notes().finishReminder("local", at, System.currentTimeMillis())
            pending = journal.pending()
            assertEquals(listOf(pending[1].id), pending[2].parents)
            assertNotNull(pending[2].note)
            assertEquals(at, pending[3].note?.remindMs)
            assertNull(pending[4].note?.remindMs)
            assertFalse(journal.state().enabled)
        }
    }

    @Test
    fun twoLocalDatabasesExchangeEncryptedOperationsThroughReplaceableTransport() = runBlocking {
        val storage = MemoryDrive()
        val vault = SyncVault.create()
        val marker = vault.marker()
        database().useDatabase { first ->
            database().useDatabase { second ->
                val firstNotes = NoteStore(first)
                val secondNotes = NoteStore(second)
                val firstJournal = SyncJournal(first)
                val secondJournal = SyncJournal(second)
                firstNotes.create("first", "First synthetic")
                secondNotes.create("second", "Second synthetic")
                firstJournal.enable(vault.id)
                secondJournal.enable(vault.id)
                assertTrue(runCatching { transfer(firstJournal, storage, vault) }.isFailure)
                assertTrue(storage.files.isEmpty())
                storage.upload(vault.prefix + marker.id, vault.encrypt(marker))
                transfer(firstJournal, storage, vault)
                transfer(secondJournal, storage, vault)
                transfer(firstJournal, storage, vault)
                assertEquals(firstNotes.snapshot().map { it.id }, secondNotes.snapshot().map { it.id })
                assertEquals(setOf("first", "second"), firstNotes.snapshot().map { it.id }.toSet())
                assertEquals(3, storage.files.size)
                transfer(firstJournal, storage, vault)
                assertEquals(3, storage.files.size)
            }
        }
    }

    private fun fixture(name: String) = JSONObject(
        instrumentation.context.assets.open(name).bufferedReader().use { it.readText() },
    )

    private fun database(): NotesDatabase {
        val context = instrumentation.targetContext
        return Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .addCallback(SyncJournal.callback(context)).build()
    }
}

private class MemoryDrive : SyncStorage {
    val files = mutableMapOf<String, Pair<String, ByteArray>>()

    override fun list(prefix: String) = files.entries.asSequence().filter { it.value.first.startsWith(prefix) }
        .map { RemoteFile(it.key, it.value.first) }.toList().asReversed()

    override fun download(file: RemoteFile) = files.getValue(file.id).second.clone()

    override fun upload(name: String, data: ByteArray): String = files.size.toString().also {
        files[it] = name to data.clone()
    }
}

private inline fun <T> NotesDatabase.useDatabase(action: (NotesDatabase) -> T): T = try {
    action(this)
} finally {
    close()
}
