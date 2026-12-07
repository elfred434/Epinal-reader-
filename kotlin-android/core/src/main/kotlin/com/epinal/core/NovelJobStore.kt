package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** A single private operation. Result is staged, not imported or merged. */
class NovelJobStore(private val root: File) {
    val statusFile get() = File(root, "status.json")
    val resultFile get() = File(root, "result.epub")
    @Synchronized fun read(): JSONObject? {
        if (!statusFile.isFile) return null
        if (statusFile.length() > 100_000) throw IOException("État de téléchargement trop volumineux.")
        return JSONObject(statusFile.readText(Charsets.UTF_8))
    }
    @Synchronized fun create(novel: Novel, refresh: Boolean = false) {
        NovelApi.validSlug(novel.slug)
        val old = read()
        if (old != null) throw IOException("Une opération existe déjà ; elle doit être finalisée ou retirée.")
        if (resultFile.exists()) throw IOException("Un résultat existe déjà ; aucun fichier écrasé.")
        write(JSONObject().put("state", "queued").put("slug", novel.slug).put("title", novel.title)
            .put("author", novel.author).put("description", novel.description).put("chapterCount", novel.chapterCount)
            .put("coverImageUrl", novel.coverUrl).put("refresh", refresh).put("done", 0).put("total", 0))
    }
    @Synchronized fun patch(changes: Map<String, Any>) {
        val state = read() ?: throw IOException("Opération introuvable.")
        changes.forEach { (key, value) -> state.put(key, value) }
        write(state)
    }
    @Synchronized fun saveResult(bytes: ByteArray) {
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
