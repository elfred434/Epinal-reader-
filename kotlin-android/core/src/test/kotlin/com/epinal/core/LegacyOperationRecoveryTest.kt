package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class LegacyOperationRecoveryTest {
    private val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
    private val novel=Novel("roman","Titre","Auteur","",2)
    private fun hash(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun snapshot(root:java.io.File,state:String,bookId:String?=null,result:ByteArray?=null,refresh:Boolean=false,existing:Boolean=false,pending:Boolean=false,originalEpub:Boolean=false):java.io.File {
        val source=root.resolve("flutter");val operations=source.resolve("novel-operations");operations.mkdirs()
        operations.resolve("status.json").writeText(org.json.JSONObject().put("slug","roman").put("title","Titre").put("author","Auteur").put("chapterCount",2).put("state",state).put("bookId",bookId ?: org.json.JSONObject.NULL).put("refresh",refresh).put("restart",false).toString())
        if(result!=null) operations.resolve("result.epub").writeBytes(result)
        if(existing && originalEpub) { source.resolve("books").mkdirs(); source.resolve("books/existing.epub").writeBytes(byteArrayOf(0x50,0x4b,0x03,0x04)) }
        val cache=source.resolve("novel-downloads/roman");cache.mkdirs()
        val manifestHash=hash("""[[1,"Un"],[2,"Deux"]]""")
        cache.resolve("manifest.json").writeText(org.json.JSONObject().put("hash",manifestHash).put("refresh",refresh).toString())
        cache.resolve("1.json").writeText("""["Chapitre en cache"]""")
        val prefs=if(existing) mapOf("flutter.library.v2" to
            """[{"id":"existing","title":"Titre","author":"Auteur","cover":false,"progress":0.0,"cfi":null,"onlineSlug":"roman","onlinePending":$pending}]""")
        else emptyMap<String,Any>()
        return LegacySnapshot.create(source,TypedPreferences.encode(prefs),root.resolve("backup"))
    }
    @Test fun `restores unfinished new novel and reuses old chapters`() {
        val root=Files.createTempDirectory("legacy-job-recovery").toFile()
        try {
            val snap=snapshot(root,"running");val cacheRoot=root.resolve("native-cache");val store=NovelJobStore(root.resolve("job"))
            var contentCalls=0
            val api=object:NovelSource {override fun chapters(slug:String)=chapters;override fun content(slug:String,c:Chapter):List<String> {contentCalls++;return listOf("Contenu ${c.number}")}}
            LegacyOperationRecovery.prepare(snap,cacheRoot,store,api)
            assertEquals("queued",store.read()!!.getString("state"))
            LegacyOperationRecovery.prepare(snap,cacheRoot,store,api)
            val result=NovelDownloader(api,DownloadCache(cacheRoot),parallel=1,intervalMillis=0).collect("roman",false){false}
            assertEquals(listOf("Chapitre en cache"),result.content["1"]);assertEquals(1,contentCalls)
            assertTrue(root.resolve("flutter/novel-operations/status.json").isFile)
        } finally {root.deleteRecursively()}
    }
    @Test fun `ready result is staged without replacing existing data`() {
        val root=Files.createTempDirectory("legacy-job-ready").toFile()
        try {
            val bytes=EpubBuilder.build(novel,CollectedNovel(chapters,mapOf("1" to listOf("Un"),"2" to listOf("Deux"))))
            val snap=snapshot(root,"ready",result=bytes);val store=NovelJobStore(root.resolve("job"))
            val noNetwork=object:NovelSource {override fun chapters(slug:String):List<Chapter> = error("network");override fun content(slug:String,chapter:Chapter):List<String> = error("network")}
            LegacyOperationRecovery.prepare(snap,root.resolve("cache"),store,noNetwork)
            assertEquals("ready",store.read()!!.getString("state"));assertContentEquals(bytes,store.resultFile.readBytes())
            LegacyOperationRecovery.prepare(snap,root.resolve("cache"),store,noNetwork)
            assertContentEquals(bytes,root.resolve("flutter/novel-operations/result.epub").readBytes())
        } finally {root.deleteRecursively()}
    }
    @Test fun `existing book update is never imported as a new book`() {
        val root=Files.createTempDirectory("legacy-job-update").toFile()
        try {
            val snap=snapshot(root,"running",bookId="existing")
            assertFailsWith<java.io.IOException> {LegacyOperationRecovery.inspect(snap)}
            assertTrue(root.resolve("flutter/novel-operations/status.json").isFile)
        } finally {root.deleteRecursively()}
    }
    @Test fun `recovery never takes over a running operation`() {
        val root=Files.createTempDirectory("legacy-job-active").toFile()
        try {
            val store=NovelJobStore(root)
            val origin="a".repeat(64)
            store.create(novel,false,origin)
            val run=store.startRun()!!
            assertFailsWith<java.io.IOException> { store.stageLegacyResult(origin,novel.slug,byteArrayOf(1,2,3)) }
            assertEquals(run.first,store.read()!!.getString("runId"))
            assertEquals("running",store.read()!!.getString("state"))
            assertFalse(store.resultFile.exists())
        } finally {root.deleteRecursively()}
    }
    @Test fun `refresh of an existing book is recovered as an update`() {
        val root=Files.createTempDirectory("legacy-job-refresh").toFile()
        try {
            val snap=snapshot(root,"running",bookId="existing",refresh=true,existing=true,originalEpub=true)
            val candidate=LegacyOperationRecovery.inspect(snap)
            assertTrue(candidate.refresh)
            assertEquals("legacy:existing",candidate.updateIdentity)
            assertNull(candidate.pendingBookId)
            val store=NovelJobStore(root.resolve("job"))
            val api=object:NovelSource {
                override fun chapters(slug:String)=chapters
                override fun content(slug:String,chapter:Chapter):List<String> {
                    return listOf("Contenu ${chapter.number}")
                }
            }
            LegacyOperationRecovery.prepare(snap,root.resolve("native-cache"),store,api)
            val job=store.read()!!
            assertTrue(job.optBoolean("refresh"))
            assertEquals("legacy:existing",job.optString("updateIdentity"))
            assertTrue(job.optString("legacyOrigin").matches(Regex("^[a-f0-9]{64}$")))
            assertEquals("",job.optString("legacyBookId"))
            assertEquals("queued",job.getString("state"))
            // Preparing twice keeps the same recovered operation.
            LegacyOperationRecovery.prepare(snap,root.resolve("native-cache"),store,api)
            assertEquals("queued",store.read()!!.getString("state"))
        } finally {root.deleteRecursively()}
    }
    @Test fun `refresh is refused while the original cannot be updated safely`() {
        val pendingRoot=Files.createTempDirectory("legacy-job-refresh-pending").toFile()
        try {
            val snap=snapshot(pendingRoot,"running",bookId="existing",refresh=true,existing=true,pending=true,originalEpub=true)
            assertFailsWith<java.io.IOException> { LegacyOperationRecovery.inspect(snap) }
        } finally {pendingRoot.deleteRecursively()}
        val missingRoot=Files.createTempDirectory("legacy-job-refresh-missing").toFile()
        try {
            val snap=snapshot(missingRoot,"running",bookId="existing",refresh=true,existing=true)
            assertFailsWith<java.io.IOException> { LegacyOperationRecovery.inspect(snap) }
        } finally {missingRoot.deleteRecursively()}
    }
    @Test fun `staged refresh result keeps its update identity`() {
        val root=Files.createTempDirectory("legacy-job-refresh-ready").toFile()
        try {
            val bytes=EpubBuilder.build(novel,CollectedNovel(chapters,mapOf("1" to listOf("Un"),"2" to listOf("Deux"))))
            val snap=snapshot(root,"ready",bookId="existing",result=bytes,refresh=true,existing=true,originalEpub=true)
            val store=NovelJobStore(root.resolve("job"))
            val noNetwork=object:NovelSource {override fun chapters(slug:String):List<Chapter> = error("network");override fun content(slug:String,chapter:Chapter):List<String> = error("network")}
            LegacyOperationRecovery.prepare(snap,root.resolve("cache"),store,noNetwork)
            val job=store.read()!!
            assertEquals("ready",job.getString("state"))
            assertTrue(job.optBoolean("refresh"))
            assertEquals("legacy:existing",job.optString("updateIdentity"))
            assertContentEquals(bytes,store.resultFile.readBytes())
            // A refresh result can never be imported as a new book.
            assertFailsWith<java.io.IOException> { store.importReady(NativeLibrary(root.resolve("library"))) }
        } finally {root.deleteRecursively()}
    }
}
