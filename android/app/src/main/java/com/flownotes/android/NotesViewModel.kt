package com.flownotes.android

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownotes.android.data.DraftSlot
import com.flownotes.android.data.Note
import com.flownotes.android.data.NoteJson
import com.flownotes.android.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface Feed {
    data object Loading : Feed
    data object Failed : Feed
    data class Ready(val notes: List<Note>) : Feed
}

class NotesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FlowNotesApplication
    private val prefs = app.preferences
    private val store = app.notes
    internal val sync = app.sync
    private val saveMutex = Mutex()
    private val drafts = DraftSlot.entries.associateWith { MutableStateFlow(prefs.draft(it)) }

    val feed = store.notes.map<List<Note>, Feed> { Feed.Ready(it) }
        .catch { emit(Feed.Failed) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Feed.Loading)
    val theme = MutableStateFlow(prefs.theme)
    val reminderAccess = MutableStateFlow(app.reminders.access())

    fun draft(slot: DraftSlot) = drafts.getValue(slot).asStateFlow()

    fun setDraft(slot: DraftSlot, text: String) {
        val state = drafts.getValue(slot)
        val draft = state.value.copy(text = text)
        prefs.saveDraft(slot, draft)
        state.value = draft
    }

    fun appendToCapture(text: String) {
        val previous = drafts.getValue(DraftSlot.CAPTURE).value.text
        val combined = if (previous.isBlank()) text else "$previous\n\n$text"
        setDraft(DraftSlot.CAPTURE, combined)
    }

    suspend fun submit(slot: DraftSlot): Boolean = saveMutex.withLock {
        val state = drafts.getValue(slot)
        val draft = state.value
        if (draft.text.isBlank()) return@withLock false
        store.create(draft.id, draft.text)
        if (state.value == draft) {
            prefs.clearDraft(slot, draft.id)
            state.value = prefs.draft(slot)
        } else {
            val next = state.value.copy(id = UUID.randomUUID().toString())
            prefs.saveDraft(slot, next)
            state.value = next
        }
        true
    }

    fun setTheme(value: ThemeMode) {
        prefs.theme = value
        theme.value = value
    }

    fun updateReminderAccess() {
        reminderAccess.value = app.reminders.access()
    }

    suspend fun refreshReminders() {
        updateReminderAccess()
        app.reminders.refresh()
    }

    fun testNotification() = app.reminders.testNotification()

    suspend fun edit(note: Note, text: String) = store.edit(note.id, text)
    suspend fun favorite(note: Note) = store.favorite(note.id, !note.favorite)
    suspend fun deleteAll(ids: Collection<String>) = app.reminders.mutate(ids) { store.deleteAll(ids) }
    suspend fun restoreAll(notes: List<Note>) = app.reminders.mutate { store.restoreAll(notes) }
    suspend fun remind(note: Note, at: Long?) = app.reminders.mutate(note.id) { store.setReminder(note.id, at) }

    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val notes = requireNotNull(app.contentResolver.openInputStream(uri)).use { NoteJson.read(it, now) }
        app.reminders.mutate { store.import(notes) }
    }

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        val snapshot = store.snapshot()
        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use {
            NoteJson.write(it, snapshot, System.currentTimeMillis())
        }
        snapshot.size
    }
}
