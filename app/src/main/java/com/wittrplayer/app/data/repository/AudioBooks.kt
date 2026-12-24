package com.wittrplayer.app.data.repository

/** A folder that was read. [parent] is null for the folder that the user picked. */
class FolderNode(val uri: String, val name: String, val parent: FolderNode? = null) {
    val path: List<String> get() = parent?.let { it.path + name.replace('/', '_') } ?: emptyList()
}

class FoundFile(val file: FolderFile, val folder: FolderNode)

/** @param path the place of the file in the folder of its book, for example "CD1/01.mp3" */
class BookFile(val file: FolderFile, val path: String)

class Book(val folder: FolderNode, val title: String, val files: List<BookFile>)

/** Decides which files are one book. Pure Kotlin, so the rules can be unit tested. */
object AudioBooks {

    // "Part 1 - The Fellowship" can be a book of its own, "CD1 - The Shire" cannot
    private val PART = Regex("""(?:(?:cd|disc|disk)[\s._#-]*\d+(?:\D.*)?|part[\s._#-]*\d+(?:\s*(?:of|/)\s*\d+)?)""", RegexOption.IGNORE_CASE)

    /** True for a folder such as "CD1", "CD 2", "Disc 1" or "Part 3", which belongs to the book in the folder above it. */
    fun isPart(folderName: String): Boolean = PART.matches(folderName.trim())

    /** One book for each folder that holds audio, the picked folder first and the rest by name. */
    fun separate(files: List<FoundFile>): List<Book> {
        val groups = files.groupBy { bookFolder(it.folder) }.entries.sortedBy { (folder, _) -> FilePathKey((folder.path + "").joinToString("/")) }
        val sameName = groups.groupingBy { it.key.name.lowercase() }.eachCount()
        return groups.map { (folder, found) ->
            val above = folder.parent?.name?.takeIf { sameName.getValue(folder.name.lowercase()) > 1 }
            Book(folder, if (above == null) folder.name else "${folder.name} ($above)", inFolder(folder, found))
        }
    }

    fun asOne(root: FolderNode, files: List<FoundFile>): Book = Book(root, root.name, inFolder(root, files))

    private fun bookFolder(folder: FolderNode): FolderNode {
        var book = folder
        while (isPart(book.name)) book = book.parent ?: break
        return book
    }

    private fun inFolder(folder: FolderNode, files: List<FoundFile>): List<BookFile> {
        val depth = folder.path.size
        return files.map { BookFile(it.file, (it.folder.path.drop(depth) + it.file.name.replace('/', '_')).joinToString("/")) }
    }
}
