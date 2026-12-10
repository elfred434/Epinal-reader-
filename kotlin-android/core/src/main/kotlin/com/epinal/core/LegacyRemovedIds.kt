package com.epinal.core

import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Kotlin-side tombstones for Flutter books the user removed from the Kotlin library.
 * The verified snapshot and Flutter preferences are never modified. */
object LegacyRemovedIds {
    private val safeId = Regex("^[A-Za-z0-9-]{1,128}$")
    private const val maxIds = 50_000
    fun read(target: File): Set<String> {
        val file = File(target, "removed-legacy.json")
        if (!file.exists()) return emptySet()
        if (!file.isFile || file.length() > 1_000_000) throw IOException("Journal de retrait invalide.")
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            if (array.length() > maxIds) throw IOException("Journal de retrait trop volumineux.")
            val ids = (0 until array.length()).map { array.getString(it) }
            ids.forEach { if (!safeId.matches(it)) throw IOException("Identifiant de retrait invalide.") }
            if (ids.distinct().size != ids.size) throw IOException("Journal de retrait en double.")
            ids.toSet()
        } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException("Journal de retrait illisible.", e) }
    }
    /** Idempotent: returns false when the book was already tombstoned. */
    fun add(target: File, id: String): Boolean {
        if (!safeId.matches(id)) throw IOException("Identité du roman invalide.")
        val ids = read(target).toMutableList()
        if (id in ids) return false
        ids.add(id)
        if (!target.isDirectory && !target.mkdirs()) throw IOException("Journal de retrait inaccessible.")
        val file = File(target, "removed-legacy.json")
        val temp = File(target, ".removed-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { out ->
                out.write(JSONArray(ids).toString().toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("Enregistrement du retrait impossible.")
        } finally { temp.delete() }
        return true
    }
}
