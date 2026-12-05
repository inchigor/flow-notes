package com.flownotes.android.ui

import com.flownotes.android.data.Note
import java.time.LocalDate

internal enum class TimelineFilter { ALL, FAVORITES, PHOTOS, REMINDERS, TAGS }

internal fun nearestDateIndex(rows: List<Pair<Int, LocalDate>>, selected: LocalDate): Int? {
    val target = rows.filter { (_, date) -> date >= selected }.minByOrNull { (_, date) -> date }
        ?: rows.maxByOrNull { (_, date) -> date }
    return target?.first
}

internal fun noteMatchesFilter(
    note: Note,
    filter: TimelineFilter,
    activeTag: String,
    query: String,
): Boolean {
    val matchesFilter = when (filter) {
        TimelineFilter.ALL -> true
        TimelineFilter.FAVORITES -> note.favorite
        TimelineFilter.PHOTOS -> note.image != null
        TimelineFilter.REMINDERS -> note.pendingReminder != null
        TimelineFilter.TAGS -> {
            val tags = noteTags(note.text)
            tags.isNotEmpty() && (activeTag.isBlank() || tags.any { it.key == activeTag })
        }
    }
    return matchesFilter && note.text.contains(query.trim(), ignoreCase = true)
}
