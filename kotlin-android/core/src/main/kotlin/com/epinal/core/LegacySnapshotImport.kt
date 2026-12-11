package com.epinal.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/** Restores a portable export ZIP (`LegacySnapshotExport`) as the verified snapshot.
 * Fails closed: zip-slip, oversized or unexpected entries, hash mismatches and an
 * existing snapshot all abort BEFORE anything is activated; originals stay untouched. */
object LegacySnapshotImport {
    private val lock = Any()
    private const val MAX_ENTRIES = 100_000
    private const val MAX_TOTAL = 4L * 1024 * 1024 * 1024
    private const val MAX_SINGLE = 1024L * 1024 * 1024
    private const val MAX_MANIFEST = 30L * 1024 * 1024
    private const val MAX_PREFS = 40L * 1024 * 1024
    fun restore(input: InputStream, destinationParent: File): File = synchronized(lock) {
        val parent = destinationParent.canonicalFile
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Dossier de sauvegarde inaccessible.")
        val target = File(parent, "flutter-snapshot-v1")
        if (target.exists()) throw IOException("Une sauvegarde existe déjà ; elle ne sera pas écrasée.")
        val stage = File(parent, ".flutter-snapshot-import-${UUID.randomUUID()}.tmp")
        if (!stage.mkdir()) throw IOException("Création du dossier temporaire impossible.")
        try {
            var manifestBytes: ByteArray? = null
            var prefsBytes: ByteArray? = null
            val staged = HashMap<String, File>()
            var total = 0L
            var count = 0
            fun safeName(name: String) {
                if (name.isEmpty() || name.startsWith("/") || name.contains('\\') ||
                    name.split('/').any { it.isEmpty() || it == "." || it == ".." }
                ) throw IOException("Chemin de sauvegarde invalide.")
            }
            fun readCapped(zip: ZipInputStream, cap: Long): ByteArray {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var size = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    size += n; total += n
                    if (size > cap || total > MAX_TOTAL) throw IOException("Sauvegarde trop volumineuse.")
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            }
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    count++
                    if (count > MAX_ENTRIES) throw IOException("Sauvegarde trop volumineuse.")
                    val name = entry.name
                    safeName(name)
                    when {
                        name.endsWith("/") -> { zip.closeEntry() }
                        name == "manifest.json" -> {
                            if (manifestBytes != null) throw IOException("Entrée en double : $name")
                            manifestBytes = readCapped(zip, MAX_MANIFEST); zip.closeEntry()
                        }
                        name == "preferences.json" -> {
                            if (prefsBytes != null) throw IOException("Entrée en double : $name")
                            prefsBytes = readCapped(zip, MAX_PREFS); zip.closeEntry()
                        }
                        name.startsWith("app_flutter/") -> {
                            val rel = name.removePrefix("app_flutter/")
                            if (rel.isEmpty() || staged.containsKey(rel)) throw IOException("Entrée en double ou invalide : $name")
                            val dir = File(stage, "app_flutter")
                            if (!dir.exists() && !dir.mkdirs()) throw IOException("Dossier temporaire inaccessible.")
                            val dest = File(dir, rel)
                            if (dest.canonicalFile.parentFile != dir.canonicalFile && !dest.canonicalFile.isWithin(dir.canonicalFile))
                                throw IOException("Chemin de sauvegarde invalide.")
                            val parentDir = dest.parentFile
                            if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs())
                                throw IOException("Dossier temporaire inaccessible.")
                            val digest = MessageDigest.getInstance("SHA-256")
                            var size = 0L
                            FileOutputStream(dest).use { out ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    size += n; total += n
                                    if (size > MAX_SINGLE || total > MAX_TOTAL) throw IOException("Sauvegarde trop volumineuse.")
                                    digest.update(buffer, 0, n); out.write(buffer, 0, n)
                                }
                                out.flush(); out.fd.sync()
                            }
                            staged[rel] = dest
                            zip.closeEntry()
                        }
                        else -> throw IOException("Entrée inattendue dans la sauvegarde : $name")
                    }
                }
            }
            val rawManifest = manifestBytes ?: throw IOException("Manifeste absent.")
            val manifest = JSONObject(String(rawManifest, Charsets.UTF_8))
            val files = manifest.getJSONArray("files")
            if (files.length() != staged.size) throw IOException("Sauvegarde incomplète ou surabondante.")
            File(stage, "manifest.json").writeBytes(rawManifest)
            val prefsFile = File(stage, "preferences.json")
            FileOutputStream(prefsFile).use { it.write(prefsBytes ?: throw IOException("Préférences absentes.")) }
            // Full structural + hash validation of the staged tree before activation.
            LegacySnapshot.verify(stage)
            if (target.exists()) throw IOException("Une sauvegarde existe déjà ; elle ne sera pas écrasée.")
            if (!stage.renameTo(target)) throw IOException("Restauration impossible.")
            LegacySnapshot.verify(target)
            target
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        }
    }
    private fun File.isWithin(parent: File): Boolean =
        path == parent.path || path.startsWith(parent.path + File.separator)
}
