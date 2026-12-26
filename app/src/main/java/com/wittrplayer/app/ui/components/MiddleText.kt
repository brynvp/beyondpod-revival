package com.wittrplayer.app.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

/**
 * A name or title. One that is too long is shortened in the middle, so that its ending stays visible: the names of books, parts and
 * episodes of a series often differ only there. A screen reader gets the whole text.
 */
@Composable
fun MiddleText(
    text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, maxLines: Int = 1
) {
    if (maxLines == 1) {
        Text(text, modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        return
    }
    val measurer = rememberTextMeasurer()
    val merged = style.merge(color = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } })
    var shown by remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout(
        content = {},
        modifier = modifier
            // As a Text does: the layout that is drawn, for a screen reader and for tests
            .semantics { this.text = AnnotatedString(text); getTextLayoutResult { results -> shown?.let { results.add(it) } != null } }
            .drawBehind { shown?.let { drawText(it) } }
    ) { _, constraints ->
        val result = MiddleCut.fit(text, maxLines) { candidate ->
            // A centred text takes the whole width, or it would stand at the start
            val minWidth = if (merged.textAlign == TextAlign.Center && constraints.hasBoundedWidth) constraints.maxWidth else 0
            measurer.measure(candidate, merged, maxLines = maxLines, constraints = Constraints(minWidth = minWidth, maxWidth = constraints.maxWidth))
        }
        shown = result
        layout(result.size.width.coerceIn(constraints.minWidth, constraints.maxWidth), result.size.height.coerceAtLeast(constraints.minHeight)) {}
    }
}

internal object MiddleCut {
    private const val LONGEST = 600   // nothing longer fits on a few lines, and measuring costs time

    /** [text] with [kept] of its characters, half from each end. */
    fun cut(text: String, kept: Int): String {
        if (kept >= text.length) return text
        val end = kept / 2
        return text.take(kept - end).trimEnd() + "…" + text.takeLast(end).trimStart()
    }

    /** The longest form of [text] that [measure] finds to fit. */
    fun fit(text: String, maxLines: Int, measure: (String) -> TextLayoutResult): TextLayoutResult {
        val whole = measure(text.take(LONGEST).let { if (it.length < text.length) cut(text, LONGEST) else it })
        if (!whole.overflows(maxLines)) return whole
        var low = 2
        var high = minOf(text.length, LONGEST) - 1
        var best = measure(cut(text, low))
        while (low <= high) {
            val middle = (low + high) / 2
            val result = measure(cut(text, middle))
            if (result.overflows(maxLines)) high = middle - 1 else { best = result; low = middle + 1 }
        }
        return best
    }

    private fun TextLayoutResult.overflows(maxLines: Int) = hasVisualOverflow || lineCount > maxLines
}
