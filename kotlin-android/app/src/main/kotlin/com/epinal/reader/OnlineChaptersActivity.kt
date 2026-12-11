package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Html
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.Chapter
import com.epinal.core.Novel
import com.epinal.core.NovelApi
import com.epinal.core.NovelProgressStore
import com.epinal.core.NovelText
import com.epinal.core.OnlineReadingCache
import com.epinal.core.ReadingPositionCode
import java.io.File
import java.util.concurrent.Executors

/** Online chapter list and text reader; reading progress lives in the independent Kotlin overlay. */
class OnlineChaptersActivity:ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private val api=NovelApi()
    private val progress by lazy {NovelProgressStore(File(filesDir,"novel-progress/progress.json"))}
    private fun prefs():Map<String,*> = getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).all
    private lateinit var root:LinearLayout
    private lateinit var book:Novel
    private var chapters=emptyList<Chapter>()
    private var page=0
    @Volatile private var serial=0
    private var requestedChapter:String?=null
    @Volatile private var pendingLegacyId:String?=null
    private var pendingDetected=false
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String,action:()->Unit)=Button(this).apply {text=label;isAllCaps=false;setOnClickListener {action()}}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val slug=NovelApi.validSlug(intent.getStringExtra("slug").orEmpty())
            val title=intent.getStringExtra("title").orEmpty();val author=intent.getStringExtra("author").orEmpty()
            val desc=intent.getStringExtra("description").orEmpty();val cover=intent.getStringExtra("cover").orEmpty();val count=intent.getIntExtra("count",0)
            if(title.length>300 || author.length>300 || desc.length>10000 || cover.length>2000 || count<0) throw IllegalArgumentException("Roman invalide.")
            book=Novel(slug,title,author,desc,count,cover)
        } catch(_:Exception) {finish();return}
        requestedChapter=intent.getStringExtra("chapter")?.takeIf {runCatching {Chapter(it,"")}.isSuccess}
        root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(10),dp(16),dp(10))};setContentView(root)
        loadChapters()
    }
    private fun header(back:()->Unit) {
        root.removeAllViews();root.addView(button("← Retour",back));root.addView(TextView(this).apply {text=book.title;textSize=22f})
    }
    /** Resolve only unambiguous Flutter links; original and active edition hashes are checked. */
    private fun localEdition():Pair<File,String>? {
        val match=OnlineBookLookup.find(this,book.slug) ?: return null
        return if(match.ready && match.file!=null && match.hash!=null) match.file to match.hash else null
    }
    private fun loadChapters() {
        val current=++serial;header {finish()};val status=TextView(this).apply {text="Chargement des chapitres…"};root.addView(status)
        io.execute {
            try {
                // Detect a pending Flutter copy once per page open; failures simply hide the download action.
                if(!pendingDetected) {
                    pendingDetected=true
                    val match=runCatching { OnlineBookLookup.find(this@OnlineChaptersActivity,book.slug) }.getOrNull()
                    pendingLegacyId=match?.takeIf {!it.ready && it.identity.startsWith("legacy:")}?.identity?.removePrefix("legacy:")
                }
                val found=try {api.chapters(book.slug)} catch(network:Exception) {
                    val local=localEdition() ?: throw network
                    val list=NovelText.chapters(local.first)
                    if(ReadingPositionCode.hashFile(local.first)!=local.second) throw IllegalStateException("Copie locale modifiée.")
                    list
                }
                val read=progress.state(prefs()).reads[book.slug].orEmpty()
                runOnUiThread {if(current==serial && !isFinishing && !isDestroyed) {
                    chapters=found
                    val requested=requestedChapter;requestedChapter=null
                    val target=if(requested==null) null else found.firstOrNull {NovelApi.number(it.number)==NovelApi.number(requested)}
                    if(target!=null) showChapter(target) else showList(read)
                }}
            } catch(e:Exception) {runOnUiThread {if(current==serial && !isFinishing && !isDestroyed) {status.text="Chargement impossible : ${e.message}";root.addView(button("Réessayer") {loadChapters()})}}}
        }
    }
    private fun showList(read:Set<String>) {
        header {finish()}
        val pages=(chapters.size+49)/50;page=page.coerceIn(0,(pages-1).coerceAtLeast(0))
        root.addView(TextView(this).apply {text="${chapters.size} chapitre(s) · page ${page+1} / $pages"})
        val pendingId=pendingLegacyId
        if(pendingId!=null) root.addView(button("Télécharger les chapitres") {confirmPendingDownload(pendingId)})
        val nav=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        nav.addView(button("← Précédents") {if(page>0) {page--;showList(read)}},LinearLayout.LayoutParams(0,dp(50),1f))
        nav.addView(button("Suivants →") {if(page+1<pages) {page++;showList(read)}},LinearLayout.LayoutParams(0,dp(50),1f));root.addView(nav)
        val list=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        chapters.drop(page*50).take(50).forEach {chapter ->
            val readAlready=read.any {runCatching {NovelApi.number(it)==NovelApi.number(chapter.number)}.getOrDefault(false)}
            val row=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
            row.addView(button("${if(readAlready) "✓ " else ""}${chapter.number} · ${chapter.title}") {showChapter(chapter)},LinearLayout.LayoutParams(0,-2,3f))
            row.addView(button(if(readAlready) "Non lu" else "Lu") {setRead(chapter,!readAlready)},LinearLayout.LayoutParams(0,-2,1f))
            list.addView(row)
        }
        root.addView(ScrollView(this).apply {addView(list)},LinearLayout.LayoutParams(-1,0,1f))
    }
    private fun confirmPendingDownload(legacyId:String) {
        AlertDialog.Builder(this).setTitle("Télécharger les chapitres ?")
            .setMessage("Le roman sera téléchargé en arrière-plan. Vous pourrez suivre, reprendre ou finaliser l’opération depuis Opérations. Les données Flutter restent inchangées.")
            .setNegativeButton("Annuler",null).setPositiveButton("Télécharger") {_,_->
                io.execute {
                    try {
                        val launch=PendingChapterDownload.prepareAndLaunch(this,legacyId)
                        runOnUiThread {if(!isFinishing&&!isDestroyed) {
                            Toast.makeText(this,if(launch.state=="ready") "Téléchargement déjà prêt ; finalisation dans Opérations." else if(launch.created) "Téléchargement démarré." else "Téléchargement repris.",Toast.LENGTH_LONG).show()
                            startActivity(Intent(this,OperationsActivity::class.java))
                        }}
                    } catch(e:Exception) {runOnUiThread {if(!isFinishing&&!isDestroyed) AlertDialog.Builder(this).setMessage("Téléchargement impossible : ${e.message}").setPositiveButton("OK",null).show()}}
                }
            }.show()
    }
    private fun setRead(chapter:Chapter,value:Boolean) {
        val current=++serial
        io.execute {
            try {
                val state=progress.setRead(book,chapter,value,System.currentTimeMillis(),prefs())
                runOnUiThread {if(current==serial && !isFinishing && !isDestroyed) showList(state.reads[book.slug].orEmpty())}
            } catch(e:Exception) {runOnUiThread {if(current==serial && !isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage("Enregistrement impossible : ${e.message}").setPositiveButton("OK",null).show()}}
        }
    }
    private fun showChapter(chapter:Chapter) {
        val current=++serial;header {loadChapters()};val status=TextView(this).apply {text="Chargement : ${chapter.title}…"};root.addView(status)
        io.execute {
            val cache=OnlineReadingCache(File(filesDir,"novel-reading-cache"))
            try {
                var local=false;var offline=false
                val paragraphs=try {
                    val items=api.content(book.slug,chapter)
                    if(items.isEmpty()) throw IllegalStateException("Ce chapitre est vide pour le moment.")
                    // Like Flutter: a fresh, non-empty answer refreshes the device cache.
                    try {cache.prepare(book.slug,chapters,false);cache.save(book.slug,chapter.number,items)} catch(_:Exception) { /* cache never blocks reading */ }
                    items
                } catch(first:Exception) {
                    val cached=try {cache.read(book.slug,chapter.number)} catch(_:Exception) {null}
                    if(cached.isNullOrEmpty()) {
                        val edition=localEdition() ?: throw first
                        val found=NovelText.chapter(edition.first,chapter.number) ?: throw first
                        if(ReadingPositionCode.hashFile(edition.first)!=edition.second) throw IllegalStateException("Copie locale modifiée.")
                        local=true;found
                    } else {offline=true;cached}
                }
                var count=0
                val text=paragraphs.joinToString("\n\n") {html ->
                    count+=html.length;if(count>4*1024*1024) throw IllegalStateException("Chapitre trop volumineux.")
                    if(local) html else Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT).toString().trim()
                }
                if(text.isBlank()) throw IllegalStateException("Chapitre vide.")
                if(current!=serial || isFinishing || isDestroyed) return@execute
                var saveError:String?=null
                try {progress.setRead(book,chapter,true,System.currentTimeMillis(),prefs())} catch(e:Exception) {saveError=e.message ?: "erreur"}
                runOnUiThread {
                    if(current!=serial || isFinishing || isDestroyed) return@runOnUiThread
                    header {loadChapters()};root.addView(TextView(this).apply {this.text=chapter.title;textSize=20f})
                    if(offline) root.addView(TextView(this).apply {this.text="Chapitre lu depuis le cache de cet appareil.";textSize=14f;setPadding(0,dp(6),0,0)})
                    if(saveError!=null) root.addView(TextView(this).apply {this.text="Progression non enregistrée : $saveError"})
                    val body=TextView(this).apply {this.text=text;textSize=18f;setPadding(0,dp(12),0,dp(20));setTextIsSelectable(true)}
                    root.addView(ScrollView(this).apply {addView(body)},LinearLayout.LayoutParams(-1,0,1f))
                    val nav=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL};val index=chapters.indexOf(chapter)
                    nav.addView(button("← Précédent") {if(index>0) showChapter(chapters[index-1])}.apply {isEnabled=index>0},LinearLayout.LayoutParams(0,dp(50),1f))
                    nav.addView(button("Suivant →") {if(index>=0 && index+1<chapters.size) showChapter(chapters[index+1])}.apply {isEnabled=index>=0 && index+1<chapters.size},LinearLayout.LayoutParams(0,dp(50),1f));root.addView(nav)
                }
            } catch(e:Exception) {runOnUiThread {if(current==serial && !isFinishing && !isDestroyed) {status.text="Lecture impossible : ${e.message}";root.addView(button("Réessayer") {showChapter(chapter)})}}}
        }
    }
    override fun onDestroy() {serial++;io.shutdownNow();super.onDestroy()}
}
