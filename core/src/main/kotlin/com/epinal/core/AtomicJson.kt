package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Écriture atomique de fichiers JSON (écriture temporaire puis renommage). */
object AtomicJson {
    fun write(target: File, text: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("Dossier inaccessible : ${parent.name}")
        }
        val tmp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IllegalStateException("Écriture impossible : ${target.name}")
            }
        }
    }

    fun readObject(target: File): JSONObject? {
        if (!target.isFile) return null
        return try {
            JSONObject(target.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun readArray(target: File): JSONArray? {
        if (!target.isFile) return null
        return try {
            JSONArray(target.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }
}
