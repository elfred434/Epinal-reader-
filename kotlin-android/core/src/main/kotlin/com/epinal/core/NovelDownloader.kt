package com.epinal.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class DownloadCancelled : IOException("Téléchargement interrompu ; la reprise reste disponible.")
data class CollectedNovel(val chapters: List<Chapter>, val content: Map<String, List<String>>)

/** Isolated, resumable fetch engine. No library file is ever overwritten here. */
class NovelDownloader(
    private val api: NovelSource,
    private val cache: DownloadCache,
    private val parallel: Int = 12,
    private val intervalMillis: Long = 750,
    private val maxRetries: Int = 8,
    private val retryBaseMillis: Long = 2000,
    private val onWaiting: (String) -> Unit = {},
    private val onProgress: (Int, Int) -> Unit = { _, _ -> },
) {
    init { require(parallel in 1..16 && intervalMillis >= 0 && maxRetries >= 0 && retryBaseMillis >= 0) }
    private val lock = Object()
    private var nextAllowed = 0L
    private var blockedUntil = 0L
    private var initialSlots = parallel
    private val failure = AtomicReference<Throwable?>()
    private fun now() = System.nanoTime() / 1_000_000

    private fun takeSlot(cancelled: () -> Boolean) {
        synchronized(lock) {
            while (true) {
                if (cancelled() || failure.get() != null) throw DownloadCancelled()
                val current = now()
                if (current < blockedUntil) { lock.wait(minOf(200, blockedUntil - current)); continue }
                if (initialSlots > 0) {
                    initialSlots--
                    if (initialSlots == 0) nextAllowed = current + intervalMillis
                    return
                }
                if (current < nextAllowed) { lock.wait(minOf(200, nextAllowed - current)); continue }
                nextAllowed = current + intervalMillis
                return
            }
        }
    }
    private fun <T> retry(cancelled: () -> Boolean, action: () -> T): T {
        var tries = 0
        while (true) {
            takeSlot(cancelled)
            try { return action() }
            catch (e: TemporaryNetworkException) {
                if (tries >= maxRetries) throw e
                val exponential = (retryBaseMillis * (1L shl tries.coerceAtMost(16))).coerceAtMost(60_000)
                tries++
                synchronized(lock) {
                    blockedUntil = maxOf(blockedUntil, now() + maxOf(exponential, e.retryAfterMillis))
                    nextAllowed = maxOf(nextAllowed, blockedUntil)
                    initialSlots = 0
                }
                onWaiting("${e.message} Nouvelle tentative automatique…")
            }
        }
    }

    @Synchronized fun collect(slug: String, refresh: Boolean, cancelled: () -> Boolean): CollectedNovel {
        synchronized(lock) { failure.set(null); nextAllowed = 0; blockedUntil = 0; initialSlots = parallel }
        NovelApi.validSlug(slug)
        val chapters = retry(cancelled) { api.chapters(slug) }
        if (chapters.isEmpty() || chapters.size > 4900 || chapters.map { it.number }.toSet().size != chapters.size) {
            throw InvalidNovelException("Liste de chapitres invalide.")
        }
        synchronized(lock) {
            if (blockedUntil == 0L) { initialSlots = parallel; nextAllowed = 0 }
        }
        cache.prepare(slug, chapters, refresh)
        onProgress(0, chapters.size)
        val count = AtomicInteger()
        val completed = AtomicInteger()
        val bytes = AtomicLong()
        val content = ConcurrentHashMap<String, List<String>>()
        val workers = Executors.newFixedThreadPool(minOf(parallel, chapters.size))
        try {
            val tasks = (0 until minOf(parallel, chapters.size)).map {
                workers.submit {
                    while (!cancelled() && failure.get() == null) {
                        val index = count.getAndIncrement()
                        if (index >= chapters.size) break
                        val chapter = chapters[index]
                        try {
                            var texts = cache.read(slug, chapter)
                            if (texts == null) {
                                texts = retry(cancelled) { api.content(slug, chapter) }
                                if (cancelled()) throw DownloadCancelled()
                                cache.save(slug, chapter, texts)
                            }
                            val amount = texts.sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() }
                            if (bytes.addAndGet(amount) > 60L * 1024 * 1024) throw InvalidNovelException("Roman trop volumineux.")
                            content[chapter.number] = texts
                            if (!cancelled()) onProgress(completed.incrementAndGet(), chapters.size)
                        } catch (e: Throwable) {
                            if (failure.compareAndSet(null, e)) synchronized(lock) { lock.notifyAll() }
                            break
                        }
                    }
                }
            }
            tasks.forEach { it.get() }
            failure.get()?.let { throw it }
            if (cancelled()) throw DownloadCancelled()
            val latest = retry(cancelled) { api.chapters(slug) }
            if (latest != chapters) throw InvalidNovelException("La liste des chapitres a changé. Aucun livre modifié.")
            if (content.size != chapters.size) throw InvalidNovelException("Téléchargement incomplet.")
            return CollectedNovel(chapters, content.toMap())
        } finally { workers.shutdownNow() }
    }
}
