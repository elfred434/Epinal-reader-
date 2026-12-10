package com.epinal.core

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class LegacyCopyRemovalTest {
    private fun setup(root: File, withEpub: Boolean): Triple<File, File, String> {
        val source = root.resolve("flutter")
        val books = source.resolve("books"); books.mkdirs()
        val id = "legacy-1"
        if (withEpub) {
            val novel = Novel("roman", "Roman importé", "Auteur", "", 1)
            val epub = EpubBuilder.build(novel, CollectedNovel(listOf(Chapter("1", "Premier")), mapOf("1" to listOf("Texte"))))
            books.resolve("$id.epub").writeBytes(epub)
        }
        val book = JSONObject().put("id", id).put("title", "Roman importé").put("author", "Auteur")
            .put("onlineSlug", "roman").put("onlinePending", !withEpub)
        val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to org.json.JSONArray().put(book).toString()))
        val snap = LegacySnapshot.create(source, prefs, root.resolve("snapshots"))
        val target = root.resolve("legacy-import")
        LegacyBookImporter.importCopies(snap, target)
        return Triple(snap, target, id)
    }

    @Test
    fun `removing an imported copy keeps snapshot originals and stays retryable`() {
        val root = Files.createTempDirectory("legacy-remove").toFile()
        try {
            val (snap, target, id) = setup(root, withEpub = true)
            val overlays = root.resolve("overlays"); val categories = root.resolve("categories.json")
            CategoryStore(categories).create("Romans")
            CategoryStore(categories).classify("legacy:$id", setOf("Romans"))
            val original = File(snap, "app_flutter/books/$id.epub").readBytes()
            assertEquals(1, LegacyImportedIndex.read(snap, target).size)
            // Simulate an interruption after the copy was deleted but before the tombstone:
            // repeating the removal must complete instead of failing.
            val nativeId = LegacyImportedIndex.read(snap, target).single().nativeId!!
            assertTrue(NativeLibrary(File(target, "native-library")).remove(nativeId))
            assertTrue(LegacyCopyRemoval.remove(snap, target, overlays, categories, id))
            assertTrue(LegacyImportedIndex.read(snap, target).isEmpty())
            assertTrue(NativeLibrary(File(target, "native-library")).books().isEmpty())
            assertTrue(CategoryStore(categories).state().books.isEmpty())
            assertEquals(setOf(id), LegacyRemovedIds.read(target))
            // Snapshot originals and preferences stay byte-identical.
            LegacySnapshot.verify(snap)
            assertContentEquals(original, File(snap, "app_flutter/books/$id.epub").readBytes())
            // Retry before the tombstone existed stays possible; after it, the book is simply gone.
            assertFailsWith<IOException> { LegacyCopyRemoval.remove(snap, target, overlays, categories, id) }
            assertTrue(LegacyImportedIndex.read(snap, target).isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `removing a pending book only writes a tombstone and survives re-import`() {
        val root = Files.createTempDirectory("legacy-remove-pending").toFile()
        try {
            val (snap, target, id) = setup(root, withEpub = false)
            val overlays = root.resolve("overlays"); val categories = root.resolve("categories.json")
            assertEquals("pending", LegacyImportedIndex.read(snap, target).single().status)
            assertTrue(LegacyCopyRemoval.remove(snap, target, overlays, categories, id))
            assertTrue(LegacyImportedIndex.read(snap, target).isEmpty())
            // A migration re-run rewrites the record but cannot resurrect a removed book.
            LegacyBookImporter.importCopies(snap, target)
            assertTrue(LegacyImportedIndex.read(snap, target).isEmpty())
            assertFailsWith<IOException> { LegacyCopyRemoval.remove(snap, target, overlays, categories, "unknown-id") }
            LegacySnapshot.verify(snap)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `malformed tombstone fails closed without touching data`() {
        val root = Files.createTempDirectory("legacy-remove-corrupt").toFile()
        try {
            val (snap, target, id) = setup(root, withEpub = false)
            File(target, "removed-legacy.json").writeText("not json")
            assertFailsWith<IOException> { LegacyImportedIndex.read(snap, target) }
            assertFailsWith<IOException> { LegacyCopyRemoval.remove(snap, target, root.resolve("o"), root.resolve("c"), id) }
            LegacySnapshot.verify(snap)
        } finally { root.deleteRecursively() }
    }
}
