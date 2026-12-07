package com.epinal.core

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.test.*

class LegacySnapshotExportTest {
    @Test fun `portable export can be verified and keeps originals intact`() {
        val root=Files.createTempDirectory("epinal-export-snapshot").toFile()
        try {
            val source=root.resolve("flutter");val books=source.resolve("books");books.mkdirs()
            books.resolve("original.epub").writeBytes(byteArrayOf(1,2,3,4))
            source.resolve("novel-operations").mkdirs();source.resolve("novel-operations/status.json").writeText("{\"state\":\"running\"}")
            val prefs=TypedPreferences.encode(mapOf("flutter.library.v2" to "[]", "flutter.reader.font" to 18))
            val snapshot=LegacySnapshot.create(source,prefs,root.resolve("backups"))
            val out=ByteArrayOutputStream();LegacySnapshotExport.write(snapshot,out)
            val unpack=root.resolve("restored");unpack.mkdirs()
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    assertFalse(entry.name.startsWith("/"));assertFalse(entry.name.split('/').contains(".."))
                    val target=unpack.resolve(entry.name);target.parentFile.mkdirs();target.outputStream().use {zip.copyTo(it)};zip.closeEntry()
                }
            }
            LegacySnapshot.verify(unpack)
            assertEquals(prefs,unpack.resolve("preferences.json").readText())
            assertContentEquals(byteArrayOf(1,2,3,4),unpack.resolve("app_flutter/books/original.epub").readBytes())
            assertContentEquals(byteArrayOf(1,2,3,4),books.resolve("original.epub").readBytes())
        } finally {root.deleteRecursively()}
    }
    @Test fun `corrupt snapshot is refused before export`() {
        val root=Files.createTempDirectory("epinal-export-corrupt").toFile()
        try {
            val source=root.resolve("flutter").apply {mkdirs()};source.resolve("book").writeText("original")
            val snap=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backups"))
            snap.resolve("app_flutter/book").writeText("damaged")
            val out=ByteArrayOutputStream()
            assertFailsWith<IOException> {LegacySnapshotExport.write(snap,out)}
            assertEquals(0,out.size());assertEquals("original",source.resolve("book").readText())
        } finally {root.deleteRecursively()}
    }
    @Test fun `failed destination does not change snapshot and output remains owned by caller`() {
        val root=Files.createTempDirectory("epinal-export-failure").toFile()
        try {
            val source=root.resolve("flutter").apply {mkdirs()};source.resolve("book").writeText("original")
            val snap=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backups"))
            var closed=false
            val broken=object:java.io.OutputStream() {
                var size=0
                override fun write(b:Int) {if(++size>20) throw IOException("écriture impossible")}
                override fun close() {closed=true}
            }
            assertFailsWith<IOException> {LegacySnapshotExport.write(snap,broken)}
            assertFalse(closed);LegacySnapshot.verify(snap);assertEquals("original",source.resolve("book").readText())
        } finally {root.deleteRecursively()}
    }
}
