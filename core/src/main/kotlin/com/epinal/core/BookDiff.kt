package com.epinal.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Comparaison d'éditions d'un livre (fonction « Ajouter la suite » du
 * lecteur Flutter, inspirée de book_update.dart) :
 *  - refuse les EPUB chiffrés, trop volumineux (50 Mo / 80 Mo), dont les
 *    sections se réorganisent, se répètent ou dont l'OPF change d'emplacement ;
 *  - les anciennes sections doivent rester dans l'ordre, avec les mêmes
 *    identifiants et chemins, les nouvelles sections à la fin ;
 *  - produit un plan (une décision « Garder l'ancien / Prendre le nouveau »
 *    par entrée modifiée) avec un extrait de la première différence de texte ;
 *  - applique les choix en réécrivant l'archive (mimetype non compressé en
 *    tête), sans jamais toucher aux fichiers d'origine.
 */
object BookDiff {
    const val MAX_COMPRESSED = 50L * 1024 * 1024
    const val MAX_UNCOMPRESSED = 80L * 1024 * 1024

    class DiffException(message: String) : IllegalArgumentException(message)

    fun plan(oldBytes: ByteArray, newBytes: ByteArray): DiffPlan {
        val old = EpubFile(oldBytes)
        val fresh = EpubFile(newBytes)
        checkLimits(oldBytes, fresh)
        if (old.isEncrypted || fresh.isEncrypted) throw DiffException("EPUB chiffré : comparaison refusée.")
        val oldSpine = runCatching { old.spine }.getOrElse { throw DiffException("Ancienne édition illisible.") }
        val newSpine = runCatching { fresh.spine }.getOrElse { throw DiffException("Nouvelle édition illisible.") }
        if (oldSpine.isEmpty()) throw DiffException("Ancienne édition sans section lisible.")
        if (old.opfPath != fresh.opfPath) {
            throw DiffException("La structure interne a changé : comparaison refusée.")
        }
        if (oldSpine.map { it.idref }.toSet().size != oldSpine.size ||
            newSpine.map { it.idref }.toSet().size != newSpine.size
        ) {
            throw DiffException("Sections répétées : comparaison refusée.")
        }
        for (i in oldSpine.indices) {
            val o = oldSpine[i]
            val n = newSpine.getOrNull(i)
            if (n == null || n.idref != o.idref || n.href != o.href) {
                throw DiffException(
                    "Les sections existantes ont été réorganisées ou renommées : comparaison refusée.",
                )
            }
        }

        val changes = mutableListOf<EntryChange>()
        // Sections : inchangées, modifiées, ou ajoutées à la fin.
        for ((i, section) in oldSpine.withIndex()) {
            val o = old.entries[section.path]
            val n = fresh.entries[section.path]
            when {
                o == null -> throw DiffException("Section manquante dans l’ancienne édition.")
                n == null -> throw DiffException("Section manquante dans la nouvelle édition.")
                o.contentEquals(n) -> changes.add(
                    EntryChange(section.path, true, section.idref, EntryChange.Status.UNCHANGED, null),
                )
                else -> changes.add(
                    EntryChange(
                        section.path,
                        true,
                        section.idref,
                        EntryChange.Status.MODIFIED,
                        excerpt(o, n),
                    ),
                )
            }
        }
        for (i in oldSpine.size until newSpine.size) {
            val section = newSpine[i]
            changes.add(
                EntryChange(section.path, true, section.idref, EntryChange.Status.ADDED, null),
            )
        }
        // Ressources et fichiers de contenu (images, CSS…). Les fichiers
        // structurels (mimetype, META-INF, OPF, NCX) suivent automatiquement la
        // nouvelle édition : ce ne sont pas des choix utilisateur.
        val spinePaths = (oldSpine.map { it.path } + newSpine.map { it.path }).toSet()
        val allPaths = (old.entries.keys + fresh.entries.keys).filter {
            it !in spinePaths && !isStructural(it)
        }
        for (path in allPaths.sorted()) {
            val o = old.entries[path]
            val n = fresh.entries[path]
            when {
                o != null && n != null && !o.contentEquals(n) ->
                    changes.add(EntryChange(path, false, null, EntryChange.Status.MODIFIED, excerpt(o, n)))
                o != null && n == null ->
                    changes.add(EntryChange(path, false, null, EntryChange.Status.REMOVED, null))
                o == null && n != null ->
                    changes.add(EntryChange(path, false, null, EntryChange.Status.ADDED, null))
                else -> { /* inchangée : non listée */ }
            }
        }
        return DiffPlan(changes)
    }

