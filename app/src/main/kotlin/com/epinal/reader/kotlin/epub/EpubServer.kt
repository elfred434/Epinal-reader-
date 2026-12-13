package com.epinal.reader.kotlin.epub

import android.content.Context
import java.io.File
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket

/**
 * Petit serveur HTTP local : sert la page de lecture (assets) et l'EPUB
 * ouvert, sur127.0.0.1 — même principe que le serveur du viewer Flutter
 * (epub.js a besoin d'une URL, pas d'un fichier brut).
 */
class EpubServer(
    context: Context,
    private val bookFile: File,
) {
    private val appContext = context.applicationContext
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    @Volatile var port: Int = -1
        private set

    fun start() {
        if (server != null) return
        val socket = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        server = socket
        port = socket.localPort
        thread = Thread({
            try {
                while (!socket.isClosed) {
                    val client = socket.accept()
                    Thread { handle(client) }.start()
                }
            } catch (_: Exception) {
            }
        }, "epinal-epub-server").also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        port = -1
    }

    fun baseUrl(): String {
        check(port > 0) { "Serveur non démarré." }
        return "http://127.0.0.1:$port"
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            try {
                val input = sock.getInputStream()
                val request = ByteArray(4096)
                val n = input.read(request)
                if (n <= 0) return
                val line = String(request, 0, n).substringBefore('\n')
                val path = line.split(' ').getOrNull(1)?.substringBefore('?') ?: "/"
                val out = sock.getOutputStream()
                when {
                    path == "/book.epub" -> serveFile(out, bookFile, "application/epub+zip")
                    path.startsWith("/assets/") -> serveAsset(out, path.removePrefix("/assets/"))
                    else -> serveAsset(out, path.removePrefix("/"))
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun serveFile(out: OutputStream, file: File, mime: String) {
        if (!file.isFile) { writeStatus(out, 404, "Not found"); return }
        out.write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n".toByteArray())
        file.inputStream().use { it.copyTo(out) }
    }

    private fun serveAsset(out: OutputStream, name: String) {
        // Chemins autorisés : uniquement la page de lecture et son moteur.
        val clean = name.substringAfterLast('/')
        val allowed = setOf("reader.html", "reader.js", "epub.js", "jszip.min.js", "epub_cfi_utils.js")
        if (clean !in allowed || name.contains("..")) { writeStatus(out, 404, "Not found"); return }
        try {
            val bytes = appContext.assets.open("webpage/$clean").use { it.readBytes() }
            val mime = if (clean.endsWith(".html")) "text/html; charset=utf-8" else "application/javascript"
            out.write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(bytes)
        } catch (_: Exception) {
            writeStatus(out, 404, "Not found")
        }
    }

    private fun writeStatus(out: OutputStream, code: Int, text: String) {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
    }
}
