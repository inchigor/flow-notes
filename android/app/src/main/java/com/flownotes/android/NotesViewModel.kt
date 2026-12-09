package com.flownotes.android

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flownotes.android.data.DraftSlot
import com.flownotes.android.data.ImageBackup
import com.flownotes.android.data.Note
import com.flownotes.android.data.NoteJson
import com.flownotes.android.data.pruneEmptyChecklistItems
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
        val text = pruneEmptyChecklistItems(draft.text)
        if (text.isBlank()) return@withLock false
        store.create(draft.id, text)
        updateAfterSave(slot, draft.id, draft.text)
        true
    }

    suspend fun saveImage(slot: DraftSlot?, uri: Uri, caption: String? = null): String = saveMutex.withLock {
        require(uri.scheme == "content")
        val draft = slot?.let { drafts.getValue(it).value }
        val id = draft?.id ?: UUID.randomUUID().toString()
        withContext(Dispatchers.IO) {
            app.images.gate.withLock {
                val image = requireNotNull(app.contentResolver.openInputStream(uri)).use { app.images.install(it) }
                store.create(id, pruneEmptyChecklistItems(draft?.text ?: caption.orEmpty()), image = image)
            }
        }
        if (slot != null && draft != null) updateAfterSave(slot, draft.id, draft.text)
        id
    }

    private fun updateAfterSave(slot: DraftSlot, id: String, text: String) {
        val state = drafts.getValue(slot)
        if (state.value.id == id && state.value.text == text) {
            prefs.clearDraft(slot, id)
            state.value = prefs.draft(slot)
        } else if (state.value.id == id) {
            val next = state.value.copy(id = UUID.randomUUID().toString())
            prefs.saveDraft(slot, next)
            state.value = next
        }
    }

    internal suspend fun image(id: String, full: Boolean, limit: Int = 2560) = withContext(Dispatchers.IO) {
        app.images.load(id, full, limit)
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

    suspend fun edit(note: Note, text: String) = store.edit(note.id, pruneEmptyChecklistItems(text))
    suspend fun editAll(edits: List<Pair<String, String>>) = store.editAll(edits)
    suspend fun favorite(note: Note) = store.favorite(note.id, !note.favorite)
    suspend fun deleteAll(ids: Collection<String>) = app.images.gate.withLock {
        app.reminders.mutate(ids) { store.deleteAll(ids) }.also { removed ->
            for (note in removed) note.image?.let { app.images.undo[note.id] = it }
        }
    }
    suspend fun restoreAll(notes: List<Note>) = app.images.gate.withLock {
        require(notes.mapNotNull { it.image }.all(app.images::contains))
        app.reminders.mutate { store.restoreAll(notes) }
    }
    suspend fun finishUndo(notes: List<Note>) = app.images.gate.withLock {
        for (note in notes) app.images.undo.remove(note.id)
    }
    suspend fun remind(note: Note, at: Long?) = app.reminders.mutate(note.id) { store.setReminder(note.id, at) }

    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        app.images.gate.withLock {
            val now = System.currentTimeMillis()
            val notes = requireNotNull(app.contentResolver.openInputStream(uri)).use {
                ImageBackup.read(it, now, app.images, app.cacheDir)
            }
            app.reminders.mutate { store.import(notes) }
        }
    }

    suspend fun export(uri: Uri, includeImages: Boolean = false) = withContext(Dispatchers.IO) {
        app.images.gate.withLock {
            val snapshot = store.snapshot()
            val notes = if (includeImages) snapshot else snapshot.filter { it.image == null }
            val now = System.currentTimeMillis()
            if (includeImages) {
                val temp = java.io.File.createTempFile("flow-notes-", ".part", app.cacheDir)
                try {
                    temp.outputStream().use { ImageBackup.write(it, notes, now, app.images) }
                    requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { output ->
                        temp.inputStream().use { it.copyTo(output) }
                    }
                } finally {
                    temp.delete()
                }
            } else {
                requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { NoteJson.write(it, notes, now) }
            }
            notes.size
        }
    }
}
