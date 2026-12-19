package com.flownotes.android.data

internal data class ChecklistItem(
    val lineStart: Int,
    val lineEnd: Int,
    val separatorEnd: Int,
    val markerStart: Int,
    val markerIndex: Int,
    val contentStart: Int,
    val contentEnd: Int,
    val checked: Boolean,
    val text: String,
)

internal data class ChecklistLine(
    val start: Int,
    val contentEnd: Int,
    val separatorEnd: Int,
    val text: String,
    val item: ChecklistItem?,
)

internal data class ChecklistProgress(val done: Int, val total: Int)

private const val CHECKLIST_MARKER = "- [ ] "
private val checklistLinePattern = Regex("""^([ \t]*)(?:-[ \t]+)?\[([ xX])\](?:[ \t]+(.*))?$""")

internal fun checklistLines(text: String): List<ChecklistLine> {
    val result = mutableListOf<ChecklistLine>()
    var start = 0
    var inFence = false
    while (true) {
        val newline = text.indexOf('\n', start)
        val contentEnd = when {
            newline < 0 -> text.length
            newline > start && text[newline - 1] == '\r' -> newline - 1
            else -> newline
        }
        val separatorEnd = if (newline < 0) text.length else newline + 1
        val lineText = text.substring(start, contentEnd)
        val isFence = lineText.trimStart().startsWith("```")
        if (isFence) inFence = !inFence
        val item = if (isFence || inFence) null else parseChecklistLine(text, start, lineText)
        result += ChecklistLine(start, contentEnd, separatorEnd, lineText, item)
        if (newline < 0) break
        start = separatorEnd
        if (start == text.length) {
            result += ChecklistLine(start, start, start, "", null)
            break
        }
        if (start > text.length) break
    }
    return result
}

private fun parseChecklistLine(fullText: String, lineStart: Int, line: String): ChecklistItem? {
    val match = checklistLinePattern.matchEntire(line) ?: return null
    val content = match.groups[3]?.value.orEmpty()
    val relativeMarkerStart = line.indexOf('[')
    val relativeContentStart = if (match.groups[3] == null) line.length else line.length - content.length
    val contentStart = lineStart + relativeContentStart
    val contentEnd = lineStart + line.length
    return ChecklistItem(
        lineStart = lineStart,
        lineEnd = contentEnd,
        separatorEnd = fullText.indexOf('\n', contentEnd).let { if (it >= 0) it + 1 else contentEnd },
        markerStart = lineStart + relativeMarkerStart,
        markerIndex = lineStart + relativeMarkerStart + 1,
        contentStart = contentStart,
        contentEnd = contentEnd,
        checked = match.groups[2]?.value?.lowercase() == "x",
        text = fullText.substring(contentStart, contentEnd),
    )
}

internal fun checklistItems(text: String): List<ChecklistItem> =
    if (text.isEmpty()) emptyList() else checklistLines(text).mapNotNull { it.item }

internal fun checklistProgress(text: String): ChecklistProgress? {
    val items = checklistItems(text)
    if (items.isEmpty()) return null
    return ChecklistProgress(items.count { it.checked }, items.size)
}

internal fun toggleChecklistItem(text: String, item: ChecklistItem): String? {
    val current = checklistItems(text).firstOrNull { it.markerStart == item.markerStart } ?: return null
    val next = text.toCharArray()
    next[current.markerIndex] = if (current.checked) ' ' else 'x'
    return String(next)
}

internal fun insertChecklistItem(text: String, start: Int, end: Int): Pair<String, Int> {
    val from = start.coerceIn(0, text.length)
    val to = end.coerceAtLeast(from).coerceAtMost(text.length)
    val inserted = if (from == 0 || text[from - 1] == '\n') CHECKLIST_MARKER else "\n$CHECKLIST_MARKER"
    return (text.substring(0, from) + inserted + text.substring(to)) to (from + inserted.length)
}

internal fun continueChecklistOnEnter(text: String, start: Int, end: Int): Pair<String, Int>? {
    val lines = checklistLines(text)
    val line = lines.firstOrNull { start <= it.contentEnd } ?: lines.lastOrNull() ?: return null
    val item = line.item ?: return null
    if (line.text.substring(item.contentStart - line.start).isBlank()) {
        val removeStart = when {
            line.start == 0 -> 0
            line.start >= 2 && text[line.start - 2] == '\r' -> line.start - 2
            else -> line.start - 1
        }
        val removeEnd = if (line.start == 0 && line.contentEnd < text.length) line.separatorEnd else line.contentEnd
        return (text.substring(0, removeStart) + text.substring(removeEnd)) to removeStart
    }
    val from = start.coerceIn(0, text.length)
    val to = end.coerceAtLeast(from).coerceAtMost(text.length)
    val indent = line.text.takeWhile { it == ' ' || it == '\t' }
    val inserted = "\n$indent$CHECKLIST_MARKER"
    return (text.substring(0, from) + inserted + text.substring(to)) to (from + inserted.length)
}

internal fun pruneEmptyChecklistItems(text: String): String {
    if (text.isEmpty()) return text
    val lines = checklistLines(text)
    val kept = lines.filter { line ->
        val item = line.item
        item == null || text.substring(item.contentStart, item.contentEnd).isNotBlank()
    }
    if (kept.size == lines.size) return text
    val result = StringBuilder()
    kept.forEachIndexed { index, line ->
        result.append(text, line.start, line.contentEnd)
        if (index < kept.lastIndex) {
            val separator = text.substring(line.contentEnd, line.separatorEnd)
            result.append(separator.ifEmpty { "\n" })
        }
    }
    return result.toString()
}
