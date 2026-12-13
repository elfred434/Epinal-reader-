package com.epinal.core

import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Lecture d'archives EPUB : conteneur, OPF, métadonnées, spine, couverture.
 * Inspiré de la logique epubx du lecteur Flutter (métadonnées + couverture).
 */
class EpubFile(val bytes: ByteArray) {
    val entries: Map<String, ByteArray> by lazy {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                if (!e.isDirectory) out[e.name] = zin.readBytes()
                zin.closeEntry()
            }
        }
        out
    }

    fun entry(path: String): ByteArray? = entries[path]

    /** Chemin du fichier OPF (content.opf) via META-INF/container.xml. */
    val opfPath: String by lazy {
        val container = entries["META-INF/container.xml"]
            ?: throw IllegalArgumentException("Archive EPUB invalide.")
        val m = Regex("full-path=\"([^\"]+)\"").find(String(container, Charsets.UTF_8))
            ?: throw IllegalArgumentException("Archive EPUB invalide.")
        m.groupValues[1]
    }

    val opfXml: String by lazy {
        val raw = entries[opfPath] ?: throw IllegalArgumentException("Paquet EPUB invalide.")
        String(raw, Charsets.UTF_8)
    }

    /** Résout un href relatif à l'OPF en chemin d'entrée ZIP. */
    fun resolve(href: String): String {
        val clean = href.substringBefore('#').substringBefore('?')
        val base = opfPath.substringBeforeLast('/', "")
        val parts = (if (base.isEmpty()) clean else "$base/$clean").split('/')
        val stack = ArrayDeque<String>()
        for (p in parts) {
            when {
                p.isEmpty() || p == "." -> {}
                p == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(p)
            }
        }
        return stack.joinToString("/")
    }

    data class ManifestItem(val id: String, val href: String, val mediaType: String, val properties: String)

    val manifest: List<ManifestItem> by lazy {
        val items = mutableListOf<ManifestItem>()
        Regex("<item\\s+[^>]*?/>").findAll(opfXml).forEach { m ->
            val tag = m.value
            val id = Regex("id=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: return@forEach
            val href = Regex("href=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: return@forEach
            val media = Regex("media-type=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: ""
            val props = Regex("properties=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: ""
            items.add(ManifestItem(id, href, media, props))
        }
        items
    }

    data class SpineSection(val idref: String, val href: String, val path: String)

    /** Sections du spine dans l'ordre de lecture. */
    val spine: List<SpineSection> by lazy {
        val spineTag = Regex("<spine\\b[^>]*>(.*?)</spine>", RegexOption.DOT_MATCHES_ALL)
            .find(opfXml)?.groupValues?.get(1) ?: ""
        val byId = manifest.associateBy { it.id }
        Regex("<itemref\\s+[^>]*?/>").findAll(spineTag).mapNotNull { m ->
            val idref = Regex("idref=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1) ?: return@mapNotNull null
            val item = byId[idref] ?: return@mapNotNull null
            SpineSection(idref, item.href, resolve(item.href))
        }.toList()
    }

    /** Métadonnées : titre, auteur (dc:title / dc:creator). */
    val metadataTitle: String by lazy { dcTag("title") }
    val metadataAuthor: String by lazy { dcTag("creator") }

    private fun dcTag(name: String): String {
        val m = Regex("<dc:$name\\b[^>]*>(.*?)</dc:$name>", RegexOption.DOT_MATCHES_ALL)
            .find(opfXml) ?: return ""
        return m.groupValues[1].trim()
    }

    /** Couverture : meta name=cover → manifest, sinon properties=cover-image, sinon première image. */
    val coverBytes: ByteArray? by lazy {
        var coverPath: String? = null
        val metaContent = Regex("<meta\\s+[^>]*name=\"cover\"[^>]*content=\"([^\"]+)\"")
            .find(opfXml)?.groupValues?.get(1)
        if (metaContent != null) {
            val item = manifest.find { it.id == metaContent }
            if (item != null) coverPath = resolve(item.href)
        }
        if (coverPath == null) {
            val item = manifest.find { "cover-image" in it.properties.split(' ') }
            if (item != null) coverPath = resolve(item.href)
        }
        if (coverPath == null) {
            val item = manifest.find { it.mediaType.startsWith("image/") }
            if (item != null) coverPath = resolve(item.href)
        }
        coverPath?.let { entries[it] }
    }

    /** Le fichier contient-il des DRM (encryption.xml) ? */
    val isEncrypted: Boolean get() = entries.containsKey("META-INF/encryption.xml")

    fun validate() {
        if (entries.isEmpty()) throw IllegalArgumentException("Archive EPUB vide.")
        entries.keys.firstOrNull { !it.contains('/') && it != "mimetype" && it != "META-INF" && !it.startsWith("META-INF/") }
        if (entries["mimetype"] == null) throw IllegalArgumentException("Mimetype EPUB absent.")
        spine // force le parsing
    }

    companion object {
        fun open(file: File): EpubFile = EpubFile(file.readBytes())
        fun open(bytes: ByteArray): EpubFile = EpubFile(bytes)
    }
}
