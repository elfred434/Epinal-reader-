package com.epinal.core

import org.junit.Test
import kotlin.test.*
import java.nio.file.Files

class NovelTextTest {
    @Test fun textAndOfflineChaptersUseNumericalOrderWithoutAlteringEpub() {
        val dir=Files.createTempDirectory("novel-text").toFile()
        try {
            val file=dir.resolve("book.epub")
            val chapters=listOf(Chapter("1.2","Deux"),Chapter("1.1","Un"))
            val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",2),CollectedNovel(chapters,mapOf("1.1" to listOf("Première <em>phrase</em>."),"1.2" to listOf("Deuxième phrase."))))
            file.writeBytes(bytes);assertEquals("roman",EpubArchive(file).novelSlug());val text=NovelText.export(file).toString(Charsets.UTF_8)
            assertTrue(text.contains("Première phrase."));assertTrue(text.indexOf("Première")<text.indexOf("Deuxième"))
            assertEquals(listOf("1.1","1.2"),NovelText.chapters(file).map {it.number})
            assertTrue(NovelText.chapter(file,"1.1")!!.any {it.contains("Première phrase.")})
            assertNull(NovelText.chapter(file,"1.3"));assertContentEquals(bytes,file.readBytes())
        } finally {dir.deleteRecursively()}
    }
    @Test fun duplicateChapterNumbersAreRefusedLikeTheFlutterExporter() {
        val dir=Files.createTempDirectory("novel-text-duplicate").toFile()
        try {
            val file=dir.resolve("dup.epub")
            val chapters=listOf(Chapter("1","Un"),Chapter("1.0","Doublon"))
            val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",2),CollectedNovel(chapters,mapOf("1" to listOf("Texte."), "1.0" to listOf("Autre texte."))))
            file.writeBytes(bytes)
            assertFailsWith<java.io.IOException> {NovelText.export(file)}
            assertFailsWith<java.io.IOException> {NovelText.chapters(file)}
            assertContentEquals(bytes,file.readBytes())
        } finally {dir.deleteRecursively()}
    }
    @Test fun rejectsInvalidBooksAndPaths() {
        val dir=Files.createTempDirectory("novel-text-invalid").toFile()
        try {
            val f=dir.resolve("bad.epub");f.writeText("not epub");val original=f.readBytes()
            assertFailsWith<java.io.IOException> {NovelText.export(f)}
            assertFailsWith<java.io.IOException> {NovelText.chapter(f,"../secret")}
            assertContentEquals(original,f.readBytes())
        } finally {dir.deleteRecursively()}
    }
}
