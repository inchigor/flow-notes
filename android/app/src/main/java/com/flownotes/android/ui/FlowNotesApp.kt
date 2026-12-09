package com.flownotes.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flownotes.android.Feed
import com.flownotes.android.NotesViewModel
import com.flownotes.android.Page
import com.flownotes.android.R
import com.flownotes.android.data.ChecklistItem
import com.flownotes.android.data.DraftSlot
import com.flownotes.android.data.Note
import com.flownotes.android.data.pruneEmptyChecklistItems
import com.flownotes.android.data.toggleChecklistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

@Composable
fun FlowNotesApp(
    model: NotesViewModel,
    page: Page,
    focusNote: String?,
    onFocusConsumed: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    language: String,
    onLanguage: (String) -> Unit,
    onAskForNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onAllowExact: () -> Unit,
    onCamera: () -> Unit = {},
    onGallery: () -> Unit = {},
    savingImage: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    val holder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val showMessage: (String) -> Unit = { message ->
        scope.launch {
            snackbar.showSnackbar(message)
        }
    }
    val undoDelete: (List<Note>) -> Unit = { notes ->
        scope.launch {
            val label = if (notes.size == 1) context.getString(R.string.note_deleted)
                else context.getString(R.string.notes_deleted_count, notes.size)
            try {
                val action = snackbar.showSnackbar(
                    label,
                    context.getString(R.string.undo),
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (action == SnackbarResult.ActionPerformed) {
                    perform(context, showMessage) { model.restoreAll(notes) }
                }
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { model.finishUndo(notes) }
            }
        }
    }

    BackHandler(page != Page.TIMELINE, onBack = onBack)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
            Box(Modifier.widthIn(max = 720.dp).fillMaxSize().align(Alignment.TopCenter)) {
                holder.SaveableStateProvider(page.name) {
                    when (page) {
                        Page.TIMELINE -> Timeline(
                            model, focusNote, onFocusConsumed, onSettings, onAskForNotifications, showMessage, undoDelete,
                            onCamera, onGallery, savingImage,
                        )
                        Page.CAPTURE -> DraftCapture(model, onBack, showMessage, onCamera, onGallery, savingImage)
                        Page.SETTINGS -> SettingsScreen(
                            model, language, onLanguage, onBack, onAskForNotifications,
                            onOpenNotificationSettings, onAllowExact, showMessage,
                        )
                    }
                }
            }
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .widthIn(max = 560.dp)
                    .padding(horizontal = 12.dp)
                    .padding(bottom = if (page == Page.TIMELINE) 80.dp else 0.dp),
            )
        }
    }
}

private sealed interface TimelineItem {
    val key: String
    data class Day(val value: LocalDate) : TimelineItem { override val key = "date:$value" }
    data class Message(val value: Note) : TimelineItem { override val key = "note:${value.id}" }
}


