package com.epinal.core

import java.io.File
import java.io.IOException

/** Removes a Flutter book's Kotlin copy after user confirmation.
 * The verified snapshot and Flutter preferences are never modified; originals stay in the snapshot. */
object LegacyCopyRemoval {
    private val lock = Any()
    private val safeId = Regex("^[A-Za-z0-9-]{1,128}$")
    /** Every step is idempotent so an interrupted removal can simply be repeated. */
    fun remove(snapshot: File, target: File, overlays: File, categories: File, legacyId: String): Boolean = synchronized(lock) {
        if (!safeId.matches(legacyId)) throw IOException("Identité du roman invalide.")
        LegacySnapshot.verify(snapshot)
        val entry = LegacyImportedIndex.read(snapshot, target).firstOrNull { it.book.id == legacyId }
            ?: throw IOException("Roman Flutter introuvable.")
        val identity = "legacy:$legacyId"
        if (entry.nativeId != null) NativeLibrary(File(target, "native-library")).remove(entry.nativeId)
        LegacyCoverStore.remove(target, legacyId)
        EditionStore(overlays).remove(identity)
        CategoryStore(categories).unassign(identity)
        LegacyRemovedIds.add(target, legacyId)
        LegacySnapshot.verify(snapshot)
        true
    }
}
