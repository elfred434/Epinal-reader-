package com.epinal.core

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class NativeLibraryTest {
    private val novel = Novel("roman", "Roman & titre", "Auteur", "", 2)
    private val chapters = listOf(Chapter("1", "Un"), Chapter("2", "Deux"))
    private fun sample(): ByteArray = EpubBuilder.build(novel, CollectedNovel(chapters, mapOf("1" to listOf("Texte"), "2" to listOf("Suite"))))
    private fun unsafeArchive(entry: String, container: String = "invalid"): ByteArray {
        val out=ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            listOf("mimetype" to "application/epub+zip", "META-INF/container.xml" to container, entry to "X").forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(data.toByteArray()); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
    @Test fun `imports epub once and keeps source intact`() {
        val root=Files.createTempDirectory("epinal-native-library").toFile()
        try {
            val store=NativeLibrary(root)
            val bytes=sample()
            val imported=store.import(ByteArrayInputStream(bytes))
            assertEquals("Roman & titre",imported.title)
            assertEquals("Auteur",imported.author)
            assertContentEquals(bytes,store.file(imported).readBytes())
            assertEquals(imported,store.import(ByteArrayInputStream(bytes)))
            assertEquals(listOf(imported),store.books())
            val metadata=EpubArchive(store.file(imported)).metadata()
            assertEquals(listOf("OEBPS/chapter-1.xhtml","OEBPS/chapter-2.xhtml"),metadata.sections.map {it.path})
            assertTrue(EpubArchive(store.file(imported)).resource(metadata.sections.first().path).toString(Charsets.UTF_8).contains("Texte"))
        } finally {root.deleteRecursively()}
    }
    @Test fun `rejects unsafe zip paths without damaging library`() {
        val root=Files.createTempDirectory("epinal-native-bad-zip").toFile()
        try {
            val store=NativeLibrary(root)
            val good=store.import(ByteArrayInputStream(sample()))
            val before=store.file(good).readBytes()
            assertFailsWith<EpubException> {store.import(ByteArrayInputStream(unsafeArchive("../escape")))}
            assertContentEquals(before,store.file(good).readBytes())
            assertEquals(listOf(good),store.books())
            assertFalse(root.parentFile.resolve("escape").exists())
        } finally {root.deleteRecursively()}
    }
    @Test fun `rejects external entities`() {
        val root=Files.createTempDirectory("epinal-native-xxe").toFile()
        try {
            val xml="""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY leak SYSTEM "file:///etc/passwd">]><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="&leak;"/></rootfiles></container>"""
            val file=root.resolve("bad.epub");file.writeBytes(unsafeArchive("OEBPS/book.opf",xml))
            assertFailsWith<EpubException> { EpubArchive(file).metadata() }
        } finally {root.deleteRecursively()}
    }
    @Test fun `opens original representative epub fixture`() {
        val root=Files.createTempDirectory("epinal-native-fixture").toFile()
        try {
            val bytes=javaClass.classLoader!!.getResourceAsStream("fixtures/with_cover.epub")!!.readBytes()
            val book=NativeLibrary(root).import(ByteArrayInputStream(bytes))
            assertTrue(book.title.isNotBlank())
            assertTrue(EpubArchive(NativeLibrary(root).file(book)).metadata().sections.isNotEmpty())
        } finally {root.deleteRecursively()}
    }

    @Test fun `duplicate import refuses a damaged indexed book`() {
        val root=Files.createTempDirectory("epinal-native-damaged").toFile()
        try {
            val library=NativeLibrary(root); val bytes=sample()
            val book=library.import(bytes.inputStream())
            library.file(book).writeBytes(byteArrayOf(9))
            assertFailsWith<java.io.IOException> { library.import(bytes.inputStream()) }
            assertContentEquals(byteArrayOf(9), library.file(book).readBytes())
            assertEquals(listOf(book),library.books())
        } finally {root.deleteRecursively()}
    }
    @Test fun `recovers an identical orphan after interrupted import`() {
        val root=Files.createTempDirectory("epinal-native-orphan").toFile()
        try {
            val bytes=sample(); val lib=NativeLibrary(root)
            val id=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            root.resolve("books").mkdirs(); val orphan=root.resolve("books/$id.epub"); orphan.writeBytes(bytes)
            assertEquals(id,lib.import(bytes.inputStream()).id)
            assertContentEquals(bytes,orphan.readBytes()); assertEquals(1,lib.books().size)
        } finally {root.deleteRecursively()}
    }
    @Test fun `concurrent independent instances keep both imports indexed`() {
        val root=Files.createTempDirectory("epinal-native-concurrent").toFile()
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val a=sample()
            val b=EpubBuilder.build(Novel("second","Second","","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Autre"))))
            val gate=java.util.concurrent.CountDownLatch(1)
            val futures=listOf(a,b).map { bytes -> executor.submit<NativeBook> { gate.await(); NativeLibrary(root).import(bytes.inputStream()) } }
            gate.countDown()
            val imported=futures.map { it.get(30,java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(imported.map { it.id }.toSet(),NativeLibrary(root).books().map { it.id }.toSet())
            assertEquals(2,NativeLibrary(root).books().size)
        } finally {executor.shutdownNow();root.deleteRecursively()}
    }
    @Test fun `expected hash mismatch never installs book`() {
        val root=Files.createTempDirectory("epinal-native-expected").toFile()
        try {
            val lib=NativeLibrary(root)
            assertFailsWith<java.io.IOException> { lib.import(sample().inputStream(),"0".repeat(64)) }
            assertTrue(lib.books().isEmpty())
            assertTrue(root.resolve("books").listFiles()!!.isEmpty())
        } finally {root.deleteRecursively()}
    }
    private fun replaceContainer(bytes: ByteArray, container: ByteArray): ByteArray {
        val out=ByteArrayOutputStream()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
            ZipOutputStream(out).use { output ->
                while (true) {
                    val entry=input.nextEntry ?: break
                    output.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "META-INF/container.xml") output.write(container) else input.copyTo(output)
                    output.closeEntry();input.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }
    @Test fun `accepts UTF16 container and rejects UTF16 doctype`() {
        val root=Files.createTempDirectory("epinal-native-utf16").toFile()
        try {
            fun encoded(s:String)=byteArrayOf(0xff.toByte(),0xfe.toByte())+s.toByteArray(Charsets.UTF_16LE)
            val safe="""<?xml version="1.0" encoding="utf-16"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""
            val file=root.resolve("book.epub");file.writeBytes(replaceContainer(sample(),encoded(safe)))
            assertEquals("Roman & titre",EpubArchive(file).metadata().title)
            val unsafe="""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY leak SYSTEM "file:///etc/passwd">]><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="&leak;"/></rootfiles></container>"""
            file.writeBytes(replaceContainer(sample(),encoded(unsafe)))
            assertFailsWith<EpubException> { EpubArchive(file).metadata() }
        } finally {root.deleteRecursively()}
    }

    @Test fun `remove deletes index entry and file and stays idempotent`() {
        val root=Files.createTempDirectory("epinal-native-remove").toFile()
        try {
            val lib=NativeLibrary(root);val bytes=sample()
            val a=lib.import(bytes.inputStream())
            val b=lib.import(EpubBuilder.build(Novel("second","Second","","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Autre")))).inputStream())
            assertTrue(lib.remove(a.id))
            assertEquals(listOf(b),lib.books());assertFalse(lib.file(a).exists())
            assertFalse(lib.remove(a.id))
            assertFalse(lib.remove("0".repeat(64)))
            assertFailsWith<java.io.IOException> {lib.remove("not-a-hash")}
            assertEquals(listOf(b),lib.books())
            // A removed book can be imported again with the same identity.
            assertEquals(a.id,lib.import(bytes.inputStream()).id)
            assertEquals(2,lib.books().size)
        } finally {root.deleteRecursively()}
    }
    @Test fun `cover sidecar import choose restore and removal`() {
        val root=Files.createTempDirectory("epinal-native-cover").toFile()
        try {
            val lib=NativeLibrary(root)
            val withCover=javaClass.classLoader!!.getResourceAsStream("fixtures/with_cover.epub")!!.readBytes()
            val book=lib.import(withCover.inputStream())
            assertTrue(book.hasCover)
            val sidecar=lib.coverFile(book)
            assertTrue(sidecar.isFile)
            val original=EpubArchive(lib.file(book)).coverImage() ?: error("couverture attendue dans le fixture")
            assertContentEquals(original,sidecar.readBytes())
            assertTrue(lib.books().single().hasCover)
            // Choosing a custom image replaces the stored bytes.
            val custom="custom-cover".toByteArray()
            lib.setCover(book.id,custom)
            assertContentEquals(custom,sidecar.readBytes())
            assertTrue(lib.books().single().hasCover)
            assertFailsWith<java.io.IOException> {lib.setCover(book.id,ByteArray(12*1024*1024+1))}
            assertFailsWith<java.io.IOException> {lib.setCover("nope",custom)}
            assertFailsWith<java.io.IOException> {lib.setCover("0".repeat(64),custom)}
            // Restore brings back the EPUB's own cover.
            assertTrue(lib.restoreCover(book.id))
            assertContentEquals(original,sidecar.readBytes())
            // Removal takes the cover with it.
            assertTrue(lib.remove(book.id))
            assertFalse(sidecar.exists())
            assertFalse(lib.remove(book.id))
        } finally {root.deleteRecursively()}
    }
    @Test fun `books without a cover start without one and restore keeps it absent`() {
        val root=Files.createTempDirectory("epinal-native-coverless").toFile()
        try {
            val lib=NativeLibrary(root)
            val book=lib.import(sample().inputStream())
            assertFalse(book.hasCover)
            val sidecar=lib.coverFile(book.id)
            assertFalse(sidecar.exists())
            assertNull(EpubArchive(lib.file(book)).coverImage())
            assertFalse(lib.restoreCover(book.id))
            assertFalse(sidecar.exists())
            assertFalse(lib.books().single().hasCover)
            // Choosing a cover then restoring removes it again (the EPUB has none).
            lib.setCover(book.id,"custom".toByteArray())
            assertTrue(lib.books().single().hasCover)
            assertTrue(sidecar.isFile)
            assertFalse(lib.restoreCover(book.id))
            assertFalse(sidecar.exists())
            assertFalse(lib.books().single().hasCover)
        } finally {root.deleteRecursively()}
    }
}
