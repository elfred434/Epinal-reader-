package com.epinal.core

import java.io.File

/**
 * Persistance JSON de la bibliothèque, des catégories et des annotations,
 * dans l'esprit de storage.dart du lecteur Flutter (fichiers atomiques).
 * L'arborescence (racine fournie par l'app Android) :
 *   library.json, categories.json, annotations/<bookId>.json
 */
class LibraryStore(private val root: File) {
    init {
        if (!root.exists()) root.mkdirs()
    }

    private val libraryFile = File(root, "library.json")
    private val categoriesFile = File(root, "categories.json")
    private val annotationsDir = File(root, "annotations").also { if (!it.exists()) it.mkdirs() }

    fun loadBooks(): MutableList<Book> {
        val arr = AtomicJson.readArray(libraryFile) ?: return mutableListOf()
        val out = mutableListOf<Book>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val map = o.toMap()
            try {
                out.add(Book.fromJson(map))
            } catch (_: Exception) {
                continue
            }
        }
        return out
    }

    fun saveBooks(books: List<Book>) {
        val arr = org.json.JSONArray()
        books.forEach { arr.put(org.json.JSONObject(it.toJson())) }
        AtomicJson.write(libraryFile, arr.toString())
    }

    fun loadCategories(): MutableList<String> {
        val arr = AtomicJson.readArray(categoriesFile) ?: return mutableListOf()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "")
            if (v.isNotEmpty() && v !in out) out.add(v)
        }
        return out
    }

    fun saveCategories(categories: List<String>) {
        val arr = org.json.JSONArray()
        categories.forEach { arr.put(it) }
        AtomicJson.write(categoriesFile, arr.toString())
    }

    fun loadAnnotations(bookId: String): Annotations {
        val o = AtomicJson.readObject(File(annotationsDir, "$bookId.json")) ?: return Annotations()
        return Annotations.fromJson(o.toMap())
    }

    fun saveAnnotations(bookId: String, annotations: Annotations) {
        AtomicJson.write(File(annotationsDir, "$bookId.json"), org.json.JSONObject(annotations.toJson()).toString())
    }

    private fun org.json.JSONObject.toMap(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        keys().forEach { k -> out[k] = get(k) }
        return out
    }
}
