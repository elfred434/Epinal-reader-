package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class LegacyBookStatus { READY, PENDING_ONLINE, MISSING_FILE, UNSUPPORTED }
data class LegacyBookPlan(val book: LegacyBook, val status: LegacyBookStatus, val detail: String?)
data class LegacyMigrationPlan(val books: List<LegacyBookPlan>, val preferenceCount: Int) {
    val allFilesAccountedFor: Boolean get() = books.all { it.status == LegacyBookStatus.READY || it.status == LegacyBookStatus.PENDING_ONLINE }
}

/** Read-only preflight against a verified copy; does not alter either library. */
object LegacyMigrationPlanner {
    fun inspect(snapshot: File): LegacyMigrationPlan {
        LegacySnapshot.verify(snapshot)
        val preferences = TypedPreferences.decode(File(snapshot,"preferences.json").readText(Charsets.UTF_8))
        val library = preferences["flutter.library.v2"] ?: "[]"
        if (library !is String) throw IOException("Index Flutter de type inattendu.")
        val books = LegacyLibrary.parse(library)
        val manifest = JSONObject(File(snapshot,"manifest.json").readText(Charsets.UTF_8)).getJSONArray("files")
        val copied = (0 until manifest.length()).map { manifest.getJSONObject(it).getString("path") }.toSet()
        val bookDir = File(snapshot,"app_flutter/books")
        val result = books.map { book ->
            val relative = "books/${book.id}.epub"
            when {
                book.onlinePending && relative !in copied -> LegacyBookPlan(book, LegacyBookStatus.PENDING_ONLINE, null)
                relative !in copied -> LegacyBookPlan(book, LegacyBookStatus.MISSING_FILE, "Fichier EPUB absent de la sauvegarde.")
                else -> try {
                    EpubArchive(LegacyLibrary.file(bookDir,book)).metadata()
                    LegacyBookPlan(book, LegacyBookStatus.READY, null)
                } catch (e: Exception) { LegacyBookPlan(book, LegacyBookStatus.UNSUPPORTED, e.message ?: "EPUB illisible.") }
            }
        }
        return LegacyMigrationPlan(result,preferences.size)
    }
}
