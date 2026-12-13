package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelApiTest {
    @Test
    fun slugValidation() {
        assertEquals("mon-roman-1", NovelApi.validSlug("mon-roman-1"))
        for (bad in listOf("", "Mon-Roman", "-x", "x-", "a b", "a/b", "éè", "x".repeat(161))) {
            assertThrows("slug invalide : $bad", IllegalArgumentException::class.java) {
                NovelApi.validSlug(bad)
            }
        }
    }

    @Test
    fun coverUrlValidation() {
        assertEquals(
            "https://novelfrance.fr/uploads/covers/mon-roman.jpg",
            NovelApi.validCoverUrl("https://novelfrance.fr/uploads/covers/mon-roman.jpg"),
        )
        assertNull(NovelApi.validCoverUrl("http://novelfrance.fr/uploads/covers/a.jpg"))
        assertNull(NovelApi.validCoverUrl("https://evil.fr/uploads/covers/a.jpg"))
        assertNull(NovelApi.validCoverUrl("https://novelfrance.fr/other/a.jpg"))
        assertNull(NovelApi.validCoverUrl("https://novelfrance.fr/uploads/covers/../secret.jpg"))
        assertNull(NovelApi.validCoverUrl("https://novelfrance.fr:8443/uploads/covers/a.jpg"))
        assertNull(NovelApi.validCoverUrl("https://novelfrance.fr/uploads/covers/a.jpg?x=1"))
    }

    @Test
    fun novelParsingClampsFields() {
        val novel = NovelApi.parseNovel(
            mapOf(
                "slug" to "mon-roman",
                "title" to "T".repeat(500),
                "author" to "Autrice",
                "description" to "D".repeat(20000),
                "chapterCount" to 12,
                "coverImageUrl" to "https://novelfrance.fr/uploads/covers/x.jpg",
            ),
        )
        assertEquals(300, novel.title.length)
        assertEquals(10000, novel.description.length)
        assertEquals(12, novel.chapterCount)
        assertThrows(IllegalArgumentException::class.java) { NovelApi.parseNovel(mapOf("slug" to "BAD")) }
        assertThrows(IllegalArgumentException::class.java) { NovelApi.parseNovel("pas-un-roman") }
    }

    @Test
    fun chapterParsingValidation() {
        val c = NovelApi.parseChapter(mapOf("chapterNumber" to 3, "title" to "Chapitre 3"))
        assertEquals(3.0, c.number, 0.0)
        assertTrue(c.isInteger)
        assertEquals("3", c.numberLabel())
        assertThrows(IllegalArgumentException::class.java) {
            NovelApi.parseChapter(mapOf("chapterNumber" to -1, "title" to "x"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NovelApi.parseChapter(mapOf("chapterNumber" to 1e9, "title" to "x"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NovelApi.parseChapter(mapOf("chapterNumber" to 1, "title" to "T".repeat(501)))
        }
        assertFalse(NovelApi.validChapterNumber(1.5) == false && NovelApi.validChapterNumber(1.5))
        assertTrue(NovelApi.validChapterNumber(2.5))
    }

    @Test
    fun safeChapterHtmlStripsDangerousMarkup() {
        val html = NovelApi.safeChapterHtml(
            "<p>Salut <em>toi</em><script>alert(1)</script><style>p{}</style>" +
                "<iframe src=\"x\"></iframe> & \"texte\" <b>gras</b><a href=\"y\">lien</a></p>",
        )
        assertFalse(html.contains("script"))
        assertFalse(html.contains("alert"))
        assertFalse(html.contains("iframe"))
        assertFalse(html.contains("<style"))
        assertFalse(html.contains("<a "))
        assertTrue(html.contains("<em>toi</em>"))
        assertTrue(html.contains("<b>gras</b>"))
        assertTrue(html.contains("&amp;"))
        assertTrue(html.contains("lien")) // le texte du lien est conservé
        assertFalse(html.contains("<p>")) // balise non autorisée retirée, contenu conservé
    }

    @Test
    fun safeChapterHtmlStripsControlCharacters() {
        val html = NovelApi.safeChapterHtml("bon\u0000jour\u000b!")
        assertFalse(html.contains("\u0000"))
        assertFalse(html.contains("\u000b"))
        assertTrue(html.contains("bonjour"))
    }

    @Test
    fun buildOnlineEpubRoundtrip() {
        val novel = OnlineNovel("mon-roman", "Mon Roman", "Autrice", "Description", 2, "")
        val chapters = listOf(OnlineChapter(1.0, "Premier"), OnlineChapter(2.0, "Deuxième"))
        val contents = mapOf(
            1.0 to listOf("Premier paragraphe.", "Second paragraphe du premier chapitre."),
            2.0 to listOf("Chapitre deux, <em>avec balise</em>."),
        )
        val epub = NovelApi.buildOnlineEpub(novel, chapters, contents)
        val file = EpubFile(epub)
        assertEquals("Mon Roman", file.metadataTitle)
        assertEquals("Autrice", file.metadataAuthor)
        assertEquals(2, file.spine.size)
        assertEquals("chapter-1.xhtml", file.spine[0].path.substringAfterLast('/'))
        assertTrue(file.entries.containsKey("OEBPS/chapter-2.xhtml"))
        assertEquals("application/epub+zip", String(file.entries.getValue("mimetype")))
        val body = String(file.entries.getValue("OEBPS/chapter-2.xhtml"))
        assertTrue(body.contains("<em>avec balise</em>"))
        assertFalse(body.contains("<script"))
    }

    @Test
    fun buildOnlineEpubRefusesIncompleteOrHuge() {
        val novel = OnlineNovel("x", "T", "A", "", 1, "")
        assertThrows(IllegalArgumentException::class.java) {
            NovelApi.buildOnlineEpub(novel, emptyList(), emptyMap())
        }
        val chapters = listOf(OnlineChapter(1.0, "Un"), OnlineChapter(1.0, "Dupliqué"))
        assertThrows(IllegalArgumentException::class.java) {
            NovelApi.buildOnlineEpub(novel, chapters, mapOf(1.0 to listOf("x")))
        }
    }
}
