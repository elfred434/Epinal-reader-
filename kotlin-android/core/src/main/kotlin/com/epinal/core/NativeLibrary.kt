package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

data class NativeBook(val id: String, val title: String, val author: String, val hasCover: Boolean = false)

/** A new isolated store. Never writes to Flutter's books or preferences. */
class NativeLibrary(private val root: File) {
    companion object { private val lock = Any() }
    private val booksDir = File(root, "books")
    private val index = File(root, "library.json")
    private fun saveIndex(books: List<NativeBook>) {
        val json = JSONArray()
        books.forEach { b -> json.put(JSONObject().put("id", b.id).put("title", b.title).put("author", b.author).put("cover", b.hasCover)) }
        val temp = File(root, ".library-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { out -> out.write(json.toString().toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync() }
            if (!temp.renameTo(index)) throw IOException("Enregistrement de la bibliothèque impossible.")
        } finally { temp.delete() }
    }
    fun books(): List<NativeBook> = synchronized(lock) {
        if (!index.exists()) return@synchronized emptyList()
        if (index.length() > 20L * 1024 * 1024) throw IOException("Bibliothèque trop volumineuse.")
        val list = JSONArray(index.readText())
        (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val id = o.getString("id")
            if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant de livre invalide.")
            NativeBook(id, o.getString("title"), o.optString("author", ""), o.optBoolean("cover", false))
        }.also { items -> if (items.map { it.id }.toSet().size != items.size) throw IOException("Bibliothèque ambiguë.") }
    }
    fun file(book: NativeBook): File {
        require(Regex("^[a-f0-9]{64}$").matches(book.id))
        return File(booksDir, "${book.id}.epub")
    }
    /** Cover sidecar next to the EPUB, mirroring Flutter's `<id>.jpg`. */
    fun coverFile(id: String): File {
        if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant de livre invalide.")
        return File(booksDir, "$id.jpg")
    }
    fun coverFile(book: NativeBook): File = coverFile(book.id)

