package com.flownotes.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownotes.android.ui.TagToken
import com.flownotes.android.ui.activeTagToken
import com.flownotes.android.ui.collectTags
import com.flownotes.android.ui.insertTag
import com.flownotes.android.ui.noteLinks
import com.flownotes.android.ui.noteTags
import com.flownotes.android.ui.renameTag
import com.flownotes.android.ui.tagSuggestions
import com.flownotes.android.ui.validTagLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoteTagsTest {
    @Test fun findsCyrillicAndLatinTagsButNotUrlsOrCSharp() {
        val text = "#Идея and #Work C# https://example.org/#fragment (#тег_2)"
        assertEquals(listOf("Идея", "Work", "тег_2"), noteTags(text).map { it.label })
        assertEquals(listOf("#Идея", "#Work", "#тег_2"), noteTags(text).map { text.substring(it.start, it.end) })
        assertEquals(listOf("идея", "work", "тег_2"), noteTags(text).map { it.key })
    }

    @Test fun ignoresTrailingPunctuationAndTooLongTags() {
        val tags = noteTags("#tag, #tag- #tag_foo ${"#".plus("x".repeat(65))}")
        assertEquals(listOf("#tag", "#tag", "#tag_foo"), tags.map { "#${it.label}" })
    }

    @Test fun aTagAfterAUrlDoesNotOverlapTheLink() {
        val text = "https://mvd.gov.by/m/ru/private/home/messages #gai"
        val link = noteLinks(text).single()
        val tag = noteTags(text).single()
        assertTrue(tag.start >= link.end)
        assertEquals("#gai", text.substring(tag.start, tag.end))
    }

    @Test fun countsOneTagPerNoteCaseInsensitively() {
        val tags = collectTags(listOf("#Работа #работа", "#WORK", "no tags"))
        assertEquals(listOf("work", "работа"), tags.map { it.key })
        assertEquals(listOf(1, 1), tags.map { it.count })
    }

    @Test fun completesOnlyTheActiveTrailingTag() {
        val text = "Plan #Ра"
        assertEquals(TagToken(5, 8, "Ра"), activeTagToken(text, text.length))
        assertNull(activeTagToken("https://example.org/#tag", "https://example.org/#tag".length))
        assertNull(activeTagToken("C#", 2))

        val tags = collectTags(listOf("#Работа", "#Разное", "#Отдых"))
        val (token, items) = tagSuggestions(text, text.length, tags)
        assertEquals(TagToken(5, 8, "Ра"), token)
        assertEquals(listOf("работа", "разное"), items.map { it.key })
    }

    @Test fun renamesWholeTagsOnlyAndKeepsOtherText() {
        assertEquals("#Job and #workout #Job", renameTag("#Work and #workout #WORK", "work", "Job"))
        assertNull(renameTag("no tags", "work", "Job"))
    }

    @Test fun validatesTagLabels() {
        assertTrue(validTagLabel("Job-2"))
        assertTrue(validTagLabel("работа"))
        assertFalse(validTagLabel("-job"))
        assertFalse(validTagLabel("two words"))
        assertFalse(validTagLabel("x".repeat(65)))
    }

    @Test fun insertsTheTagAndKeepsExistingText() {
        val token = TagToken(5, 8, "Ра")
        val (next, caret) = insertTag("Plan #Ра and rest", token, "Работа")
        assertEquals("Plan #Работа and rest", next)
        assertEquals(12, caret)
        val (atEnd, endCaret) = insertTag("Plan #Ра", token, "Работа")
        assertEquals("Plan #Работа ", atEnd)
        assertEquals(13, endCaret)
    }
}