    /** Applique les choix ; chaque entrée en attente (MODIFIED/REMOVED) doit être tranchée. */
    fun apply(oldBytes: ByteArray, newBytes: ByteArray, choices: Map<String, EntryChoice>): ByteArray {
        val plan = plan(oldBytes, newBytes)
        for (change in plan.pending) {
            if (!choices.containsKey(change.path)) {
                throw DiffException("Choix manquant pour : ${change.path}")
            }
        }
        val old = EpubFile(oldBytes)
        val fresh = EpubFile(newBytes)
        // Sections conservées en ancienne version, avec leurs ressources encore utiles.
        val keepOldSections = plan.changes.filter {
            it.isSection && it.status == EntryChange.Status.MODIFIED && choices[it.path] == EntryChoice.KEEP_OLD
        }.map { it.path }.toSet()

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            // mimetype non compressé, en tête (exigence EPUB).
            val mimetype = "application/epub+zip".toByteArray(Charsets.UTF_8)
            val entry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetype.size.toLong()
                crc = run {
                    val crc = java.util.zip.CRC32()
                    crc.update(mimetype)
                    crc.value
                }
            }
            z.putNextEntry(entry)
            z.write(mimetype)
            z.closeEntry()

            val written = mutableSetOf("mimetype")
            fun write(path: String, bytes: ByteArray) {
                if (!written.add(path)) return
                z.putNextEntry(ZipEntry(path))
                z.write(bytes)
                z.closeEntry()
            }

            for ((path, bytes) in fresh.entries) {
                if (path == "mimetype") continue
                val change = plan.changes.find { it.path == path }
                val choice = choices[path]
                when {
                    isStructural(path) -> write(path, bytes) // mimetype, META-INF, OPF, NCX
                    change == null -> write(path, bytes) // inchangée
                    change.status == EntryChange.Status.ADDED -> write(path, bytes)
                    choice == EntryChoice.TAKE_NEW || choice == null && change.status != EntryChange.Status.REMOVED ->
                        write(path, bytes)
                    choice == EntryChoice.KEEP_OLD -> {
                        val oldBytesEntry = old.entries[path]
                            ?: throw DiffException("Entrée absente de l’ancienne édition : $path")
                        write(path, oldBytesEntry)
                    }
                }
            }
            // Sections conservées en ancien : réécrire leurs ressources manquantes dans la nouvelle.
            if (keepOldSections.isNotEmpty()) {
                val oldSpine = old.spine
                for (section in oldSpine) {
                    if (section.path !in keepOldSections) continue
                    for ((path, bytes) in old.entries) {
                        if (path == "mimetype" || path in written) continue
                        // Ressources de l'ancienne édition absentes de la nouvelle,
                        // sauf si l'utilisateur a explicitement choisi de les retirer.
                        if (fresh.entries[path] == null &&
                            !isStructural(path) &&
                            choices[path] != EntryChoice.TAKE_NEW
                        ) {
                            write(path, bytes)
                        }
                    }
                }
            }
            // Entrées retirées mais explicitement conservées (choix KEEP_OLD).
            for (change in plan.changes) {
                if (change.status == EntryChange.Status.REMOVED && choices[change.path] == EntryChoice.KEEP_OLD) {
                    val bytes = old.entries[change.path] ?: continue
                    write(change.path, bytes)
                }
            }
        }
        val result = out.toByteArray()
        if (result.size > MAX_COMPRESSED) throw DiffException("Résultat trop volumineux.")
        return result
    }

    /** Fichiers de structure : jamais soumis au choix utilisateur. */
    fun isStructural(path: String): Boolean =
        path == "mimetype" ||
            path.startsWith("META-INF/") ||
            path.endsWith(".opf") ||
            path.endsWith(".ncx") ||
            path.endsWith(".xcx")

    private fun checkLimits(oldBytes: ByteArray, fresh: EpubFile) {
        if (oldBytes.size > MAX_COMPRESSED) throw DiffException("Fichier trop volumineux (50 Mo maximum).")
        if (fresh.bytes.size > MAX_COMPRESSED) throw DiffException("Fichier trop volumineux (50 Mo maximum).")
        val oldSize = EpubFile(oldBytes).entries.values.sumOf { it.size.toLong() }
        if (oldSize > MAX_UNCOMPRESSED) throw DiffException("Archive trop volumineuse (80 Mo décompressés maximum).")
        if (fresh.entries.values.sumOf { it.size.toLong() } > MAX_UNCOMPRESSED) {
            throw DiffException("Archive trop volumineuse (80 Mo décompressés maximum).")
        }
    }

    /** Première différence de texte entre deux entrées (extraits de ~200 caractères). */
    fun excerpt(oldBytes: ByteArray, newBytes: ByteArray): SectionExcerpt {
        val a = plainText(oldBytes)
        val b = plainText(newBytes)
        if (a == b) return SectionExcerpt("", "")
        var i = 0
        val min = minOf(a.length, b.length)
        while (i < min && a[i] == b[i]) i++
        val start = maxOf(0, i - 80)
        val oldEnd = minOf(a.length, i + 120)
        val newEnd = minOf(b.length, i + 120)
        return SectionExcerpt(a.substring(start, oldEnd), b.substring(start, newEnd))
    }

    private fun plainText(bytes: ByteArray): String {
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrElse { return "" }
        return text
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
