package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Completes a metadata-only Flutter book as a separate, journalled Kotlin copy. */
object LegacyPendingMaterialization {
    private val lock=Any()
    fun resolve(target:File, book:LegacyBook, snapshotHash:String):String? {
        val path=File(target,"pending-completions/${book.id}.json")
        if(!path.exists()) return null
        if(!book.onlinePending || !path.isFile || path.length()>1_000_000) throw IOException("Journal de roman en attente invalide.")
        val record=JSONObject(path.readText(Charsets.UTF_8))
        if(record.optInt("version")!=1 || record.optString("legacyId")!=book.id || record.optString("legacyJson")!=book.originalJson || record.optString("snapshotSha256")!=snapshotHash)
            throw IOException("Journal de roman en attente incohérent.")
        val id=record.getString("nativeId")
        if(!Regex("^[a-f0-9]{64}$").matches(id)) throw IOException("Identifiant EPUB invalide.")
        val library=NativeLibrary(File(target,"native-library"))
        val item=library.books().firstOrNull {it.id==id} ?: throw IOException("Copie du roman introuvable.")
        if(ReadingPositionCode.hashFile(library.file(item))!=id) throw IOException("Copie du roman altérée.")
        return id
    }
    fun finish(snapshot:File,target:File,store:NovelJobStore,afterRecord:()->Unit = {}):NativeBook = synchronized(lock) {
        val job=store.read() ?: throw IOException("Opération introuvable.")
        val id=job.optString("legacyBookId")
        if(!Regex("^[A-Za-z0-9-]{1,128}$").matches(id)) throw IOException("Identité du roman invalide.")
        val fingerprint=ReadingPositionCode.hashFile(File(snapshot,"manifest.json"))
        if(job.optString("legacyOrigin")!=fingerprint) throw IOException("La sauvegarde ne correspond pas à l’opération.")
        val entry=LegacyImportedIndex.read(snapshot,target).firstOrNull {it.book.id==id} ?: throw IOException("Roman Flutter introuvable.")
        if(entry.status !in setOf("pending","pending_imported") || !entry.book.onlinePending || entry.book.onlineSlug!=job.optString("slug"))
            throw IOException("Le roman Flutter n’est plus en attente.")
        val library=NativeLibrary(File(target,"native-library"))
        store.importReady(library,fingerprint,id) { installed ->
            val present=resolve(target,entry.book,fingerprint)
            if(present!=null && present!=installed.id) throw IOException("Une copie différente existe déjà ; aucun remplacement effectué.")
            if(present==null) {
                val dir=File(target,"pending-completions")
                if(!dir.exists() && !dir.mkdirs()) throw IOException("Journal inaccessible.")
                val destination=File(dir,"$id.json")
                val tmp=File(dir,".$id-${UUID.randomUUID()}.tmp")
                try {
                    val json=JSONObject().put("version",1).put("legacyId",id).put("legacyJson",entry.book.originalJson).put("snapshotSha256",fingerprint).put("nativeId",installed.id).toString()
                    FileOutputStream(tmp).use {it.write(json.toByteArray(Charsets.UTF_8));it.flush();it.fd.sync()}
                    if(destination.exists() || !tmp.renameTo(destination)) throw IOException("Enregistrement de la copie impossible.")
                } finally {tmp.delete()}
            }
            afterRecord()
        }
    }
}
