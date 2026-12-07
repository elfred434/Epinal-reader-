package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** Dedicated Kotlin staging cache; does not touch Flutter's existing downloads. */
class DownloadCache(private val root: File) {
    private fun dir(slug: String): File {
        val base = root.canonicalFile
        val child = File(base, NovelApi.validSlug(slug)).canonicalFile
        require(child.parentFile == base)
        return child
    }
    @Synchronized fun prepare(slug: String, chapters: List<Chapter>, refresh: Boolean) {
        val dir = dir(slug)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Création du cache impossible.")
        val description = JSONArray()
        chapters.forEach { description.put(JSONArray().put(it.number).put(it.title)) }
        val hash = MessageDigest.getInstance("SHA-256").digest(description.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val metadata = File(dir, "manifest.json")
        if (metadata.exists()) {
            val stored = JSONObject(metadata.readText())
            if (stored.optString("hash") != hash || stored.optBoolean("refresh") != refresh) {
                throw InvalidNovelException("La liste des chapitres a changé ; les données précédentes sont conservées.")
            }
            return
        }
        if (dir.listFiles()?.any { it.isFile && it.name.endsWith(".json") } == true) {
            throw IOException("Métadonnées de cache absentes ; données conservées.")
        }
        atomicWrite(metadata, JSONObject().put("hash", hash).put("refresh", refresh).toString())
    }

    fun read(slug: String, chapter: Chapter): List<String>? {
        val file = File(dir(slug), "${chapter.number}.json")
        if (!file.isFile) return null
        if (file.length() > 8 * 1024 * 1024) throw IOException("Chapitre en cache trop volumineux.")
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).map { array.getString(it) }
        } catch (e: Exception) { throw IOException("Chapitre en cache illisible ; données conservées.", e) }
    }

    fun save(slug: String, chapter: Chapter, paragraphs: List<String>) {
        val array = JSONArray()
        paragraphs.forEach { array.put(it) }
        atomicWrite(File(dir(slug), "${chapter.number}.json"), array.toString())
    }

    private fun atomicWrite(file: File, content: String) {
        val temp = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(content.toByteArray(Charsets.UTF_8)); stream.flush(); stream.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("Écriture atomique du cache impossible.")
        } finally { temp.delete() }
    }
}
