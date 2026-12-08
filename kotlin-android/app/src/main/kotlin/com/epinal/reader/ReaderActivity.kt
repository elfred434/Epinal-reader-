package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.EpubArchive
import com.epinal.core.EpubMetadata
import com.epinal.core.NativeBook
import com.epinal.core.NativeLibrary
import com.epinal.core.LegacyImportedIndex
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** Minimal native reader; scripts and all external WebView requests are blocked. */
class ReaderActivity :ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private var book: NativeBook?=null
    private var positionKey: String?=null
    private var archive: EpubArchive?=null
    private var meta: EpubMetadata?=null
    private var chapter=0
    private var pendingY=0
    private var pageLoading=false
    private var web: WebView?=null
    private var position: TextView?=null
    private val pref by lazy { getSharedPreferences("native-reader",Context.MODE_PRIVATE) }
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun toast(s:String) { if (!isFinishing && !isDestroyed) Toast.makeText(this,s,Toast.LENGTH_LONG).show() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loading=TextView(this).apply { text="Ouverture du livre…"; textSize=20f; setPadding(dp(20),dp(30),dp(20),0) }
        setContentView(loading)
        val id=intent.getStringExtra("bookId")
        val legacyId=intent.getStringExtra("legacyId")
        if (legacyId != null && !Regex("^[A-Za-z0-9-]{1,128}$").matches(legacyId)) { toast("Livre invalide."); finish(); return }
        if (legacyId == null && (id == null || !Regex("^[a-f0-9]{64}$").matches(id))) { toast("Livre invalide."); finish(); return }
        io.execute {
            try {
                val target=File(filesDir,"legacy-import")
                val nativeId = if (legacyId == null) id!! else {
                    LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),target)
                        .firstOrNull { it.book.id == legacyId }?.nativeId ?: throw IllegalStateException("Copie non disponible.")
                }
                val library=NativeLibrary(if (legacyId == null) File(filesDir,"native-library") else File(target,"native-library"))
                val b=library.books().firstOrNull {it.id==nativeId} ?: throw IllegalStateException("Livre introuvable.")
                val epub=EpubArchive(library.file(b)); val parsed=epub.metadata()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    book=b; archive=epub; meta=parsed
                    val key=if (legacyId == null) nativeId else "legacy-$legacyId"
                    positionKey=key
                    chapter=pref.getInt("$key.chapter",0).coerceIn(0,parsed.sections.lastIndex)
                    pendingY=pref.getInt("$key.scroll",0).coerceAtLeast(0)
                    showReader(); loadChapter()
                }
            } catch(e:Exception) {runOnUiThread {toast("Ouverture impossible : ${e.message}"); finish()}}
        }
    }
    private fun showReader() {
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val bar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setBackgroundColor(0xff1d2b22.toInt()); setPadding(dp(8),dp(4),dp(8),dp(4)) }
        fun control(label:String, action:()->Unit)=Button(this).apply { text=label; isAllCaps=false; setOnClickListener { action() } }
        bar.addView(control("Retour") { finish() })
        bar.addView(control("Sommaire") { toc() })
        position=TextView(this).apply { setTextColor(Color.WHITE); setPadding(dp(12),dp(12),0,0) }
        bar.addView(position,LinearLayout.LayoutParams(0,-2,1f));root.addView(bar)
        val view=WebView(this)
        view.settings.javaScriptEnabled=false
        view.settings.allowFileAccess=false
        view.settings.allowContentAccess=false
        view.settings.domStorageEnabled=false
        view.settings.cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE
        view.settings.setSupportMultipleWindows(false)
        view.settings.javaScriptCanOpenWindowsAutomatically=false
        view.settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        view.webViewClient=ReaderClient()
        web=view; root.addView(view,LinearLayout.LayoutParams(-1,0,1f))
        val nav=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        nav.addView(control("← Précédent") { go(chapter-1) },LinearLayout.LayoutParams(0,dp(52),1f))
        nav.addView(control("Suivant →") { go(chapter+1) },LinearLayout.LayoutParams(0,dp(52),1f))
        root.addView(nav); setContentView(root)
    }
    private fun url(path:String)="https://epub.local/"+path.split('/').joinToString("/") { Uri.encode(it) }
    private fun loadChapter() {
        val sections=meta?.sections ?: return
        position?.text="${chapter+1} / ${sections.size}"
        pageLoading=true
        web?.loadUrl(url(sections[chapter].path))
    }
    private fun go(index:Int) {
        val sections=meta?.sections ?: return
        if (index !in sections.indices) return
        chapter=index; pendingY=0; savePosition(0); loadChapter()
    }
    private fun toc() {
        val sections=meta?.sections ?: return
        val labels=sections.mapIndexed { index, it -> "${index+1}. ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Sommaire des sections").setItems(labels) { _, index -> go(index) }.setNegativeButton("Fermer",null).show()
    }
    private fun savePosition(scroll:Int=web?.scrollY ?: 0) {
        val key=positionKey ?: return
        pref.edit().putInt("$key.chapter",chapter).putInt("$key.scroll",scroll.coerceAtLeast(0)).apply()
    }
    override fun onPause() { if (!pageLoading) savePosition(); super.onPause() }
    override fun onDestroy() { web?.stopLoading(); web?.destroy(); web=null; io.shutdown(); super.onDestroy() }
    private inner class ReaderClient:WebViewClient() {
        private fun blocked()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
        override fun shouldInterceptRequest(view:WebView, request:WebResourceRequest):WebResourceResponse {
            val u=request.url
            if (request.method != "GET" || u.scheme != "https" || u.host != "epub.local" || u.port != -1 || u.userInfo != null || u.encodedQuery != null) return blocked()
            val path=u.path?.removePrefix("/") ?: return blocked()
            return try {
                val bytes=archive?.resource(path) ?: return blocked()
                val mime=when(path.substringAfterLast('.',"").lowercase(Locale.ROOT)) {
                    "xhtml","html","htm" -> "text/html"
                    "css" -> "text/css"
                    "jpg","jpeg" -> "image/jpeg"
                    "png" -> "image/png"
                    "gif" -> "image/gif"
                    "svg" -> "image/svg+xml"
                    "webp" -> "image/webp"
                    "woff" -> "font/woff"
                    "woff2" -> "font/woff2"
                    "ttf" -> "font/ttf"
                    "otf" -> "font/otf"
                    else -> "application/octet-stream"
                }
                WebResourceResponse(mime, if (mime.startsWith("text/")) "UTF-8" else null, 200, "OK",
                    mapOf("Content-Security-Policy" to "default-src 'self' data:; script-src 'none'; connect-src 'none'; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'",
                        "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"), ByteArrayInputStream(bytes))
            } catch (_:Exception) { blocked() }
        }
        override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
            val u=request.url
            if (request.method != "GET" || u.scheme != "https" || u.host != "epub.local" || u.port != -1 || u.userInfo != null || u.encodedQuery != null) return true
            val path=u.path?.removePrefix("/") ?: return true
            val index=meta?.sections?.indexOfFirst {it.path==path} ?: -1
            if (index<0) return true
            if (index!=chapter) { chapter=index; pendingY=0; pageLoading=true; savePosition(0); position?.text="${chapter+1} / ${meta!!.sections.size}" }
            return false
        }
        override fun onPageFinished(view:WebView, url:String?) {
            val expected=meta?.sections?.getOrNull(chapter)?.path ?: return
            if (url == null || Uri.parse(url).path?.removePrefix("/") != expected) return
            val y=pendingY; pendingY=0
            view.postDelayed({
                if (!isDestroyed && web===view && meta?.sections?.getOrNull(chapter)?.path==expected) {
                    if (y>0) view.scrollTo(0,y)
                    pageLoading=false
                }
            },250)
        }
    }
}
