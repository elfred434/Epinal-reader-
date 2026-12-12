package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class NovelJobStoreTest {
    @Test fun `stages output without overwriting a completed operation`() {
        val root = Files.createTempDirectory("epinal-kotlin-job").toFile()
        try {
            val store = NovelJobStore(root)
            val novel = Novel("roman","Titre","Auteur","",1)
            store.create(novel)
            assertEquals("queued",store.read()!!.getString("state"))
            assertFails { store.create(novel) }
            assertFails { store.saveResult(byteArrayOf(1,2)) }
            store.patch(mapOf("state" to "running"))
            store.saveResult(byteArrayOf(1,2))
            assertEquals("ready",store.read()!!.getString("state"))
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
            assertFails { store.create(novel) }
            assertFails { store.saveResult(byteArrayOf(3)) }
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
        } finally { root.deleteRecursively() }
    }
    @Test fun `completed file after a crash can be registered without overwriting`() {
        val root = Files.createTempDirectory("epinal-kotlin-recover").toFile()
        try {
            val store=NovelJobStore(root)
            store.create(Novel("roman","Titre","Auteur","",1))
            store.patch(mapOf("state" to "running"))
            store.resultFile.writeBytes(byteArrayOf(1,2))
            assertFails { store.saveResult(byteArrayOf(3)) }
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
            store.saveResult(byteArrayOf(1,2))
            assertEquals("ready",store.read()!!.getString("state"))
        } finally {root.deleteRecursively()}
    }

    @Test fun `finalisation imports once and clears only after successful import`() {
        val root=Files.createTempDirectory("epinal-kotlin-finalise").toFile()
        try {
            val store=NovelJobStore(root.resolve("job"))
            val library=NativeLibrary(root.resolve("library"))
            val novel=Novel("roman","Titre","Auteur","",1)
            val chapters=listOf(Chapter("1","Chapitre"))
            val epub=EpubBuilder.build(novel,CollectedNovel(chapters,mapOf("1" to listOf("Texte"))))
            store.create(novel); store.patch(mapOf("state" to "running")); store.saveResult(epub)
            val book=store.importReady(library)
            assertEquals(listOf(book),library.books())
            assertContentEquals(epub, library.file(book).readBytes())
            assertNull(store.read()); assertFalse(store.resultFile.exists())
            store.create(novel)
        } finally {root.deleteRecursively()}
    }
    @Test fun `finalisation failure preserves staged result`() {
        val root=Files.createTempDirectory("epinal-kotlin-finalise-bad").toFile()
        try {
            val store=NovelJobStore(root.resolve("job")); store.create(Novel("roman","Titre","","",1))
            store.patch(mapOf("state" to "running")); store.saveResult(byteArrayOf(1,2))
            assertFails { store.importReady(NativeLibrary(root.resolve("library"))) }
            assertEquals("ready",store.read()!!.getString("state"))
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
        } finally {root.deleteRecursively()}
    }
    @Test fun `recovery finishes cleanup from imported state`() {
        val root=Files.createTempDirectory("epinal-kotlin-finalise-resume").toFile()
        try {
            val library=NativeLibrary(root.resolve("library"))
            val bytes=EpubBuilder.build(Novel("roman","Titre","","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte"))))
            val book=library.import(bytes.inputStream())
            val store=NovelJobStore(root.resolve("job")); store.create(Novel("roman","Titre","","",1))
            store.patch(mapOf("state" to "imported", "nativeBookId" to book.id))
            assertEquals(book,store.importReady(library)); assertNull(store.read())
        } finally {root.deleteRecursively()}
    }
    @Test fun `stale worker cannot change new run or save result`() {
        val root=Files.createTempDirectory("epinal-job-runs").toFile()
        try {
            val first=NovelJobStore(root); val second=NovelJobStore(root)
            first.create(Novel("roman","Titre","","",1))
            val old=first.startRun()!!.first
            first.retry()
            val current=second.startRun()!!.first
            assertNotEquals(old,current)
            assertFalse(first.patchRun(old,mapOf("state" to "failed")))
            assertFalse(first.saveRun(old,byteArrayOf(1)))
            assertTrue(second.patchRun(current,mapOf("done" to 1)))
            assertEquals("running",first.read()!!.getString("state"))
            assertEquals(1,first.read()!!.getInt("done"))
        } finally { root.deleteRecursively() }
    }
    @Test fun `failed operation can be discarded only without staged result`() {
        val root=Files.createTempDirectory("epinal-job-discard").toFile()
        try {
            val store=NovelJobStore(root); store.create(Novel("roman","Titre","","",1))
            assertFails { store.discardFailed() }
            store.patch(mapOf("state" to "failed")); store.resultFile.writeBytes(byteArrayOf(9))
            assertFails { store.discardFailed() }
            assertContentEquals(byteArrayOf(9),store.resultFile.readBytes())
            store.resultFile.delete(); store.discardFailed(); assertNull(store.read())
        } finally { root.deleteRecursively() }
    }
    @Test fun `cancel invalidates worker and preserves resumable cache`() {
        val root=Files.createTempDirectory("epinal-job-cancel").toFile()
        try {
            val store=NovelJobStore(root.resolve("job"));val cache=DownloadCache(root.resolve("cache"));val chapters=listOf(Chapter("1","Un"))
            cache.prepare("roman",chapters,false);cache.save("roman",chapters[0],listOf("Texte conservé"))
            store.create(Novel("roman","Titre","","",1));val old=store.startRun()!!.first;store.cancel()
            assertEquals("cancelled",store.read()!!.getString("state"))
            assertFalse(store.patchRun(old,mapOf("done" to 1)));assertFalse(store.saveRun(old,byteArrayOf(1)))
            assertEquals(listOf("Texte conservé"),cache.read("roman",chapters[0]))
            store.retry();val next=store.startRun()!!.first;assertNotEquals(old,next)
            assertTrue(store.saveRun(next,byteArrayOf(1)));assertFails {store.cancel()}
            assertContentEquals(byteArrayOf(1),store.resultFile.readBytes())
        } finally {root.deleteRecursively()}
    }


    @Test fun `ready new-book operation can be discarded but updates cannot`() {
        val root = Files.createTempDirectory("epinal-kotlin-discard-ready").toFile()
        try {
            val store = NovelJobStore(root)
            val novel = Novel("roman","Titre","Auteur","",1)
            store.create(novel)
            store.patch(mapOf("state" to "running"))
            store.saveResult(byteArrayOf(1,2))
            store.discardReadyNewBook()
            assertNull(store.read());assertFalse(store.resultFile.exists())
            assertFails { store.discardReadyNewBook() }
            store.create(novel)
            assertFails { store.discardReadyNewBook() }
            assertEquals("queued",store.read()!!.getString("state"))
            assertTrue(store.statusFile.delete())
            val identity="native:"+"a".repeat(64)
            store.create(novel,refresh=true,updateIdentity=identity)
            store.patch(mapOf("state" to "running"))
            store.saveResult(byteArrayOf(3,4))
            assertFails { store.discardReadyNewBook() }
            assertEquals("ready",store.read()!!.getString("state"))
        } finally { root.deleteRecursively() }
    }
    @Test
    fun `interrupted running operation is taken over without an explicit retry`() {
        val root = Files.createTempDirectory("epinal-kotlin-takeover").toFile()
        try {
            val store = NovelJobStore(root)
            store.create(Novel("roman", "Titre", "", "", 1))
            // First worker claims the operation and dies mid-run (state stays "running").
            val (deadToken, _) = store.startRun()!!
            // A fresh worker starts again directly: the interrupted claim is granted anew…
            val resumed = NovelJobStore(root)
            val (token, _) = resumed.startRun()!!
            assertNotEquals(deadToken, token)
            // …but the dead worker can no longer write its stale result.
            assertFalse(resumed.saveRun(deadToken, byteArrayOf(1)))
            assertTrue(resumed.saveRun(token, byteArrayOf(2, 3)))
            assertEquals("ready", resumed.read()!!.getString("state"))
        } finally { root.deleteRecursively() }
    }
}
