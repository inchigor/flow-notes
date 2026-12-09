package com.flownotes.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.flownotes.android.R
import com.flownotes.android.data.ChecklistItem
import com.flownotes.android.data.checklistItems
import com.flownotes.android.data.checklistLines
import com.flownotes.android.data.checklistProgress
import com.flownotes.android.data.continueChecklistOnEnter
import com.flownotes.android.data.insertChecklistItem

internal fun checklistTextChange(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (previous.selection.start != previous.selection.end) return next
    val caret = previous.selection.start
    if (
        next.text.length != previous.text.length + 1 ||
        next.selection.start != caret + 1 ||
        next.selection.end != caret + 1 ||
        next.text.substring(0, caret) != previous.text.substring(0, caret) ||
        next.text.getOrNull(caret) != '\n' ||
        next.text.substring(caret + 1) != previous.text.substring(caret)
    ) return next
    val continued = continueChecklistOnEnter(previous.text, caret, caret) ?: return next
    return TextFieldValue(continued.first, TextRange(continued.second))
}

internal fun insertChecklist(field: TextFieldValue): TextFieldValue {
    val next = insertChecklistItem(field.text, field.selection.start, field.selection.end)
    return TextFieldValue(next.first, TextRange(next.second))
}

@Composable
internal fun NoteText(
    text: String,
    linksEnabled: Boolean,
    selecting: Boolean,
    onOpenLink: (android.net.Uri) -> Unit,
    onOpenTag: (NoteTag) -> Unit,
    onLongPress: () -> Unit,
    onToggleChecklist: (ChecklistItem) -> Unit,
) {
    val items = remember(text) { checklistItems(text) }
    if (items.isEmpty()) {
        StyledNoteText(text, linksEnabled, onOpenLink, onOpenTag, onLongPress)
        return
    }

    val blocks = remember(text) {
        val lines = checklistLines(text)
        buildList<Any> {
            var plain = mutableListOf<String>()
            for (line in lines) {
                val item = line.item
                if (item == null) {
                    plain.add(line.text)
                } else {
                    if (plain.isNotEmpty()) {
                        add(plain.joinToString("\n"))
                        plain = mutableListOf()
                    }
                    add(item)
                }
            }
            if (plain.isNotEmpty()) add(plain.joinToString("\n"))
        }
    }
    val progress = remember(text) { checklistProgress(text) }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        blocks.forEach { block ->
            if (block is String) {
                StyledNoteText(block, linksEnabled, onOpenLink, onOpenTag, onLongPress)
            } else if (block is ChecklistItem) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 24.dp) {
                        Checkbox(
                            checked = block.checked,
                            onCheckedChange = { onToggleChecklist(block) },
                            enabled = !selecting,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Box(
                        Modifier.weight(1f).padding(top = 2.dp)
                            .alpha(if (block.checked) 0.62f else 1f),
                    ) {
                        if (block.text.isNotBlank()) {
                            StyledNoteText(block.text, linksEnabled, onOpenLink, onOpenTag, onLongPress)
                        } else {
                            Text("")
                        }
                    }
                }
            }
        }
        progress?.let {
            Text(
                stringResource(R.string.checklist_progress, it.done, it.total),
                Modifier.padding(top = 2.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
