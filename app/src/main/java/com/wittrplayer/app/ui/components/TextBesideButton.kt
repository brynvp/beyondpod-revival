package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp

/**
 * A text with a button at its end. The button stands beside the text while that leaves the text most of the row, and below it
 * otherwise: with large text on a narrow phone a button beside it broke words in the middle ("Last bac" and "kup").
 */
@Composable
fun TextBesideButton(modifier: Modifier = Modifier, button: @Composable () -> Unit, text: @Composable () -> Unit) {
    Layout(content = { Box { text() }; Box { button() } }, modifier = modifier) { (words, action), constraints ->
        val gap = 12.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placedAction = action.measure(loose)
        // Beside it only while the text keeps the larger part of the row, and room for its longest word
        val left = constraints.maxWidth - placedAction.width - gap
        val beside = placedAction.width == 0 || (left >= constraints.maxWidth / 2 && left >= words.minIntrinsicWidth(constraints.maxHeight))
        val room = if (beside && placedAction.width > 0) constraints.maxWidth - placedAction.width - gap else constraints.maxWidth
        val placedWords = words.measure(loose.copy(maxWidth = room.coerceAtLeast(0)))
        val height = if (beside) maxOf(placedWords.height, placedAction.height) else placedWords.height + 4.dp.roundToPx() + placedAction.height
        layout(constraints.maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            if (beside) {
                placedWords.placeRelative(0, (height - placedWords.height) / 2)
                placedAction.placeRelative(constraints.maxWidth - placedAction.width, (height - placedAction.height) / 2)
            } else {
                placedWords.placeRelative(0, 0)
                placedAction.placeRelative(constraints.maxWidth - placedAction.width, height - placedAction.height)
            }
        }
    }
}

/**
 * A technical name that may go on at the next line after a dot, a hyphen or a slash, such as "androidx.compose.foundation". Without this
 * it breaks wherever the line happens to end, in the middle of a word.
 */
fun String.breakable(): String = replace(Regex("(?<=[./_-])(?=[\\p{L}\\p{N}])"), "\u200B")
