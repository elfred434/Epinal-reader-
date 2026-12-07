package com.epinal.core

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChapterSearchTest {
    @Test fun `search matches Flutter diacritics spacing and ligatures`() {
        assertEquals("oeuvre ete",ChapterSearch.normalize("  ŒUVRE ÉTÉ  "))
        assertEquals("chapitre 125",ChapterSearch.normalize("ChApItRe  125"))
        assertEquals("aero l'ete",ChapterSearch.normalize("Æro l'e\u0301te\u0301"))
        assertTrue(ChapterSearch.normalize("Chapitre 12 : Été").contains(ChapterSearch.normalize("ete")))
    }
}
