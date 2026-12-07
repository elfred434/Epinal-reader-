package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class LegacyOperationRecoveryTest {
    private val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
    private val novel=Novel("roman","Titre","Auteur","",2)
    private fun hash(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun snapshot(root:java.io.File,state:String,bookId:String?=null,result:ByteArray?=null):java.io.File {
        val source=root.resolve("flutter");val operations=source.resolve("novel-operations");operations.mkdirs()
        operations.resolve("status.json").writeText(org.json.JSONObject().put("slug","roman").put("title","Titre").put("author","Auteur").put("chapterCount",2).put("state",state).put("bookId",bookId ?: org.json.JSONObject.NULL).put("refresh",false).put("restart",false).toString())
        if(result!=null) operations.resolve("result.epub").writeBytes(result)
        val cache=source.resolve("novel-downloads/roman");cache.mkdirs()
        val manifestHash=hash("""[[1,"Un"],[2,"Deux"]]""")
        cache.resolve("manifest.json").writeText(org.json.JSONObject().put("hash",manifestHash).put("refresh",false).toString())
        cache.resolve("1.json").writeText("""["Chapitre en cache"]""")
        return LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backup"))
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
}
