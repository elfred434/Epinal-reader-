package com.epinal.core

import java.util.Base64

/**
 * Transfert manuel de position de lecture, hors ligne.
 * Format strictement inspiré de position_transfer.dart (application Flutter) :
 *   EPINAL1.<payload base64url sans « = »>.<12 hex de sha256("EPINAL1.<payload>")>
 */
class ReadingPositionCode(val epubHash: String, val cfi: String, val progress: Double) {

    fun encode(): String {
        validate(epubHash, cfi, progress)
        val json = """{"h":"$epubHash","c":${jsonString(cfi)},"p":$progress}"""
        val payload = base64UrlEncode(json.toByteArray(Charsets.UTF_8))
        val sum = Hashes.sha256Hex("$PREFIX.$payload".toByteArray(Charsets.UTF_8)).substring(0, 12)
        val code = "$PREFIX.$payload.$sum"
        if (code.length > LIMIT) {
            throw IllegalArgumentException("La position est trop longue pour être transférée.")
        }
        return code
    }

    companion object {
        private const val PREFIX = "EPINAL1"
        private const val LIMIT = 12000

        fun decode(raw: String): ReadingPositionCode {
            if (raw.length > LIMIT) throw IllegalArgumentException("Code trop long.")
            val input = raw.replace(Regex("\\s+"), "")
            val parts = input.split(".")
            if (parts.size != 3 ||
                parts[0] != PREFIX ||
                !Regex("^[A-Za-z0-9_-]+$").matches(parts[1]) ||
                !Regex("^[a-f0-9]{12}$").matches(parts[2])
            ) {
                throw IllegalArgumentException("Code de lecture invalide.")
            }
            val check = Hashes.sha256Hex("${parts[0]}.${parts[1]}".toByteArray(Charsets.UTF_8)).substring(0, 12)
            if (check != parts[2]) {
                throw IllegalArgumentException("Code incomplet ou modifié. Copiez-le à nouveau.")
            }
            val value = try {
                val decoded = String(base64UrlDecode(parts[1]), Charsets.UTF_8)
                parsePayload(decoded)
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (_: Exception) {
                throw IllegalArgumentException("Code de lecture invalide.")
            }
            val hash = value[0] as String
            val cfi = value[1] as String
            val progress = value[2] as Double
            validate(hash, cfi, progress)
            return ReadingPositionCode(hash, cfi, progress)
        }

        /** Vérifie un code contre le fichier EPUB réel ; ne modifie rien. */
        fun verify(code: ReadingPositionCode, epubSha256: String) {
            if (code.epubHash != epubSha256) {
                throw IllegalArgumentException(
                    "Ce code ne correspond pas à ce fichier EPUB. " +
                        "Utilisez exactement la même édition sur les deux appareils.",
                )
            }
        }

        private fun parsePayload(decoded: String): Array<Any> {
            val o = try {
                org.json.JSONObject(decoded)
            } catch (_: Exception) {
                throw IllegalArgumentException("Code de lecture invalide.")
            }
            val hash = o.opt("h") as? String ?: throw IllegalArgumentException("Code de lecture invalide.")
            val cfi = o.opt("c") as? String ?: throw IllegalArgumentException("Code de lecture invalide.")
            val progress = (o.opt("p") as? Number)?.toDouble()
                ?: throw IllegalArgumentException("Code de lecture invalide.")
            return arrayOf(hash, cfi, progress)
        }

        private fun validate(hash: String, cfi: String, progress: Double) {
            if (!Regex("^[a-f0-9]{64}$").matches(hash) ||
                cfi.length > 4096 ||
                !cfi.startsWith("epubcfi(") ||
                !cfi.endsWith(")") ||
                cfi.any { it.code < 0x20 || it.code == 0x7f } ||
                !progress.isFinite() ||
                progress < 0.0 ||
                progress > 1.0
            ) {
                throw IllegalArgumentException("Position de lecture invalide.")
            }
        }

        private fun base64UrlEncode(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun base64UrlDecode(text: String): ByteArray =
            Base64.getUrlDecoder().decode(text)

        private fun jsonString(s: String): String = buildString {
            append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
            append('"')
        }
    }
}
