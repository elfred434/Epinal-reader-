package com.epinal.core

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Erreur de service des romans en ligne (messages alignés sur novel_online.dart). */
class NovelServiceException(message: String) : IllegalArgumentException(message)

/**
 * Client du catalogue « Romans en ligne » (novel-readers-web.vercel.app),
 * inspiré de novel_online.dart : mêmes points d'entrée, mêmes validations,
 * mêmes refus prudents, même construction d'EPUB à identifiants stables.
 */
class NovelApi(private val origin: String = DEFAULT_ORIGIN) {

    data class BrowseResult(val novels: List<OnlineNovel>, val hasMore: Boolean, val stale: Boolean)
    data class ChaptersResult(val chapters: List<OnlineChapter>, val stale: Boolean)
    data class ContentResult(val paragraphs: List<String>, val stale: Boolean)

    /** GET JSON :25 s, pas de redirection, corps ≤8 Mo, stale via x-nr-degraded / x-nr-partial. */
    private fun getJson(path: String, query: Map<String, String>, requireFresh: Boolean): Pair<Any?, Boolean> {
        val qs = query.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val url = URL(if (qs.isEmpty()) "$origin$path" else "$origin$path?$qs")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 25_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code == 429) throw NovelServiceException("Trop de requêtes. Réessayez dans quelques instants.")
            if (code != 200) throw NovelServiceException("Service de romans indisponible ($code).")
            val contentType = conn.getHeaderField("Content-Type")?.lowercase() ?: ""
            if (!contentType.contains("application/json")) {
                throw NovelServiceException("Réponse du service de romans illisible.")
            }
            val stale = conn.getHeaderField("x-nr-degraded") == "1" ||
                conn.getHeaderField("x-nr-partial") == "1"
            if (requireFresh && stale) {
                throw NovelServiceException(
                    "Données partielles ou périmées : aucun livre n’a été modifié. Réessayez plus tard.",
                )
            }
            val text = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 8L * 1024 * 1024) throw NovelServiceException("Réponse trop volumineuse.")
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8)
            }
            return Pair(parseJson(text), stale)
        } finally {
            conn.disconnect()
        }
    }

    fun browse(page: Int, search: String): BrowseResult {
        if (page < 1 || page > 10000 || search.length > 80) {
            throw IllegalArgumentException("Recherche invalide.")
        }
        val query = mutableMapOf("page" to "$page", "limit" to "20")
        val trimmed = search.trim()
        if (trimmed.isNotEmpty()) query["search"] = trimmed
        val (data, stale) = getJson("/api/novels", query, requireFresh = false)
        val map = data as? Map<*, *> ?: throw NovelServiceException("Catalogue invalide.")
        val list = map["novels"] as? List<*> ?: throw NovelServiceException("Catalogue invalide.")
        val novels = list.map { parseNovel(it) }
        return BrowseResult(novels, map["hasMore"] == true, stale)
    }

    fun chapters(slug: String, requireFresh: Boolean = false): ChaptersResult {
        validSlug(slug)
        val (data, stale) = getJson("/api/novels/$slug/chapters", emptyMap(), requireFresh)
        val list = data as? List<*> ?: throw NovelServiceException("Liste de chapitres invalide ou trop longue.")
        if (list.size > 4900) throw NovelServiceException("Liste de chapitres invalide ou trop longue.")
        val chapters = list.map { parseChapter(it) }
        if (chapters.map { it.number }.toSet().size != chapters.size) {
            throw NovelServiceException("Numéros de chapitres en double.")
        }
        return ChaptersResult(chapters, stale)
    }

    fun content(slug: String, number: Double): ContentResult {
        validSlug(slug)
        if (!validChapterNumber(number)) throw IllegalArgumentException("Numéro de chapitre invalide.")
        val label = if (number == Math.floor(number)) number.toLong().toString() else number.toString()
        val (data, stale) = getJson("/api/chapters/$slug/chapter-$label", emptyMap(), requireFresh = false)
        val map = data as? Map<*, *> ?: throw NovelServiceException("Chapitre illisible.")
        val paragraphs = map["paragraphs"] as? List<*> ?: throw NovelServiceException("Chapitre illisible.")
        val out = paragraphs.map { p ->
            val m = p as? Map<*, *> ?: throw NovelServiceException("Paragraphe illisible.")
            m["content"] as? String ?: throw NovelServiceException("Paragraphe illisible.")
        }
        return ContentResult(out, stale)
    }

    fun close() {}

    companion object {
        const val DEFAULT_ORIGIN = "https://novel-readers-web.vercel.app"

        fun validSlug(value: String): String {
            if (value.length > 160 || !Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$").matches(value)) {
                throw IllegalArgumentException("Identifiant de roman invalide.")
            }
            return value
        }

        fun validChapterNumber(number: Double): Boolean =
            number.isFinite() && number >= 0 && number <= 10_000_000 &&
                Regex("^\\d+(\\.\\d+)?$").matches(number.toString())

        /** Seules les couvertures hébergées sur novelfrance.fr /uploads/covers/ en https. */
        fun validCoverUrl(value: String): String? {
            val url = try {
                URL(value)
            } catch (_: Exception) {
                return null
            }
            if (url.protocol != "https" ||
                !url.host.equals("novelfrance.fr", ignoreCase = true) ||
                url.port != -1 ||
                url.query != null ||
                url.ref != null ||
                url.userInfo != null
            ) {
                return null
            }
            val path = url.path
            if (!path.startsWith("/uploads/covers/")) return null
            if (path.split('/').any { it == "." || it == ".." }) return null
            return value
        }

        fun parseNovel(value: Any?): OnlineNovel {
            val m = value as? Map<*, *> ?: throw IllegalArgumentException("Roman invalide.")
            val slug = m["slug"] as? String ?: throw IllegalArgumentException("Roman invalide.")
            validSlug(slug)
            fun field(key: String, max: Int): String {
                val x = m[key]
                return if (x is String) x.substring(0, minOf(x.length, max)) else ""
            }
            val count = m["chapterCount"]
            return OnlineNovel(
                slug = slug,
                title = field("title", 300),
                author = field("author", 300),
                description = field("description", 10000),
                chapterCount = if (count is Int && count >= 0) count else 0,
                coverUrl = validCoverUrl(field("coverImageUrl", 2000)) ?: "",
            )
        }

        fun parseChapter(value: Any?): OnlineChapter {
            val m = value as? Map<*, *> ?: throw IllegalArgumentException("Chapitre invalide.")
            val raw = m["chapterNumber"] as? Number ?: throw IllegalArgumentException("Chapitre invalide.")
            val d = raw.toDouble()
            if (!validChapterNumber(d)) throw IllegalArgumentException("Numéro de chapitre invalide.")
            val title = m["title"] as? String ?: throw IllegalArgumentException("Chapitre invalide.")
            if (title.length > 500) throw IllegalArgumentException("Titre de chapitre trop long.")
            return OnlineChapter(d, title)
        }

        private fun validChapterNumberForLabel(number: Double): String =
            if (number == Math.floor(number)) number.toLong().toString() else number.toString()

        /**
         * Retire scripts/styles/iframe/object/svg/math, échappe le texte et
         * ne conserve qu'une petite liste de balises XHTML sûres.
         */
        fun safeChapterHtml(source: String): String {
            val cleaned = source.replace(Regex("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]"), "")
            val allowed = setOf("em", "strong", "b", "i", "u", "s", "sup", "sub")
            val dropBlock = setOf("script", "style", "iframe", "object", "svg", "math")
            val out = StringBuilder()
            var i = 0
            while (i < cleaned.length) {
                val lt = cleaned.indexOf('<', i)
                if (lt < 0) {
                    out.append(escapeText(cleaned.substring(i)))
                    break
                }
                if (lt > i) out.append(escapeText(cleaned.substring(i, lt)))
                val gt = cleaned.indexOf('>', lt)
                if (gt < 0) {
                    out.append(escapeText(cleaned.substring(lt)))
                    break
                }
                val tag = cleaned.substring(lt + 1, gt).trim()
                i = gt + 1
                if (tag.isEmpty() || tag.startsWith("!") || tag.startsWith("?")) continue
                val closing = tag.startsWith("/")
                val name = tag.substring(if (closing) 1 else 0).substringBefore(' ').substringBefore('/')
                    .lowercase()
                when {
                    name in dropBlock -> {
                        if (!closing && cleaned.contains("</$name", ignoreCase = true)) {
                            val end = cleaned.indexOf("</$name", i, ignoreCase = true)
                            val endGt = cleaned.indexOf('>', end)
                            if (end >= 0) i = if (endGt >= 0) endGt + 1 else cleaned.length
                        }
                    }
                    name == "br" && !closing -> out.append("<br/>")
                    name in allowed -> {
                        if (closing) out.append("</$name>") else out.append("<$name>")
                    }
                    else -> { /* balise retirée, le contenu reste */ }
                }
            }
            return out.toString()
        }

        private fun escapeText(s: String): String = buildString {
            for (ch in s) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    else -> append(ch)
                }
            }
        }

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

        /** JSON via org.json (fourni par Android ; en JVM par la dépendance de test). */
        private fun parseJson(text: String): Any? = org.json.JSONTokener(text).nextValue()

        /**
         * Construit l'EPUB hors ligne d'un roman : identifiants et noms d'entrées
         * stables (`chapter-<n>.xhtml`, `c<n>`) pour permettre une comparaison
         * d'éditions chapitre par chapitre, comme le fait l'application Flutter.
         */
        fun buildOnlineEpub(
            novel: OnlineNovel,
            chapters: List<OnlineChapter>,
            contents: Map<Double, List<String>>,
        ): ByteArray {
            validSlug(novel.slug)
            if (chapters.isEmpty() || chapters.size > 4900 || contents.size != chapters.size) {
                throw IllegalArgumentException("Livre incomplet ou trop long : création annulée.")
            }
            val sorted = chapters.sortedBy { it.number }
            if (sorted.map { it.number }.toSet().size != sorted.size ||
                sorted.any { !contents.containsKey(it.number) }
            ) {
                throw IllegalArgumentException("Livre incomplet : création annulée.")
            }
            fun clean(s: String) = escapeText(s.replace(Regex("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]"), ""))
            val title = clean(novel.title)
            val author = clean(novel.author)
            val id = "urn:epinal:novelreader:${novel.slug}"

            val items = sorted.joinToString("") {
                "<item id=\"c${it.numberLabel()}\" href=\"chapter-${it.numberLabel()}.xhtml\" media-type=\"application/xhtml+xml\"/>"
            }
            val spine = sorted.joinToString("") { "<itemref idref=\"c${it.numberLabel()}\"/>" }
            val nav = sorted.mapIndexed { index, c ->
                "<navPoint id=\"p${c.numberLabel()}\" playOrder=\"${index + 1}\"><navLabel><text>${clean(c.title)}</text></navLabel><content src=\"chapter-${c.numberLabel()}.xhtml\"/></navPoint>"
            }.joinToString("")

            val payload = LinkedHashMap<String, ByteArray>()
            fun add(name: String, text: String) { payload[name] = text.toByteArray(Charsets.UTF_8) }
            add("mimetype", "application/epub+zip")
            add(
                "META-INF/container.xml",
                "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>",
            )
            add(
                "OEBPS/content.opf",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">$id</dc:identifier><dc:title>$title</dc:title><dc:creator>$author</dc:creator><dc:language>fr</dc:language></metadata><manifest><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>$items</manifest><spine toc=\"ncx\">$spine</spine></package>",
            )
            add(
                "OEBPS/toc.ncx",
                "<?xml version=\"1.0\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"$id\"/></head><docTitle><text>$title</text></docTitle><navMap>$nav</navMap></ncx>",
            )
            for (chapter in sorted) {
                val body = contents.getValue(chapter.number).joinToString("") { p -> "<p>${safeChapterHtml(p)}</p>" }
                add(
                    "OEBPS/chapter-${chapter.numberLabel()}.xhtml",
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>${clean(chapter.title)}</title></head><body><h1>${clean(chapter.title)}</h1>$body</body></html>",
                )
            }
            val uncompressed = payload.values.sumOf { it.size.toLong() }
            if (uncompressed > 80L * 1024 * 1024) throw IllegalArgumentException("Livre trop volumineux.")
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                for ((name, bytes) in payload) {
                    val entry = ZipEntry(name)
                    if (name == "mimetype") {
                        entry.method = ZipEntry.STORED
                        entry.size = bytes.size.toLong()
                        entry.crc = crc32(bytes)
                        z.putNextEntry(entry)
                    } else {
                        z.putNextEntry(entry)
                    }
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            val encoded = out.toByteArray()
            if (encoded.size > 50 * 1024 * 1024) throw IllegalArgumentException("Livre trop volumineux.")
            return encoded
        }

        private fun crc32(bytes: ByteArray): Long {
            val crc = java.util.zip.CRC32()
            crc.update(bytes)
            return crc.value
        }
    }
}
