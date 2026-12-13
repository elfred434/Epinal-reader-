package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class LibraryStoreTest {
    private fun tempStore(): Pair<LibraryStore, File> {
        val dir = createTempDirectory("epinal-store").toFile()
        return Pair(LibraryStore(dir), dir)
    }

    @Test
    fun booksRoundtrip() {
        val (store, _) = tempStore()
        val books = mutableListOf(
            Book("livre-1", "Le Livre", "Autrice", hasCover = true, cfi = "epubcfi(/6/2)", progress = 0.5,
                categories = mutableListOf("Romans", "Favoris")),
            Book("livre-2", "Second", "", progress = 0.0),
        )
        store.saveBooks(books)
        val loaded = store.loadBooks()
        assertEquals(2, loaded.size)
        assertEquals("Le Livre", loaded[0].title)
        assertEquals("Autrice", loaded[0].author)
        assertTrue(loaded[0].hasCover)
        assertEquals("epubcfi(/6/2)", loaded[0].cfi)
        assertEquals(0.5, loaded[0].progress, 0.0)
        assertEquals(listOf("Romans", "Favoris"), loaded[0].categories)
        assertEquals(0, loaded[1].categories.size)
    }

    @Test
    fun corruptLibraryFileYieldsEmptyList() {
        val (store, dir) = tempStore()
        File(dir, "library.json").writeText("{ceci n'est pas du JSON")
        assertEquals(0, store.loadBooks().size)
        assertEquals(0, store.loadCategories().size)
    }

    @Test
    fun categoriesRoundtripWithDedup() {
        val (store, _) = tempStore()
        store.saveCategories(listOf("Favoris", "Favoris", "Science-fiction", "Favoris"))
        assertEquals(listOf("Favoris", "Science-fiction"), store.loadCategories())
    }

    @Test
    fun annotationsRoundtrip() {
        val (store, _) = tempStore()
        val a = Annotations()
        a.bookmarks.add(Bookmark("epubcfi(/6/4)", "Début", 0.1))
        a.highlights.add(Highlight("epubcfi(/6/6)", "Passage surligné"))
        a.notes.add(Note("epubcfi(/6/8)", "Ma note"))
        store.saveAnnotations("livre-1", a)
        val loaded = store.loadAnnotations("livre-1")
        assertEquals(1, loaded.bookmarks.size)
        assertEquals("Début", loaded.bookmarks[0].label)
        assertEquals(0.1, loaded.bookmarks[0].progress, 0.0)
        assertEquals("Passage surligné", loaded.highlights[0].text)
        assertEquals("Ma note", loaded.notes[0].text)
        assertEquals(0, store.loadAnnotations("inconnu").bookmarks.size)
    }

    @Test
    fun epubMetadataParsing() {
        val novel = OnlineNovel("test-livre", "Titre de test", "Auteur Test", "", 2, "")
        val chapters = listOf(OnlineChapter(1.0, "Chapitre 1"), OnlineChapter(2.0, "Chapitre 2"))
        val contents = mapOf(1.0 to listOf("Un."), 2.0 to listOf("Deux."))
        val file = EpubFile(NovelApi.buildOnlineEpub(novel, chapters, contents))
        assertEquals("Titre de test", file.metadataTitle)
        assertEquals("Auteur Test", file.metadataAuthor)
        assertEquals("OEBPS/content.opf", file.opfPath)
        assertEquals(2, file.spine.size)
        assertEquals("OEBPS/chapter-1.xhtml", file.spine[0].path)
        // Pas d'image dans un EPUB de roman construit : pas de couverture.
        assertEquals(null, file.coverBytes)
        assertEquals(false, file.isEncrypted)
        file.validate()
        // resolve : href relatif à l'OPF
        assertEquals("OEBPS/chapter-2.xhtml", file.resolve("chapter-2.xhtml"))
        assertEquals("OEBPS/chapter-2.xhtml", file.resolve("./chapter-2.xhtml"))
    }
}
