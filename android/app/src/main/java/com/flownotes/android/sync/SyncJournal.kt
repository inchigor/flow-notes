package com.flownotes.android.sync

import android.content.Context
import android.database.Cursor
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.flownotes.android.data.NotesDatabase
import java.util.TreeSet

private const val OP_COLUMNS = "id,note_id,parents,body,created_ms,updated_ms,favorite,remind_ms,image,version"

internal data class LinkState(val vault: String?, val enabled: Boolean, val lastSuccess: Long?)

internal class MissingImages(val ids: Set<String>) : Exception("Images pending")

internal class SyncJournal(private val database: NotesDatabase) {
    private val raw get() = database.openHelper.writableDatabase

    suspend fun state(): LinkState = database.withTransaction { raw.linkState() }

    suspend fun enable(vault: String) = database.withTransaction {
        val db = raw
        val existing = db.linkState().vault
        require(existing == null || existing == vault) { "A different vault is already linked" }
        if (existing == null) {
            db.execSQL("""INSERT INTO fn_sync_ops($OP_COLUMNS)
                SELECT lower(hex(randomblob(16))),n.id,'',${snapshot("n")} FROM notes n""")
            db.execSQL("INSERT INTO fn_sync_heads(note_id,id) SELECT note_id,id FROM fn_sync_ops")
        }
        db.execSQL("UPDATE fn_sync_state SET vault=?,enabled=1 WHERE singleton=1", arrayOf(vault))
    }

    suspend fun disable() = database.withTransaction {
        raw.execSQL("UPDATE fn_sync_state SET enabled=0 WHERE singleton=1")
    }

    suspend fun recordSuccess() = database.withTransaction {
        raw.execSQL("UPDATE fn_sync_state SET last_success=? WHERE singleton=1", arrayOf(System.currentTimeMillis()))
    }

