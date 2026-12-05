package com.flownotes.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownotes.android.data.Note
import com.flownotes.android.ui.TimelineFilter
import com.flownotes.android.ui.nearestDateIndex
import com.flownotes.android.ui.noteMatchesFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class TimelineFiltersTest {
    private val tagged = Note(
        id = "tagged",
        text = "#Work favorite",
        createdAt = 1L,
        updatedAt = 1L,
        favorite = true,
        remindAt = 2L,
        image = "image",
    )
    private val plain = Note("plain", "plain note", 2L, 2L)

    @Test fun filtersAreIndependentAndSearchCombinesWithThem() {
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.ALL, "", ""))
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.FAVORITES, "", ""))
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.PHOTOS, "", ""))
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.REMINDERS, "", ""))
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.TAGS, "", ""))
        assertTrue(noteMatchesFilter(tagged, TimelineFilter.TAGS, "work", ""))
        assertFalse(noteMatchesFilter(tagged, TimelineFilter.TAGS, "other", ""))
        assertFalse(noteMatchesFilter(tagged, TimelineFilter.FAVORITES, "", "missing"))
        assertFalse(noteMatchesFilter(plain, TimelineFilter.TAGS, "", ""))
        assertTrue(noteMatchesFilter(plain, TimelineFilter.ALL, "", "PLAIN"))
    }

    @Test fun finishedRemindersDoNotAppearInTheRemindersFilter() {
        val finished = tagged.copy(reminderFinishedAt = 3L)
        assertFalse(noteMatchesFilter(finished, TimelineFilter.REMINDERS, "", ""))
    }

    @Test fun dateJumpUsesTheNearestNoteOnOrAfterTheSelectedDay() {
        val rows = listOf(
            0 to LocalDate.of(2026, 12, 5),
            1 to LocalDate.of(2026, 12, 3),
            2 to LocalDate.of(2026, 12, 1),
        )
        assertEquals(1, nearestDateIndex(rows, LocalDate.of(2026, 12, 2)))
        assertEquals(0, nearestDateIndex(rows, LocalDate.of(2026, 12, 6)))
        assertEquals(2, nearestDateIndex(rows, LocalDate.of(2026, 11, 30)))
        assertNull(nearestDateIndex(emptyList(), LocalDate.of(2026, 12, 2)))
    }
}
