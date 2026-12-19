package com.flownotes.android

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.data.ImageBackup
import com.flownotes.android.data.Note
import com.flownotes.android.data.NoteImages
import com.flownotes.android.data.NoteJson
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import com.flownotes.android.data.imagesMigration
import com.flownotes.android.sync.SyncJournal
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageNotesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun legacyDatabaseKeepsNotesAndImageNotesUseTheSameActions() = runBlocking {
        val name = "image-migration-${UUID.randomUUID()}.db"
        context.openOrCreateDatabase(name, 0, null).use { legacy ->
            legacy.execSQL("""CREATE TABLE notes (
                id TEXT NOT NULL PRIMARY KEY, text TEXT NOT NULL, createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL, favorite INTEGER NOT NULL, remindAt INTEGER, reminderFinishedAt INTEGER
            )""")
            legacy.execSQL("CREATE INDEX index_notes_createdAt_id ON notes(createdAt,id)")
            legacy.execSQL("CREATE INDEX index_notes_remindAt ON notes(remindAt)")
            legacy.execSQL("INSERT INTO notes VALUES('legacy','existing note',1,1,1,NULL,NULL)")
            legacy.version = 1
        }
        try {
            val db = Room.databaseBuilder(context, NotesDatabase::class.java, name)
                .addMigrations(imagesMigration).addCallback(SyncJournal.callback(context)).build()
            try {
                val store = NoteStore(db)
                assertEquals("existing note", store.snapshot().single().text)
                assertNull(store.snapshot().single().image)

                val image = "a".repeat(64)
                store.create("photo", "", image = image)
                store.edit("photo", "Comment")
                store.edit("photo", "")
                store.favorite("photo", true)
                val at = System.currentTimeMillis() + 60_000
                store.setReminder("photo", at)
                val removed = requireNotNull(store.delete("photo"))
                assertEquals(image, removed.image)
                assertTrue(removed.favorite)
                assertEquals(at, removed.pendingReminder)
                assertEquals("", removed.text)
                store.restore(removed)
                assertEquals(removed, store.snapshot().single { it.id == "photo" })
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun zipAtLimitImportsButOversizedStreamStopsEarlyAndCleansUp() {
        val root = File(context.cacheDir, "image-backup-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val photos = NoteImages(File(root, "photos"))
            val now = System.currentTimeMillis()
            val notes = listOf(Note("large", "a".repeat(64 * 1024), now, now))
            val zip = ByteArrayOutputStream().also { ImageBackup.write(it, notes, now, photos) }.toByteArray()
            val limit = zip.size.toLong()
            assertEquals(notes, ImageBackup.read(zip.inputStream(), now, photos, root, limit))

            val oversized = (zip + ByteArray(64 * 1024)).inputStream()
            val error = runCatching { ImageBackup.read(oversized, now, photos, root, limit) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertEquals("Backup archive is too large", error?.message)
            assertTrue(oversized.available() > 0)
            assertTrue(requireNotNull(root.list()).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sharedBackupAndNewBackupPreserveBytesAndRejectTruncation() {
        val root = File(context.cacheDir, "image-backup-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val photos = NoteImages(File(root, "first"))
            val expected = instrumentation.context.assets.open("photo.png").use { it.readBytes() }
            val now = System.currentTimeMillis()
            val notes = instrumentation.context.assets.open("photo-backup.zip").use { ImageBackup.read(it, now, photos, root) }
            val original = requireNotNull(notes.single().image)
            assertTrue(notes.single().favorite)
            assertEquals("", notes.single().text)
            assertArrayEquals(expected, photos.bytes(original))
            val bitmap = requireNotNull(photos.load(original, false))
            assertEquals(360, bitmap.width)
            assertEquals(240, bitmap.height)
            bitmap.recycle()

            val zip = ByteArrayOutputStream().also { ImageBackup.write(it, notes, now, photos) }.toByteArray()
            val restored = NoteImages(File(root, "restored"))
            assertEquals(notes, ImageBackup.read(zip.inputStream(), now, restored, root))
            assertArrayEquals(expected, restored.bytes(original))
            assertTrue(runCatching { ImageBackup.read(zip.copyOf(zip.size - 40).inputStream(), now, restored, root) }.isFailure)

            val legacy = instrumentation.context.assets.open("notes.json").use { NoteJson.read(it, now) }
            assertTrue(legacy.isNotEmpty())
            assertTrue(legacy.all { it.image == null })

            val file = restored.original(original)
            assertTrue(file.setLastModified(now - TimeUnit.DAYS.toMillis(8)))
            restored.collect(setOf(original))
            assertTrue(file.isFile)
            restored.collect(emptySet())
            assertFalse(file.exists())
        } finally {
            root.deleteRecursively()
        }
    }

}