    suspend fun seen(): Map<String, String> = database.withTransaction {
        raw.query("SELECT file_id,op_id FROM fn_sync_seen").use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
        }
    }

    fun noteChanges() = database.invalidationTracker.createFlow("notes")

    suspend fun hasPending(): Boolean = database.withTransaction {
        raw.query("SELECT 1 FROM fn_sync_ops WHERE pushed=0 LIMIT 1").use { it.moveToFirst() }
    }

    suspend fun pending(version: Int = 1): List<SyncOperation> = database.withTransaction {
        raw.operations("SELECT $OP_COLUMNS FROM fn_sync_ops WHERE pushed=0 AND version=? ORDER BY seq LIMIT 100", arrayOf(version))
    }

    suspend fun recordUpload(op: SyncOperation, fileId: String) = database.withTransaction {
        raw.acknowledge(op.id, fileId)
    }

    suspend fun imageIds(includePending: Boolean): Set<String> = database.withTransaction {
        raw.imageIds(includePending)
    }

    suspend fun apply(changes: List<Pair<String, SyncOperation>>): Set<String> = applyVerified(changes)

    suspend fun applyVerified(
        changes: List<Pair<String, SyncOperation>>,
        containsImage: ((String) -> Boolean)? = null,
    ): Set<String> = database.withTransaction {
        val db = raw
        val touched = TreeSet<String>()
        for ((file, op) in changes) {
            if (db.store(op)) touched.add(op.noteId)
            db.acknowledge(op.id, file)
        }
        if (touched.isNotEmpty()) db.execSQL("UPDATE fn_sync_state SET applying=1 WHERE singleton=1")
        val cancelledNotes = linkedSetOf<String>()
        while (touched.isNotEmpty()) {
            val id = checkNotNull(touched.pollFirst())
            if (db.project(id, touched)) cancelledNotes.add(id)
        }
        if (changes.isNotEmpty()) db.execSQL("UPDATE fn_sync_state SET applying=0 WHERE singleton=1")
        if (containsImage != null) {
            val missing = db.imageIds(false).filterNot(containsImage).toSet()
            if (missing.isNotEmpty()) throw MissingImages(missing)
        }
        cancelledNotes
    }

    companion object {
        fun callback(context: Context): RoomDatabase.Callback = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                val schema = context.assets.open("journal.sql").bufferedReader().use { it.readText() }
                db.beginTransaction()
                try {
                    schema.split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
                    val hasImage = db.query("PRAGMA table_info(fn_sync_ops)").use { cursor ->
                        var found = false
                        while (cursor.moveToNext()) if (cursor.getString(1) == "image") found = true
                        found
                    }
                    if (!hasImage) {
                        db.execSQL("ALTER TABLE fn_sync_ops ADD COLUMN image TEXT")
                        db.execSQL("ALTER TABLE fn_sync_ops ADD COLUMN version INTEGER NOT NULL DEFAULT 1")
                    }
                    for ((name, action, change) in listOf(
                        Triple("insert", "INSERT", "NEW"), Triple("update", "UPDATE", "NEW"), Triple("delete", "DELETE", "OLD"),
                    )) {
                        val id = "$change.id"
                        val body = if (action == "DELETE") "NULL,NULL,NULL,NULL,NULL,NULL,CASE WHEN $change.image IS NULL THEN 1 ELSE 2 END" else snapshot(change)
                        db.execSQL("DROP TRIGGER IF EXISTS fn_sync_capture_$name")
                        db.execSQL(
                            """CREATE TRIGGER fn_sync_capture_$name AFTER $action ON notes
                               WHEN (SELECT vault IS NOT NULL AND applying=0 FROM fn_sync_state WHERE singleton=1)
                               BEGIN
                                 INSERT INTO fn_sync_ops($OP_COLUMNS) VALUES(lower(hex(randomblob(16))),$id,
                                   COALESCE((SELECT group_concat(id, ',') FROM
                                     (SELECT id FROM fn_sync_heads WHERE note_id=$id ORDER BY id)), ''),$body);
                                 DELETE FROM fn_sync_heads WHERE note_id=$id;
                                 INSERT INTO fn_sync_heads(note_id,id)
                                   SELECT note_id,id FROM fn_sync_ops WHERE seq=last_insert_rowid();
                               END;""",
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }
}

private fun snapshot(row: String) =
    "$row.text,$row.createdAt,$row.updatedAt,$row.favorite,CASE WHEN $row.reminderFinishedAt IS NULL THEN $row.remindAt END,$row.image,CASE WHEN $row.image IS NULL THEN 1 ELSE 2 END"

private fun SupportSQLiteDatabase.linkState(): LinkState =
    query("SELECT vault,enabled,last_success FROM fn_sync_state WHERE singleton=1").use {
        check(it.moveToFirst())
        LinkState(it.getString(0), it.getInt(1) == 1, it.nullableLong(2))
    }

private fun SupportSQLiteDatabase.operations(sql: String, args: Array<out Any?> = emptyArray()): List<SyncOperation> =
    query(sql, args).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val note = cursor.getString(3)?.let {
                    SyncNote(it, cursor.getLong(4), cursor.getLong(5), cursor.getInt(6) == 1, cursor.nullableLong(7), cursor.getString(8))
                }
                val parents = cursor.getString(2).takeUnless(String::isEmpty)?.split(',').orEmpty()
                add(SyncOperation(cursor.getString(0), cursor.getString(1), parents, note, cursor.getInt(9)))
            }
        }
    }

private fun SupportSQLiteDatabase.imageIds(includePending: Boolean): Set<String> {
    val live = "SELECT DISTINCT image FROM notes WHERE image IS NOT NULL"
    val sql = if (includePending) "$live UNION SELECT image FROM fn_sync_ops WHERE image IS NOT NULL AND pushed=0" else live
    return query(sql).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }
}

private fun Cursor.nullableLong(column: Int): Long? = if (isNull(column)) null else getLong(column)

private fun SupportSQLiteDatabase.acknowledge(opId: String, fileId: String) {
    execSQL("UPDATE fn_sync_ops SET pushed=1 WHERE id=?", arrayOf(opId))
    execSQL("INSERT OR REPLACE INTO fn_sync_seen(file_id,op_id) VALUES(?,?)", arrayOf(fileId, opId))
}

