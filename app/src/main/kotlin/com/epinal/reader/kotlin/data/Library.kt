package com.epinal.reader.kotlin.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.epinal.core.Annotations
import com.epinal.core.Book
import com.epinal.core.EpubFile
import com.epinal.core.Hashes
import com.epinal.core.LibraryStore
import java.io.File
import java.io.IOException

/**
 * Bibliothèque locale de l'application : fichiers EPUB copiés dans le stockage
 * privé, catalogue JSON atomique, couvertures et annotations — l'équivalent
 * natif de storage.dart du lecteur Flutter.
 */
class Library(context: Context) {
    private val root = File(context.filesDir, "library").apply { mkdirs() }
    private val booksDir = File(root, "books").apply { mkdirs() }
    private val store = LibraryStore(root)

    val books: MutableList<Book> = store.loadBooks()
    val categories: MutableList<String> = store.loadCategories()

    fun file(book: Book): File = File(booksDir, "${book.id}.epub")
    fun coverFile(book: Book): File = File(booksDir, "${book.id}.jpg")
    fun previousFile(book: Book): File = File(booksDir, "${book.id}.prev.epub")

    fun saveLibrary() = store.saveBooks(books)
    fun saveCategories() = store.saveCategories(categories)

    fun loadAnnotations(bookId: String): Annotations = store.loadAnnotations(bookId)
    fun saveAnnotations(bookId: String, annotations: Annotations) = store.saveAnnotations(bookId, annotations)

    fun byId(id: String): Book? = books.find { it.id == id }

    /** Recherche titre/auteur, filtre catégorie (null = toutes), tri par titre. */
    fun filtered(query: String, category: String?): List<Book> {
        val q = query.trim()
        return books
            .filter { book ->
                val matchesQuery = q.isEmpty() ||
                    book.title.contains(q, ignoreCase = true) ||
                    book.author.contains(q, ignoreCase = true)
                val matchesCategory = when (category) {
                    null -> true
                    "" -> book.categories.isEmpty()
                    else -> category in book.categories
                }
                matchesQuery && matchesCategory
            }
            .sortedBy { it.title.lowercase() }
    }

    /**
     * Import depuis un Uri SAF : copie dans le stockage privé, refuse les
     * doublons (empreinte SHA-256), lit titre/auteur/couverture, enregistre.
     * @return le livre importé, ou null si c'est un doublon.
     */
    fun importFromUri(context: Context, uri: Uri): Book {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Fichier illisible.")
        val sha = Hashes.sha256Hex(bytes)
        books.find { file(it).isFile && Hashes.sha256Hex(file(it)) == sha }?.let {
            throw DuplicateBookException(it)
        }
        val epub = EpubFile(bytes)
        val title = epub.metadataTitle.ifBlank { displayName(context, uri) }
        val author = epub.metadataAuthor
        val id = sha.substring(0, 16)
        val book = Book(id = id, title = title, author = author)
        file(book).writeBytes(bytes)
        epub.coverBytes?.let { cover ->
            if (cover.size <= 12 * 1024 * 1024) coverFile(book).writeBytes(cover); book.hasCover = true
        }
        books.add(book)
        saveLibrary()
        return book
    }

    class DuplicateBookException(val existing: Book) : Exception("Ce livre est déjà dans la bibliothèque.")

    fun removeBook(book: Book) {
        books.removeAll { it.id == book.id }
        file(book).delete()
        coverFile(book).delete()
        previousFile(book).delete()
        saveLibrary()
    }

    fun setCustomCover(book: Book, bytes: ByteArray) {
        coverFile(book).writeBytes(bytes)
        book.hasCover = true
        saveLibrary()
    }

    fun restoreEpubCover(book: Book) {
        coverFile(book).delete()
        val fromEpub = runCatching { EpubFile(file(book).readBytes()).coverBytes }.getOrNull()
        if (fromEpub != null) {
            coverFile(book).writeBytes(fromEpub)
            book.hasCover = true
        } else {
            book.hasCover = false
        }
        saveLibrary()
    }

    fun updatePosition(book: Book, cfi: String, progress: Double) {
        book.cfi = cfi
        book.progress = progress.coerceIn(0.0, 1.0)
        saveLibrary()
    }

    /** Exporte l'édition courante vers un Uri de sauvegarde SAF. */
    fun exportBook(context: Context, book: Book, target: Uri) {
        val src = file(book)
        if (!src.isFile) throw IOException("Fichier du livre introuvable.")
        context.contentResolver.openOutputStream(target)?.use { out ->
            src.inputStream().use { it.copyTo(out) }
        } ?: throw IOException("Destination inaccessible.")
    }

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)?.substringBeforeLast('.') ?: ""
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Livre"
    }
}