@Composable
private fun Timeline(
    model: NotesViewModel,
    focusNote: String?,
    onFocusConsumed: () -> Unit,
    onSettings: () -> Unit,
    onAskForNotifications: () -> Unit,
    message: (String) -> Unit,
    undoDelete: (List<Note>) -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    savingImage: Boolean,
) {
    val feed by model.feed.collectAsStateWithLifecycle()
    val draft by model.draft(DraftSlot.TIMELINE).collectAsStateWithLifecycle()
    val access by model.reminderAccess.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val notes = (feed as? Feed.Ready)?.notes.orEmpty()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var filterName by rememberSaveable { mutableStateOf(TimelineFilter.ALL.name) }
    var activeTag by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var reminding by rememberSaveable { mutableStateOf<String?>(null) }
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var highlighted by remember { mutableStateOf<String?>(null) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var viewingImage by rememberSaveable { mutableStateOf<String?>(null) }
    var renamingTag by remember { mutableStateOf<TagCount?>(null) }
    val selecting = selection != null
    val selectedIds = remember(selection) { selection.orEmpty().toSet() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val tagCounts = remember(notes) { collectTags(notes.map { it.text }) }
    val filter = TimelineFilter.entries.first { it.name == filterName }

    val items = remember(notes, filterName, activeTag, query, zone) {
        buildList<TimelineItem> {
            var previousDay: LocalDate? = null
            for (note in notes) {
                if (!noteMatchesFilter(note, filter, activeTag, query)) continue
                val date = Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalDate()
                if (date != previousDay) {
                    add(TimelineItem.Day(date))
                    previousDay = date
                }
                add(TimelineItem.Message(note))
            }
        }.asReversed()
    }

    BackHandler(searching) {
        searching = false
        query = ""
    }
    BackHandler(selecting) {
        if (!deleting) selection = null
    }
    LaunchedEffect(focusNote) {
        if (focusNote != null) {
            selection = null
            confirmDelete = false
            searching = false
            query = ""
            filterName = TimelineFilter.ALL.name
            activeTag = ""
        }
    }
    LaunchedEffect(focusNote, feed, filterName, query) {
        if (focusNote != null && feed is Feed.Ready && filterName == TimelineFilter.ALL.name && query.isEmpty()) {
            val index = items.indexOfFirst { it is TimelineItem.Message && it.value.id == focusNote }
            if (index < 0) message(context.getString(R.string.note_not_found))
            else {
                listState.scrollToItem(index)
                highlighted = focusNote
            }
            onFocusConsumed()
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) {
            delay(2_400)
            highlighted = null
        }
    }
    LaunchedEffect(tagCounts) {
        if (activeTag.isNotBlank() && tagCounts.none { it.key == activeTag }) activeTag = ""
    }
    LaunchedEffect(items, submitted) {
        val target = submitted ?: return@LaunchedEffect
        val index = items.indexOfFirst { it is TimelineItem.Message && it.value.id == target }
        if (index >= 0) {
            listState.requestScrollToItem(index)
            submitted = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            SelectionHeader(
                count = selectedIds.size,
                enabled = !deleting,
                onCancel = { selection = null },
                onSelectAll = {
                    selection = ArrayList(items.filterIsInstance<TimelineItem.Message>().map { it.value.id })
                },
                onDelete = { confirmDelete = true },
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp).heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painterResource(R.drawable.flow_mark), null,
                    Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)),
                )
                Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 25.sp))
                Row {
                    IconButton(onClick = {
                        searching = !searching
                        if (!searching) query = ""
                    }) {
                        if (searching) Icon(Icons.Filled.Close, stringResource(R.string.close))
                        else Icon(Icons.Filled.Search, stringResource(R.string.search))
                    }
                    IconButton(onClick = { showDatePicker = true }) {
                        Icon(Icons.Filled.DateRange, stringResource(R.string.jump_to_date))
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                }
            }
            if (searching) {
                val focus = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).focusRequester(focus),
                    label = { Text(stringResource(R.string.search_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(15.dp),
                )
                LaunchedEffect(Unit) {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }
            val filters = listOf(
                TimelineFilter.ALL to stringResource(R.string.all_notes),
                TimelineFilter.FAVORITES to stringResource(R.string.favorites),
                TimelineFilter.PHOTOS to stringResource(R.string.photos),
                TimelineFilter.REMINDERS to stringResource(R.string.reminders),
                TimelineFilter.TAGS to stringResource(R.string.tags),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
                    filters.forEach { (value, label) ->
                        FeedChip(label, filter == value) {
                            filterName = value.name
                            if (value != TimelineFilter.TAGS) activeTag = ""
                        }
                    }
                }
            }
            if (filter == TimelineFilter.TAGS) {
                if (tagCounts.isEmpty()) {
                    Text(
                        stringResource(R.string.no_tags_yet),
                        Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 36.dp) {
                            tagCounts.forEach { tag ->
                                FeedChip("#${tag.label}", activeTag == tag.key) {
                                    activeTag = if (activeTag == tag.key) "" else tag.key
                                }
                                if (activeTag == tag.key) {
                                    IconButton(onClick = { renamingTag = tag }) {
                                        Icon(
                                            Icons.Filled.Edit,
                                            stringResource(R.string.rename_tag),
                                            Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                feed is Feed.Failed -> EmptyState(stringResource(R.string.load_error), null)
                feed is Feed.Loading -> Unit
                items.isEmpty() && query.isNotBlank() -> EmptyState(stringResource(R.string.empty_search), null)
                items.isEmpty() && filter == TimelineFilter.FAVORITES -> EmptyState(stringResource(R.string.empty_favorites), null)
                items.isEmpty() && filter == TimelineFilter.PHOTOS -> EmptyState(stringResource(R.string.empty_photos), null)
                items.isEmpty() && filter == TimelineFilter.REMINDERS -> EmptyState(stringResource(R.string.empty_reminders), null)
                items.isEmpty() && filter == TimelineFilter.TAGS && activeTag.isNotBlank() -> EmptyState(stringResource(R.string.empty_tag), null)
                items.isEmpty() && filter == TimelineFilter.TAGS -> EmptyState(stringResource(R.string.empty_tags), null)
                items.isEmpty() -> EmptyState(stringResource(R.string.empty_title), stringResource(R.string.empty_hint))
                else -> LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom),
                ) {
                    items(items, key = { it.key }) { row ->
                        when (row) {
                            is TimelineItem.Day -> DateMarker(row.value)
                            is TimelineItem.Message -> MessageBubble(
                                note = row.value,
                                highlighted = highlighted == row.value.id,
                                selecting = selecting,
                                isSelected = row.value.id in selectedIds,
                                onToggleSelection = {
                                    if (!deleting) {
                                        selection = ArrayList(
                                            if (row.value.id in selectedIds) selectedIds - row.value.id
                                            else selectedIds + row.value.id,
                                        )
                                    }
                                },
                                onStartSelection = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    selection = arrayListOf(row.value.id)
                                },
                                onIntentError = { message(context.getString(R.string.external_app_error)) },
                                onOpenTag = { tag ->
                                    searching = false
                                    query = ""
                                    filterName = TimelineFilter.TAGS.name
                                    activeTag = tag.key
                                },
                                onToggleChecklist = { item ->
                                    scope.launch {
                                        perform(context, message) {
                                            val next = toggleChecklistItem(row.value.text, item)
                                            if (next != null && next != row.value.text) {
                                                model.edit(row.value, next)
                                            }
                                        }
                                    }
                                },
                                onFavorite = {
                                    scope.launch { perform(context, message) { model.favorite(row.value) } }
                                },
                                model = model,
                                onViewImage = { viewingImage = row.value.image },
                                onEdit = { editing = row.value.id },
                                onRemind = { reminding = row.value.id },
                                onDelete = {
                                    scope.launch {
                                        perform(context, message) {
                                            val removed = model.deleteAll(listOf(row.value.id))
                                            if (removed.isNotEmpty()) undoDelete(removed)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        if (!selecting) {
            Composer(
                text = draft.text,
                onText = { model.setDraft(DraftSlot.TIMELINE, it) },
                saving = saving || savingImage,
                tagCounts = tagCounts,
                onCamera = onCamera,
                onGallery = onGallery,
                onSubmit = {
                    if (!saving) {
                        saving = true
                        val id = draft.id
                        scope.launch {
                            try {
                                perform(context, message) {
                                    if (model.submit(DraftSlot.TIMELINE)) {
                                        filterName = TimelineFilter.ALL.name
                                        activeTag = ""
                                        searching = false
                                        query = ""
                                        submitted = id
                                    }
                                }
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            )
        }
    }

    viewingImage?.let { image ->
        ImageViewer(model, image) { viewingImage = null }
    }

    if (confirmDelete && selecting) {
        AlertDialog(
            onDismissRequest = { if (!deleting) confirmDelete = false },
            title = { Text(stringResource(R.string.delete_selected_title)) },
            text = { Text(stringResource(R.string.selected_count, selectedIds.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        scope.launch {
                            try {
                                perform(context, message) {
                                    val removed = model.deleteAll(selectedIds)
                                    selection = null
                                    confirmDelete = false
                                    if (removed.isNotEmpty()) undoDelete(removed)
                                }
                            } finally {
                                deleting = false
                            }
                        }
                    },
                    enabled = !deleting && selectedIds.isNotEmpty(),
                ) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, enabled = !deleting) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    renamingTag?.let { tag ->
        RenameTagDialog(
            tag = tag,
            onClose = { renamingTag = null },
            onRename = { label ->
                scope.launch {
                    perform(context, message) {
                        val edits = notes.mapNotNull { note ->
                            renameTag(note.text, tag.key, label)?.let { note.id to it }
                        }
                        model.editAll(edits)
                        if (edits.isNotEmpty() && activeTag == tag.key) activeTag = label.lowercase(Locale.ROOT)
                        renamingTag = null
                        message(context.getString(R.string.tag_renamed))
                    }
                }
            },
        )
    }

    notes.firstOrNull { it.id == editing }?.let { note ->
        EditDialog(note, tagCounts, onClose = { editing = null }) { text ->
            scope.launch {
                perform(context, message) {
                    model.edit(note, text)
                    editing = null
                }
            }
        }
    }

    notes.firstOrNull { it.id == reminding }?.let { note ->
        ReminderDialogs(
            note = note,
            onClose = { reminding = null },
            onSave = { at ->
                scope.launch {
                    perform(context, message) {
                        model.remind(note, at)
                        reminding = null
                        if (at != null && !access.notifications) onAskForNotifications()
                    }
                }
            },
        )
    }

    if (showDatePicker) {
        val todayUtc = LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = todayUtc)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val selected = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            val rows = items.withIndex().mapNotNull { (index, item) ->
                                val note = (item as? TimelineItem.Message)?.value ?: return@mapNotNull null
                                index to Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalDate()
                            }
                            val target = nearestDateIndex(rows, selected)
                            val note = target?.let { index ->
                                (items.getOrNull(index) as? TimelineItem.Message)?.value
                            }
                            if (target == null || note == null) {
                                message(context.getString(R.string.no_notes_on_date))
                            } else {
                                scope.launch {
                                    listState.animateScrollToItem(target)
                                    highlighted = note.id
                                }
                            }
                        }
                        showDatePicker = false
                    },
                ) { Text(stringResource(R.string.go)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.cancel)) }
            },
        ) {
            DatePicker(pickerState, Modifier.verticalScroll(rememberScrollState()))
        }
    }
}

@Composable
private fun SelectionHeader(
    count: Int,
    enabled: Boolean,
    onCancel: () -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(end = 6.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCancel, enabled = enabled) {
            Icon(Icons.Filled.Close, stringResource(R.string.cancel_selection))
        }
        Text(
            stringResource(R.string.selected_count, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onClick = onSelectAll, enabled = enabled) {
            Text(stringResource(R.string.select_all))
        }
        IconButton(onClick = onDelete, enabled = enabled && count > 0) {
            Icon(Icons.Filled.Delete, stringResource(R.string.delete))
        }
    }
}

@Composable
private fun FeedChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        shape = RoundedCornerShape(20.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun TagSuggestionRow(items: List<TagCount>, onPick: (TagCount) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { tag ->
            AssistChip(
                onClick = { onPick(tag) },
                label = { Text("#${tag.label}", style = MaterialTheme.typography.labelMedium) },
                shape = RoundedCornerShape(20.dp),
            )
        }
    }
}

@Composable
private fun EmptyState(title: String, hint: String?) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif),
            textAlign = TextAlign.Center,
        )
        if (hint != null) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DateMarker(date: LocalDate) {
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val label = when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(locale))
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun MessageBubble(
    note: Note,
    model: NotesViewModel,
    onViewImage: () -> Unit,
    highlighted: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    onToggleSelection: () -> Unit,
    onStartSelection: () -> Unit,
    onIntentError: () -> Unit,
    onOpenTag: (NoteTag) -> Unit,
    onToggleChecklist: (ChecklistItem) -> Unit,
    onFavorite: () -> Unit,
    onEdit: () -> Unit,
    onRemind: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val haptics = LocalHapticFeedback.current
    val actions = stringResource(R.string.note_actions)
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 5.dp, bottomStart = 16.dp)
    var menu by remember { mutableStateOf(false) }
    val toggleSelection by rememberUpdatedState(onToggleSelection)
    val openMenu = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = true
    }
    Box(Modifier.fillMaxWidth().padding(start = 24.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .then(if (highlighted || isSelected) Modifier.border(2.dp, colors.primary, shape) else Modifier)
                .semantics(mergeDescendants = true) {
                    if (selecting) {
                        selected = isSelected
                        onClick {
                            toggleSelection()
                            true
                        }
                    } else {
                        onLongClick(label = actions) {
                            openMenu()
                            true
                        }
                    }
                }
                .pointerInput(selecting, haptics) {
                    if (selecting) detectTapGestures(onTap = { toggleSelection() })
                    else detectTapGestures(onLongPress = { openMenu() })
                },
            shape = shape,
            color = if (isSelected) colors.primaryContainer else colors.surfaceContainerHigh,
        ) {
            Column(
                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                note.image?.let { image ->
                    NoteThumbnail(model, image, if (selecting) onToggleSelection else onViewImage, openMenu)
                }
                if (note.text.isNotBlank()) NoteText(
                    text = note.text,
                    linksEnabled = !selecting,
                    selecting = selecting,
                    onOpenLink = { uri -> launchNoteIntent(context, browserIntent(uri), onIntentError) },
                    onOpenTag = onOpenTag,
                    onLongPress = openMenu,
                    onToggleChecklist = onToggleChecklist,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        note.pendingReminder?.let { at ->
                            val label = dateTimeLabel(context, locale, at)
                            Icon(Icons.Filled.Notifications, stringResource(R.string.reminder_title), Modifier.size(13.dp), tint = colors.primary)
                            Text(
                                if (at <= System.currentTimeMillis()) stringResource(R.string.reminder_overdue, label) else label,
                                color = colors.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    if (note.favorite) {
                        Icon(
                            Icons.Filled.Star, stringResource(R.string.favorites),
                            Modifier.size(14.dp), tint = colors.primary,
                        )
                    }
                    Text(timeLabel(context, note.createdAt), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        DropdownMenu(expanded = menu && !selecting, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.select_note)) },
                onClick = { menu = false; onStartSelection() },
            )
            if (note.text.isNotBlank()) DropdownMenuItem(
                text = { Text(stringResource(R.string.share_note)) },
                onClick = {
                    menu = false
                    launchNoteIntent(context, shareNoteIntent(note.text), onIntentError)
                },
            )
            if (note.text.isNotBlank()) DropdownMenuItem(
                text = { Text(stringResource(R.string.copy_note)) },
                onClick = {
                    menu = false
                    copyNoteText(context, note.text)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (note.favorite) R.string.remove_favorite else R.string.add_favorite)) },
                onClick = { menu = false; onFavorite() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit_note)) },
                onClick = { menu = false; onEdit() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (note.pendingReminder == null) R.string.set_reminder else R.string.change_reminder)) },
                onClick = { menu = false; onRemind() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_note), color = colors.error) },
                onClick = { menu = false; onDelete() },
            )
        }
    }
}