private fun SupportSQLiteDatabase.store(op: SyncOperation): Boolean {
    op.validate()
    val existing = operations("SELECT $OP_COLUMNS FROM fn_sync_ops WHERE id=?", arrayOf(op.id)).singleOrNull()
    if (existing != null) {
        check(existing == op) { "Conflicting data for the same operation ID" }
        return false
    }
    val note = op.note
    execSQL("INSERT INTO fn_sync_ops($OP_COLUMNS) VALUES(?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(
        op.id, op.noteId, op.parents.joinToString(","), note?.text, note?.createdMs, note?.updatedMs,
        note?.favorite?.let { if (it) 1 else 0 }, note?.remindMs, note?.image, op.version,
    ))
    return true
}

private fun SupportSQLiteDatabase.project(noteId: String, touched: MutableSet<String>): Boolean {
    val ops = operations("SELECT $OP_COLUMNS FROM fn_sync_ops WHERE note_id=?", arrayOf(noteId)).associateBy { it.id }
    check(ops.values.map { it.version }.toSet().size <= 1) { "A note has incompatible sync history" }
    val heads = findHeads(ops)
    execSQL("DELETE FROM fn_sync_heads WHERE note_id=?", arrayOf(noteId))
    for (head in heads) execSQL("INSERT INTO fn_sync_heads(note_id,id) VALUES(?,?)", arrayOf(noteId, head))

    val current = query(
        "SELECT text,createdAt,updatedAt,favorite,CASE WHEN reminderFinishedAt IS NULL THEN remindAt END,image FROM notes WHERE id=?",
        arrayOf(noteId),
    ).use { cursor ->
        if (cursor.moveToFirst()) {
            SyncNote(cursor.getString(0), cursor.getLong(1), cursor.getLong(2), cursor.getInt(3) == 1, cursor.nullableLong(4), cursor.getString(5))
        } else null
    }
    val live = heads.sortedDescending().mapNotNull { ops.getValue(it).takeIf { op -> op.note != null } }
    val winner = live.firstOrNull()?.note
    if (winner == null) {
        if (current == null) return false
        execSQL("DELETE FROM notes WHERE id=?", arrayOf(noteId))
        return true
    }
    for (op in live.drop(1)) {
        if (!winner.sameContent(checkNotNull(op.note))) {
            val conflict = op.conflictCopy()
            if (store(conflict)) touched.add(conflict.noteId)
        }
    }
    if (current == winner) return false
    // Older Android SQLite releases do not support UPDATE clauses in UPSERT.
    execSQL("INSERT OR REPLACE INTO notes(id,text,createdAt,updatedAt,favorite,remindAt,reminderFinishedAt,image) VALUES(?,?,?,?,?,?,NULL,?)",
        arrayOf<Any?>(noteId, winner.text, winner.createdMs, winner.updatedMs, if (winner.favorite) 1 else 0, winner.remindMs, winner.image))
    return current != null && current.remindMs != winner.remindMs
}

private fun findHeads(ops: Map<String, SyncOperation>): Set<String> {
    val heads = ops.keys.toMutableSet()
    val incoming = mutableMapOf<String, Int>()
    val children = mutableMapOf<String, MutableList<String>>()
    val roots = ArrayDeque<String>()
    for (op in ops.values) {
        incoming[op.id] = op.parents.size
        if (op.parents.isEmpty()) roots.add(op.id)
        for (parent in op.parents) {
            check(parent in ops) { "A sync operation is waiting for its parent revision" }
            children.getOrPut(parent) { mutableListOf() }.add(op.id)
            heads.remove(parent)
        }
    }
    var visited = 0
    while (roots.isNotEmpty()) {
        val root = roots.removeFirst()
        visited++
        for (child in children[root].orEmpty()) {
            val count = incoming.getValue(child) - 1
            incoming[child] = count
            if (count == 0) roots.add(child)
        }
    }
    check(visited == ops.size) { "The sync graph contains a cycle" }
    return heads
}
