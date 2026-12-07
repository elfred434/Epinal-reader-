package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A conservative, read-only view of Flutter's library.v2 index.
 * Unknown fields are retained as raw JSON. No preference or book is modified. */
data class LegacyBook(
    val id: String,
    val title: String,
    val author: String,
    val hasCover: Boolean,
    val cfi: String?,
    val progress: Double,
    val categories: List<String>,
    val onlineSlug: String?,
    val onlinePending: Boolean,
    val originalJson: String,
)

object LegacyLibrary {
    private val safeId = Regex("^[A-Za-z0-9-]{1,128}$")
    private const val maxJson = 20 * 1024 * 1024

    fun parse(json: String): List<LegacyBook> {
        require(json.toByteArray(Charsets.UTF_8).size <= maxJson) { "Index trop volumineux." }
        val array = JSONArray(json)
        require(array.length() <= 50000) { "Index trop volumineux." }
        val seen = mutableSetOf<String>()
        return (0 until array.length()).map { index ->
            val value = array.getJSONObject(index)
            val id = value.getString("id")
            require(safeId.matches(id) && seen.add(id)) { "Identifiant non sûr ou en double." }
            val progress = value.optDouble("progress", 0.0)
            require(progress.isFinite()) { "Progression invalide." }
            val categories = value.optJSONArray("categories") ?: JSONArray()
            val categoryList = (0 until categories.length()).map { categories.getString(it) }
            val cfi = if (value.isNull("cfi")) null else value.getString("cfi")
            val slug = if (value.isNull("onlineSlug")) null else value.getString("onlineSlug")
            LegacyBook(
                id = id,
                title = value.getString("title"),
                author = value.optString("author", ""),
                hasCover = value.optBoolean("cover", false),
                cfi = cfi,
                progress = progress,
                categories = categoryList,
                onlineSlug = slug,
                onlinePending = value.optBoolean("onlinePending", false),
                originalJson = value.toString(),
            )
        }
    }

    /** Resolve only within the original private books directory. Does not create or delete files. */
    fun file(booksDir: File, book: LegacyBook): File {
        require(safeId.matches(book.id)) { "Identifiant non sûr." }
        val base = booksDir.canonicalFile
        val result = File(base, "${book.id}.epub").canonicalFile
        require(result.parentFile == base) { "Chemin non sûr." }
        return result
    }

    fun annotationKeys(book: LegacyBook): List<String> = listOf(
        "flutter.marks.${book.id}", "flutter.highlights.${book.id}",
        "flutter.locations.${book.id}", "flutter.edition.backup.${book.id}",
    )
}
