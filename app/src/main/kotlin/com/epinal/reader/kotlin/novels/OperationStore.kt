package com.epinal.reader.kotlin.novels

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * État de l'opération de téléchargement en cours (une seule à la fois,
 * comme dans l'application Flutter) : persistance JSON pour que l'écran
 * Opérations et le service se parlent.
 */
class OperationStore(context: Context) {
    private val file = File(context.filesDir, "operations.json")

    data class Operation(
        val slug: String,
        val title: String,
        val author: String,
        val description: String,
        val bookId: String?,
        val phase: String, // DOWNLOADING | READY
        val received: Int,
        val total: Int,
        val manifest: String,
        val error: String?,
    ) {
        val isReady: Boolean get() = phase == "READY"
    }

    fun load(): Operation? {
        if (!file.isFile) return null
        return try {
            val o = JSONObject(file.readText(Charsets.UTF_8))
            Operation(
                slug = o.getString("slug"),
                title = o.optString("title"),
                author = o.optString("author"),
                description = o.optString("description"),
                bookId = if (o.isNull("bookId")) null else o.optString("bookId"),
                phase = o.getString("phase"),
                received = o.optInt("received"),
                total = o.optInt("total"),
                manifest = o.optString("manifest"),
                error = if (o.isNull("error")) null else o.optString("error"),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun save(op: Operation) {
        val o = JSONObject()
            .put("slug", op.slug)
            .put("title", op.title)
            .put("author", op.author)
            .put("description", op.description)
            .put("bookId", op.bookId ?: JSONObject.NULL)
            .put("phase", op.phase)
            .put("received", op.received)
            .put("total", op.total)
            .put("manifest", op.manifest)
            .put("error", op.error ?: JSONObject.NULL)
        file.parentFile?.mkdirs()
        file.writeText(o.toString(), Charsets.UTF_8)
    }

    fun clear() {
        file.delete()
    }
}
