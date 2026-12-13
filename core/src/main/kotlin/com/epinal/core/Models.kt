package com.epinal.core

/** Un livre de la bibliothèque locale (format inspiré de storage.dart). */
data class Book(
    val id: String,
    var title: String,
    var author: String,
    var hasCover: Boolean = false,
    var cfi: String? = null,
    var progress: Double = 0.0,
    var categories: MutableList<String> = mutableListOf(),
    /** Slug du roman en ligne associé, si le livre vient du catalogue. */
    var novelSlug: String? = null,
    /** Faux tant que les chapitres d’un roman en ligne ne sont pas téléchargés. */
    var downloaded: Boolean = true,
) {
    fun toJson(): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "author" to author,
        "cover" to hasCover,
        "cfi" to cfi,
        "progress" to progress,
        "categories" to categories,
        "novelSlug" to novelSlug,
        "downloaded" to downloaded,
    )

    companion object {
        fun fromJson(m: Map<String, *>): Book = Book(
            id = m["id"] as? String ?: throw IllegalArgumentException("Livre : identifiant absent."),
            title = m["title"] as? String ?: "",
            author = m["author"] as? String ?: "",
            hasCover = m["cover"] as? Boolean ?: false,
            cfi = m["cfi"] as? String,
            progress = (m["progress"] as? Number)?.toDouble() ?: 0.0,
            categories = (m["categories"] as? List<*>)?.filterIsInstance<String>()?.toMutableList()
                ?: mutableListOf(),
            novelSlug = m["novelSlug"] as? String,
            downloaded = m["downloaded"] as? Boolean ?: true,
        )
    }
}

/** Signet posé dans un livre. */
data class Bookmark(val cfi: String, val label: String, val progress: Double)

/** Surlignage jaune avec texte extrait. */
data class Highlight(val cfi: String, val text: String)

/** Note locale liée à un passage. */
data class Note(val cfi: String, val text: String)

/** Annotations d'un livre : signets, surlignages, notes. */
class Annotations {
    val bookmarks = mutableListOf<Bookmark>()
    val highlights = mutableListOf<Highlight>()
    val notes = mutableListOf<Note>()

    fun toJson(): Map<String, Any?> = mapOf(
        "bookmarks" to bookmarks.map { mapOf("cfi" to it.cfi, "label" to it.label, "progress" to it.progress) },
        "highlights" to highlights.map { mapOf("cfi" to it.cfi, "text" to it.text) },
        "notes" to notes.map { mapOf("cfi" to it.cfi, "text" to it.text) },
    )

    companion object {
        fun fromJson(m: Map<String, *>): Annotations {
            val a = Annotations()
            (m["bookmarks"] as? List<*>)?.forEach { e ->
                val x = e as? Map<*, *> ?: return@forEach
                a.bookmarks.add(
                    Bookmark(
                        x["cfi"] as? String ?: return@forEach,
                        x["label"] as? String ?: "",
                        (x["progress"] as? Number)?.toDouble() ?: 0.0,
                    ),
                )
            }
            (m["highlights"] as? List<*>)?.forEach { e ->
                val x = e as? Map<*, *> ?: return@forEach
                val cfi = x["cfi"] as? String ?: return@forEach
                a.highlights.add(Highlight(cfi, x["text"] as? String ?: ""))
            }
            (m["notes"] as? List<*>)?.forEach { e ->
                val x = e as? Map<*, *> ?: return@forEach
                val cfi = x["cfi"] as? String ?: return@forEach
                a.notes.add(Note(cfi, x["text"] as? String ?: ""))
            }
            return a
        }
    }
}

/** Roman du catalogue en ligne. */
data class OnlineNovel(
    val slug: String,
    val title: String,
    val author: String,
    val description: String,
    val chapterCount: Int,
    val coverUrl: String,
)

/** Chapitre du catalogue en ligne. */
data class OnlineChapter(val number: Double, val title: String) {
    val isInteger: Boolean get() = number == Math.floor(number)
    fun numberLabel(): String = if (isInteger) number.toLong().toString() else number.toString()
}

/** Mise à jour d'application détectée sur GitHub Releases. */
data class AppUpdate(val build: Int, val version: String, val asset: String, val digest: String)

/** Résultat d'une comparaison d'éditions (fonction « Ajouter la suite »). */
enum class EntryChoice { KEEP_OLD, TAKE_NEW }

data class SectionExcerpt(val oldText: String, val newText: String)

/** Une entrée ZIP comparée entre deux éditions. */
data class EntryChange(
    val path: String,
    val isSection: Boolean,
    val sectionId: String?,
    val status: Status,
    val excerpt: SectionExcerpt?,
) {
    enum class Status { UNCHANGED, MODIFIED, ADDED, REMOVED }
}

/** Plan de mise à jour d'un livre : une décision par entrée modifiée. */
data class DiffPlan(val changes: List<EntryChange>) {
    val pending: List<EntryChange>
        get() = changes.filter { it.status == EntryChange.Status.MODIFIED || it.status == EntryChange.Status.REMOVED }
}
