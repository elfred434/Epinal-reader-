package com.epinal.reader

import android.content.Context
import com.epinal.core.CategoryStore
import com.epinal.core.EditionStore
import com.epinal.core.LegacyCopyRemoval
import com.epinal.core.NativeLibrary
import java.io.File

/** User-confirmed removal of one book from the Kotlin library.
 * Flutter preferences and the verified snapshot are never modified.
 * The book is hidden first; every later failure leaves only harmless invisible leftovers. */
object BookRemoval {
    private val readerKeys = setOf("cfi", "progress", "notes", "hiddenHighlights", "marks", "hiddenMarks")
    private fun clearReader(context: Context, prefix: String) {
        val prefs = context.getSharedPreferences("experimental-cfi-reader", Context.MODE_PRIVATE)
        val editor = prefs.edit(); var removed = 0
        for (key in prefs.all.keys) {
            if (key.startsWith(prefix) && key.removePrefix(prefix) in readerKeys) { editor.remove(key); removed++ }
        }
        if (removed > 0 && !editor.commit()) throw IllegalStateException("Réglages du lecteur impossibles à nettoyer.")
    }
    fun removeNative(context: Context, id: String) {
        if (!Regex("^[a-f0-9]{64}$").matches(id)) throw IllegalStateException("Identifiant de livre invalide.")
        val files = context.filesDir
        NativeLibrary(File(files, "native-library")).remove(id)
        try {
            EditionStore(File(files, "edition-overlays")).remove("native:$id")
            CategoryStore(File(files, "category-overlay/categories.json")).unassign("native:$id")
            clearReader(context, "native.$id.")
        } catch (e: Exception) {
            throw IllegalStateException("Livre retiré ; nettoyage incomplet : ${e.message}. Le fichier reste hors bibliothèque.", e)
        }
    }
    fun removeLegacy(context: Context, legacyId: String) {
        if (!Regex("^[A-Za-z0-9-]{1,128}$").matches(legacyId)) throw IllegalStateException("Identité du roman invalide.")
        val files = context.filesDir
        LegacyCopyRemoval.remove(
            File(files, "legacy-snapshots/flutter-snapshot-v1"),
            File(files, "legacy-import"),
            File(files, "edition-overlays"),
            File(files, "category-overlay/categories.json"),
            legacyId,
        )
        try {
            clearReader(context, "$legacyId.")
        } catch (e: Exception) {
            throw IllegalStateException("Livre retiré ; réglages du lecteur conservés : ${e.message}.", e)
        }
    }
}
