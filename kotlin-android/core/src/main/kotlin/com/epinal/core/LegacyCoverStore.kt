package com.epinal.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Kotlin-owned custom covers for preserved Flutter copies (`legacy-import/covers`).
 * The verified Flutter snapshot stays untouched forever: overlays only live in the
 * Kotlin-owned target directory, so a removal or a backup never rewrites Flutter data. */
object LegacyCoverStore {
    enum class CoverState { NONE, SNAPSHOT, OVERLAY }
    private fun valid(id: String) = Regex("^[A-Za-z0-9-]{1,128}$").matches(id)
    private fun dir(target: File) = File(target, "covers")
    fun coverFile(target: File, id: String): File {
        if (!valid(id)) throw IOException("Identifiant Flutter invalide.")
        return File(dir(target), "$id.jpg")
    }
    fun markerFile(target: File, id: String): File {
        if (!valid(id)) throw IOException("Identifiant Flutter invalide.")
        return File(dir(target), "$id.none")
    }
    /** NONE: no cover at all (or an explicit "restored to none" marker),
     * SNAPSHOT: the original Flutter `<id>.jpg`, OVERLAY: a Kotlin-chosen cover. */
    fun state(target: File, id: String, flutterHasCover: Boolean): CoverState {
        if (!valid(id)) return CoverState.NONE
        if (markerFile(target, id).isFile) return CoverState.NONE
        if (coverFile(target, id).isFile) return CoverState.OVERLAY
        return if (flutterHasCover) CoverState.SNAPSHOT else CoverState.NONE
    }
    fun hasOverlay(target: File, id: String): Boolean =
        valid(id) && coverFile(target, id).isFile && !markerFile(target, id).isFile
    /** Stores a user-chosen cover; the file validates dimensions like every other cover. */
    fun set(target: File, id: String, bytes: ByteArray) {
        if (!valid(id)) throw IOException("Identifiant Flutter invalide.")
        if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) throw IOException("L’image doit faire moins de 12 Mo.")
        ensureDir(target)
        writeAtomic(coverFile(target, id), bytes)
        markerFile(target, id).delete()
    }
    /** "Restore with no cover": drops the overlay and marks the copy as cover-less
     * without ever deleting the snapshot's original `<id>.jpg`. */
    fun clear(target: File, id: String) {
        if (!valid(id)) throw IOException("Identifiant Flutter invalide.")
        ensureDir(target)
        coverFile(target, id).delete()
        writeAtomic(markerFile(target, id), ByteArray(0))
    }
    /** Restores the cover from the copy's own EPUB (Flutter's exact behaviour);
     * returns false when the book carries no cover image. */
    fun restoreFromEpub(target: File, id: String, epub: File): Boolean {
        if (!valid(id)) throw IOException("Identifiant Flutter invalide.")
        if (!epub.isFile || epub.length() !in 1..(100L * 1024 * 1024)) throw IOException("Copie EPUB introuvable.")
        val bytes = EpubArchive(epub).coverImage()
        if (bytes == null) { clear(target, id); return false }
        set(target, id, bytes)
        return true
    }
    /** Removal path: Kotlin-owned cover files disappear with the copy. */
    fun remove(target: File, id: String) {
        if (!valid(id)) return
        coverFile(target, id).delete()
        markerFile(target, id).delete()
    }
    private fun ensureDir(target: File) {
        val d = dir(target)
        if (!d.exists() && !d.mkdirs()) throw IOException("Dossier de couvertures inaccessible.")
    }
    private fun writeAtomic(dest: File, bytes: ByteArray) {
        val tmp = File(dest.parentFile, "${dest.name}.${java.util.UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            if (!tmp.renameTo(dest)) throw IOException("Couverture non enregistrée.")
        } finally { tmp.delete() }
    }
}
