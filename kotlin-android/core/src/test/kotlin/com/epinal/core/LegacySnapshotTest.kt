package com.epinal.core

import org.json.JSONObject
import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class LegacySnapshotTest {
    @Test fun `snapshot copies files and preferences without altering source`() {
        val root = Files.createTempDirectory("legacy-snapshot").toFile()
        try {
            val src=root.resolve("app_flutter"); src.resolve("books").mkdirs()
            val original=src.resolve("books/abc.epub"); original.writeText("book bytes")
            val prefs="""{"flutter.library.v2":{"type":"string","value":"[]"},"unknown":{"type":"boolean","value":true}}"""
            val copy=LegacySnapshot.create(src,prefs,root.resolve("backups"))
            assertEquals("book bytes",original.readText())
            assertEquals("book bytes",copy.resolve("app_flutter/books/abc.epub").readText())
            assertEquals(prefs,copy.resolve("preferences.json").readText())
            LegacySnapshot.verify(copy)
            val files=JSONObject(copy.resolve("manifest.json").readText()).getJSONArray("files")
            assertEquals("books/abc.epub",files.getJSONObject(0).getString("path"))
            assertEquals(64,files.getJSONObject(0).getString("sha256").length)
            assertFails { LegacySnapshot.create(src,prefs,root.resolve("backups")) }
            assertEquals("book bytes",copy.resolve("app_flutter/books/abc.epub").readText())
            copy.resolve("app_flutter/books/abc.epub").writeText("tampered!!")
            assertFails { LegacySnapshot.verify(copy) }
            assertEquals("book bytes", original.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun `rejects nested destinations and symbolic links`() {
        val root=Files.createTempDirectory("legacy-snapshot-safety").toFile()
        try {
            val src=root.resolve("app_flutter").apply { mkdirs() }
            assertFails { LegacySnapshot.create(src,"{}",src.resolve("nested")) }
            val outside=root.resolve("outside").apply { writeText("private") }
            Files.createSymbolicLink(src.resolve("link").toPath(),outside.toPath())
            assertFails { LegacySnapshot.create(src,"{}",root.resolve("backups")) }
            assertEquals("private",outside.readText())
            assertFalse(root.resolve("backups/flutter-snapshot-v1").exists())
            assertTrue(root.resolve("backups").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
}
