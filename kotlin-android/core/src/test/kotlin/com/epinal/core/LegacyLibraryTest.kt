package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class LegacyLibraryTest {
    @Test fun `read flutter data without altering fields`() {
        val raw = """[{"id":"abcd-1234","title":"Un roman","author":"Auteur","cover":true,"cfi":"epubcfi(/6/2!/4/2)","progress":0.42,"categories":["Favoris"],"unknown":{"keep":true}},{"id":"online-abc","title":"En attente","onlineSlug":"mon-roman","onlinePending":true}]"""
        val books = LegacyLibrary.parse(raw)
        assertEquals(2, books.size)
        assertEquals("epubcfi(/6/2!/4/2)", books[0].cfi)
        assertEquals(listOf("Favoris"), books[0].categories)
        assertTrue(books[0].originalJson.contains("unknown"))
        assertTrue(books[1].onlinePending)
        assertEquals("mon-roman", books[1].onlineSlug)
        assertEquals("flutter.highlights.abcd-1234", LegacyLibrary.annotationKeys(books[0])[1])
    }
    @Test fun `refuses unsafe or duplicate identities`() {
        assertFails { LegacyLibrary.parse("""[{"id":"../mal","title":"x"}]""") }
        assertFails { LegacyLibrary.parse("""[{"id":"same","title":"a"},{"id":"same","title":"b"}]""") }
    }
    @Test fun `resolves paths in place and creates nothing`() {
        val root = Files.createTempDirectory("epinal-kotlin").toFile()
        try {
            val book = LegacyLibrary.parse("""[{"id":"abc","title":"Titre"}]""").single()
            val path = LegacyLibrary.file(root,book)
            assertEquals("abc.epub",path.name)
            assertFalse(path.exists())
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
}
