package com.flownotes.android.sync

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.data.NoteImages
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File
import java.util.UUID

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

    @Test
    fun sharedImageWireAndInterruptedTransferPreserveTheOriginal() = runBlocking {
        val fixture = fixture("sync-image-v2.json")
        val photo = instrumentation.context.assets.open("photo.png").use { it.readBytes() }
        val vault = SyncVault.parse(fixture.getString("recoveryKey"))
        val operation = SyncOperation.decode(fixture.getJSONObject("operation"))
        val operationName = fixture.getString("operationName")
        val revision = Base64.getUrlDecoder().decode(fixture.getString("operationEnvelope"))
        val blob = Base64.getUrlDecoder().decode(fixture.getString("blobEnvelope"))
        val image = checkNotNull(operation.note?.image)
        val blobName = fixture.getString("blobName")
        assertEquals(operationName, vault.operationName(operation))
        assertEquals(blobName, vault.blobName(image))
        assertEquals(operation, vault.decrypt(operationName, revision))
        assertArrayEquals(revision, vault.encrypt(operation, revision.copyOfRange(1, 13)))
        assertArrayEquals(photo, vault.decryptImage(image, blobName, blob))
        blob[30] = (blob[30].toInt() xor 1).toByte()
        assertTrue(runCatching { vault.decryptImage(image, blobName, blob) }.isFailure)

        val root = File(instrumentation.targetContext.cacheDir, "photo-sync-${UUID.randomUUID()}")
        val source = NoteImages(File(root, "source"))
        val target = NoteImages(File(root, "target"))
        val storage = MemoryDrive()
        try {
            val marker = vault.marker()
            storage.upload(vault.operationName(marker), vault.encrypt(marker))
            source.install(photo.inputStream(), image)
            database().useDatabase { first ->
                database().useDatabase { second ->
                    val firstNotes = NoteStore(first)
                    val nextNotes = NoteStore(second)
                    val firstJournal = SyncJournal(first)
                    val nextJournal = SyncJournal(second)
                    firstJournal.enable(vault.id)
                    nextJournal.enable(vault.id)
                    firstNotes.create("legacy-text", "Ordinary note")
                    firstNotes.create("photo", "", image = image)
                    firstNotes.favorite("photo", true)

                    storage.loseBlobResponse = true
                    assertTrue(runCatching { transfer(firstJournal, storage, vault, source) }.isFailure)
                    assertTrue(storage.list(vault.imagePrefix).isEmpty())
                    transfer(firstJournal, storage, vault, source)
                    assertEquals(1, storage.list(vault.blobPrefix).size)

                    storage.hideBlobs = true
                    assertTrue(runCatching { transfer(nextJournal, storage, vault, target) }.isFailure)
                    assertEquals("legacy-text", nextNotes.snapshot().single().id)
                    storage.hideBlobs = false
                    transfer(nextJournal, storage, vault, target)
                    assertEquals(image, nextNotes.snapshot().single { it.id == "photo" }.image)
                    assertArrayEquals(photo, target.bytes(image))

                    val deleted = requireNotNull(firstNotes.delete("photo"))
                    transfer(firstJournal, storage, vault, source)
                    transfer(nextJournal, storage, vault, target)
                    assertFalse(nextNotes.snapshot().any { it.id == "photo" })
                    firstNotes.restore(deleted)
                    transfer(firstJournal, storage, vault, source)
                    transfer(nextJournal, storage, vault, target)
                    assertTrue(nextNotes.snapshot().single { it.id == "photo" }.favorite)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun observedNoteCommitWakesTheOutboxWithoutEchoingRemoteChanges() = runBlocking {
        database().useDatabase { db ->
            val journal = SyncJournal(db)
            val notes = NoteStore(db)
            val observations = Channel<Unit>(Channel.CONFLATED)
            val observer = launch { journal.noteChanges().collect { observations.trySend(Unit) } }
            try {
                withTimeout(5_000) { observations.receive() }
                val vault = SyncVault.create()
                journal.enable(vault.id)
                notes.create("local", "Local edit")
                withTimeout(5_000) { observations.receive() }
                assertTrue(journal.hasPending())

                val pending = journal.pending().single()
                journal.recordUpload(pending, "local-upload")
                val remote = SyncOperation(
                    id = "1".repeat(32), noteId = "remote", parents = emptyList(),
                    note = pending.note?.copy(text = "Remote edit"),
                )
                journal.apply(listOf("remote-file" to remote))
                withTimeout(5_000) { observations.receive() }
                assertFalse(journal.hasPending())
            } finally {
                observer.cancel()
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

    var loseBlobResponse = false
    var hideBlobs = false

    override fun list(prefix: String): List<RemoteFile> {
        if (hideBlobs && prefix.startsWith("fnb1-")) return emptyList()
        return files.entries.asSequence().filter { it.value.first.startsWith(prefix) }
            .map { RemoteFile(it.key, it.value.first) }.toList().asReversed()
    }

    override fun download(file: RemoteFile) = files.getValue(file.id).second.clone()

    override fun upload(name: String, data: ByteArray): String = files.size.toString().also {
        files[it] = name to data.clone()
        if (loseBlobResponse && name.startsWith("fnb1-")) {
            loseBlobResponse = false
            throw java.io.IOException("Synthetic loss after storing the original")
        }
    }
}

private inline fun <T> NotesDatabase.useDatabase(action: (NotesDatabase) -> T): T = try {
    action(this)
} finally {
    close()
}
