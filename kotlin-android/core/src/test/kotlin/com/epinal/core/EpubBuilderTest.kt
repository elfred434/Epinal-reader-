package com.epinal.core

import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.*

class EpubBuilderTest {
    @Test fun `builds a staged ordered safe epub`() {
        val novel=Novel("roman","Le roman & moi","Auteur", "",2)
        val chapters=listOf(Chapter("2","Deux"),Chapter("1.2","Un & deux"))
        val input=CollectedNovel(chapters,mapOf("2" to listOf("<script>vol</script><em onclick='x'>Bonjour</em>"),"1.2" to listOf("L’eau &amp; le ciel<br>ici")))
        val bytes=EpubBuilder.build(novel,input)
        val files=linkedMapOf<String,String>()
        var firstMethod = -1
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry=zip.nextEntry ?: break
                if (files.isEmpty()) firstMethod=entry.method
                files[entry.name]=zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals("mimetype",files.keys.first())
        assertEquals(0,firstMethod)
        assertEquals("application/epub+zip",files["mimetype"])
        val opf=files.getValue("OEBPS/content.opf")
        assertTrue(opf.indexOf("chapter-1.2.xhtml") < opf.indexOf("chapter-2.xhtml"))
        val content=files.getValue("OEBPS/chapter-2.xhtml")
        assertFalse(content.contains("script")); assertFalse(content.contains("onclick")); assertTrue(content.contains("<em>Bonjour</em>"))
        assertTrue(files.getValue("OEBPS/chapter-1.2.xhtml").contains("L’eau &amp; le ciel<br/>ici"))
        // Compare the generated document bodies to actual Flutter 1.0.30 output.
        for (name in listOf("OEBPS/content.opf", "OEBPS/toc.ncx", "OEBPS/chapter-1.2.xhtml", "OEBPS/chapter-2.xhtml")) {
            val expected=javaClass.classLoader!!.getResourceAsStream("flutter-reference/$name")!!.bufferedReader().readText()
            assertEquals(expected, files[name], "Incompatibilité Flutter : $name")
        }
    }
    @Test fun `builder output declares no cover`() {
        val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte"))))
        val file=java.io.File.createTempFile("epinal-coverless",".epub")
        try {
            file.writeBytes(bytes)
            assertNull(EpubArchive(file).coverImage())
        } finally {file.delete()}
    }
    @Test fun `rejects incomplete output`() {
        val novel=Novel("roman","Titre","Auteur","",1)
        assertFailsWith<InvalidNovelException> { EpubBuilder.build(novel,CollectedNovel(listOf(Chapter("1","Un")),emptyMap())) }
    }
}
