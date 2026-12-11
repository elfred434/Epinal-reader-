package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** Reading-time chapter cache mirroring Flutter's `novel-reading-cache`
 * (`<slug>/manifest.json {hash,refresh}` + `<number>.json` paragraph lists).
 * Flutter's stale flag has no Kotlin equivalent: Kotlin always fetches fresh
 * and only falls back to this device cache when the network (and the local
 * edition) cannot serve the chapter. */
class OnlineReadingCache(private val root: File) {
    private fun dir(slug: String): File = File(root, NovelApi.validSlug(slug))
    private fun safeNumber(number: String): String {
        if (!Regex("^[0-9]{1,16}(\\.[0-9]{1,8})?$").matches(number)) throw IOException("Numéro de chapitre invalide.")
        return number
    }
    private fun manifest(chapters: List<Chapter>): String {
        val array = JSONArray()
        chapters.forEach { c -> array.put(JSONArray().put(c.number).put(c.title)) }
        return MessageDigest.getInstance("SHA-256").digest(array.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    /** A changed chapter list (or refresh mode) invalidates the whole slug directory. */
    fun prepare(slug: String, chapters: List<Chapter>, refresh: Boolean) {
        val d = dir(slug)
        val expected = manifest(chapters)
        val meta = File(d, "manifest.json")
        if (meta.isFile) {
            try {
                val v = JSONObject(meta.readText(Charsets.UTF_8))
                if (v.optString("hash") == expected && v.optBoolean("refresh") == refresh) return
            } catch (_: Exception) { /* fall through to a clean rebuild */ }
            d.deleteRecursively()
        }
        if (!d.exists() && !d.mkdirs()) throw IOException("Cache de lecture inaccessible.")
        writeAtomic(File(d, "manifest.json"), JSONObject().put("hash", expected).put("refresh", refresh).toString().toByteArray(Charsets.UTF_8))
    }
    fun read(slug: String, number: String): List<String>? {
        val file = File(dir(slug), "${safeNumber(number)}.json")
        if (!file.isFile) return null
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            (0 until array.length()).map { array.getString(it) }
        } catch (_: Exception) { null }
    }
    fun save(slug: String, number: String, paragraphs: List<String>) {
        val d = dir(slug)
        if (!d.exists() && !d.mkdirs()) throw IOException("Cache de lecture inaccessible.")
        writeAtomic(File(d, "${safeNumber(number)}.json"), JSONArray(paragraphs).toString().toByteArray(Charsets.UTF_8))
    }
    private fun writeAtomic(dest: File, bytes: ByteArray) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        try {
            FileOutputStream(tmp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            if (!tmp.renameTo(dest)) throw IOException("Cache non enregistré.")
        } finally { tmp.delete() }
    }
}
