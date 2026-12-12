package com.epinal.core

import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class NovelCoreTest {
    private fun response(code: Int, json: String = "", headers: Map<String,String> = emptyMap()) = ApiResponse(code,"application/json",headers,json.toByteArray())
    @Test fun `rejects invalid slugs and duplicate decimal chapters`() {
        assertFailsWith<InvalidNovelException> { NovelApi.validSlug("../roman") }
        val transport = HttpTransport { _, _ -> response(200,"""[{"chapterNumber":1.0,"title":"Un"},{"chapterNumber":1,"title":"Doublon"}]""") }
        assertFailsWith<InvalidNovelException> { NovelApi(transport).chapters("roman") }
    }
    @Test fun `rejects stale and respects server retry hint`() {
        val stale = NovelApi(HttpTransport { _, _ -> response(200,"[]",mapOf("x-nr-partial" to "1")) })
        assertFailsWith<TemporaryNetworkException> { stale.chapters("roman") }
        val limited = NovelApi(HttpTransport { _, _ -> response(429,headers=mapOf("retry-after" to "2")) })
        assertEquals(2000L,assertFailsWith<TemporaryNetworkException> { limited.chapters("roman") }.retryAfterMillis)
    }
    @Test fun `downloads twelve chapters concurrently and retains order`() {
        val root = Files.createTempDirectory("epinal-kotlin-dl").toFile()
        val arrived = CountDownLatch(12)
        val release = CountDownLatch(1)
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val chapters = (1..24).map { Chapter(it.toString(),"Chapitre $it") }
        val api = object : NovelSource {
            override fun chapters(slug: String) = chapters
            override fun content(slug: String, chapter: Chapter): List<String> {
                val current = active.incrementAndGet()
                maximum.updateAndGet { maxOf(it,current) }
                arrived.countDown()
                try { assertTrue(release.await(5,TimeUnit.SECONDS)); return listOf("Texte ${chapter.number}") }
                finally { active.decrementAndGet() }
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val job = executor.submit<CollectedNovel> { NovelDownloader(api,DownloadCache(root),intervalMillis=0).collect("roman",false) { false } }
            assertTrue(arrived.await(5,TimeUnit.SECONDS),"Moins de douze requêtes simultanées")
            assertEquals(12,maximum.get())
            release.countDown()
            val collected = job.get(5,TimeUnit.SECONDS)
            assertEquals(chapters,collected.chapters)
            assertEquals(24,collected.content.size)
        } finally { release.countDown(); executor.shutdownNow(); root.deleteRecursively() }
    }
    @Test fun `automatic retry and cache resume do not redownload verified content`() {
        val root = Files.createTempDirectory("epinal-kotlin-retry").toFile()
        val calls = AtomicInteger()
        val chapters = listOf(Chapter("1","Un"),Chapter("2","Deux"))
        val api = object:NovelSource {
            override fun chapters(slug: String) = chapters
            override fun content(slug: String, chapter: Chapter): List<String> {
                if (calls.incrementAndGet()==1) throw TemporaryNetworkException("Connexion interrompue")
                return listOf("Texte ${chapter.number}")
            }
        }
        try {
            var waits=0
            val downloader = NovelDownloader(api,DownloadCache(root),parallel=2,intervalMillis=0,retryBaseMillis=1,onWaiting={waits++})
            assertEquals(2,downloader.collect("roman",false){false}.content.size)
            assertTrue(waits>0)
            val firstCalls = calls.get()
            assertEquals(2,downloader.collect("roman",false){false}.content.size)
            assertEquals(firstCalls,calls.get())
        } finally {root.deleteRecursively()}
    }
    @Test fun `changed manifest is refused without clearing cache`() {
        val root=Files.createTempDirectory("epinal-kotlin-manifest").toFile()
        try {
            val cache=DownloadCache(root)
            val one=listOf(Chapter("1","Un"))
            cache.prepare("roman",one,false)
            cache.save("roman",one[0],listOf("Texte conservé"))
            assertFailsWith<InvalidNovelException> {cache.prepare("roman",one+Chapter("2","Deux"),false)}
            assertEquals(listOf("Texte conservé"),cache.read("roman",one[0]))
        } finally {root.deleteRecursively()}
    }
    @Test fun `temporary outages degraded answers and oversized payloads follow the service contract`() {
        val chaptersJson = """[{"chapterNumber":1,"title":"Un"}]"""
        // Real network shapes: 408/5xx surface as bounded temporary failures the downloader retries.
        assertFailsWith<TemporaryNetworkException> { NovelApi(HttpTransport { _, _ -> response(408) }).chapters("roman") }
        assertFailsWith<TemporaryNetworkException> { NovelApi(HttpTransport { _, _ -> response(503) }).chapters("roman") }
        // Fresh reads never accept degraded or partial service answers.
        val degraded = NovelApi(HttpTransport { _, _ -> response(200, chaptersJson, mapOf("x-nr-degraded" to "1")) })
        assertFailsWith<TemporaryNetworkException> { degraded.chapters("roman") }
        val partial = NovelApi(HttpTransport { _, _ -> response(200, chaptersJson, mapOf("x-nr-partial" to "1")) })
        assertFailsWith<TemporaryNetworkException> { partial.chapters("roman") }
        // Non-JSON bodies are refused even with HTTP 200.
        val html = NovelApi(HttpTransport { _, _ -> ApiResponse(200, "text/html", emptyMap(), "<html></html>".toByteArray()) })
        assertFailsWith<InvalidNovelException> { html.chapters("roman") }
        // The 8 MiB response cap fails closed before parsing.
        val huge = buildString { append('['); repeat(4 * 1024 * 1024) { append("1,") }; append("1]") }
        val oversize = NovelApi(HttpTransport { _, _ -> response(200, huge) })
        assertFailsWith<InvalidNovelException> { oversize.chapters("roman") }
    }
    @Test fun `browse transmits validated filters`() {
        var seen=emptyMap<String,String>()
        val api=NovelApi(HttpTransport {path,query -> assertEquals("/api/novels",path);seen=query;response(200,"""{"novels":[],"hasMore":false}""")})
        assertTrue(api.browse(2,"histoire","arts-martiaux","ONGOING","rating").isEmpty())
        assertEquals(mapOf("page" to "2","limit" to "20","search" to "histoire","genre" to "arts-martiaux","status" to "ONGOING","sort" to "rating","order" to "desc"),seen)
        assertFailsWith<InvalidNovelException> {api.browse(genre="../attaque")}
        assertFailsWith<InvalidNovelException> {api.browse(status="unknown")}
        assertFailsWith<InvalidNovelException> {api.browse(sort="asc")}
    }

    @Test
    fun `unwritable cache directory fails without corrupting stored chapters`() {
        val root = Files.createTempDirectory("epinal-cache-unwritable").toFile()
        val cache = DownloadCache(root)
        val chapters = listOf(Chapter("1", "Premier"), Chapter("2", "Deuxième"))
        try {
            cache.prepare("roman", chapters, false)
            cache.save("roman", chapters[0], listOf("Texte conservé"))
            val slugDir = File(root, "roman")
            assertTrue(slugDir.setWritable(false, false))
            try {
                assertFailsWith<IOException> { cache.save("roman", chapters[1], listOf("Texte nouveau")) }
            } finally { assertTrue(slugDir.setWritable(true, false)) }
            // Stored chapters and the manifest survive the failed write untouched.
            assertEquals(listOf("Texte conservé"), cache.read("roman", chapters[0]))
            // Once the directory is writable again, the write succeeds.
            cache.save("roman", chapters[1], listOf("Texte nouveau"))
            assertEquals(listOf("Texte nouveau"), cache.read("roman", chapters[1]))
            // A brand-new slug under a read-only root is refused outright.
            assertTrue(root.setWritable(false, false))
            try {
                assertFailsWith<IOException> { cache.prepare("autre", chapters, false) }
            } finally { assertTrue(root.setWritable(true, false)) }
        } finally { root.setWritable(true, true); root.deleteRecursively() }
    }

    @Test
    fun `concurrent saves to the same slug keep every chapter readable`() {
        val root = Files.createTempDirectory("epinal-cache-concurrent").toFile()
        try {
            val cache = DownloadCache(root)
            val chapters = (1..8).map { Chapter(it.toString(), "Chapitre $it") }
            cache.prepare("roman", chapters, false)
            val pool = Executors.newFixedThreadPool(4)
            try {
                val futures = chapters.map { c -> pool.submit(Runnable { cache.save("roman", c, listOf("Texte ${c.number}")) }) }
                futures.forEach { it.get(30, TimeUnit.SECONDS) }
            } finally { pool.shutdownNow() }
            chapters.forEach { c -> assertEquals(listOf("Texte ${c.number}"), cache.read("roman", c)) }
            assertTrue(File(root, "roman/manifest.json").isFile)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `oversized cached chapter is refused without being loaded`() {
        val root = Files.createTempDirectory("epinal-cache-cap").toFile()
        try {
            val cache = DownloadCache(root)
            val chapters = listOf(Chapter("1", "Premier"), Chapter("2", "Deuxième"))
            cache.prepare("roman", chapters, false)
            cache.save("roman", chapters[1], listOf("Texte court"))
            File(root, "roman/1.json").writeBytes(ByteArray(9 * 1024 * 1024))
            assertFailsWith<IOException> { cache.read("roman", chapters[0]) }
            assertEquals(listOf("Texte court"), cache.read("roman", chapters[1]))
        } finally { root.deleteRecursively() }
    }

}
