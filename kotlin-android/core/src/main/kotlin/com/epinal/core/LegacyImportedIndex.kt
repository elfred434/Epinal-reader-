package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException

data class ImportedLegacyEntry(val book: LegacyBook, val status: String, val nativeId: String?, val marks: String?, val highlights: String?)

/** Read-only view over a verified Flutter snapshot and its separate import journal. */
object LegacyImportedIndex {
    fun read(snapshot: File, targetRoot: File): List<ImportedLegacyEntry> {
        LegacySnapshot.verify(snapshot)
        val manifestBytes=File(snapshot,"manifest.json").readBytes()
        val fingerprint=java.security.MessageDigest.getInstance("SHA-256").digest(manifestBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        val header=File(targetRoot,"migration.json")
        if (!header.isFile || header.length()>100_000) throw IOException("Journal de migration absent.")
        val headerJson=JSONObject(header.readText(Charsets.UTF_8))
        if (headerJson.optInt("version") != 1 || headerJson.optString("snapshotSha256") != fingerprint) throw IOException("La copie ne correspond pas au journal.")
        val files=JSONObject(manifestBytes.toString(Charsets.UTF_8)).getJSONArray("files")
        val hashes=(0 until files.length()).associate { i -> files.getJSONObject(i).let { it.getString("path") to it.getString("sha256") } }
        val prefs=TypedPreferences.decode(File(snapshot,"preferences.json").readText(Charsets.UTF_8))
        val index=prefs["flutter.library.v2"] ?: "[]"
        if (index !is String) throw IOException("Index Flutter invalide.")
        val removed=LegacyRemovedIds.read(targetRoot)
        val books=LegacyLibrary.parse(index).filter { it.id !in removed }
        return books.map { book ->
            val record=File(targetRoot,"records/${book.id}.json")
            if (!record.exists()) return@map ImportedLegacyEntry(book,"not_imported",null,prefs["flutter.marks.${book.id}"] as? String,prefs["flutter.highlights.${book.id}"] as? String)
            if (!record.isFile || record.length()>1_000_000) throw IOException("Journal illisible.")
            val item=JSONObject(record.readText(Charsets.UTF_8))
            if (item.optString("legacyId") != book.id || item.optString("legacyJson") != book.originalJson) throw IOException("Journal incohérent : ${book.id}")
            val state=item.getString("status")
            val nativeId=if (state == "imported") item.getString("nativeId").also {
                if (!Regex("^[a-f0-9]{64}$").matches(it) || hashes["books/${book.id}.epub"] != it) throw IOException("Identifiant natif invalide.")
            } else null
            val completed=if(state=="pending") LegacyPendingMaterialization.resolve(targetRoot,book,fingerprint) else null
            ImportedLegacyEntry(book,if(completed!=null) "pending_imported" else state,completed ?: nativeId,prefs["flutter.marks.${book.id}"] as? String,prefs["flutter.highlights.${book.id}"] as? String)
        }
    }
}
