package com.wittrplayer.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult

/**
 * The texts on screen in which a word goes on at the next line, such as "Download" and "s". A word is broken when a line ends with a
 * letter or digit and the next one starts with one.
 */
fun SemanticsNodeInteractionsProvider.brokenWords(): List<String> {
    // A word of 20 letters or more fits on no line of a narrow phone with large text, such as "localbroadcastmanager" in the licences
    fun isTooLong(text: String, at: Int): Boolean {
        val start = text.take(at).indexOfLast { !it.isLetterOrDigit() } + 1
        val end = text.indexOfFirst(at) { !it.isLetterOrDigit() }
        return end - start >= 20
    }

    val found = mutableListOf<String>()
    fun look(node: SemanticsNode) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val isShown = node.layoutInfo.isPlaced && node.boundsInRoot.let { it.width > 0 && it.height > 0 }
        if (isShown && node.config.getOrNull(SemanticsProperties.EditableText) == null) for (layout in layouts) {
            val text = layout.layoutInput.text.text
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit() && !isTooLong(text, end)) {
                    found += "\"$text\" breaks after \"${text.substring(layout.getLineStart(line), end)}\""
                }
            }
        }
        node.children.forEach(::look)
    }
    onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::look)
    return found.distinct()
}

private fun String.indexOfFirst(from: Int, predicate: (Char) -> Boolean): Int = (from until length).firstOrNull { predicate(this[it]) } ?: length
