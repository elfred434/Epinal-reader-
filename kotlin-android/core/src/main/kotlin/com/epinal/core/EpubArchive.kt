package com.epinal.core

import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.net.URI
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

class EpubException(message: String, cause: Throwable? = null) : IOException(message, cause)
data class EpubSection(val path: String, val title: String)
data class EpubMetadata(val title: String, val author: String, val sections: List<EpubSection>)

/** Read ZIP entries in-place; never extract untrusted paths onto the filesystem. */
class EpubArchive(private val file: File) {
    companion object {
        private const val MAX_ARCHIVE = 100L * 1024 * 1024
        private const val MAX_TOTAL = 80L * 1024 * 1024
        private const val MAX_ENTRY = 20L * 1024 * 1024
        private const val MAX_ENTRIES = 5000
        internal fun safePath(value: String): String {
            if (value.isEmpty() || value.startsWith('/') || value.contains('\\') || value.contains('\u0000')) throw EpubException("Chemin EPUB non sûr.")
            val parts = value.split('/')
            if (parts.any { it == ".." || it == "." || it.isEmpty() }) throw EpubException("Chemin EPUB non sûr.")
            return value
        }
        /** Fail-closed pre-scan: Android's DOM factory does not implement Xerces security features. */
        internal fun xml(bytes: ByteArray): org.w3c.dom.Document {
            try {
                if (bytes.size > 2 * 1024 * 1024) throw EpubException("XML EPUB trop volumineux.")
                fun b(i: Int) = if (i < bytes.size) bytes[i].toInt() and 255 else -1
                val encoding = when {
                    b(0)==0 && b(1)==0 && b(2)==0xfe && b(3)==0xff -> throw EpubException("Encodage XML non pris en charge.")
                    b(0)==0xff && b(1)==0xfe && b(2)==0 && b(3)==0 -> throw EpubException("Encodage XML non pris en charge.")
                    b(0)==0xfe && b(1)==0xff -> StandardCharsets.UTF_16BE
                    b(0)==0xff && b(1)==0xfe -> StandardCharsets.UTF_16LE
                    b(0)==0 && b(1)==0x3c && b(2)==0 && b(3)!=0 -> StandardCharsets.UTF_16BE
                    b(0)==0x3c && b(1)==0 && b(2)!=0 && b(3)==0 -> StandardCharsets.UTF_16LE
                    b(0)==0 || (b(0)==0x3c && b(1)==0) -> throw EpubException("Encodage XML non pris en charge.")
                    else -> StandardCharsets.UTF_8
                }
                val text = encoding.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
                val upper=text.uppercase(Locale.ROOT)
                if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) throw EpubException("Déclarations XML interdites.")
                val f = DocumentBuilderFactory.newInstance()
                f.isNamespaceAware = true
                // Unsupported on Android; the decoded-text pre-scan is always applied first.
                try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) { }
                try { f.setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (_: Exception) { }
                try { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) } catch (_: Exception) { }
                try { f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) } catch (_: Exception) { }
                try { f.isXIncludeAware = false } catch (_: Exception) { }
                val builder = f.newDocumentBuilder()
                builder.setEntityResolver { _, _ -> throw SAXException("Entité externe interdite") }
                return builder.parse(InputSource(StringReader(text)))
            } catch (e: EpubException) { throw e }
            catch (e: Exception) { throw EpubException("XML EPUB invalide ou non sûr.", e) }
        }
        internal fun nodes(parent: Element, name: String): List<Element> {
            val list = parent.getElementsByTagNameNS("*", name)
            return (0 until list.length).mapNotNull { list.item(it) as? Element }
        }
        internal fun href(packagePath: String, href: String): String {
            try {
                val relative = URI(href)
                if (relative.isAbsolute || relative.rawAuthority != null || relative.rawQuery != null || relative.rawFragment != null || relative.path.startsWith('/') || relative.path.contains('\\')) throw EpubException("Ressource EPUB non sûre.")
                val resolved = URI("https", "epub.local", "/$packagePath", null).resolve(relative).normalize()
                return safePath(resolved.path.removePrefix("/"))
            } catch (e: EpubException) { throw e }
            catch (e: Exception) { throw EpubException("Ressource EPUB invalide.", e) }
        }
    }

    internal fun inspect(zip: ZipFile) {
        if (!file.isFile || file.length() !in 1..MAX_ARCHIVE) throw EpubException("Fichier EPUB absent ou trop volumineux.")
        val seen = mutableSetOf<String>()
        var expanded = 0L
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            val path = entry.name.removeSuffix("/")
            safePath(path)
            if (!seen.add(path)) throw EpubException("Entrée EPUB en double.")
            if (seen.size > MAX_ENTRIES) throw EpubException("EPUB trop complexe.")
            if (!entry.isDirectory) {
                if (entry.size !in 0..MAX_ENTRY) throw EpubException("Ressource EPUB trop volumineuse.")
                expanded += entry.size
                if (expanded > MAX_TOTAL) throw EpubException("EPUB décompressé trop volumineux.")
            }
        }
        if (zip.getEntry("META-INF/encryption.xml") != null) throw EpubException("EPUB chiffré non pris en charge.")
    }
    internal fun read(zip: ZipFile, name: String): ByteArray {
        val entry = zip.getEntry(safePath(name)) ?: throw EpubException("Ressource EPUB absente : $name")
        if (entry.isDirectory || entry.size !in 0..MAX_ENTRY) throw EpubException("Ressource EPUB invalide.")
        val out = java.io.ByteArrayOutputStream()
        val crc = CRC32()
        zip.getInputStream(entry).use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                if (out.size().toLong() + n > MAX_ENTRY) throw EpubException("Ressource EPUB trop volumineuse.")
                out.write(buffer, 0, n); crc.update(buffer, 0, n)
            }
        }
        if (out.size().toLong() != entry.size || (entry.crc >= 0 && crc.value != entry.crc)) throw EpubException("Ressource EPUB corrompue.")
        return out.toByteArray()
    }
    fun resource(path: String): ByteArray {
        try { ZipFile(file).use { return read(it, path) } }
        catch (e: EpubException) { throw e }
        catch (e: Exception) { throw EpubException("Impossible de lire l’EPUB.", e) }
    }
    /** Épinal online novels carry a stable urn in the unique package identifier. */
    fun novelSlug():String? {
        try {
            ZipFile(file).use {zip ->
                inspect(zip)
                val container=xml(read(zip,"META-INF/container.xml")).documentElement
                val roots=nodes(container,"rootfile")
                if(roots.size!=1) throw EpubException("Structure EPUB non prise en charge.")
                val packagePath=safePath(roots.single().getAttribute("full-path"))
                val document=xml(read(zip,packagePath)).documentElement
                val key=document.getAttribute("unique-identifier")
                if(key.isBlank()) return null
                val metadata=nodes(document,"metadata").singleOrNull() ?: throw EpubException("Métadonnées EPUB manquantes.")
                val matches=nodes(metadata,"identifier").filter {it.getAttribute("id")==key}
                if(matches.size!=1) throw EpubException("Identifiant EPUB ambigu.")
                val value=matches.single().textContent.trim();val prefix="urn:epinal:novelreader:"
                if(!value.startsWith(prefix)) return null
                return NovelApi.validSlug(value.removePrefix(prefix))
            }
        } catch(e:IOException) {throw e} catch(e:Exception) {throw EpubException("Identification du roman impossible.",e)}
    }
    /** Cover image declared by the package (meta cover or cover-image property); null when absent. */
    fun coverImage(): ByteArray? {
        try {
            ZipFile(file).use { zip ->
                inspect(zip)
                if (read(zip, "mimetype").toString(Charsets.UTF_8).trim() != "application/epub+zip") throw EpubException("EPUB invalide.")
                val container = xml(read(zip, "META-INF/container.xml")).documentElement
                val roots = nodes(container, "rootfile")
                if (roots.size != 1) throw EpubException("Structure EPUB non prise en charge.")
                val packagePath = safePath(roots[0].getAttribute("full-path"))
                val document = xml(read(zip, packagePath)).documentElement
                val manifest = nodes(document, "manifest").singleOrNull() ?: throw EpubException("Manifest EPUB invalide.")
                val items = mutableMapOf<String, String>()
                var propertyCover: String? = null
                for (item in nodes(manifest, "item")) {
                    val id = item.getAttribute("id")
                    if (id.isBlank() || items.containsKey(id)) throw EpubException("Ressources EPUB ambiguës.")
                    val path = href(packagePath, item.getAttribute("href"))
                    items[id] = path
                    if (propertyCover == null && item.getAttribute("properties").split(Regex("\\s+")).contains("cover-image")) propertyCover = path
                }
                val meta = nodes(document, "metadata").singleOrNull() ?: throw EpubException("Métadonnées EPUB manquantes.")
                val declared = nodes(meta, "meta").firstOrNull { it.getAttribute("name").equals("cover", ignoreCase = true) }?.getAttribute("content")
                val path = declared?.takeIf { it.isNotBlank() }?.let { items[it] } ?: propertyCover ?: return null
                if (zip.getEntry(path) == null) return null
                val bytes = read(zip, path)
                if (bytes.isEmpty() || bytes.size > 10 * 1024 * 1024) return null
                return bytes
            }
        } catch (e: EpubException) { throw e }
        catch (e: Exception) { throw EpubException("Couverture EPUB illisible.", e) }
    }
    fun metadata(): EpubMetadata {
        try {
            ZipFile(file).use { zip ->
                inspect(zip)
                if (read(zip, "mimetype").toString(Charsets.UTF_8).trim() != "application/epub+zip") throw EpubException("EPUB invalide.")
                val container = xml(read(zip, "META-INF/container.xml")).documentElement
                val roots = nodes(container, "rootfile")
                if (roots.size != 1) throw EpubException("Structure EPUB non prise en charge.")
                val packagePath = safePath(roots[0].getAttribute("full-path"))
                val document = xml(read(zip, packagePath)).documentElement
                val manifest = nodes(document, "manifest").singleOrNull() ?: throw EpubException("Manifest EPUB invalide.")
                val spine = nodes(document, "spine").singleOrNull() ?: throw EpubException("Sommaire EPUB invalide.")
                val items = mutableMapOf<String, String>()
                for (item in nodes(manifest, "item")) {
                    val id = item.getAttribute("id")
                    if (id.isBlank() || items.containsKey(id)) throw EpubException("Ressources EPUB ambiguës.")
                    val path = href(packagePath, item.getAttribute("href"))
                    if (zip.getEntry(path) == null) throw EpubException("Ressource EPUB manquante.")
                    items[id] = path
                }
                val selected = mutableSetOf<String>()
                val sections = nodes(spine, "itemref").filter { it.getAttribute("linear") != "no" }.map { item ->
                    val id = item.getAttribute("idref")
                    val path = items[id] ?: throw EpubException("Section EPUB manquante.")
                    if (!selected.add(id)) throw EpubException("Section EPUB en double.")
                    EpubSection(path, URI(null, null, path.substringAfterLast('/'), null).path)
                }
                if (sections.isEmpty()) throw EpubException("Aucune section de lecture.")
                val meta = nodes(document, "metadata").singleOrNull() ?: throw EpubException("Métadonnées EPUB manquantes.")
                val title = nodes(meta, "title").firstOrNull()?.textContent?.trim().orEmpty().ifBlank { "Livre sans titre" }
                val author = nodes(meta, "creator").firstOrNull()?.textContent?.trim().orEmpty()
                return EpubMetadata(title, author, sections)
            }
        } catch (e: EpubException) { throw e }
        catch (e: Exception) { throw EpubException("EPUB illisible ou non pris en charge.", e) }
    }
}
