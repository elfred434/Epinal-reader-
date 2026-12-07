package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** A non-destructive safety copy, not a migration or CFI conversion.
 * The caller must stop writers and supply the full typed preference snapshot.
 * The original files are never changed. Incomplete staging directories are never activated. */
object LegacySnapshot {
    private val lock = Any()
    private const val MAX_FILES = 100_000
    private const val MAX_PREFS = 40 * 1024 * 1024
    private fun isWithin(file: File, parent: File): Boolean =
        file.path == parent.path || file.path.startsWith(parent.path + File.separator)

    fun create(source: File, typedPreferencesJson: String, destinationParent: File): File = synchronized(lock) {
        if (typedPreferencesJson.toByteArray(Charsets.UTF_8).size > MAX_PREFS) throw IOException("Préférences trop volumineuses.")
        try { JSONObject(typedPreferencesJson) } catch (e: Exception) { throw IOException("Préférences illisibles.", e) }
        val src = source.canonicalFile
        val parent = destinationParent.canonicalFile
        if (!src.isDirectory || isWithin(parent, src) || isWithin(src, parent)) throw IOException("Dossiers source et destination incompatibles.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Dossier de sauvegarde inaccessible.")
        val destination = File(parent, "flutter-snapshot-v1")
        if (destination.exists()) throw IOException("Une sauvegarde existe déjà ; elle ne sera pas écrasée.")
        val stage = File(parent, ".flutter-snapshot-${UUID.randomUUID()}.tmp")
        if (!stage.mkdir()) throw IOException("Création de la sauvegarde impossible.")
        try {
            val data = File(stage, "app_flutter")
            if (!data.mkdir()) throw IOException("Création du dossier impossible.")
            val manifest = JSONArray()
            var count = 0
            fun copyDirectory(dir: File, target: File, prefix: String, depth: Int) {
                if (depth > 64) throw IOException("Arborescence trop profonde.")
                val children = dir.listFiles() ?: throw IOException("Dossier source illisible.")
                for (child in children.sortedBy { it.name }) {
                    count++
                    if (count > MAX_FILES) throw IOException("Trop de fichiers à sauvegarder.")
                    if (child.canonicalFile != child.absoluteFile || !isWithin(child.canonicalFile, src)) throw IOException("Lien symbolique non pris en charge.")
                    val relative = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                    val out = File(target, child.name)
                    if (child.isDirectory) {
                        if (!out.mkdir()) throw IOException("Création du dossier impossible.")
                        copyDirectory(child, out, relative, depth + 1)
                    } else if (child.isFile) {
                        val beforeSize = child.length(); val beforeTime = child.lastModified()
                        val digest = MessageDigest.getInstance("SHA-256")
                        var size = 0L
                        FileInputStream(child).use { input -> FileOutputStream(out).use { output ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                size += n; digest.update(buffer, 0, n); output.write(buffer, 0, n)
                            }
                            output.flush(); output.fd.sync()
                        } }
                        if (size != beforeSize || child.length() != beforeSize || child.lastModified() != beforeTime) throw IOException("La source a changé pendant la sauvegarde.")
                        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                        val check = MessageDigest.getInstance("SHA-256")
                        FileInputStream(out).use { input ->
                            val buffer = ByteArray(8192)
                            while (true) { val n=input.read(buffer); if (n<0) break; check.update(buffer,0,n) }
                        }
                        if (check.digest().joinToString("") { "%02x".format(it.toInt() and 255) } != hash) throw IOException("Vérification de sauvegarde impossible.")
                        manifest.put(JSONObject().put("path", relative).put("size", size).put("sha256", hash))
                    } else throw IOException("Fichier source non pris en charge.")
                }
            }
            copyDirectory(src, data, "", 0)
            fun writeFile(file: File, text: String) { FileOutputStream(file).use { it.write(text.toByteArray(Charsets.UTF_8)); it.flush(); it.fd.sync() } }
            writeFile(File(stage, "preferences.json"), typedPreferencesJson)
            val prefsDigest = MessageDigest.getInstance("SHA-256").digest(typedPreferencesJson.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            writeFile(File(stage, "manifest.json"), JSONObject().put("version", 1).put("preferencesSha256", prefsDigest).put("files", manifest).toString())
            verify(stage)
            if (destination.exists() || !stage.renameTo(destination)) throw IOException("Activation de la sauvegarde impossible.")
            destination
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        }
    }
    /** Checks copy integrity before using it; does not establish provenance or trust. */
    fun verify(snapshot: File) {
        val root = snapshot.canonicalFile
        val manifestFile = File(root, "manifest.json")
        val prefsFile = File(root, "preferences.json")
        if (!manifestFile.isFile || manifestFile.length() > 30L * 1024 * 1024 || !prefsFile.isFile || prefsFile.length() > MAX_PREFS)
            throw IOException("Sauvegarde incomplète.")
        fun hash(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(8192)
                while (true) { val n=input.read(buffer); if (n<0) break; digest.update(buffer,0,n) }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val manifest = try { JSONObject(manifestFile.readText(Charsets.UTF_8)) } catch (e: Exception) { throw IOException("Manifeste illisible.",e) }
        if (manifest.optInt("version") != 1 || hash(prefsFile) != manifest.optString("preferencesSha256")) throw IOException("Préférences de sauvegarde altérées.")
        val files = manifest.getJSONArray("files")
        if (files.length() > MAX_FILES) throw IOException("Sauvegarde trop volumineuse.")
        val data = File(root,"app_flutter").canonicalFile
        if (!data.isDirectory || data.parentFile != root) throw IOException("Dossier sauvegardé invalide.")
        val seen = mutableSetOf<String>()
        for (index in 0 until files.length()) {
            val entry = files.getJSONObject(index)
            val path = entry.getString("path")
            if (path.isEmpty() || path.startsWith('/') || path.contains('\\') || path.split('/').any { it.isEmpty() || it == "." || it == ".." } || !seen.add(path)) throw IOException("Chemin de sauvegarde invalide.")
            val file = File(data,path)
            if (file.canonicalFile != file.absoluteFile || !isWithin(file.canonicalFile,data) || !file.isFile || file.length() != entry.getLong("size") || hash(file) != entry.getString("sha256"))
                throw IOException("Fichier de sauvegarde manquant ou altéré : $path")
        }
    }
}
