package com.epinal.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds an EPUB in memory only. It must be staged and reviewed separately;
 * it never modifies an existing book or its annotations. */
object EpubBuilder {
    private const val MAX_ARCHIVE = 50 * 1024 * 1024
    private const val MAX_EXPANDED = 80 * 1024 * 1024
    private val allowed = setOf("em", "strong", "b", "i", "u", "s", "sup", "sub")
    private val forbidden = setOf("script", "style", "iframe", "object", "svg", "math")
    private val invalidControl = Regex("[\\u0000-\\u0008\\u000b\\u000c\\u000e-\\u001f]")
    private fun xml(s: String): String = s.replace(invalidControl, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun safeChapterHtml(source: String): String {
        fun render(node: Node): String {
            if (node is TextNode) return xml(node.wholeText)
            if (node !is Element) return ""
            val name = node.normalName()
            if (name in forbidden) return ""
            if (name == "br") return "<br/>"
            val body = node.childNodes().joinToString("") { render(it) }
            return if (name in allowed) "<$name>$body</$name>" else body
        }
        return Jsoup.parseBodyFragment(source).body().childNodes().joinToString("") { render(it) }
    }

    fun build(novel: Novel, collection: CollectedNovel): ByteArray {
        NovelApi.validSlug(novel.slug)
        val chapters = collection.chapters.sortedBy { BigDecimal(it.number) }
        if (chapters.isEmpty() || chapters.size > 4900 ||
            chapters.map { it.number }.toSet().size != chapters.size ||
            collection.content.size != chapters.size || chapters.any { !collection.content.containsKey(it.number) }) {
            throw InvalidNovelException("Livre incomplet ou trop long.")
        }
        val title = xml(novel.title)
        val author = xml(novel.author)
        val items = chapters.joinToString("") { "<item id=\"c${it.number}\" href=\"chapter-${it.number}.xhtml\" media-type=\"application/xhtml+xml\"/>" }
        val spine = chapters.joinToString("") { "<itemref idref=\"c${it.number}\"/>" }
        val id = "urn:epinal:novelreader:${novel.slug}"
        val nav = chapters.mapIndexed { index, c ->
            "<navPoint id=\"p${c.number}\" playOrder=\"${index + 1}\"><navLabel><text>${xml(c.title)}</text></navLabel><content src=\"chapter-${c.number}.xhtml\"/></navPoint>"
        }.joinToString("")
        var expanded = 0L
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            fun add(name: String, content: String, stored: Boolean = false) {
                val bytes = content.toByteArray(Charsets.UTF_8)
                expanded += bytes.size
                if (expanded > MAX_EXPANDED) throw InvalidNovelException("Livre trop volumineux.")
                val entry = ZipEntry(name).apply { time = 0L }
                if (stored) {
                    val crc = CRC32().apply { update(bytes) }
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong(); entry.compressedSize = bytes.size.toLong(); entry.crc = crc.value
                }
                zip.putNextEntry(entry); zip.write(bytes); zip.closeEntry()
                if (buffer.size() > MAX_ARCHIVE) throw InvalidNovelException("Livre trop volumineux.")
            }
            add("mimetype", "application/epub+zip", stored = true)
            add("META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>")
            add("OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">$id</dc:identifier><dc:title>$title</dc:title><dc:creator>$author</dc:creator><dc:language>fr</dc:language></metadata><manifest><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>$items</manifest><spine toc=\"ncx\">$spine</spine></package>")
            add("OEBPS/toc.ncx", "<?xml version=\"1.0\" encoding=\"utf-8\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"$id\"/></head><docTitle><text>$title</text></docTitle><navMap>$nav</navMap></ncx>")
            chapters.forEach { chapter ->
                val body = collection.content.getValue(chapter.number).joinToString("") { "<p>${safeChapterHtml(it)}</p>" }
                add("OEBPS/chapter-${chapter.number}.xhtml", "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>${xml(chapter.title)}</title></head><body><h1>${xml(chapter.title)}</h1>$body</body></html>")
            }
        }
        if (buffer.size() > MAX_ARCHIVE) throw InvalidNovelException("Livre trop volumineux.")
        return buffer.toByteArray()
    }
}
