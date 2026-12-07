package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * Imports copies of readable EPUBs into a separate Kotlin library. Journals every
 * legacy identity and raw book JSON; annotations and positions remain in the
 * verified snapshot and are NOT converted. Never activates this as an upgrade.
 */
object LegacyBookImporter {
    private val lock = Any()
    data class Result(val imported: Int, val pending: Int, val problems: Int, val journalDir: File)
    private fun within(path: File, parent: File): Boolean = path.path == parent.path || path.path.startsWith(parent.path + File.separator)
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun atomicWrite(file: File, value: JSONObject) {
        val stage=File(file.parentFile,".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(stage).use { out -> out.write(value.toString().toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync() }
            if (!stage.renameTo(file)) throw IOException("Impossible d’enregistrer l’état de migration.")
        } finally { stage.delete() }
    }
    fun importCopies(snapshot: File, targetRoot: File, afterRecord: (Int) -> Unit = {}): Result = synchronized(lock) {
        val source = snapshot.canonicalFile
        val target = targetRoot.canonicalFile
        if (within(target,source) || within(source,target)) throw IOException("Les dossiers de migration doivent être distincts.")
        val plan=LegacyMigrationPlanner.inspect(source)
        val manifestBytes=File(source,"manifest.json").readBytes()
        val fingerprint=hash(manifestBytes)
        val manifest=JSONObject(manifestBytes.toString(Charsets.UTF_8)).getJSONArray("files")
        val hashes=(0 until manifest.length()).associate { i ->
            val entry=manifest.getJSONObject(i)
            entry.getString("path") to entry.getString("sha256")
        }
        if (!target.exists() && !target.mkdirs()) throw IOException("Dossier de migration inaccessible.")
        val header=File(target,"migration.json")
        if (header.exists()) {
            if (!header.isFile || header.length() > 100_000) throw IOException("Journal de migration invalide.")
            val saved=JSONObject(header.readText(Charsets.UTF_8))
            if (saved.optInt("version") != 1 || saved.optString("snapshotSha256") != fingerprint) throw IOException("Une autre migration existe déjà ; aucun fichier modifié.")
        } else {
            if (target.listFiles()?.isNotEmpty() != false) throw IOException("Dossier de migration non vide ; aucun fichier modifié.")
            atomicWrite(header,JSONObject().put("version",1).put("snapshotSha256",fingerprint))
        }
        val records=File(target,"records")
        if (!records.exists() && !records.mkdir()) throw IOException("Journal de migration inaccessible.")
        val library=NativeLibrary(File(target,"native-library"))
        val sourceBooks=File(source,"app_flutter/books")
        var imported=0; var pending=0; var problems=0
        for ((index, entry) in plan.books.withIndex()) {
            val book=entry.book
            val record=JSONObject().put("legacyId",book.id).put("legacyJson",book.originalJson)
            when (entry.status) {
                LegacyBookStatus.READY -> {
                    try {
                        val expected=hashes["books/${book.id}.epub"] ?: throw IOException("Empreinte EPUB absente.")
                        val native=LegacyLibrary.file(sourceBooks,book).inputStream().use { library.import(it, expected) }
                        record.put("status","imported").put("nativeId",native.id); imported++
                    } catch (e: Exception) {
                        record.put("status","error").put("detail",(e.message ?: "Import impossible.").take(1000)); problems++
                    }
                }
                LegacyBookStatus.PENDING_ONLINE -> { record.put("status","pending"); pending++ }
                else -> { record.put("status",entry.status.name.lowercase()).put("detail",entry.detail ?: "Fichier non disponible."); problems++ }
            }
            atomicWrite(File(records,"${book.id}.json"),record)
            afterRecord(index+1) // Allows interruption tests; a rerun is idempotent.
        }
        Result(imported,pending,problems,target)
    }
}
