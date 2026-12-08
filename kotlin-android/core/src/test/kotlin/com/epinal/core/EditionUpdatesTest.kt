package com.epinal.core

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.*

class EditionUpdatesTest {
    private fun book(text:String="Ancien texte",extra:Boolean=false,reversed:Boolean=false):ByteArray {
        var chapters=listOf(Chapter("1","Chapitre 1"),Chapter("2","Chapitre 2"))
        if(reversed) chapters=chapters.reversed()
        if(extra) chapters=chapters+Chapter("3","Chapitre 3")
        val content=mapOf("1" to listOf(text),"2" to listOf("Suite ancienne"),"3" to listOf("Nouveau chapitre"))
        return EpubBuilder.build(Novel("edition","Un roman","Auteur","",chapters.size),CollectedNovel(chapters,content.filterKeys {key->chapters.any {it.number==key}}))
    }
    private fun rewrite(bytes:ByteArray,replacements:Map<String,String>):ByteArray {
        val output=ByteArrayOutputStream()
        ZipInputStream(bytes.inputStream()).use {input -> ZipOutputStream(output).use {zip ->
            while(true) {
                val entry=input.nextEntry ?: break
                val data=input.readBytes();zip.putNextEntry(ZipEntry(entry.name))
                zip.write(replacements[entry.name]?.toByteArray(Charsets.UTF_8) ?: data)
                zip.closeEntry();input.closeEntry()
            }
        } }
        return output.toByteArray()
    }
    @Test fun `compare changes then build only with explicit decisions`() {
        val dir=Files.createTempDirectory("epinal-edition").toFile()
        try {
            val old=dir.resolve("old.epub");val incoming=dir.resolve("new.epub")
            val oldBytes=book();val newBytes=book("Texte corrigé",true);old.writeBytes(oldBytes);incoming.writeBytes(newBytes)
            val review=EditionUpdates.compare(old,incoming)
            assertEquals(listOf("Chapitre 3"),review.added)
            assertEquals(1,review.conflicts.size)
            val conflict=review.conflicts.single()
            assertEquals("OEBPS/chapter-1.xhtml",conflict.path);assertTrue(conflict.chapter)
            assertTrue(conflict.oldExcerpt.contains("Ancien texte"));assertTrue(conflict.newExcerpt.contains("Texte corrigé"))
            val output=dir.resolve("updated.epub")
            assertFailsWith<java.io.IOException> {EditionUpdates.build(old,incoming,review,emptyMap(),output)}
            assertFalse(output.exists())
            EditionUpdates.build(old,incoming,review,mapOf(conflict.path to true),output)
            val epub=EpubArchive(output);assertEquals(3,epub.metadata().sections.size)
            assertTrue(epub.resource(conflict.path).toString(Charsets.UTF_8).contains("Ancien texte"))
            assertTrue(epub.resource("OEBPS/chapter-3.xhtml").toString(Charsets.UTF_8).contains("Nouveau chapitre"))
            assertContentEquals(oldBytes,old.readBytes());assertContentEquals(newBytes,incoming.readBytes())
            assertFailsWith<java.io.IOException> {EditionUpdates.build(old,incoming,review,mapOf(conflict.path to false),output)}
            val output2=dir.resolve("updated-new.epub")
            EditionUpdates.build(old,incoming,review,mapOf(conflict.path to false),output2)
            assertTrue(EpubArchive(output2).resource(conflict.path).toString(Charsets.UTF_8).contains("Texte corrigé"))
        } finally {dir.deleteRecursively()}
    }
    @Test fun `reject reorder duplicate sections and changed sources`() {
        val dir=Files.createTempDirectory("epinal-edition-unsafe").toFile()
        try {
            val old=dir.resolve("old.epub");val incoming=dir.resolve("new.epub");old.writeBytes(book());incoming.writeBytes(book(extra=true))
            val review=EditionUpdates.compare(old,incoming)
            val dup=EpubArchive(incoming).resource("OEBPS/chapter-2.xhtml").toString(Charsets.UTF_8)
            incoming.writeBytes(rewrite(incoming.readBytes(),mapOf("OEBPS/chapter-3.xhtml" to dup)))
            assertFailsWith<java.io.IOException> {EditionUpdates.compare(old,incoming)}
            assertFailsWith<java.io.IOException> {EditionUpdates.build(old,incoming,review,emptyMap(),dir.resolve("out.epub"))}
            val opf=EpubArchive(old).resource("OEBPS/content.opf").toString(Charsets.UTF_8)
            val original="<itemref idref=\"c1\"/><itemref idref=\"c2\"/>"
            val reversed="<itemref idref=\"c2\"/><itemref idref=\"c1\"/>"
            assertTrue(opf.contains(original))
            incoming.writeBytes(rewrite(old.readBytes(),mapOf("OEBPS/content.opf" to opf.replace(original,reversed))))
            assertFailsWith<java.io.IOException> {EditionUpdates.compare(old,incoming)}
            assertFalse(dir.resolve("out.epub").exists())
        } finally {dir.deleteRecursively()}
    }
    @Test fun `detect deep conflict and unchanged book`() {
        val dir=Files.createTempDirectory("epinal-edition-deep").toFile()
        try {
            val old=dir.resolve("a.epub");val incoming=dir.resolve("b.epub")
            old.writeBytes(book("x".repeat(1300)+" avant"));incoming.writeBytes(book("x".repeat(1300)+" après",true))
            val result=EditionUpdates.compare(old,incoming)
            assertTrue(result.conflicts.single().oldExcerpt.contains("avant"));assertTrue(result.conflicts.single().oldExcerpt.startsWith("…"))
            incoming.writeBytes(old.readBytes())
            val unchanged=EditionUpdates.compare(old,incoming)
            assertTrue(unchanged.added.isEmpty());assertTrue(unchanged.conflicts.isEmpty())
            assertFailsWith<java.io.IOException> {EditionUpdates.build(old,incoming,unchanged,emptyMap(),dir.resolve("out.epub"))}
        } finally {dir.deleteRecursively()}
    }
}
