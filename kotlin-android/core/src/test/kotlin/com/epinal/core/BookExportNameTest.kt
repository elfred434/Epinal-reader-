package com.epinal.core

import org.junit.Test
import kotlin.test.assertEquals

class BookExportNameTest {
    @Test fun `safe portable names and unicode boundaries`() {
        assertEquals("Mon roman suite.epub",BookExportName.fromTitle("  Mon / roman : suite.epub  "))
        assertEquals("Livre.epub",BookExportName.fromTitle("..."))
        assertEquals("Livre CON.epub",BookExportName.fromTitle("CON"))
        val name=BookExportName.fromTitle("📚".repeat(100))
        assertEquals(85,name.codePointCount(0,name.length))
    }
}
