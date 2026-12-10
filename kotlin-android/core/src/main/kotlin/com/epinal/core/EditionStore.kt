package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Content-addressed editions are immutable. Only the small record is atomically switched. */
data class EditionResume(val cfi:String?,val progress:Double)
data class EditionView(val file:File,val hash:String,val hasPrevious:Boolean,val pendingResume:EditionResume?)
class EditionStore(private val root:File) {
    companion object {private val lock=Any();private val hashPattern=Regex("^[a-f0-9]{64}$")}
    private data class Record(val base:String,val active:String,val previous:String?,val previousResume:EditionResume?,val pending:EditionResume?,val appliedOperation:String?=null)
    private fun validOperation(id:String) {
        try {if(UUID.fromString(id).toString()!=id) throw IOException("Opération invalide.")} catch(e:IllegalArgumentException) {throw IOException("Opération invalide.",e)}
    }
    private fun recordFile(identity:String):File {
        if(!Regex("^(legacy:[A-Za-z0-9-]{1,128}|native:[a-f0-9]{64})$").matches(identity)) throw IOException("Identité de livre invalide.")
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        return File(root,"records/$digest.json")
    }
    private fun validResume(value:EditionResume):EditionResume {
        if(!value.progress.isFinite() || value.progress !in 0.0..1.0 || (value.cfi!=null && (value.cfi.length>4096 || !value.cfi.startsWith("epubcfi(") || !value.cfi.endsWith(")") || value.cfi.any {it.code<32 || it.code==127})))
            throw IOException("Position de sauvegarde invalide.")
        return value
    }
    private fun decodeResume(value:JSONObject):EditionResume {
        val cfi=if(value.isNull("cfi")) null else value.getString("cfi")
        return validResume(EditionResume(cfi,value.getDouble("progress")))
    }
    private fun encodeResume(value:EditionResume):JSONObject = JSONObject().put("cfi",value.cfi ?: JSONObject.NULL).put("progress",value.progress)
    private fun read(identity:String,baseHash:String):Record? {
        if(!hashPattern.matches(baseHash)) throw IOException("Empreinte de base invalide.")
        val file=recordFile(identity);if(!file.exists()) return null
        if(!file.isFile || file.length()>100_000) throw IOException("Journal des éditions invalide.")
        try {
            val j=JSONObject(file.readText(Charsets.UTF_8))
            if(j.getInt("version")!=1 || j.getString("identity")!=identity || j.getString("base")!=baseHash) throw IOException("Journal des éditions incohérent.")
            val active=j.getString("active");val previous=if(j.isNull("previous")) null else j.getString("previous")
            if(!hashPattern.matches(active) || (previous!=null && !hashPattern.matches(previous))) throw IOException("Empreinte d’édition invalide.")
            val previousResume=if(j.isNull("previousResume")) null else decodeResume(j.getJSONObject("previousResume"))
            val pending=if(j.isNull("pending")) null else decodeResume(j.getJSONObject("pending"))
            if((previous==null)!=(previousResume==null)) throw IOException("Sauvegarde de position incohérente.")
            val applied=if(j.isNull("appliedOperation")) null else j.getString("appliedOperation").also {validOperation(it)}
            return Record(baseHash,active,previous,previousResume,pending,applied)
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Journal des éditions illisible ; fichiers conservés.",e)}
    }
    private fun immutable(hash:String)=File(root,"books/$hash.epub")
    private fun checkedFile(hash:String,base:File,baseHash:String):File {
        val file=if(hash==baseHash) base else immutable(hash)
        if(!file.isFile || ReadingPositionCode.hashFile(file)!=hash) throw IOException("Édition manquante ou altérée ; aucun remplacement effectué.")
        return file
    }
    private fun view(record:Record?,base:File,baseHash:String):EditionView {
        // Validate the base even when an overlay exists: it is the last safe recovery copy.
        checkedFile(baseHash,base,baseHash)
        val active=record?.active ?: baseHash
        val file=checkedFile(active,base,baseHash)
        if(record?.previous!=null) checkedFile(record.previous,base,baseHash)
        return EditionView(file,active,record?.previous!=null,record?.pending)
    }
    fun current(identity:String,base:File,baseHash:String):EditionView = synchronized(lock) {view(read(identity,baseHash),base,baseHash)}
    fun wasApplied(identity:String,base:File,baseHash:String,operationId:String):Boolean = synchronized(lock) {
        validOperation(operationId);val record=read(identity,baseHash);view(record,base,baseHash);record?.appliedOperation==operationId
    }
    private fun write(identity:String,record:Record) {
        val dest=recordFile(identity);val parent=dest.parentFile ?: throw IOException("Dossier invalide.")
        if(!parent.isDirectory && !parent.mkdirs()) throw IOException("Dossier d’éditions inaccessible.")
        val data=JSONObject().put("version",1).put("identity",identity).put("base",record.base).put("active",record.active)
            .put("previous",record.previous ?: JSONObject.NULL).put("previousResume",record.previousResume?.let(::encodeResume) ?: JSONObject.NULL)
            .put("pending",record.pending?.let(::encodeResume) ?: JSONObject.NULL).put("appliedOperation",record.appliedOperation ?: JSONObject.NULL).toString().toByteArray(Charsets.UTF_8)
        val temp=File(parent,".record-${UUID.randomUUID()}.tmp")
        try {FileOutputStream(temp).use {it.write(data);it.flush();it.fd.sync()};if(!temp.renameTo(dest)) throw IOException("Activation de l’édition impossible.")}
        finally {temp.delete()}
    }
    fun apply(identity:String,base:File,baseHash:String,incoming:File,review:EditionComparison,choices:Map<String,Boolean>,resume:EditionResume, operationId:String?=null, beforeCommit:()->Unit={}):EditionView = synchronized(lock) {
        validResume(resume);if(operationId!=null) validOperation(operationId)
        val record=read(identity,baseHash);val original=view(record,base,baseHash)
        if(original.pendingResume!=null) throw IOException("Ouvrez le livre restauré avant une nouvelle mise à jour.")
        if(original.hash!=review.oldHash) throw IOException("L’édition a changé depuis la comparaison.")
        val books=File(root,"books")
        if(!books.isDirectory && !books.mkdirs()) throw IOException("Dossier des éditions inaccessible.")
        val stage=File(books,".stage-${UUID.randomUUID()}.epub")
        try {
            EditionUpdates.build(original.file,incoming,review,choices,stage)
            val hash=ReadingPositionCode.hashFile(stage);val dest=immutable(hash)
            if(dest.exists()) {
                if(!dest.isFile || ReadingPositionCode.hashFile(dest)!=hash) throw IOException("Édition existante altérée ; aucun remplacement effectué.")
            } else if(!stage.renameTo(dest)) throw IOException("Enregistrement de l’édition impossible.")
            beforeCommit() // Tests interruption immediately before record activation.
            write(identity,Record(baseHash,hash,original.hash,resume,null,operationId ?: record?.appliedOperation))
            view(read(identity,baseHash),base,baseHash)
        } finally {stage.delete()}
    }
    fun restore(identity:String,base:File,baseHash:String,beforeCommit:()->Unit={}):EditionView = synchronized(lock) {
        val record=read(identity,baseHash) ?: throw IOException("Aucune version précédente disponible.")
        val current=view(record,base,baseHash)
        if(current.pendingResume!=null) throw IOException("Ouvrez d’abord la version restaurée.")
        val previous=record.previous ?: throw IOException("Aucune version précédente disponible.")
        val resume=record.previousResume ?: throw IOException("Position précédente absente.")
        checkedFile(previous,base,baseHash)
        beforeCommit()
        write(identity,Record(baseHash,previous,null,null,resume,record.appliedOperation))
        view(read(identity,baseHash),base,baseHash)
    }
    /** Removes this book's journal first, then only overlay editions no other record references.
     * Returns the number of overlay files deleted. Never touches base files outside the store. */
    fun remove(identity:String):Int = synchronized(lock) {
        val file=recordFile(identity)
        if(!file.exists()) return@synchronized 0
        if(!file.isFile || file.length()>100_000) throw IOException("Journal des éditions invalide.")
        val json=try {JSONObject(file.readText(Charsets.UTF_8))} catch(e:Exception) {throw IOException("Journal des éditions illisible ; aucun fichier supprimé.",e)}
        if(json.optString("identity")!=identity) throw IOException("Journal des éditions incohérent ; aucun fichier supprimé.")
        val referenced=listOf("active","previous").map{json.optString(it)}.filter{hashPattern.matches(it)}.toSet()
        if(!file.delete()) throw IOException("Journal des éditions impossible à retirer.")
        // Keep overlay editions still referenced elsewhere; skip cleanup if any record is unreadable.
        val stillReferenced=mutableSetOf<String>();var complete=true
        File(root,"records").listFiles()?.forEach { other ->
            if(!other.isFile || other.length()>100_000) {complete=false;return@forEach}
            try {
                val o=JSONObject(other.readText(Charsets.UTF_8))
                listOf("active","previous").forEach {key -> val h=o.optString(key);if(hashPattern.matches(h)) stillReferenced.add(h)}
            } catch(_:Exception) {complete=false}
        }
        if(!complete) return@synchronized 0
        var removed=0
        for(hash in referenced) {
            if(hash in stillReferenced) continue
            val overlay=immutable(hash)
            if(overlay.isFile && overlay.delete()) removed++
        }
        return@synchronized removed
    }
    /** Called only after the reader has durably saved the pending position. */
    fun acknowledgeResume(identity:String,base:File,baseHash:String,activeHash:String):EditionView = synchronized(lock) {
        val record=read(identity,baseHash) ?: throw IOException("Journal de restauration absent.")
        if(record.active!=activeHash || record.pending==null) throw IOException("La restauration a changé ; réessayez.")
        view(record,base,baseHash)
        write(identity,record.copy(pending=null))
        view(read(identity,baseHash),base,baseHash)
    }
}
