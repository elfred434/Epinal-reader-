package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** A single private operation. Result is staged, not imported or merged. */
class NovelJobStore(private val root: File) {
    companion object { private val lock = Any() }
    val statusFile get() = File(root, "status.json")
    val resultFile get() = File(root, "result.epub")
    fun read(): JSONObject? = synchronized(lock) {
        if (!statusFile.isFile) return@synchronized null
        if (statusFile.length() > 100_000) throw IOException("État de téléchargement trop volumineux.")
        return JSONObject(statusFile.readText(Charsets.UTF_8))
    }
    fun create(novel: Novel, refresh: Boolean = false, legacyOrigin: String? = null, legacyBookId:String? = null, updateIdentity:String? = null) = synchronized(lock) {
        if (legacyOrigin != null && !Regex("^[a-f0-9]{64}$").matches(legacyOrigin)) throw IOException("Identifiant de migration invalide.")
        if (legacyBookId != null && (legacyOrigin == null || !Regex("^[A-Za-z0-9-]{1,128}$").matches(legacyBookId))) throw IOException("Identité Flutter invalide.")
        if(updateIdentity!=null && (!refresh || legacyOrigin!=null || legacyBookId!=null || !Regex("^(legacy:[A-Za-z0-9-]{1,128}|native:[a-f0-9]{64})$").matches(updateIdentity))) throw IOException("Identité de mise à jour invalide.")
        NovelApi.validSlug(novel.slug)
        val old = read()
        if (old != null) throw IOException("Une opération existe déjà ; elle doit être finalisée ou retirée.")
        if (resultFile.exists()) throw IOException("Un résultat existe déjà ; aucun fichier écrasé.")
        val item=JSONObject().put("state", "queued").put("slug", novel.slug).put("title", novel.title)
            .put("author", novel.author).put("description", novel.description).put("chapterCount", novel.chapterCount)
            .put("coverImageUrl", novel.coverUrl).put("refresh", refresh).put("done", 0).put("total", 0)
        if (legacyOrigin != null) item.put("legacyOrigin",legacyOrigin)
        if (legacyBookId != null) item.put("legacyBookId",legacyBookId)
        if (updateIdentity != null) item.put("updateIdentity",updateIdentity).put("operationId",UUID.randomUUID().toString())
        write(item)
    }
    /** Stage a verified legacy result only while its imported job is queued; never steal a live run. */
    fun stageLegacyResult(origin:String, slug:String, bytes:ByteArray, legacyBookId:String? = null) = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if (state.optString("legacyOrigin") != origin || state.optString("slug") != slug || state.optString("legacyBookId") != legacyBookId.orEmpty())
            throw IOException("Opération différente ; résultat conservé.")
        when(state.optString("state")) {
            "ready" -> if (!resultFile.isFile || !resultFile.readBytes().contentEquals(bytes))
                throw IOException("Résultat Kotlin différent ; aucun remplacement effectué.")
            "queued" -> {
                if (bytes.isEmpty() || bytes.size > 50 * 1024 * 1024) throw IOException("Résultat invalide.")
                if(resultFile.exists()) {
                    if(!resultFile.isFile || resultFile.length()!=bytes.size.toLong() || !resultFile.readBytes().contentEquals(bytes))
                        throw IOException("Un résultat différent existe déjà ; aucun fichier écrasé.")
                } else atomicWrite(resultFile,bytes)
                state.put("state","ready").put("message","Résultat Flutter récupéré ; finalisation nécessaire.")
                write(state)
            }
            else -> throw IOException("Opération déjà démarrée ; résultat Flutter conservé.")
        }
    }
    /** A run token prevents late callbacks from a previous worker changing a new run. */
    fun startRun(): Pair<String, JSONObject>? = synchronized(lock) {
        val state = read() ?: return@synchronized null
        if (state.optString("state") !in setOf("queued", "running")) return@synchronized null
        val token = UUID.randomUUID().toString()
        state.put("runId", token).put("state", "running").put("message", "Téléchargement en cours")
        write(state)
        token to state
    }
    fun patchRun(token: String, changes: Map<String, Any>): Boolean = synchronized(lock) {
        val state = read() ?: return@synchronized false
        if (state.optString("runId") != token || state.optString("state") != "running") return@synchronized false
        changes.forEach { (key, value) -> state.put(key, value) }
        write(state); true
    }
    fun saveRun(token: String, bytes: ByteArray): Boolean = synchronized(lock) {
        val state = read() ?: return@synchronized false
        if (state.optString("runId") != token || state.optString("state") != "running") return@synchronized false
        saveResult(bytes); true
    }
    fun patch(changes: Map<String, Any>) = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        changes.forEach { (key, value) -> state.put(key, value) }
        write(state)
    }
    fun saveResult(bytes: ByteArray) = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        if (state.optString("state") != "running") throw IOException("Opération interrompue.")
        if (bytes.isEmpty() || bytes.size > 50 * 1024 * 1024) throw IOException("Résultat invalide.")
        if (resultFile.exists()) {
            if (resultFile.length() != bytes.size.toLong() || !resultFile.readBytes().contentEquals(bytes)) {
                throw IOException("Un résultat différent existe déjà ; aucun fichier écrasé.")
            }
        } else atomicWrite(resultFile, bytes)
        state.put("state", "ready").put("message", "Téléchargement terminé ; finalisation nécessaire.")
        write(state)
    }
    /** Finalise a new book only. Idempotent across a crash; never edits an existing book. */
    fun importReady(library: NativeLibrary, expectedLegacyOrigin:String? = null, expectedLegacyBookId:String? = null, beforeCleanup:(NativeBook)->Unit = {}): NativeBook = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        if(state.optString("updateIdentity").isNotBlank()) throw IOException("Une mise à jour doit être examinée avant finalisation.")
        if(state.optString("legacyBookId") != expectedLegacyBookId.orEmpty() || (expectedLegacyBookId != null && state.optString("legacyOrigin") != expectedLegacyOrigin))
            throw IOException("Identité de finalisation différente ; résultat conservé.")
        val current = state.optString("state")
        if (current !in setOf("ready", "imported")) throw IOException("Le résultat n’est pas prêt.")
        val book = if (current == "ready") {
            if (!resultFile.isFile) throw IOException("Résultat introuvable ; données conservées.")
            val imported = resultFile.inputStream().use { library.import(it) }
            state.put("state", "imported").put("nativeBookId", imported.id)
            write(state)
            imported
        } else {
            val id = state.optString("nativeBookId")
            val imported = library.books().firstOrNull { it.id == id }
                ?: throw IOException("Livre importé introuvable ; données conservées.")
            val file = library.file(imported)
            if (!file.isFile) throw IOException("Fichier importé introuvable ; données conservées.")
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) { val n=input.read(buffer); if (n<0) break; digest.update(buffer,0,n) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (hash != imported.id) throw IOException("Fichier importé altéré ; données conservées.")
            imported
        }
        // The journal hook runs before cleanup; on failure the imported state remains retryable.
        beforeCleanup(book)
        // The status remains recoverable until after the staged result is removed.
        if (resultFile.exists() && !resultFile.delete()) throw IOException("Impossible de terminer le nettoyage ; réessayez.")
        if (!statusFile.delete()) throw IOException("Impossible de terminer le nettoyage ; réessayez.")
        book
    }
    /** Excludes discard/cancel while committing an explicitly reviewed update. */
    fun applyUpdate(identity:String,operationId:String,expectedHash:String,apply:()->Unit,editionApplied:()->Boolean) = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if(state.optString("state")!="ready" || state.optString("updateIdentity")!=identity || state.optString("operationId")!=operationId || !resultFile.isFile || ReadingPositionCode.hashFile(resultFile)!=expectedHash)
            throw IOException("Le résultat de mise à jour a changé ; données conservées.")
        apply()
        completeUpdate(identity,operationId,editionApplied)
    }
    /** Recovery succeeds only if the edition record proves this operation was committed. */
    fun completeUpdate(identity:String,operationId:String,editionApplied:()->Boolean) = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if(state.optString("state")!="ready" || state.optString("updateIdentity")!=identity || state.optString("operationId")!=operationId || !editionApplied())
            throw IOException("Mise à jour non confirmée ; résultat conservé.")
        if(resultFile.exists() && !resultFile.delete()) throw IOException("Nettoyage impossible ; réessayez.")
        if(!statusFile.delete()) throw IOException("Nettoyage impossible ; réessayez.")
    }
    /** Explicit user discard of a staged new-book or legacy result; the book and chapter cache stay untouched. */
    fun discardReadyNewBook() = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if(state.optString("state")!="ready" || state.optString("updateIdentity").isNotBlank())
            throw IOException("Seul un résultat prêt sans mise à jour peut être retiré.")
        if(resultFile.exists() && !resultFile.delete()) throw IOException("Impossible de retirer le résultat.")
        if(!statusFile.delete()) throw IOException("Impossible de retirer le suivi.")
    }
    /** Explicit user discard of a staged update; the current book and cache remain untouched. */
    fun discardReadyUpdate(identity:String,operationId:String) = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if(state.optString("state")!="ready" || state.optString("updateIdentity")!=identity || state.optString("operationId")!=operationId) throw IOException("Opération différente ; résultat conservé.")
        if(resultFile.exists() && !resultFile.delete()) throw IOException("Impossible de retirer le résultat.")
        if(!statusFile.delete()) throw IOException("Impossible de retirer le suivi.")
    }
    fun retry() = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        if (state.optString("state") !in setOf("queued", "running", "failed", "cancelled")) throw IOException("Opération non reprenable.")
        state.put("state", "queued").put("message", "Reprise demandée.").remove("runId")
        write(state)
    }
    /** Invalidate the run token before asking the worker to stop. Cached chapters stay intact. */
    fun cancel() = synchronized(lock) {
        val state=read() ?: throw IOException("Opération introuvable.")
        if(state.optString("state") !in setOf("queued","running","failed")) throw IOException("Opération non annulable.")
        if(resultFile.exists()) throw IOException("Un résultat existe déjà ; il est conservé.")
        state.put("state","cancelled").put("message","Téléchargement arrêté ; chapitres conservés pour reprise.").remove("runId")
        write(state)
    }
    /** Discard status only; never deletes a staged result or chapter cache. */
    fun discardFailed() = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        if (state.optString("state") !in setOf("failed","cancelled") || resultFile.exists()) throw IOException("Opération non supprimable ; résultat conservé.")
        if (!statusFile.delete()) throw IOException("Impossible de retirer l’opération.")
    }
    private fun write(value: JSONObject) = atomicWrite(statusFile, value.toString().toByteArray(Charsets.UTF_8))
    private fun atomicWrite(destination: File, bytes: ByteArray) {
        if (!root.exists() && !root.mkdirs()) throw IOException("Création du dossier impossible.")
        val stage = File(root, ".${destination.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(stage).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            if (!stage.renameTo(destination)) throw IOException("Écriture atomique impossible.")
        } finally { stage.delete() }
    }
}
