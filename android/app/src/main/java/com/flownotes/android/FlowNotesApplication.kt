package com.flownotes.android

import android.app.Application
import androidx.room.Room
import com.flownotes.android.data.LocalPreferences
import com.flownotes.android.data.NoteImages
import com.flownotes.android.data.imagesMigration
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import com.flownotes.android.reminder.ReminderCoordinator
import com.flownotes.android.sync.SyncJournal
import com.flownotes.android.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

class FlowNotesApplication : Application() {
    private val database by lazy {
        Room.databaseBuilder(this, NotesDatabase::class.java, "flow-notes.db")
            .addMigrations(imagesMigration).addCallback(SyncJournal.callback(this)).build()
    }
    private val journal by lazy { SyncJournal(database) }
    internal val sync by lazy { SyncManager(this, journal) }
    internal val images by lazy { NoteImages(filesDir.resolve("images")) }

    override fun onCreate() {
        super.onCreate()
        background.launch {
            try {
                sync.initialize()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // Initialization must not block existing notes and reminders.
            }
        }
        background.launch { sync.runScheduled() }
        background.launch {
            journal.noteChanges().collect { sync.noteChanged() }
        }
        background.launch {
            while (true) {
                try {
                    sync.collectImages()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A cleanup error must not block opening the app.
                }
                delay(24 * 60 * 60 * 1000L)
            }
        }
    }
    val notes by lazy { NoteStore(database) }
    val preferences by lazy { LocalPreferences(this) }
    val reminders by lazy { ReminderCoordinator(this, database.notes(), preferences) }
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
