package com.flownotes.android.ui

import java.util.Locale

internal data class NoteTag(val start: Int, val end: Int, val label: String, val key: String)

internal data class TagCount(val key: String, val label: String, val count: Int)

internal data class TagToken(val start: Int, val end: Int, val query: String)

private const val MAX_TAG_LENGTH = 64
private val tagPattern = Regex("""(^|[\s(\[{«„"'])#([\p{L}\p{N}_](?:[\p{L}\p{N}_-]*[\p{L}\p{N}_])?)""")
private val activeTagPattern = Regex("""(^|[\s(\[{«„"'])#([\p{L}\p{N}_-]*)$""")

internal fun noteTags(text: String): List<NoteTag> {
    if (text.isEmpty()) return emptyList()
    return tagPattern.findAll(text).mapNotNull { match ->
        val label = match.groups[2]?.value ?: return@mapNotNull null
        val range = match.groups[2]?.range ?: return@mapNotNull null
        if (label.length > MAX_TAG_LENGTH) return@mapNotNull null
        NoteTag(range.first - 1, range.last + 1, label, label.lowercase(Locale.ROOT))
    }.toList()
}

internal fun collectTags(texts: Iterable<String>): List<TagCount> {
    val tags = linkedMapOf<String, TagCount>()
    for (text in texts) {
        val seen = mutableSetOf<String>()
        for (tag in noteTags(text)) {
            if (!seen.add(tag.key)) continue
            val existing = tags[tag.key]
            tags[tag.key] = if (existing == null) {
                TagCount(tag.key, tag.label, 1)
            } else {
                existing.copy(count = existing.count + 1)
            }
        }
    }
    return tags.values.sortedBy { it.key }
}

internal fun activeTagToken(text: String, caret: Int): TagToken? {
    if (text.isEmpty() || caret < 0 || caret > text.length) return null
    val before = text.substring(0, caret)
    val match = activeTagPattern.find(before) ?: return null
    if (match.range.last != before.lastIndex) return null
    val query = match.groups[2]?.value ?: return null
    if (query.length > MAX_TAG_LENGTH) return null
    return TagToken(caret - query.length - 1, caret, query)
}

internal fun tagSuggestions(
    text: String,
    caret: Int,
    tags: List<TagCount>,
    limit: Int = 5,
): Pair<TagToken?, List<TagCount>> {
    val token = activeTagToken(text, caret) ?: return null to emptyList()
    val query = token.query.lowercase(Locale.ROOT)
    return token to tags.filter { it.key.startsWith(query) }.take(limit)
}

internal fun insertTag(text: String, token: TagToken, label: String): Pair<String, Int> {
    val trailing = if (token.end >= text.length) " " else ""
    val next = text.substring(0, token.start) + "#" + label + trailing + text.substring(token.end)
    return next to (token.start + label.length + 1 + trailing.length)
}

internal fun renameTag(text: String, key: String, label: String): String? {
    val matches = noteTags(text).filter { it.key == key }
    if (matches.isEmpty()) return null
    var next = text
    for (tag in matches.asReversed()) {
        next = next.substring(0, tag.start) + "#" + label + next.substring(tag.end)
    }
    return next
}

internal fun validTagLabel(label: String): Boolean {
    if (label.isEmpty() || label.length > MAX_TAG_LENGTH) return false
    val tags = noteTags("#$label")
    return tags.size == 1 && tags[0].start == 0 && tags[0].end == label.length + 1
}
