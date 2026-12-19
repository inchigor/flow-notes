package com.flownotes.android

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownotes.android.data.checklistItems
import com.flownotes.android.data.checklistProgress
import com.flownotes.android.data.continueChecklistOnEnter
import com.flownotes.android.data.insertChecklistItem
import com.flownotes.android.data.pruneEmptyChecklistItems
import com.flownotes.android.data.toggleChecklistItem
import com.flownotes.android.ui.checklistTextChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoteChecklistsTest {
    @Test fun findsBareAndDashedItemsWithoutMatchingInlineBrackets() {
        val text = "Shopping\n- [ ] Milk\n[x] Done\n  - [X] Eggs\ntext [ ] not an item"
        val items = checklistItems(text)
        assertEquals(listOf("Milk", "Done", "Eggs"), items.map { it.text })
        assertEquals(listOf(false, true, true), items.map { it.checked })
        assertEquals(2, checklistProgress(text)?.done)
        assertEquals(3, checklistProgress(text)?.total)
    }

    @Test fun treatsFencedExamplesAsPlainTextAndResumesAfterTheFence() {
        val block = "  ```markdown\r\n- [ ] example\r\n[x] done\r\n- [ ] \r\n  ```"
        val text = "$block\r\n- [ ] \r\n- [ ] example"
        val items = checklistItems(text)
        assertEquals(listOf("", "example"), items.map { it.text })
        assertEquals(0, checklistProgress(text)?.done)
        assertEquals(2, checklistProgress(text)?.total)
        assertEquals("$block\r\n- [ ] example", pruneEmptyChecklistItems(text))
        assertNull(toggleChecklistItem(text, items[1].copy(markerStart = text.indexOf('['))))
        assertEquals("$block\r\n- [ ] \r\n- [x] example", toggleChecklistItem(text, items[1]))
        val inside = text.indexOf("example")
        assertNull(continueChecklistOnEnter(text, inside, inside))
        assertEquals("$text\n- [ ] ", continueChecklistOnEnter(text, text.length, text.length)?.first)
    }

    @Test fun unclosedFenceProtectsChecklistExamplesThroughTheLastLine() {
        val text = "```\n- [ ] example\n- [ ] "
        assertEquals(0, checklistItems(text).size)
        assertNull(checklistProgress(text))
        assertEquals(text, pruneEmptyChecklistItems(text))
        assertNull(continueChecklistOnEnter(text, text.length, text.length))
    }

    @Test fun togglesOnlyTheMarkerCharacter() {
        val text = "Shopping\n- [ ] Milk\n- [x] Eggs"
        val first = checklistItems(text)[0]
        assertEquals("Shopping\n- [x] Milk\n- [x] Eggs", toggleChecklistItem(text, first))
        val second = checklistItems(text)[1]
        assertEquals("Shopping\n- [ ] Milk\n- [ ] Eggs", toggleChecklistItem(text, second))
    }

    @Test fun insertsAndContinuesItemsAndRemovesAnEmptyTrailingItemOnEnter() {
        assertEquals("Shopping\n- [ ] " to 15, insertChecklistItem("Shopping", 8, 8))
        assertEquals("- [ ] Milk\n- [ ] " to 17, continueChecklistOnEnter("- [ ] Milk", 10, 10))
        assertEquals("- [ ] Milk" to 10, continueChecklistOnEnter("- [ ] Milk\n- [ ] ", 17, 17))
        assertEquals("a\nb" to 1, continueChecklistOnEnter("a\n- [ ] \nb", 7, 7))
        assertEquals("  - [ ] sub\n  - [ ] " to 20, continueChecklistOnEnter("  - [ ] sub", 11, 11))
        assertNull(continueChecklistOnEnter("plain note", 5, 5))
        assertEquals("Shopping\n- [ ] Milk\n- [ ] " to 26, continueChecklistOnEnter("Shopping\n- [ ] Milk", 19, 19))
    }

    @Test fun textFieldEnterUsesChecklistContinuationOnlyForAnInsertedNewline() {
        val previous = TextFieldValue("- [ ] Milk", TextRange(10))
        val entered = TextFieldValue("- [ ] Milk\n", TextRange(11))
        val changed = checklistTextChange(previous, entered)
        assertEquals("- [ ] Milk\n- [ ] ", changed.text)
        assertEquals(17, changed.selection.start)

        val plainPrevious = TextFieldValue("plain", TextRange(5))
        val plainEntered = TextFieldValue("plain\n", TextRange(6))
        assertEquals(plainEntered, checklistTextChange(plainPrevious, plainEntered))
    }

    @Test fun prunesEmptyItemsButKeepsCheckedItems() {
        assertEquals(
            "- [ ] Milk\n- [x] Eggs",
            pruneEmptyChecklistItems("- [ ] Milk\n- [ ] \n- [x] Eggs\n- [ ]"),
        )
        assertEquals("", pruneEmptyChecklistItems("- [ ] "))
    }
}