    /** User-confirmed removal of a Kotlin-owned book. Idempotent: returns false when already gone.
     * The index is committed before the files so every interruption stays retryable. */
    fun remove(id: String): Boolean = synchronized(lock) {
        if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant de livre invalide.")
        val current = books()
        val listed = current.any { it.id == id }
        val file = File(booksDir, "$id.epub")
        val cover = File(booksDir, "$id.jpg")
        if (!listed && !file.exists() && !cover.exists()) return@synchronized false
        if (listed) saveIndex(current.filter { it.id != id })
        if (file.exists() && !file.delete()) throw IOException("Fichier du livre impossible à retirer ; réessayez.")
        if (cover.exists() && !cover.delete()) throw IOException("Couverture impossible à retirer ; réessayez.")
        return@synchronized true
    }
    fun import(source: InputStream, expectedId: String? = null): NativeBook = synchronized(lock) {
        if (expectedId != null && !Regex("^[a-f0-9]{64}$").matches(expectedId)) throw IOException("Empreinte attendue invalide.")
        if (!booksDir.exists() && !booksDir.mkdirs()) throw IOException("Dossier de bibliothèque inaccessible.")
        val temp = File(booksDir, ".import-${UUID.randomUUID()}.tmp")
        var finalFile: File? = null
        var installed = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            FileOutputStream(temp).use { out ->
                val bytes = ByteArray(8192)
                while (true) {
                    val n = source.read(bytes)
                    if (n < 0) break
                    size += n
                    if (size > 100L * 1024 * 1024) throw IOException("Fichier supérieur à 100 Mo.")
                    digest.update(bytes, 0, n); out.write(bytes, 0, n)
                }
                out.flush(); out.fd.sync()
            }
            if (size == 0L) throw EpubException("Fichier vide.")
            val meta = EpubArchive(temp).metadata()
            val id = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (expectedId != null && id != expectedId) throw IOException("La copie EPUB ne correspond plus à la sauvegarde ; aucun fichier importé.")
            val current = books()
            current.firstOrNull { it.id == id }?.let { existing ->
                val stored = file(existing)
                if (!stored.isFile || stored.length() != size) throw IOException("Livre déjà indexé mais fichier absent ou altéré ; aucun remplacement effectué.")
                val storedDigest = MessageDigest.getInstance("SHA-256")
                stored.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) { val n = input.read(buffer); if (n < 0) break; storedDigest.update(buffer, 0, n) }
                }
                val storedId = storedDigest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                if (storedId != id) throw IOException("Livre déjà indexé mais fichier altéré ; aucun remplacement effectué.")
                return@synchronized existing
            }
            val book = NativeBook(id, meta.title, meta.author)
            finalFile = file(book)
            if (finalFile.exists()) {
                // Recovery after a crash between file installation and index commit.
                val saved = finalFile
                if (!saved.isFile || saved.length() != size) throw IOException("Fichier non répertorié différent ; aucun remplacement effectué.")
                val checksum = MessageDigest.getInstance("SHA-256")
                saved.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) { val n=input.read(buffer); if (n<0) break; checksum.update(buffer,0,n) }
                }
                val existingId=checksum.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                if (existingId != id) throw IOException("Fichier non répertorié altéré ; aucun remplacement effectué.")
            } else {
                if (!temp.renameTo(finalFile)) throw IOException("Import impossible.")
                installed = true
            }
            // Cover is cosmetic: an unreadable cover never fails the import.
            val coverBytes = try { EpubArchive(finalFile).coverImage() } catch (_: Exception) { null }
            val hasCover = if (coverBytes == null) {
                coverFile(id).delete()
                false
            } else {
                val coverTemp = File(booksDir, ".cover-${UUID.randomUUID()}.tmp")
                try {
                    FileOutputStream(coverTemp).use { out -> out.write(coverBytes); out.flush(); out.fd.sync() }
                    if (!coverTemp.renameTo(coverFile(id))) throw IOException("Enregistrement de la couverture impossible.")
                    true
                } catch (_: Exception) { false } finally { coverTemp.delete() }
            }
            val indexed = book.copy(hasCover = hasCover)
            saveIndex(listOf(indexed) + current)
            indexed
        } catch (e: Exception) {
            if (installed) finalFile?.delete()
            throw e
        } finally { temp.delete() }
    }

    /** Replace the display cover with user-chosen image bytes (already processed by the app). */
    fun setCover(id: String, bytes: ByteArray): Unit = synchronized(lock) {
        if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant de livre invalide.")
        if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) throw IOException("L’image doit faire moins de 12 Mo.")
        val current = books()
        val book = current.firstOrNull { it.id == id } ?: throw IOException("Livre introuvable.")
        if (!booksDir.exists() && !booksDir.mkdirs()) throw IOException("Dossier de bibliothèque inaccessible.")
        writeCoverAtomic(id, bytes)
        if (!book.hasCover) saveIndex(current.map { if (it.id == id) it.copy(hasCover = true) else it })
    }

    /** Restore the cover extracted from the EPUB; removes the sidecar when the book has none.
     * Returns true when a cover exists after the restore. */
    fun restoreCover(id: String): Boolean = synchronized(lock) {
        if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant de livre invalide.")
        val current = books()
        val book = current.firstOrNull { it.id == id } ?: throw IOException("Livre introuvable.")
        val epub = file(book)
        if (!epub.isFile || ReadingPositionCode.hashFile(epub) != id) throw IOException("Livre altéré ; couverture conservée.")
        val bytes = EpubArchive(epub).coverImage()
        val cover = coverFile(id)
        if (bytes == null) {
            if (cover.exists() && !cover.delete()) throw IOException("Couverture impossible à retirer ; réessayez.")
            if (book.hasCover) saveIndex(current.map { if (it.id == id) it.copy(hasCover = false) else it })
            return false
        }
        writeCoverAtomic(id, bytes)
        if (!book.hasCover) saveIndex(current.map { if (it.id == id) it.copy(hasCover = true) else it })
        return true
    }
    private fun writeCoverAtomic(id: String, bytes: ByteArray) {
        val temp = File(booksDir, ".cover-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            if (!temp.renameTo(coverFile(id))) throw IOException("Enregistrement de la couverture impossible.")
        } finally { temp.delete() }
    }
}
