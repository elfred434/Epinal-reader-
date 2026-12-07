package com.epinal.core

import org.json.JSONObject
import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class LegacyPendingMaterializationTest {
    private val novel=Novel("roman","Roman en attente","Auteur","",1)
    private val chapters=listOf(Chapter("1","Premier"))
    private fun epub()=EpubBuilder.build(novel,CollectedNovel(chapters,mapOf("1" to listOf("Texte"))))
    private val noNetwork=object:NovelSource {
        override fun chapters(slug:String):List<Chapter> = error("unexpected network")
        override fun content(slug:String,chapter:Chapter):List<String> = error("unexpected network")
    }
    private fun setup(root:java.io.File,explicit:Boolean, pending:Boolean=true):java.io.File {
        val source=root.resolve("flutter");val ops=source.resolve("novel-operations");ops.mkdirs()
        ops.resolve("status.json").writeText(JSONObject().put("slug","roman").put("title",novel.title).put("author",novel.author)
            .put("chapterCount",1).put("state","ready").put("bookId",if(explicit) "legacy-1" else JSONObject.NULL).put("refresh",false).put("restart",false).toString())
        ops.resolve("result.epub").writeBytes(epub())
        val book=JSONObject().put("id","legacy-1").put("title",novel.title).put("onlineSlug","roman").put("onlinePending",pending)
        val prefs=TypedPreferences.encode(mapOf("flutter.library.v2" to org.json.JSONArray().put(book).toString(),"flutter.novelreader.book.roman" to "legacy-1"))
        return LegacySnapshot.create(source,prefs,root.resolve("snapshots"))
    }
    @Test fun `ready pending book is linked without changing original and recovery is idempotent`() {
        val root=Files.createTempDirectory("pending-finish").toFile()
        try {
            val snap=setup(root,true);val originalResult=root.resolve("flutter/novel-operations/result.epub").readBytes()
            val target=root.resolve("legacy-import");LegacyBookImporter.importCopies(snap,target)
            val store=NovelJobStore(root.resolve("job"));LegacyOperationRecovery.prepare(snap,root.resolve("cache"),store,noNetwork)
            assertEquals("legacy-1",store.read()!!.getString("legacyBookId"))
            assertFails { LegacyPendingMaterialization.finish(snap,target,store) {error("interruption simulée")} }
            assertEquals("imported",store.read()!!.getString("state"))
            assertEquals("pending_imported",LegacyImportedIndex.read(snap,target).single().status)
            val result=LegacyPendingMaterialization.finish(snap,target,store)
            assertEquals(result.id,LegacyImportedIndex.read(snap,target).single().nativeId)
            assertNull(store.read());assertContentEquals(originalResult,root.resolve("flutter/novel-operations/result.epub").readBytes())
            assertFalse(root.resolve("flutter/books/legacy-1.epub").exists())
            // Re-running the original importer must not erase the separate completion journal.
            LegacyBookImporter.importCopies(snap,target)
            assertEquals(result.id,LegacyImportedIndex.read(snap,target).single().nativeId)
        } finally {root.deleteRecursively()}
    }
    @Test fun `implicit slug link recovers pending but existing books are never treated as new`() {
        val root=Files.createTempDirectory("pending-implicit").toFile()
        try {val snap=setup(root,false);assertEquals("legacy-1",LegacyOperationRecovery.inspect(snap).pendingBookId)} finally {root.deleteRecursively()}
        val other=Files.createTempDirectory("existing-implicit").toFile()
        try {val snap=setup(other,false,false);assertFailsWith<java.io.IOException> {LegacyOperationRecovery.inspect(snap)}} finally {other.deleteRecursively()}
    }
    @Test fun `cannot finalize pending operation into ordinary native library`() {
        val root=Files.createTempDirectory("pending-isolation").toFile()
        try {
            val snap=setup(root,true);val store=NovelJobStore(root.resolve("job"))
            LegacyOperationRecovery.prepare(snap,root.resolve("cache"),store,noNetwork)
            assertFailsWith<java.io.IOException> {store.importReady(NativeLibrary(root.resolve("ordinary")))}
            assertEquals("ready",store.read()!!.getString("state"));assertTrue(store.resultFile.exists())
        } finally {root.deleteRecursively()}
    }
}
