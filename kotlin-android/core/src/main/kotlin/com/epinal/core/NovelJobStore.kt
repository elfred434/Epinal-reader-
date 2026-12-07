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
    fun create(novel: Novel, refresh: Boolean = false) = synchronized(lock) {
        NovelApi.validSlug(novel.slug)
        val old = read()
        if (old != null) throw IOException("Une opération existe déjà ; elle doit être finalisée ou retirée.")
        if (resultFile.exists()) throw IOException("Un résultat existe déjà ; aucun fichier écrasé.")
        write(JSONObject().put("state", "queued").put("slug", novel.slug).put("title", novel.title)
            .put("author", novel.author).put("description", novel.description).put("chapterCount", novel.chapterCount)
            .put("coverImageUrl", novel.coverUrl).put("refresh", refresh).put("done", 0).put("total", 0))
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
    fun importReady(library: NativeLibrary): NativeBook = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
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
        // The status remains recoverable until after the staged result is removed.
        if (resultFile.exists() && !resultFile.delete()) throw IOException("Impossible de terminer le nettoyage ; réessayez.")
        if (!statusFile.delete()) throw IOException("Impossible de terminer le nettoyage ; réessayez.")
        book
    }
    fun retry() = synchronized(lock) {
        val state = read() ?: throw IOException("Opération introuvable.")
        if (state.optString("state") !in setOf("queued", "running", "failed")) throw IOException("Opération non reprenable.")
        state.put("state", "queued").put("message", "Reprise demandée.")
        write(state)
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
