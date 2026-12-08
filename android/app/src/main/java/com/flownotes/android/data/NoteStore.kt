package com.flownotes.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "notes", indices = [Index(value = ["createdAt", "id"]), Index("remindAt")])
data class Note(
    @PrimaryKey val id: String,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    val favorite: Boolean = false,
    val remindAt: Long? = null,
    val reminderFinishedAt: Long? = null,
    val image: String? = null,
) {
    val pendingReminder: Long? get() = remindAt.takeIf { reminderFinishedAt == null }
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes ORDER BY createdAt ASC, id ASC")
    suspend fun snapshot(): List<Note>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(notes: List<Note>): List<Long>

    @Query("UPDATE notes SET text = :text, updatedAt = :now WHERE id = :id")
    suspend fun edit(id: String, text: String, now: Long)

    @Query("UPDATE notes SET favorite = :favorite, updatedAt = :now WHERE id = :id")
    suspend fun favorite(id: String, favorite: Boolean, now: Long)

    @Query("SELECT * FROM notes WHERE id IN (:ids)")
    suspend fun findAll(ids: List<String>): List<Note>

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<String>)

    @Query("""
        UPDATE notes SET remindAt = :at, reminderFinishedAt = NULL, updatedAt = :now
        WHERE id = :id
    """)
    suspend fun setReminder(id: String, at: Long?, now: Long)

    @Query("""
        SELECT * FROM notes WHERE remindAt IS NOT NULL AND remindAt <= :now
            AND reminderFinishedAt IS NULL ORDER BY remindAt ASC, id ASC
    """)
    suspend fun due(now: Long): List<Note>

    @Query("SELECT MIN(remindAt) FROM notes WHERE reminderFinishedAt IS NULL")
    suspend fun nextReminder(): Long?

    @Query("""
        UPDATE notes SET reminderFinishedAt = :now
        WHERE id = :id AND remindAt = :at AND reminderFinishedAt IS NULL
    """)
    suspend fun finishReminder(id: String, at: Long, now: Long)
}

@Database(entities = [Note::class], version = 2, exportSchema = true)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
}

internal val imagesMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN image TEXT")
    }
}

data class ImportResult(val added: Int, val skipped: Int)

class NoteStore(private val database: NotesDatabase) {
    private val dao = database.notes()
    val notes = dao.observeAll()

    suspend fun create(id: String, text: String, now: Long = System.currentTimeMillis(), image: String? = null) {
        val body = text.trim()
        require((image == null || imageIdPattern.matches(image)) && (body.isNotEmpty() || image != null))
        dao.insert(listOf(Note(id, body, now, now, image = image)))
    }

    suspend fun edit(id: String, text: String) = database.withTransaction {
        val body = text.trim()
        val note = dao.findAll(listOf(id)).singleOrNull() ?: return@withTransaction
        require(body.isNotEmpty() || note.image != null)
        dao.edit(id, body, System.currentTimeMillis())
    }

    suspend fun editAll(edits: List<Pair<String, String>>) = database.withTransaction {
        val now = System.currentTimeMillis()
        for ((id, text) in edits) {
            val body = text.trim()
            val note = dao.findAll(listOf(id)).singleOrNull() ?: continue
            require(body.isNotEmpty() || note.image != null)
            dao.edit(id, body, now)
        }
    }

    suspend fun favorite(id: String, favorite: Boolean) =
        dao.favorite(id, favorite, System.currentTimeMillis())

    suspend fun delete(id: String): Note? = deleteAll(listOf(id)).singleOrNull()

    suspend fun deleteAll(ids: Collection<String>): List<Note> = database.withTransaction {
        // Stay under SQLite's bind parameter limit on older Android versions.
        ids.distinct().chunked(900).flatMap { chunk ->
            dao.findAll(chunk).also { dao.deleteAll(chunk) }
        }
    }

    suspend fun restore(note: Note) = restoreAll(listOf(note))

    suspend fun restoreAll(notes: List<Note>) {
        database.withTransaction { dao.insert(notes) }
    }

    suspend fun setReminder(id: String, at: Long?) {
        val now = System.currentTimeMillis()
        require(at == null || at > now)
        dao.setReminder(id, at, now)
    }

    suspend fun import(notes: List<Note>): ImportResult = database.withTransaction {
        val added = dao.insert(notes).count { it != -1L }
        ImportResult(added, notes.size - added)
    }

    suspend fun snapshot() = dao.snapshot()
}
