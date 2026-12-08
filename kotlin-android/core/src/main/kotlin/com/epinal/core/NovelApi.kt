package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class TemporaryNetworkException(message: String, val retryAfterMillis: Long = 0, cause: Throwable? = null) : IOException(message, cause)
class InvalidNovelException(message: String) : IOException(message)

data class Chapter(val number: String, val title: String) {
    init {
        val value = try { BigDecimal(number) } catch (_: NumberFormatException) { throw InvalidNovelException("Numéro de chapitre invalide.") }
        if (!NUMBER.matches(number) || value < BigDecimal.ZERO || value > BigDecimal("10000000") || title.length > 500) {
            throw InvalidNovelException("Chapitre invalide.")
        }
    }
    companion object { private val NUMBER = Regex("^[0-9]+(?:\\.[0-9]+)?$") }
}

data class Novel(val slug: String, val title: String, val author: String, val description: String, val chapterCount: Int, val coverUrl: String = "")
data class ApiResponse(val status: Int, val contentType: String, val headers: Map<String, String>, val body: ByteArray)
fun interface HttpTransport { fun get(path: String, query: Map<String, String>): ApiResponse }

/** HTTPS-only, fixed origin, no redirects and a strict response-size cap. */
class NovelHttpTransport : HttpTransport {
    override fun get(path: String, query: Map<String, String>): ApiResponse {
        require(path.startsWith("/api/") && !path.contains("..") && !path.contains('\\'))
        val encoded = query.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        val url = URL("https://novel-readers-web.vercel.app$path" + if (encoded.isEmpty()) "" else "?$encoded")
        var connection: HttpURLConnection? = null
        try {
            val conn = url.openConnection() as HttpURLConnection
            connection = conn
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 25_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Accept", "application/json")
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val bytes = if (stream == null) ByteArray(0) else stream.use { input ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (result.size() + n > 8 * 1024 * 1024) throw InvalidNovelException("Réponse trop volumineuse.")
                    result.write(buffer, 0, n)
                }
                result.toByteArray()
            }
            return ApiResponse(status, conn.contentType ?: "", listOf("Retry-After", "x-nr-degraded", "x-nr-partial")
                .mapNotNull { key -> conn.getHeaderField(key)?.let { key.lowercase() to it } }.toMap(), bytes)
        } catch (e: InvalidNovelException) { throw e }
        catch (e: SocketTimeoutException) { throw TemporaryNetworkException("Connexion réseau trop lente.", cause = e) }
        catch (e: IOException) { throw TemporaryNetworkException("Connexion réseau interrompue.", cause = e) }
        finally { connection?.disconnect() }
    }
    private fun encode(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
}

interface NovelSource {
    fun chapters(slug: String): List<Chapter>
    fun content(slug: String, chapter: Chapter): List<String>
}

class NovelApi(private val transport: HttpTransport = NovelHttpTransport()) : NovelSource {
    companion object {
        private val SLUG = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
        fun validSlug(slug: String): String {
            if (slug.length > 160 || !SLUG.matches(slug)) throw InvalidNovelException("Identifiant de roman invalide.")
            return slug
        }
        fun number(value: Any): String {
            val n = try { BigDecimal(value.toString()) } catch (_: Exception) { throw InvalidNovelException("Numéro de chapitre invalide.") }
            if (n < BigDecimal.ZERO || n > BigDecimal("10000000")) throw InvalidNovelException("Numéro de chapitre invalide.")
            return n.stripTrailingZeros().toPlainString()
        }
    }

    private fun json(path: String, query: Map<String, String> = emptyMap(), requireFresh: Boolean = false): String {
        val r = transport.get(path, query)
        if (r.status == 429) {
            val seconds = (r.headers["retry-after"]?.toLongOrNull() ?: 60).coerceIn(1, 300)
            throw TemporaryNetworkException("Le service limite les requêtes.", seconds * 1000)
        }
        if (r.status == 408 || r.status >= 500) throw TemporaryNetworkException("Service temporairement indisponible (${r.status}).")
        if (r.status != 200) throw InvalidNovelException("Service indisponible (${r.status}).")
        if (!r.contentType.contains("application/json", ignoreCase = true)) throw InvalidNovelException("Réponse illisible.")
        if (r.body.size > 8 * 1024 * 1024) throw InvalidNovelException("Réponse trop volumineuse.")
        if (requireFresh && (r.headers["x-nr-degraded"] == "1" || r.headers["x-nr-partial"] == "1")) {
            throw TemporaryNetworkException("Données partielles ou périmées.")
        }
        return r.body.toString(Charsets.UTF_8)
    }

    override fun chapters(slug: String): List<Chapter> {
        val array = JSONArray(json("/api/novels/${validSlug(slug)}/chapters", requireFresh = true))
        if (array.length() !in 1..4900) throw InvalidNovelException("Liste de chapitres invalide.")
        val result = (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            Chapter(number(item.get("chapterNumber")), item.getString("title"))
        }.sortedBy { BigDecimal(it.number) }
        if (result.map { it.number }.toSet().size != result.size) throw InvalidNovelException("Numéros de chapitres en double.")
        return result
    }

    override fun content(slug: String, chapter: Chapter): List<String> {
        val obj = JSONObject(json("/api/chapters/${validSlug(slug)}/chapter-${chapter.number}", requireFresh = true))
        val paragraphs = obj.getJSONArray("paragraphs")
        val result = (0 until paragraphs.length()).map { paragraphs.getJSONObject(it).getString("content") }.toMutableList()
        val note = obj.optString("authorNote", "")
        if (note.isNotBlank()) result.add("<strong>Note de l’auteur :</strong> $note")
        return result
    }

    fun browse(page: Int = 1, search: String = "", genre:String="", status:String="", sort:String=""): List<Novel> {
        if(page !in 1..10000 || search.length>80 || (genre.isNotEmpty() && !Regex("^[a-z0-9-]{1,80}$").matches(genre)) ||
            status !in setOf("","ONGOING","COMPLETED") || sort !in setOf("","popular","rating")) throw InvalidNovelException("Recherche invalide.")
        val query = mutableMapOf("page" to page.toString(), "limit" to "20")
        if (search.isNotBlank()) query["search"] = search.trim()
        if(genre.isNotEmpty()) query["genre"]=genre
        if(status.isNotEmpty()) query["status"]=status
        if(sort.isNotEmpty()) {query["sort"]=sort;query["order"]="desc"}
        val list = JSONObject(json("/api/novels", query)).getJSONArray("novels")
        return (0 until list.length()).map { i ->
            val n = list.getJSONObject(i)
            Novel(validSlug(n.getString("slug")), n.getString("title").take(300), n.optString("author", "").take(300),
                n.optString("description", "").take(10000), n.optInt("chapterCount", 0).coerceAtLeast(0), n.optString("coverImageUrl", "").take(2000))
        }
    }
}
