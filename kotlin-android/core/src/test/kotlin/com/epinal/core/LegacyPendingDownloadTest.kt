package com.epinal.core

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class LegacyPendingDownloadTest {
    private fun setup(root: File, pending: Boolean = true): Pair<File, File> {
        val source = root.resolve("flutter")
        val books = source.resolve("books"); books.mkdirs()
        val book = JSONObject().put("id", "legacy-1").put("title", "Roman en attente").put("author", "Auteur")
            .put("onlineSlug", "roman").put("onlinePending", pending)
            .put("onlineDescription", "Une description").put("onlineChapterCount", 12)
            .put("onlineCoverUrl", "https://example.test/cover.jpg")
        val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to org.json.JSONArray().put(book).toString()))
        val snap = LegacySnapshot.create(source, prefs, root.resolve("snapshots"))
        val target = root.resolve("legacy-import")
        LegacyBookImporter.importCopies(snap, target)
        return snap to target
    }

    @Test
    fun `pending book prepares an idempotent job without touching originals`() {
        val root = Files.createTempDirectory("pending-download").toFile()
        try {
            val (snap, target) = setup(root)
            val prefsBefore = File(snap, "preferences.json").readBytes()
            val store = NovelJobStore(root.resolve("job"))
            val first = LegacyPendingDownload.prepare(snap, target, store, "legacy-1")
            assertTrue(first.created)
            assertEquals("roman", first.novel.slug)
            assertEquals("Roman en attente", first.novel.title)
            assertEquals("Une description", first.novel.description)
            assertEquals(12, first.novel.chapterCount)
            assertEquals("https://example.test/cover.jpg", first.novel.coverUrl)
            val job = store.read()!!
            assertEquals("queued", job.getString("state"))
            assertEquals("roman", job.getString("slug"))
            assertEquals("legacy-1", job.getString("legacyBookId"))
            assertEquals(ReadingPositionCode.hashFile(File(snap, "manifest.json")), job.getString("legacyOrigin"))
            assertFalse(job.getBoolean("refresh"))
            val second = LegacyPendingDownload.prepare(snap, target, store, "legacy-1")
            assertFalse(second.created)
            assertEquals(job.toString(), store.read()!!.toString())
            assertContentEquals(prefsBefore, File(snap, "preferences.json").readBytes())
            LegacySnapshot.verify(snap)
            assertFalse(root.resolve("flutter/books/legacy-1.epub").exists())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `conflicting jobs and ineligible books are refused without changes`() {
        val root = Files.createTempDirectory("pending-download-conflict").toFile()
        try {
            val (snap, target) = setup(root)
            val store = NovelJobStore(root.resolve("job"))
            store.create(Novel("autre", "Autre", "", "", 1))
            val before = store.read()!!.toString()
            assertFailsWith<IOException> { LegacyPendingDownload.prepare(snap, target, store, "legacy-1") }
            assertEquals(before, store.read()!!.toString())

            val fresh = NovelJobStore(root.resolve("job2"))
            assertFailsWith<IOException> { LegacyPendingDownload.prepare(snap, target, fresh, "missing-id") }
            assertNull(fresh.read())
            assertFailsWith<IOException> { LegacyPendingDownload.prepare(snap, target, fresh, "../evil") }
            assertNull(fresh.read())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `non-pending book is refused after import`() {
        val root = Files.createTempDirectory("pending-download-nonpending").toFile()
        try {
            val (snap, target) = setup(root, pending = false)
            val store = NovelJobStore(root.resolve("job"))
            assertFailsWith<IOException> { LegacyPendingDownload.prepare(snap, target, store, "legacy-1") }
            assertNull(store.read())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `prepared job completes through the existing pending journal`() {
        val root = Files.createTempDirectory("pending-download-finish").toFile()
        try {
            val (snap, target) = setup(root)
            val store = NovelJobStore(root.resolve("job"))
            LegacyPendingDownload.prepare(snap, target, store, "legacy-1")
            val novel = Novel("roman", "Roman en attente", "Auteur", "", 1)
            val epub = EpubBuilder.build(novel, CollectedNovel(listOf(Chapter("1", "Premier")), mapOf("1" to listOf("Texte"))))
            val started = store.startRun()!!
            assertTrue(store.saveRun(started.first, epub))
            val copy = LegacyPendingMaterialization.finish(snap, target, store)
            assertEquals(copy.id, LegacyImportedIndex.read(snap, target).single().nativeId)
            assertNull(store.read())
            assertFalse(root.resolve("flutter/books/legacy-1.epub").exists())
            // The completed copy is no longer a pending download.
            assertFailsWith<IOException> { LegacyPendingDownload.prepare(snap, target, store, "legacy-1") }
            assertNull(store.read())
        } finally { root.deleteRecursively() }
    }
}