private fun launchNoteIntent(context: Context, intent: android.content.Intent, onError: () -> Unit) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError()
    } catch (_: SecurityException) {
        onError()
    }
}

@Composable
private fun Composer(
    text: String,
    onText: (String) -> Unit,
    saving: Boolean,
    tagCounts: List<TagCount>,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(23.dp)
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    LaunchedEffect(text) {
        if (field.text != text) field = TextFieldValue(text, TextRange(text.length))
    }
    val (tagToken, tagItems) = remember(field.text, field.selection.start, tagCounts) {
        tagSuggestions(field.text, field.selection.start, tagCounts)
    }
    HorizontalDivider(color = colors.outlineVariant)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
            .background(colors.surface, shape).border(1.dp, colors.outlineVariant, shape),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!saving && tagItems.isNotEmpty()) {
            TagSuggestionRow(tagItems) { tag ->
                tagToken?.let { token ->
                    val (next, caret) = insertTag(field.text, token, tag.label)
                    field = TextFieldValue(next, TextRange(caret))
                    onText(next)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = field,
                onValueChange = {
                    if (!saving) {
                        field = checklistTextChange(field, it)
                        onText(field.text)
                    }
                },
                modifier = Modifier.weight(1f).clip(shape),
                placeholder = { Text(stringResource(R.string.write_note)) },
                maxLines = 5,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            IconButton(
                enabled = !saving,
                onClick = {
                    field = insertChecklist(field)
                    onText(field.text)
                },
            ) {
                Icon(painterResource(R.drawable.ic_note_checklist), stringResource(R.string.add_checklist))
            }
            PhotoActions(onCamera, onGallery, enabled = !saving)
            FilledIconButton(
                onClick = onSubmit,
                enabled = pruneEmptyChecklistItems(field.text).isNotBlank() && !saving,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.save_note), Modifier.size(19.dp))
            }
        }
    }
}
@Composable
internal fun PageHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
        }
        Text(title, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.titleLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun DraftCapture(
    model: NotesViewModel, onClose: () -> Unit, message: (String) -> Unit,
    onCamera: () -> Unit, onGallery: () -> Unit, savingImage: Boolean,
) {
    val draft by model.draft(DraftSlot.CAPTURE).collectAsStateWithLifecycle()
    val feed by model.feed.collectAsStateWithLifecycle()
    val tagCounts = remember(feed) {
        collectTags((feed as? Feed.Ready)?.notes.orEmpty().map { it.text })
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var saving by remember { mutableStateOf(false) }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(draft.text, TextRange(draft.text.length)))
    }
    LaunchedEffect(draft.text) {
        if (field.text != draft.text) field = TextFieldValue(draft.text, TextRange(draft.text.length))
    }
    val (tagToken, tagItems) = remember(field.text, field.selection.start, tagCounts) {
        tagSuggestions(field.text, field.selection.start, tagCounts)
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.new_note), onClose)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!saving && !savingImage && tagItems.isNotEmpty()) {
                TagSuggestionRow(tagItems) { tag ->
                    tagToken?.let { token ->
                        val (next, caret) = insertTag(field.text, token, tag.label)
                        field = TextFieldValue(next, TextRange(caret))
                        model.setDraft(DraftSlot.CAPTURE, next)
                    }
                }
            }
            OutlinedTextField(
                value = field,
                onValueChange = {
                    if (!saving && !savingImage) {
                        field = checklistTextChange(field, it)
                        model.setDraft(DraftSlot.CAPTURE, field.text)
                    }
                },
                enabled = !saving && !savingImage,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.write_note)) },
                minLines = 4,
                maxLines = 10,
                shape = RoundedCornerShape(15.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    enabled = !saving && !savingImage,
                    onClick = {
                        field = insertChecklist(field)
                        model.setDraft(DraftSlot.CAPTURE, field.text)
                        focus.requestFocus()
                    },
                ) {
                    Icon(painterResource(R.drawable.ic_note_checklist), stringResource(R.string.add_checklist))
                }
                PhotoActions(onCamera, onGallery, enabled = !saving && !savingImage)
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        saving = true
                        scope.launch {
                            try {
                                perform(context, message) {
                                    if (model.submit(DraftSlot.CAPTURE)) {
                                        keyboard?.hide()
                                        onClose()
                                    }
                                }
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = pruneEmptyChecklistItems(draft.text).isNotBlank() && !saving && !savingImage,
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
}

@Composable
private fun RenameTagDialog(
    tag: TagCount,
    onClose: () -> Unit,
    onRename: (String) -> Unit,
) {
    var value by rememberSaveable(tag.key) { mutableStateOf(tag.label) }
    val label = value.trim().trimStart('#').trim()
    val valid = validTagLabel(label)
    val invalid = value.isNotBlank() && !valid
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.rename_tag)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.tag_name)) },
                    isError = invalid,
                )
                if (invalid) {
                    Text(
                        stringResource(R.string.tag_name_invalid),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(label) },
                enabled = valid && label != tag.label,
            ) { Text(stringResource(R.string.rename)) }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun EditDialog(
    note: Note,
    tagCounts: List<TagCount>,
    onClose: () -> Unit,
    onSave: (String) -> Unit,
) {
    var field by rememberSaveable(note.id, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(note.text, TextRange(note.text.length)))
    }
    val (tagToken, tagItems) = remember(field.text, field.selection.start, tagCounts) {
        tagSuggestions(field.text, field.selection.start, tagCounts)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.edit_note)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tagItems.isNotEmpty()) {
                    TagSuggestionRow(tagItems) { tag ->
                        tagToken?.let { token ->
                            val (next, caret) = insertTag(field.text, token, tag.label)
                            field = TextFieldValue(next, TextRange(caret))
                        }
                    }
                }
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = checklistTextChange(field, it) },
                    minLines = 3,
                    maxLines = 7,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                TextButton(
                    onClick = { field = insertChecklist(field) },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Icon(painterResource(R.drawable.ic_note_checklist), stringResource(R.string.add_checklist))
                    Text(stringResource(R.string.add_checklist), Modifier.padding(start = 6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(field.text) },
                enabled = (pruneEmptyChecklistItems(field.text).isNotBlank() || note.image != null) &&
                    pruneEmptyChecklistItems(field.text).trim() != note.text,
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun timeLabel(context: Context, at: Long): String =
    android.text.format.DateFormat.getTimeFormat(context).format(Date(at))

internal fun dateTimeLabel(
    context: Context,
    locale: Locale,
    at: Long,
    now: Instant = Instant.now(),
): String {
    val zone = ZoneId.systemDefault()
    val moment = Instant.ofEpochMilli(at).atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val date = moment.toLocalDate()
    val day = when (date) {
        today -> context.getString(R.string.today)
        today.plusDays(1) -> context.getString(R.string.tomorrow)
        else -> {
            val skeleton = if (date.year == today.year) "MMMd" else "yMMMd"
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
            date.format(DateTimeFormatter.ofPattern(pattern, locale))
        }
    }
    return "$day, ${moment.format(DateTimeFormatter.ofPattern("HH:mm", locale))}"
}

internal suspend fun perform(
    context: Context,
    message: (String) -> Unit,
    errorMessage: Int = R.string.save_error,
    block: suspend () -> Unit,
) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        message(context.getString(errorMessage))
    }
}
