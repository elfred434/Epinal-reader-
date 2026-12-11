package com.epinal.core

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class LegacySnapshotImportTest {
    private fun exportOf(root: java.io.File): Pair<java.io.File, ByteArray> {
        val source = root.resolve("flutter"); val books = source.resolve("books"); books.mkdirs()
        books.resolve("original.epub").writeBytes(byteArrayOf(1, 2, 3, 4))
        val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to """[{"id":"b1","title":"T"}]"""))
        val snapshot = LegacySnapshot.create(source, prefs, root.resolve("backups"))
        val out = ByteArrayOutputStream(); LegacySnapshotExport.write(snapshot, out)
        return snapshot to out.toByteArray()
    }
    @Test
    fun `portable export round trips into a verified snapshot without touching originals`() {
        val root = Files.createTempDirectory("epinal-import-roundtrip").toFile()
        try {
            val (snapshot, zip) = exportOf(root)
            val restored = try {
                LegacySnapshotImport.restore(zip.inputStream(), root.resolve("fresh"))
            } catch (e: Throwable) {
                throw AssertionError("restore refused: ${e.javaClass.name}: ${e.message}", e)
            }
            LegacySnapshot.verify(restored)
            assertEquals(
                snapshot.resolve("preferences.json").readText(),
                restored.resolve("preferences.json").readText()
            )
            assertContentEquals(
                byteArrayOf(1, 2, 3, 4),
                restored.resolve("app_flutter/books/original.epub").readBytes()
            )
            assertContentEquals(byteArrayOf(1, 2, 3, 4), root.resolve("flutter/books/original.epub").readBytes())
            LegacySnapshot.verify(snapshot)
        } finally { root.deleteRecursively() }
    }
    @Test
    fun `existing snapshot is never overwritten`() {
        val root = Files.createTempDirectory("epinal-import-overwrite").toFile()
        try {
            val (_, zip) = exportOf(root)
            val parent = root.resolve("target"); parent.mkdirs()
            parent.resolve("flutter-snapshot-v1").mkdirs()
            parent.resolve("flutter-snapshot-v1/manifest.json").writeText("ancienne copie")
            assertFailsWith<IOException> { LegacySnapshotImport.restore(zip.inputStream(), parent) }
            assertEquals("ancienne copie", parent.resolve("flutter-snapshot-v1/manifest.json").readText())
        } finally { root.deleteRecursively() }
    }
    @Test
    fun `zip slip and unexpected entries are refused before activation`() {
        val root = Files.createTempDirectory("epinal-import-zipslip").toFile()
        try {
            val parent = root.resolve("target")
            val evil = ByteArrayOutputStream()
            ZipOutputStream(evil).use { zip ->
                fun entry(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
                entry("manifest.json", """{"version":1,"files":[],"preferencesSha256":"x"}""".toByteArray())
                entry("preferences.json", "{}".toByteArray())
                entry("app_flutter/../../evil.txt", "hors zone".toByteArray())
            }
            assertFailsWith<IOException> { LegacySnapshotImport.restore(evil.toByteArray().inputStream(), parent) }
            assertFalse(root.resolve("evil.txt").exists())
            assertFalse(root.resolve("target/flutter-snapshot-v1").exists())
            assertTrue(root.resolve("target").listFiles().isNullOrEmpty())

            val unexpected = ByteArrayOutputStream()
            ZipOutputStream(unexpected).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json")); zip.write("""{"version":1,"files":[],"preferencesSha256":"x"}""".toByteArray()); zip.closeEntry()
                zip.putNextEntry(ZipEntry("preferences.json")); zip.write("{}".toByteArray()); zip.closeEntry()
                zip.putNextEntry(ZipEntry("autre.txt")); zip.write("x".toByteArray()); zip.closeEntry()
            }
            assertFailsWith<IOException> { LegacySnapshotImport.restore(unexpected.toByteArray().inputStream(), parent) }
            assertFalse(root.resolve("target/flutter-snapshot-v1").exists())
        } finally { root.deleteRecursively() }
    }
    @Test
    fun `tampered content aborts without activating the snapshot`() {
        val root = Files.createTempDirectory("epinal-import-tampered").toFile()
        try {
            val source = root.resolve("flutter"); val books = source.resolve("books"); books.mkdirs()
            books.resolve("original.epub").writeBytes(byteArrayOf(1, 2, 3, 4))
            val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to "[]"))
            LegacySnapshot.create(source, prefs, root.resolve("backups"))
            fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            val prefsBytes = prefs.toByteArray(Charsets.UTF_8)
            val tampered = ByteArrayOutputStream()
            ZipOutputStream(tampered).use { zip ->
                fun entry(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
                entry(
                    "manifest.json",
                    """{"version":1,"files":[{"path":"books/original.epub","sha256":"${"0".repeat(64)}","size":4}],"preferencesSha256":"${sha(prefsBytes)}"}""".toByteArray()
                )
                entry("preferences.json", prefsBytes)
                entry("app_flutter/books/original.epub", byteArrayOf(1, 2, 3, 4))
            }
            assertFailsWith<IOException> { LegacySnapshotImport.restore(tampered.toByteArray().inputStream(), root.resolve("target")) }
            assertFalse(root.resolve("target/flutter-snapshot-v1").exists())
            assertTrue(root.resolve("target").listFiles().isNullOrEmpty())
        } finally { root.deleteRecursively() }
    }
}
