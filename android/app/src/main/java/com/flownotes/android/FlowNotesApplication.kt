package com.flownotes.android

import android.app.Application
import androidx.room.Room
import com.flownotes.android.data.LocalPreferences
import com.flownotes.android.data.NoteStore
import com.flownotes.android.data.NotesDatabase
import com.flownotes.android.reminder.ReminderCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class FlowNotesApplication : Application() {
    private val database by lazy { Room.databaseBuilder(this, NotesDatabase::class.java, "flow-notes.db").build() }
    val notes by lazy { NoteStore(database) }
    val preferences by lazy { LocalPreferences(this) }
    val reminders by lazy { ReminderCoordinator(this, database.notes(), preferences) }
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
