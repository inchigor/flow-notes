package com.flownotes.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration

internal data class NoteLink(val start: Int, val end: Int, val uri: Uri)

private val webAddress = Regex("""(?<![\p{L}\p{N}_+.-])https?://[^\s<>"“”«»\p{Cntrl}]+""", RegexOption.IGNORE_CASE)
private val trailingPunctuation = ".,;:!?…"

internal fun noteLinks(text: String): List<NoteLink> = webAddress.findAll(text).mapNotNull { match ->
    var address = match.value.trimEnd { it in trailingPunctuation }
    while (true) {
        val close = address.lastOrNull() ?: break
        val open = when (close) {
            ')' -> '('
            ']' -> '['
            '}' -> '{'
            else -> break
        }
        if (address.count { it == close } <= address.count { it == open }) break
        address = address.dropLast(1).trimEnd { it in trailingPunctuation }
    }
    val uri = Uri.parse(address).normalizeScheme()
    if (uri.host.isNullOrBlank()) null else NoteLink(match.range.first, match.range.first + address.length, uri)
}.toList()

internal fun browserIntent(uri: Uri): Intent =
    Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).apply {
        // Resolve against the scheme alone so verified domain-specific app links are excluded.
        selector = Intent(Intent.ACTION_VIEW, Uri.fromParts(uri.scheme, "", null))
            .addCategory(Intent.CATEGORY_BROWSABLE)
    }

internal fun shareNoteIntent(text: String): Intent =
    Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
        null,
    )

@Composable
internal fun NoteText(
    text: String,
    linksEnabled: Boolean,
    onOpenLink: (Uri) -> Unit,
    onLongPress: () -> Unit,
) {
    val links = remember(text) { noteLinks(text) }
    if (links.isEmpty()) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        return
    }

    val linkColor = MaterialTheme.colorScheme.primary
    val styled = remember(text, links, linkColor) {
        buildAnnotatedString {
            append(text)
            for (link in links) {
                addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), link.start, link.end)
            }
        }
    }
    val openLink by rememberUpdatedState(onOpenLink)
    val longPress by rememberUpdatedState(onLongPress)
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val actions = if (linksEnabled) {
        Modifier.semantics {
            customActions = links.map { link ->
                CustomAccessibilityAction(text.substring(link.start, link.end)) {
                    openLink(link.uri)
                    true
                }
            }
        }.pointerInput(links) {
            // This gesture owns both tap and long-press when the press starts in linked text.
            detectTapGestures(
                onLongPress = { longPress() },
                onTap = { position ->
                    val result = layout ?: return@detectTapGestures
                    val line = result.getLineForVerticalPosition(position.y)
                    if (position.x < result.getLineLeft(line) || position.x > result.getLineRight(line)) {
                        return@detectTapGestures
                    }
                    val offset = result.getOffsetForPosition(position)
                    val hit = links.firstOrNull { link ->
                        (offset - 1..offset).any { index ->
                            index in link.start until link.end && result.getBoundingBox(index).contains(position)
                        }
                    }
                    if (hit != null) openLink(hit.uri)
                },
            )
        }
    } else {
        Modifier
    }
    Text(styled, modifier = actions, style = MaterialTheme.typography.bodyLarge, onTextLayout = { layout = it })
}
