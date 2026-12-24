package com.wittrplayer.app.data.repository

import java.text.Normalizer
import java.util.Locale

/** A text for sorting as people do: "Part 2" comes before "Part 10". Capitals, accents and leading zeros do not matter. */
class NaturalKey(text: String) : Comparable<NaturalKey> {

    private val pieces: List<String> = PIECES.findAll(
        Normalizer.normalize(text.trim(), Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT)
    ).map { it.value }.toList()

    override fun compareTo(other: NaturalKey): Int {
        for (i in 0 until minOf(pieces.size, other.pieces.size)) {
            val difference = compare(pieces[i], other.pieces[i])
            if (difference != 0) return difference
        }
        return pieces.size - other.pieces.size
    }

    private fun compare(a: String, b: String): Int {
        if (!a[0].isAsciiDigit() || !b[0].isAsciiDigit()) return a.compareTo(b)
        // Not as numbers: a date with a time in a file name can be too long for those
        val x = a.trimStart('0')
        val y = b.trimStart('0')
        return if (x.length != y.length) x.length - y.length else x.compareTo(y)
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'

    private companion object {
        val PIECES = Regex("[0-9]+|[^0-9]+")
        val ACCENTS = Regex("\\p{Mn}+")
    }
}

/** The place of a file in a folder and its subfolders. The files of a folder itself come before those in its subfolders. */
class FilePathKey(path: String) : Comparable<FilePathKey> {

    private val folders = path.split('/').dropLast(1).map(::NaturalKey)
    private val name = NaturalKey(path.substringAfterLast('/').substringBeforeLast('.'))

    override fun compareTo(other: FilePathKey): Int {
        for (i in 0 until minOf(folders.size, other.folders.size)) {
            val difference = folders[i].compareTo(other.folders[i])
            if (difference != 0) return difference
        }
        return if (folders.size != other.folders.size) folders.size - other.folders.size else name.compareTo(other.name)
    }
}
