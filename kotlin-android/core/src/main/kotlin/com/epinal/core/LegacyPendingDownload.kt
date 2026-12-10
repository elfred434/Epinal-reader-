package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Starts a chapter download for a metadata-only Flutter book.
 * Copy-only: reads the verified snapshot and its import journal, never edits Flutter data.
 * The resulting job carries the legacy identity so LegacyPendingMaterialization can
 * complete the book as a separate journalled Kotlin copy. */
object LegacyPendingDownload {
    private val lock = Any()
    data class Prepared(val novel: Novel, val created: Boolean)
    fun prepare(snapshot: File, target: File, store: NovelJobStore, legacyId: String): Prepared = synchronized(lock) {
        if (!Regex("^[A-Za-z0-9-]{1,128}$").matches(legacyId)) throw IOException("Identité du roman invalide.")
        LegacySnapshot.verify(snapshot)
        val fingerprint = ReadingPositionCode.hashFile(File(snapshot, "manifest.json"))
        val entry = LegacyImportedIndex.read(snapshot, target).firstOrNull { it.book.id == legacyId }
            ?: throw IOException("Roman Flutter introuvable.")
        if (entry.status != "pending" || entry.nativeId != null || !entry.book.onlinePending)
            throw IOException("Ce roman n’attend plus de téléchargement ; original conservé.")
        val slug = NovelApi.validSlug(entry.book.onlineSlug ?: throw IOException("Roman en ligne introuvable."))
        val json = JSONObject(entry.book.originalJson)
        val novel = Novel(
            slug,
            entry.book.title.take(300),
            entry.book.author.take(300),
            json.optString("onlineDescription").take(10000),
            json.optInt("onlineChapterCount", 0).coerceAtLeast(0),
            json.optString("onlineCoverUrl").take(2000),
        )
        val existing = store.read()
        if (existing == null) {
            store.create(novel, refresh = false, legacyOrigin = fingerprint, legacyBookId = legacyId)
            Prepared(novel, true)
        } else {
            if (existing.optString("legacyOrigin") != fingerprint || existing.optString("legacyBookId") != legacyId || existing.optString("slug") != slug)
                throw IOException("Une autre opération existe ; aucune modification effectuée.")
            Prepared(novel, false)
        }
    }
}
