package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.AnnotationChange
import com.epinal.core.AnnotationOverlay
import com.epinal.core.AnnotationRef
import com.epinal.core.ChapterSearch
import com.epinal.core.EpubArchive
import com.epinal.core.EditionStore
import com.epinal.core.ReadingMode
import com.epinal.core.ImportedLegacyEntry
import com.epinal.core.LegacyImportedIndex
import com.epinal.core.NativeLibrary
import com.epinal.core.ReadingPositionCode
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** Experimental EPUB.js reader. Originals are never modified; do not use for stable upgrades yet. */
class CfiReaderActivity :ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE) }
    private val appearancePrefs by lazy {getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE)}
    private var readerFont=18
    private var readerTheme=0
    private var readingMode=ReadingMode.longStrip
    private var legacyId=""
    private var entry:ImportedLegacyEntry?=null
    private var archive:EpubArchive?=null
    private var bookFile:File?=null
    private var bookHash:String?=null
    private var transferToken:String?=null
    private var pendingTransfer:ReadingPositionCode?=null
    private var searchToken:String?=null
    private var web:WebView?=null
    private var flipLayer:PageFlipLayer?=null
    private var position:TextView?=null
    private var currentCfi=""
    private var selectedCfi=""
    private var selectedText=""
    private var initialCfi=""
    private var initialHighlights=JSONArray()
    private var loaded=false
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun toast(s:String) { if (!isFinishing && !isDestroyed) Toast.makeText(this,s,Toast.LENGTH_LONG).show() }
    private fun button(s:String, f:()->Unit)=Button(this).apply {text=s;isAllCaps=false;setOnClickListener {f()} }
    private fun validCfi(s:String)=s.length in 10..8191 && s.startsWith("epubcfi(") && s.endsWith(")")
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val requestedLegacyId=intent.getStringExtra("legacyId")
        val requestedNativeId=intent.getStringExtra("bookId")
        if(requestedLegacyId != null && requestedNativeId != null) {finish();return}
        if(requestedLegacyId != null && !Regex("^[A-Za-z0-9-]{1,128}$").matches(requestedLegacyId)) {finish();return}
        if(requestedLegacyId == null && (requestedNativeId == null || !Regex("^[a-f0-9]{64}$").matches(requestedNativeId))) {finish();return}
        // Keep existing legacy keys intact; native keys live in a different namespace.
        legacyId=if(requestedLegacyId != null) requestedLegacyId else "native.$requestedNativeId"
        val flutter=getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE).all
        val oldFont=(flutter["flutter.reader.font"] as? Number)?.toInt() ?: 18
        val oldTheme=(flutter["flutter.reader.theme"] as? Number)?.toInt() ?: 0
        readerFont=(appearancePrefs.all["font"] as? Number)?.toInt()?.takeIf {it in 12..36} ?: oldFont.takeIf {it in 12..36} ?: 18
        readerTheme=(appearancePrefs.all["theme"] as? Number)?.toInt()?.takeIf {it in 0..3} ?: oldTheme.takeIf {it in 0..3} ?: 0
        val savedMode=appearancePrefs.getString("mode",null) ?: flutter["flutter.reader.mode"] as? String
        readingMode=ReadingMode.fromStorage(savedMode)
        setContentView(TextView(this).apply {text="Vérification du livre et des données…";setPadding(dp(20),dp(20),dp(20),dp(20))})
        io.execute {
            try {
                val target=File(filesDir,"legacy-import")
                val item=if(requestedLegacyId != null) LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),target)
                    .firstOrNull {it.book.id==requestedLegacyId} ?: throw IllegalStateException("Livre d’origine introuvable.") else null
                val id=if(item != null) item.nativeId ?: throw IllegalStateException("Copie EPUB non disponible.") else requestedNativeId!!
                val library=NativeLibrary(if(item != null) File(target,"native-library") else File(filesDir,"native-library"))
                val b=library.books().firstOrNull {it.id==id} ?: throw IllegalStateException("Livre introuvable.")
                val original=library.file(b)
                val editionIdentity=if(item!=null) "legacy:${item.book.id}" else "native:$id"
                val editions=EditionStore(File(filesDir,"edition-overlays"))
                var edition=editions.current(editionIdentity,original,id)
                val pending=edition.pendingResume
                if(pending!=null) {
                    // Save first, then acknowledge. A crash in between repeats the same safe restore.
                    val key="$legacyId.cfi";val progressKey="$legacyId.progress"
                    val oldCfi=prefs.getString(key,null);val oldProgress=prefs.getString(progressKey,null)
                    if(!prefs.edit().putString(key,pending.cfi.orEmpty()).putString(progressKey,pending.progress.toString()).putString("$legacyId.liveProgress",pending.progress.toString()).commit()) {
                        val rollback=prefs.edit()
                        if(oldCfi==null) rollback.remove(key) else rollback.putString(key,oldCfi)
                        if(oldProgress==null) rollback.remove(progressKey) else rollback.putString(progressKey,oldProgress)
                        rollback.remove("$legacyId.liveProgress")
                        rollback.commit();throw IllegalStateException("Position précédente non enregistrée.")
                    }
                    edition=editions.acknowledgeResume(editionIdentity,original,id,edition.hash)
                }
                val file=edition.file
                val epub=EpubArchive(file);epub.metadata()
                val saved=prefs.getString("$legacyId.cfi",null)
                val initial=saved ?: item?.book?.cfi.orEmpty()
                val ranges=JSONArray()
                val visible=AnnotationOverlay(item?.highlights,prefs.getString("$legacyId.notes",null),prefs.getString("$legacyId.hiddenHighlights",null)).visible()
                for (ref in visible.take(2000)) {
                    val c=ref.value.optString("cfi")
                    if (validCfi(c)) ranges.put(c)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    entry=item;archive=epub;bookFile=file;bookHash=edition.hash;initialCfi=initial;initialHighlights=ranges;showReader()
                }
            } catch(e:Exception) {runOnUiThread {
                if (!isFinishing && !isDestroyed) setContentView(TextView(this).apply {
                    text="Ouverture impossible : ${e.message ?: "erreur"}. Les données originales restent intactes.";setPadding(dp(20),dp(20),dp(20),dp(20))
                })
            } }
        }
    }
    private fun showReader() {
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setBackgroundColor(Appearance.surface(this@CfiReaderActivity))}
        val header=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        header.addView(button("←") {finish()});header.addView(button("Sommaire") {js("window.epinal.toc()")})
        header.addView(button("Notes") {showNotes()});header.addView(button("Signet") {bookmark()})
        root.addView(header)
        val utilities=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        utilities.addView(button("Outils") {readerActions()},LinearLayout.LayoutParams(0,dp(50),1f))
        utilities.addView(button("Transférer la position") {transferMenu()},LinearLayout.LayoutParams(0,dp(50),1f))
        utilities.addView(button("Options de lecture") {readerOptions()},LinearLayout.LayoutParams(0,dp(50),1f))
        utilities.addView(button("Rechercher") {searchBook()},LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(utilities)
        position=TextView(this).apply {text="Lecteur CFI expérimental · chargement…";setPadding(dp(8),0,0,0)};root.addView(position)
        val w=WebView(this)
        w.settings.javaScriptEnabled=true
        w.settings.allowFileAccess=false;w.settings.allowContentAccess=false;w.settings.domStorageEnabled=false
        w.settings.javaScriptCanOpenWindowsAutomatically=false;w.settings.setSupportMultipleWindows(false)
        w.settings.cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE
        w.settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        w.addJavascriptInterface(Bridge(),"EpinalBridge")
        w.webViewClient=Client();web=w
        val layer=PageFlipLayer(this,w);flipLayer=layer
        root.addView(layer,LinearLayout.LayoutParams(-1,0,1f))
        val nav=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        nav.addView(button("← Précédent") {turnPage(false,false)},LinearLayout.LayoutParams(0,dp(50),1f))
        nav.addView(button("Ajouter une note") {addSelection()},LinearLayout.LayoutParams(0,dp(50),1f))
        nav.addView(button("Suivant →") {turnPage(true,false)},LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(nav);setContentView(root);w.loadUrl("https://reader.epinal.invalid/reader/index.html")
    }
    private fun js(code:String) { web?.evaluateJavascript(code,null) }
    private fun turnPage(forward:Boolean,fromTop:Boolean) {
        if(!loaded || transferToken!=null) return
        val navigate={js(if(forward) "window.epinal.next()" else "window.epinal.previous()")}
        val layer=flipLayer
        if(readingMode!=ReadingMode.flipBook || layer==null) navigate()
        else layer.turn(forward,fromTop,arrayOf(Color.WHITE,0xfff4ecd9.toInt(),0xff171717.toInt(),0xffe9e4ce.toInt())[readerTheme],navigate)
    }
    private fun open(initial:String) {
        loaded=false
        js("window.epinal.configure($readerFont,$readerTheme);window.epinal.configureMode(${JSONObject.quote(readingMode.name)});window.epinal.open(${JSONObject.quote(initial)},${initialHighlights})")
    }
    private inner class Bridge {
        @JavascriptInterface fun post(raw:String) {
            if (raw.length>100_000) return
            val event=try { JSONObject(raw) } catch (_:Exception) {return}
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val data=event.optJSONObject("data") ?: JSONObject()
                when(event.optString("event")) {
                    "hostReady" -> open(initialCfi)
                    "ready" -> {loaded=true;position?.text="Lecteur CFI expérimental · ouvert"}
                    "position" -> {
                        val c=data.optString("cfi")
                        if (loaded && validCfi(c)) {
                            currentCfi=c
                            val p=data.optDouble("progress",Double.NaN)
                            val editor=prefs.edit().putString("$legacyId.cfi",c)
                            // Live reading progress for fresh transfer codes; the applied
                            // `$legacyId.progress` stays owned by codes and restores.
                            if(p.isFinite() && p in 0.0..1.0) editor.putString("$legacyId.liveProgress",p.toString())
                            editor.apply()
                        }
                    }
                    "pageTurn" -> {if(readingMode==ReadingMode.flipBook && loaded && transferToken==null) turnPage(data.optBoolean("forward"),data.optBoolean("fromTop"))}
                    "searchResults" -> showSearchResults(data)
                    "transferExport" -> finishExport(data)
                    "transferImport" -> finishImport(data)
                    "transferError", "transferFatal" -> {
                        if(data.optString("token")==transferToken) {
                            transferToken=null;pendingTransfer=null
                            if(event.optString("event")=="transferFatal") loaded=false
                            toast("Transfert impossible : ${data.optString("message").take(300)}. Position conservée.")
                        }
                    }
                    "selection" -> {
                        val c=data.optString("cfi");val t=data.optString("text").take(5000)
                        if (loaded && validCfi(c) && t.isNotBlank()) {selectedCfi=c;selectedText=t;toast("Passage sélectionné : utilisez Ajouter une note.")}
                    }
                    "toc" -> showToc(data.optJSONArray("items") ?: JSONArray())
                    "error" -> {
                        position?.text="Ouverture ou navigation impossible. Les données originales sont conservées."
                        AlertDialog.Builder(this@CfiReaderActivity).setTitle("Lecteur expérimental")
                            .setMessage(data.optString("message").take(500)+"\nVous pouvez réessayer depuis le début ; la position originale reste dans la sauvegarde.")
                            .setNegativeButton("Fermer",null).setPositiveButton("Depuis le début") {_,_->open("")}.show()
                    }
                }
            }
        }
    }
    private fun searchBook() {
        if(!loaded) {toast("Le lecteur n’est pas prêt.");return}
        val input=EditText(this).apply {hint="Mot ou phrase";setSingleLine(true);filters=arrayOf(android.text.InputFilter.LengthFilter(200))}
        val dialog=AlertDialog.Builder(this).setTitle("Rechercher dans le livre").setView(input).setNegativeButton("Annuler",null).setPositiveButton("Rechercher",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val query=input.text.toString().trim()
            if(query.length<2) {input.error="Saisissez au moins deux caractères.";return@setOnClickListener}
            val token=UUID.randomUUID().toString();searchToken=token;dialog.dismiss();toast("Recherche dans le livre…")
            js("window.epinal.search(${JSONObject.quote(query)},${JSONObject.quote(token)})")
        }}
        dialog.show()
    }
    private fun showSearchResults(data:JSONObject) {
        val token=data.optString("token")
        if(token!=searchToken) return
        searchToken=null
        val items=data.optJSONArray("items") ?: JSONArray();val captions=mutableListOf<String>();val targets=mutableListOf<String>()
        for(i in 0 until minOf(items.length(),1000)) {
            val item=items.optJSONObject(i) ?: continue;val cfi=item.optString("cfi")
            if(!validCfi(cfi)) continue
            captions.add(item.optString("excerpt").take(200));targets.add(cfi)
        }
        val skipped=data.optInt("skipped").coerceAtLeast(0);val limited=data.optBoolean("limited")
        val details=buildString {
            append("${captions.size} résultat(s).")
            if(limited) append(" Résultats limités à 1000.")
            if(skipped>0) append(" $skipped section(s) trop volumineuses ou illisibles ont été ignorées.")
        }
        if(captions.isEmpty()) {AlertDialog.Builder(this).setTitle("Recherche").setMessage(details).setPositiveButton("Fermer",null).show();return}
        AlertDialog.Builder(this).setTitle("Recherche · $details").setItems(captions.toTypedArray()) {_,i->js("window.epinal.display(${JSONObject.quote(targets[i])})")}.setNegativeButton("Fermer",null).show()
    }
    private fun readerOptions() {
        if(!loaded || transferToken!=null) {toast("Le lecteur n’est pas prêt.");return}
        AlertDialog.Builder(this).setTitle("Options de lecture")
            .setItems(arrayOf("Taille du texte · $readerFont", "Thème · ${arrayOf("Clair","Sépia","Sombre","Confort")[readerTheme]}", "Mode de lecture · ${readingMode.label}")) {_,which->
                if(which==0) {
                    val sizes=(12..36 step 2).toList()
                    AlertDialog.Builder(this).setTitle("Taille du texte").setSingleChoiceItems(sizes.map {"$it"}.toTypedArray(),sizes.indexOf(readerFont)) {dialog,index->
                        val value=sizes[index]
                        if(appearancePrefs.edit().putInt("font",value).commit()) {readerFont=value;js("window.epinal.configure($readerFont,$readerTheme)")}
                        else toast("Enregistrement impossible.")
                        dialog.dismiss()
                    }.setNegativeButton("Annuler",null).show()
                } else if(which==1) {
                    val labels=arrayOf("Clair","Sépia","Sombre","Confort")
                    AlertDialog.Builder(this).setTitle("Thème de lecture").setSingleChoiceItems(labels,readerTheme) {dialog,index->
                        if(appearancePrefs.edit().putInt("theme",index).commit()) {readerTheme=index;js("window.epinal.configure($readerFont,$readerTheme)")}
                        else toast("Enregistrement impossible.")
                        dialog.dismiss()
                    }.setNegativeButton("Annuler",null).show()
                } else selectReadingMode()
            }.setNegativeButton("Fermer",null).show()
    }
    /** Flutter's « Outils de lecture » sheet: every secondary reader tool, grouped by purpose. */
    private fun readerActions() {
        if(!loaded) {toast("Le lecteur n’est pas prêt.");return}
        var dialog:AlertDialog?=null
        fun heading(value:String)=TextView(this).apply {
            text=value;setTextColor(Appearance.secondary(this@CfiReaderActivity))
            typeface=Typeface.DEFAULT_BOLD;textSize=12f;setPadding(dp(20),dp(14),dp(20),dp(2))
        }
        fun row(title:String,subtitle:String?,action:()->Unit)=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(9),dp(20),dp(9));isClickable=true;isFocusable=true
            addView(TextView(this@CfiReaderActivity).apply {text=title;textSize=16f;setTextColor(Appearance.text(this@CfiReaderActivity))})
            if(subtitle!=null) addView(TextView(this@CfiReaderActivity).apply {text=subtitle;textSize=13f;setTextColor(Appearance.secondary(this@CfiReaderActivity))})
            setOnClickListener {dialog?.dismiss();action()}
        }
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(0,0,0,dp(8))}
        body.addView(heading("DANS CE LIVRE"))
        body.addView(row("Rechercher dans le livre",null){searchBook()})
        body.addView(row("Mes signets",null){showBookmarks()})
        body.addView(row("Ajouter un signet",null){bookmark()})
        body.addView(row("Passages et notes",null){showHighlights()})
        body.addView(row("Surligner la sélection","Sélectionnez d’abord un passage"){selectionActions()})
        body.addView(heading("LECTURE"))
        body.addView(row("Mode de lecture",readingMode.label){selectReadingMode()})
        body.addView(row("Confort de lecture","Taille du texte et couleurs"){readerOptions()})
        val created=AlertDialog.Builder(this).setTitle("Outils de lecture")
            .setView(ScrollView(this).apply {addView(body)})
            .setNegativeButton("Fermer",null)
            .create()
        dialog=created
        created.show()
    }
    /** Flutter's selection actions: highlight with a note, or copy the selected text. */
    private fun selectionActions() {
        if (!loaded || !validCfi(selectedCfi) || selectedText.isBlank()) {toast("Sélectionnez d’abord un passage dans le livre.");return}
        val text=selectedText
        AlertDialog.Builder(this).setTitle("Surligner la sélection")
            .setMessage(text.take(600))
            .setItems(arrayOf("Surligner et ajouter une note","Copier")) {_,which ->
                if(which==1) {
                    try {
                        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Passage",text))
                        toast("Passage copié.")
                    } catch(e:Exception) {toast("Copie impossible : ${e.message}")}
                } else addSelection()
            }.setNegativeButton("Annuler",null).show()
    }
    private fun selectReadingMode() {
        val modes=ReadingMode.entries
        val labels=modes.map {it.label}.toTypedArray()
        AlertDialog.Builder(this).setTitle("Mode de lecture").setSingleChoiceItems(labels,modes.indexOf(readingMode)) {dialog,index ->
            val chosen=modes[index];dialog.dismiss()
            if(chosen==readingMode) return@setSingleChoiceItems
            if(!validCfi(currentCfi)) {toast("Attendez que la position soit disponible.");return@setSingleChoiceItems}
            try {
                val highlights=JSONArray()
                annotations(true).visible().take(2000).forEach {ref -> val c=ref.value.optString("cfi");if(validCfi(c)) highlights.put(c)}
                if(!appearancePrefs.edit().putString("mode",chosen.name).commit()) {toast("Enregistrement impossible.");return@setSingleChoiceItems}
                readingMode=chosen;initialHighlights=highlights;initialCfi=currentCfi;selectedCfi="";selectedText=""
                position?.text="Changement du mode de lecture…";open(initialCfi)
            } catch(e:Exception) {toast("Changement impossible : ${e.message}. Position et notes conservées.")}
        }.setNegativeButton("Annuler",null).show()
    }
    private fun transferMenu() {
        if(!loaded || transferToken!=null) {toast("Le lecteur n’est pas prêt.");return}
        AlertDialog.Builder(this).setTitle("Transférer la position")
            .setItems(arrayOf("Créer un code", "Utiliser un code")) {_,which-> if(which==0) createTransfer() else enterTransfer()}
            .setNegativeButton("Annuler",null).show()
    }
    private fun createTransfer() {
        val cfi=currentCfi
        if(!validCfi(cfi) || cfi.length>4096) {toast("Avancez d’abord dans le livre.");return}
        val token=UUID.randomUUID().toString();transferToken=token
        toast("Calcul de la progression du livre…")
        js("window.epinal.transferExport(${JSONObject.quote(cfi)},${JSONObject.quote(token)})")
    }
    private fun finishExport(data:JSONObject) {
        val token=data.optString("token");if(token!=transferToken || pendingTransfer!=null) return
        val cfi=data.optString("cfi");val progress=data.optDouble("progress",Double.NaN);val file=bookFile
        if(file==null || !validCfi(cfi) || !progress.isFinite() || progress !in 0.0..1.0) {transferToken=null;toast("Position invalide.");return}
        io.execute {
            try {
                val hash=ReadingPositionCode.hashFile(file)
                if(hash!=bookHash) throw IllegalStateException("Le livre a changé depuis son ouverture.")
                val code=ReadingPositionCode(hash,cfi,progress).encode()
                runOnUiThread {
                    if(isFinishing || isDestroyed || transferToken!=token) return@runOnUiThread
                    transferToken=null
                    val field=EditText(this).apply {setText(code);setTextIsSelectable(true);setMinLines(3);setMaxLines(6)}
                    AlertDialog.Builder(this).setTitle("Code de lecture").setMessage("Utilisez exactement le même fichier EPUB sur l’autre appareil.").setView(field)
                        .setNegativeButton("Fermer",null).setPositiveButton("Copier") {_,_->
                            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Position de lecture",code));toast("Code copié.")
                        }.show()
                }
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed && transferToken==token) {transferToken=null;toast("Code impossible : ${e.message}")}}}
        }
    }
    private fun enterTransfer() {
        val field=EditText(this).apply {hint="Code EPINAL1";setMinLines(3);setMaxLines(6)}
        AlertDialog.Builder(this).setTitle("Utiliser un code de lecture").setView(field).setNegativeButton("Annuler",null)
            .setPositiveButton("Vérifier") {_,_->
                val raw=field.text.toString();val token=UUID.randomUUID().toString();val file=bookFile
                if(file==null || transferToken!=null) {toast("Livre indisponible.");return@setPositiveButton}
                transferToken=token;toast("Vérification du code et du livre…")
                io.execute {
                    try {
                        val code=ReadingPositionCode.decode(raw).verifyFile(file)
                        if(code.epubHash!=bookHash) throw IllegalStateException("Le livre a changé depuis son ouverture.")
                        runOnUiThread {
                            if(isFinishing || isDestroyed || transferToken!=token) return@runOnUiThread
                            AlertDialog.Builder(this).setTitle("Appliquer cette position ?")
                                .setMessage("Progression du code : ${"%.1f".format(code.progress*100)} %. La position actuelle sera remplacée après vérification.")
                                .setNegativeButton("Annuler") {_,_->transferToken=null}
                                .setOnCancelListener {transferToken=null}
                                .setPositiveButton("Appliquer") {_,_->pendingTransfer=code;js("window.epinal.transferImport(${JSONObject.quote(code.cfi)},${JSONObject.quote(token)})")}.show()
                        }
                    } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed && transferToken==token) {transferToken=null;toast("Code refusé : ${e.message}. Position conservée.")}}}
                }
            }.show()
    }
    private fun finishImport(data:JSONObject) {
        val token=data.optString("token");val code=pendingTransfer
        if(token!=transferToken || code==null) return
        val cfiKey="$legacyId.cfi";val progressKey="$legacyId.progress"
        val oldCfi=prefs.getString(cfiKey,null);val oldProgress=prefs.getString(progressKey,null)
        val ok=prefs.edit().putString(cfiKey,code.cfi).putString(progressKey,code.progress.toString()).putString("$legacyId.liveProgress",code.progress.toString()).commit()
        if(ok) {currentCfi=code.cfi;initialCfi=code.cfi;toast("Position appliquée.")}
        else {
            val restore=prefs.edit()
            if(oldCfi==null) restore.remove(cfiKey) else restore.putString(cfiKey,oldCfi)
            if(oldProgress==null) restore.remove(progressKey) else restore.putString(progressKey,oldProgress)
            restore.remove("$legacyId.liveProgress")
            restore.commit();toast("Enregistrement impossible ; position précédente conservée.")
        }
        js("window.epinal.transferFinish(${JSONObject.quote(token)},$ok)")
        pendingTransfer=null;transferToken=null
    }
    private fun showToc(items:JSONArray) {
        val targets=mutableListOf<String>();val labels=mutableListOf<String>()
        for (i in 0 until minOf(items.length(),2000)) {
            val item=items.optJSONObject(i) ?: continue
            val target=item.optString("href");if (target.isBlank() || target.length>2000 || target.contains('\\') || target.startsWith("//") || Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(target)) continue
            val label=item.optString("label").take(200).trim()
            targets.add(target);labels.add("  ".repeat(item.optInt("depth").coerceIn(0,5))+(if(label.isEmpty()) "Sans titre" else label))
        }
        if (labels.isEmpty()) {toast("Sommaire indisponible.");return}
        val container=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),0)}
        val search=EditText(this).apply {hint="Rechercher un chapitre · titre ou numéro";setSingleLine(true)}
        val count=TextView(this)
        val notice=TextView(this)
        val list=ListView(this)
        val filtered=mutableListOf<Int>()
        val adapter=ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,mutableListOf<String>())
        list.adapter=adapter
        fun update() {
            val query=ChapterSearch.normalize(search.text.toString())
            filtered.clear();adapter.clear()
            for(i in labels.indices) if(ChapterSearch.normalize(labels[i]).contains(query)) {filtered.add(i);adapter.add(labels[i])}
            count.text="${filtered.size} / ${labels.size}"
            notice.text=if(adapter.isEmpty && query.isNotBlank()) "Aucun chapitre trouvé." else ""
        }
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {update()}
            override fun afterTextChanged(s:Editable?) {}
        })
        container.addView(search);container.addView(count);container.addView(notice);container.addView(list,LinearLayout.LayoutParams(-1,dp(400)))
        val dialog=AlertDialog.Builder(this).setTitle("Sommaire").setView(container).setNegativeButton("Fermer",null).create()
        list.setOnItemClickListener {_,_,index,_->
            if(index in filtered.indices) js("window.epinal.display(${JSONObject.quote(targets[filtered[index]])})")
            dialog.dismiss()
        }
        update();dialog.show()
    }
    private fun annotations(note:Boolean):AnnotationOverlay {
        val original=if(note) entry?.highlights else entry?.marks
        val native=if(note) "notes" else "marks"
        val hidden=if(note) "hiddenHighlights" else "hiddenMarks"
        return AnnotationOverlay(original,prefs.getString("$legacyId.$native",null),prefs.getString("$legacyId.$hidden",null))
    }
    private fun saveAnnotation(note:Boolean,change:AnnotationChange):Boolean {
        val native="$legacyId.${if(note) "notes" else "marks"}"
        val hidden="$legacyId.${if(note) "hiddenHighlights" else "hiddenMarks"}"
        val oldNative=prefs.getString(native,null);val oldHidden=prefs.getString(hidden,null)
        val saved=prefs.edit().putString(native,change.nativeJson).putString(hidden,change.hiddenJson).commit()
        if(!saved) {
            val rollback=prefs.edit()
            if(oldNative==null) rollback.remove(native) else rollback.putString(native,oldNative)
            if(oldHidden==null) rollback.remove(hidden) else rollback.putString(hidden,oldHidden)
            rollback.commit()
            toast("Enregistrement impossible. Les annotations originales sont conservées.")
        }
        return saved
    }
    private fun bookmark() {
        if (!loaded || !validCfi(currentCfi)) {toast("Position pas encore disponible.");return}
        try {
            val overlay=annotations(false)
            if(overlay.visible().any {it.value.optString("cfi")==currentCfi}) {toast("Un signet existe déjà à cette position.");return}
            if(saveAnnotation(false,overlay.append(JSONObject().put("cfi",currentCfi).put("label","Signet")))) toast("Signet ajouté.")
        } catch(e:Exception) {toast("Signet impossible : ${e.message}. Données conservées.")}
    }
    private fun addSelection() {
        if (!loaded || !validCfi(selectedCfi) || selectedText.isBlank()) {toast("Sélectionnez d’abord un passage.");return}
        val c=selectedCfi;val t=selectedText;val input=EditText(this).apply {hint="Note facultative";setLines(3)}
        AlertDialog.Builder(this).setTitle("Ajouter une note").setView(input).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer") {_,_->
            try {
                val overlay=annotations(true)
                if(overlay.visible().any {it.value.optString("cfi")==c}) {toast("Une note existe déjà pour ce passage ; modifiez-la depuis Notes.");return@setPositiveButton}
                val change=overlay.append(JSONObject().put("cfi",c).put("text",t).put("note",input.text.toString().take(5000)))
                if(saveAnnotation(true,change)) {js("window.epinal.highlight(${JSONObject.quote(c)})");selectedCfi="";selectedText="";toast("Passage enregistré.")}
            } catch(e:Exception) {toast("Note impossible : ${e.message}. Données conservées.")}
        }.show()
    }
    private fun showNotes()=annotationList(null,"Notes et signets","Aucun signet ou note disponible.")
    private fun showBookmarks()=annotationList(false,"Mes signets","Aucun élément enregistré.")
    private fun showHighlights()=annotationList(true,"Passages et notes","Aucun élément enregistré.")
    private fun annotationList(noteFilter:Boolean?,title:String,empty:String) {
        try {
            val names=mutableListOf<String>();val refs=mutableListOf<Pair<Boolean,AnnotationRef>>()
            for(note in listOf(false,true)) {
                if(noteFilter!=null && note!=noteFilter) continue
                for(ref in annotations(note).visible().take(500)) {
                    val value=ref.value;val c=value.optString("cfi")
                    if(!validCfi(c)) continue
                    val label=if(note) "${value.optString("text").take(100)} · ${value.optString("note").take(100)}" else value.optString("label","Signet").take(180)
                    names.add("${if(ref.original) "Flutter" else "Kotlin"} · $label");refs.add(note to ref)
                }
            }
            if(names.isEmpty()){toast(empty);return}
            AlertDialog.Builder(this).setTitle(title).setItems(names.toTypedArray()) {_,i->annotationActions(refs[i].first,refs[i].second)}.setNegativeButton("Fermer",null).show()
        } catch(e:Exception) {toast("Annotations illisibles : ${e.message}. Données conservées.")}
    }
    private fun annotationActions(note:Boolean,ref:AnnotationRef) {
        val actions=if(note) arrayOf("Aller à la position","Modifier la note","Supprimer") else arrayOf("Aller à la position","Supprimer")
        AlertDialog.Builder(this).setTitle(if(note) "Passage et note" else "Signet").setItems(actions) {_,index->
            when(actions[index]) {
                "Aller à la position" -> js("window.epinal.display(${JSONObject.quote(ref.value.optString("cfi"))})")
                "Modifier la note" -> {
                    val field=EditText(this).apply {setText(ref.value.optString("note"));setLines(3)}
                    AlertDialog.Builder(this).setTitle("Modifier la note").setView(field).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer") {_,_->
                        try {if(saveAnnotation(true,annotations(true).editNote(ref,field.text.toString()))) toast("Note enregistrée.")}
                        catch(e:Exception) {toast("Modification impossible : ${e.message}. Données conservées.")}
                    }.show()
                }
                "Supprimer" -> AlertDialog.Builder(this).setTitle(if(note) "Supprimer ce passage ?" else "Supprimer ce signet ?")
                    .setMessage("La copie Flutter originale reste conservée.").setNegativeButton("Annuler",null).setPositiveButton("Supprimer") {_,_->
                        try {
                            val c=ref.value.optString("cfi");val change=annotations(note).remove(ref)
                            if(saveAnnotation(note,change)) {
                                if(note && annotations(true).visible().none {it.value.optString("cfi")==c}) js("window.epinal.unhighlight(${JSONObject.quote(c)})")
                                toast("Élément supprimé.")
                            }
                        } catch(e:Exception) {toast("Suppression impossible : ${e.message}. Données conservées.")}
                    }.show()
            }
        }.setNegativeButton("Annuler",null).show()
    }
    override fun onDestroy() {web?.stopLoading();web?.removeJavascriptInterface("EpinalBridge");web?.destroy();web=null;io.shutdown();super.onDestroy()}
    private inner class Client:WebViewClient() {
        private fun blocked()=WebResourceResponse("text/plain","UTF-8",403,"Forbidden",mapOf("Cache-Control" to "no-store"),ByteArrayInputStream(ByteArray(0)))
        override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
            val u=request.url
            return request.isForMainFrame || request.method!="GET" || u.scheme!="https" || u.host!="reader.epinal.invalid" || u.port!=-1 || u.userInfo!=null
        }
        override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse {
            val u=request.url
            if (request.method!="GET" || u.scheme!="https" || u.host!="reader.epinal.invalid" || u.port!=-1 || u.userInfo!=null || u.encodedQuery!=null) return blocked()
            val path=u.path?.removePrefix("/") ?: return blocked()
            val asset=path.removePrefix("reader/")
            val bytes=try {
                if (path.startsWith("reader/") && asset in setOf("epub.js","jszip.min.js")) assets.open(asset).use {it.readBytes()}
                else if (path.startsWith("reader/") && asset in setOf("index.html","reader.css","reader.js")) assets.open("cfi-reader/$asset").use {it.readBytes()}
                else if (path.startsWith("book/")) archive?.resource(path.removePrefix("book/")) ?: return blocked()
                else return blocked()
            } catch (_:Exception) {return blocked()}
            val mime=when(path.substringAfterLast('.',"").lowercase(Locale.ROOT)) {
                "html" -> "text/html"; "xhtml" -> "application/xhtml+xml"; "xml","opf","ncx" -> "application/xml"
                "js" -> "application/javascript"; "css" -> "text/css"; "jpg","jpeg" -> "image/jpeg";"png" -> "image/png";"gif" -> "image/gif"
                "svg" -> "image/svg+xml";"webp" -> "image/webp";"woff" -> "font/woff";"woff2" -> "font/woff2";"ttf" -> "font/ttf";"otf" -> "font/otf"
                else -> "application/octet-stream"
            }
            // A served book resource is never permitted to load scripts, even if opened directly.
            // EPUB.js also uses script-disabled sandboxed iframes for the rendered chapter.
            if(path.startsWith("book/") && mime == "application/javascript") return blocked()
            val csp=if(path.startsWith("book/"))
                "default-src 'none'; img-src 'self' data: blob:; font-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'none'; connect-src 'none'; object-src 'none'; frame-src 'none'; form-action 'none'"
            else "default-src 'self' data: blob:; script-src 'self'; connect-src 'self'; object-src 'none'; frame-src 'self' blob:; style-src 'self' 'unsafe-inline'; form-action 'none'"
            val headers=mapOf("Content-Security-Policy" to csp,
                "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff")
            return WebResourceResponse(mime,if (mime.startsWith("text/") || mime.contains("xml") || mime.contains("javascript")) "UTF-8" else null,200,"OK",headers,ByteArrayInputStream(bytes))
        }
    }
}
