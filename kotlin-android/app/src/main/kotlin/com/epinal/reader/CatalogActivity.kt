package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.epinal.core.NovelApi
import com.epinal.core.Novel
import com.epinal.core.NovelJobStore
import com.epinal.core.NovelProgressStore
import java.io.File
import java.util.concurrent.Executors

/** Experimental catalog; only creation of new books is supported. */
class CatalogActivity :ThemedActivity() {
    private val io = Executors.newFixedThreadPool(2)
    private lateinit var results: LinearLayout
    private lateinit var search: EditText
    private lateinit var status: TextView
    private var page = 1
    private var query = ""
    private var genre=""
    private var novelStatus=""
    private var sort=""
    private var sequence = 0
    private var savedView=false
    private val progress by lazy {NovelProgressStore(File(filesDir,"novel-progress/progress.json"))}
    private fun flutterPrefs():Map<String,*> = getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).all
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { action() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        root.addView(button("← Bibliothèque") { finish() })
        root.addView(TextView(this).apply { text = "Romans en ligne · aperçu"; textSize = 23f })
        root.addView(TextView(this).apply { text = "Les téléchargements sont finalisés depuis Opérations ; les mises à jour demandent une confirmation." })
        search = EditText(this).apply { hint = "Titre ou auteur"; setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(80)) }
        root.addView(search)
        root.addView(button("Rechercher") { query = search.text.toString().trim(); page = 1; savedView=false;load() })
        val lists=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        lists.addView(button("Romans enregistrés") {savedView=true;load()},LinearLayout.LayoutParams(0,dp(50),1f))
        lists.addView(button("Historique") {showHistory()},LinearLayout.LayoutParams(0,dp(50),1f))
        lists.addView(button("Sauvegarde") {backupMenu()},LinearLayout.LayoutParams(0,dp(50),1f))
        lists.addView(button("Filtres") {filterMenu()},LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(lists)
        status = TextView(this); root.addView(status)
        val navigation = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navigation.addView(button("← Précédent") { if (page > 1) { page--; load() } }, LinearLayout.LayoutParams(0, dp(50), 1f))
        navigation.addView(button("Suivant →") { if (page < 10000) { page++; load() } }, LinearLayout.LayoutParams(0, dp(50), 1f))
        root.addView(navigation)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(results) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root); load()
    }
    private fun load() {
        val current = ++sequence
        val targetPage = page
        val targetQuery = query
        val targetSavedView=savedView
        val targetGenre=genre;val targetStatus=novelStatus;val targetSort=sort
        status.text = "Chargement de la page $targetPage…"
        results.removeAllViews()
        io.execute {
            try {
                val state=progress.state(flutterPrefs())
                val books = if(targetSavedView) state.saved.filter {"${it.title} ${it.author}".contains(targetQuery,ignoreCase=true)}
                    else NovelApi().browse(targetPage,targetQuery,targetGenre,targetStatus,targetSort)
                runOnUiThread {
                    if (isFinishing || isDestroyed || current != sequence) return@runOnUiThread
                    status.text = if(targetSavedView) "Romans enregistrés · ${books.size} résultat(s)" else "Page $targetPage · ${books.size} résultat(s)"
                    for (book in books) {
                        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(12)) }
                        card.addView(TextView(this).apply { text = book.title; textSize = 18f })
                        card.addView(TextView(this).apply { text = "${book.author.ifBlank { "Auteur inconnu" }} · ${book.chapterCount} chapitre(s)" })
                        card.addView(button("Chapitres") {startActivity(Intent(this,OnlineChaptersActivity::class.java)
                            .putExtra("slug",book.slug).putExtra("title",book.title).putExtra("author",book.author)
                            .putExtra("description",book.description).putExtra("count",book.chapterCount).putExtra("cover",book.coverUrl))})
                        val category=state.categories[book.slug].orEmpty()
                        val caption=mapOf("favorite" to "Favori","reading" to "En lecture","plan" to "À lire","finished" to "Terminé")[category] ?: "Non classé"
                        card.addView(button("Catégorie · $caption") {classify(book)})
                        card.addView(button("Télécharger") { confirmDownload(book) })
                        results.addView(card)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && current == sequence) status.text = "Catalogue indisponible : ${e.message ?: "erreur réseau"}"
                }
            }
        }
    }
    private fun filterMenu() {
        val options=arrayOf("Genre · ${genre.ifBlank {"Tous"}}","Statut · ${novelStatus.ifBlank {"Tous"}}","Tri · ${sort.ifBlank {"Défaut"}}","Réinitialiser")
        fun select(title:String,values:Array<String>,labels:Array<String>,current:String,apply:(String)->Unit) {
            AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels,values.indexOf(current)) {dialog,index ->
                dialog.dismiss();apply(values[index]);page=1;savedView=false;load()
            }.setNegativeButton("Annuler",null).show()
        }
        AlertDialog.Builder(this).setTitle("Filtres du catalogue").setItems(options) {_,index ->
            when(index) {
                0 -> {
                    val values=arrayOf("","action","adult","adulte","adventure","anti-h-ros","arts-martiaux","aventure","com-die","comedy","culture","dark-fantasy","drama","eastern","ecchi","enqu-te","fan-fiction","fantaisie","fantastique","fantasy","game")
                    val labels=arrayOf("Tous les genres","Action","Adult","Adulte","Adventure","Anti-Héros","Arts Martiaux","Aventure","Comédie","Comedy","Culture","Dark-Fantasy","Drama","Eastern","Ecchi","Enquête","Fan-fiction","Fantaisie","Fantastique","Fantasy","Game")
                    select("Genre",values,labels,genre) {genre=it}
                }
                1 -> select("Statut",arrayOf("","ONGOING","COMPLETED"),arrayOf("Tous","En cours","Terminé"),novelStatus) {novelStatus=it}
                2 -> select("Tri",arrayOf("","popular","rating"),arrayOf("Par défaut","Popularité","Note"),sort) {sort=it}
                else -> {genre="";novelStatus="";sort="";page=1;savedView=false;load()}
            }
        }.setNegativeButton("Fermer",null).show()
    }
    private fun backupMenu() {
        AlertDialog.Builder(this).setTitle("Sauvegarde des romans · sans EPUB")
            .setItems(arrayOf("Exporter les données", "Importer et fusionner")) {_,which ->
                if(which==0) {
                    val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE,"Epinal-romans.json")
                    try {@Suppress("DEPRECATION") startActivityForResult(intent,8111)} catch(e:Exception) {message("Sélecteur indisponible : ${e.message}")}
                } else AlertDialog.Builder(this).setTitle("Fusionner une sauvegarde ?")
                    .setMessage("Les lectures et romans existants seront conservés ; les catégories existantes restent prioritaires.")
                    .setNegativeButton("Annuler",null).setPositiveButton("Choisir") {_,_->
                        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        try {@Suppress("DEPRECATION") startActivityForResult(intent,8112)} catch(e:Exception) {message("Sélecteur indisponible : ${e.message}")}
                    }.show()
            }.setNegativeButton("Fermer",null).show()
    }
    private fun message(text:String) {if(!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK",null).show()}
    @Deprecated("Android activity result")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data ?: return
        if(resultCode!=RESULT_OK || requestCode !in setOf(8111,8112)) return
        io.execute {
            try {
                if(requestCode==8111) {
                    val bytes=progress.exportBackup(flutterPrefs()).toByteArray(Charsets.UTF_8)
                    if(bytes.size>2*1024*1024) throw IllegalStateException("Sauvegarde trop volumineuse.")
                    contentResolver.openOutputStream(uri,"wt")?.use {it.write(bytes);it.flush()} ?: throw IllegalStateException("Fichier inaccessible.")
                    runOnUiThread {message("Sauvegarde exportée.")}
                } else {
                    val bytes=contentResolver.openInputStream(uri)?.use {input ->
                        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                        while(true) {val n=input.read(buffer);if(n<0) break;if(out.size()+n>2*1024*1024) throw IllegalStateException("Sauvegarde trop volumineuse.");out.write(buffer,0,n)}
                        out.toByteArray()
                    } ?: throw IllegalStateException("Fichier inaccessible.")
                    val decoder=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    progress.restoreBackup(decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString(),flutterPrefs())
                    runOnUiThread {if(!isFinishing && !isDestroyed) {message("Sauvegarde fusionnée.");load()}}
                }
            } catch(e:Exception) {runOnUiThread {message("Sauvegarde impossible : ${e.message}. Données locales conservées.")}}
        }
    }
    private fun showHistory() {
        io.execute {
            try {
                val state=progress.state(flutterPrefs());val history=state.history
                runOnUiThread {
                    if(isFinishing || isDestroyed) return@runOnUiThread
                    if(history.isEmpty()) {AlertDialog.Builder(this).setMessage("Aucun chapitre lu.").setPositiveButton("OK",null).show();return@runOnUiThread}
                    AlertDialog.Builder(this).setTitle("Historique des chapitres")
                        .setItems(history.map {"${it.title} · ${it.chapter}"}.toTypedArray()) {_,index ->
                            val h=history[index];val book=state.saved.firstOrNull {it.slug==h.slug} ?: Novel(h.slug,h.title,h.author,"",0)
                            startActivity(Intent(this,OnlineChaptersActivity::class.java).putExtra("slug",book.slug).putExtra("title",book.title)
                                .putExtra("author",book.author).putExtra("description",book.description).putExtra("count",book.chapterCount)
                                .putExtra("cover",book.coverUrl).putExtra("chapter",h.number))
                        }.setNegativeButton("Fermer",null).show()
                }
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage("Historique indisponible : ${e.message}").setPositiveButton("OK",null).show()}}
        }
    }
    private fun classify(book:Novel) {
        val values=arrayOf("","favorite","reading","plan","finished")
        val labels=arrayOf("Non classé","Favori","En lecture","À lire","Terminé")
        AlertDialog.Builder(this).setTitle("Classer ${book.title}").setItems(labels) {_,which ->
            io.execute {
                try {progress.classify(book,values[which],flutterPrefs());runOnUiThread {if(!isFinishing && !isDestroyed) load()}}
                catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage("Enregistrement impossible : ${e.message}").setPositiveButton("OK",null).show()}}
            }
        }.setNegativeButton("Annuler",null).show()
    }
    private fun confirmDownload(book:Novel) {
        io.execute {
            try {
                val existing=OnlineBookLookup.find(this,book.slug)
                runOnUiThread {
                    if(isFinishing || isDestroyed) return@runOnUiThread
                    if(existing==null) confirmNewDownload(book)
                    else if(!existing.ready && existing.identity.startsWith("legacy:")) AlertDialog.Builder(this).setTitle("Chapitres non téléchargés")
                        .setMessage("Ce roman est dans la bibliothèque sans ses chapitres. Voulez-vous les télécharger maintenant ?")
                        .setNegativeButton("Annuler",null).setPositiveButton("Télécharger") {_,_-> confirmPendingDownload(existing.identity.removePrefix("legacy:"))}.show()
                    else if(!existing.ready) message("Ce roman est déjà dans la bibliothèque et attend ses chapitres.")
                    else AlertDialog.Builder(this).setTitle("Roman déjà dans la bibliothèque")
                        .setMessage("Voulez-vous télécharger et examiner une nouvelle édition du livre existant ?")
                        .setNegativeButton("Annuler",null).setPositiveButton("Mettre à jour") {_,_->
                            val intent=Intent(this,EditionUpdateActivity::class.java)
                            if(existing.identity.startsWith("legacy:")) intent.putExtra("legacyId",existing.identity.removePrefix("legacy:"))
                            else intent.putExtra("bookId",existing.identity.removePrefix("native:"))
                            startActivity(intent)
                        }.show()
                }
            } catch(e:Exception) {runOnUiThread {message("Vérification de la bibliothèque impossible : ${e.message}")}}
        }
    }
    private fun confirmPendingDownload(legacyId:String) {
        io.execute {
            try {
                val launch=PendingChapterDownload.prepareAndLaunch(this,legacyId)
                runOnUiThread {if(!isFinishing&&!isDestroyed) {
                    message(if(launch.state=="ready") "Téléchargement déjà prêt ; finalisation dans Opérations." else if(launch.created) "Téléchargement démarré." else "Téléchargement repris.")
                    startActivity(Intent(this,OperationsActivity::class.java))
                }}
            } catch(e:Exception) {runOnUiThread {if(!isFinishing&&!isDestroyed) message("Téléchargement impossible : ${e.message}")}}
        }
    }
    private fun confirmNewDownload(book: Novel) {
        AlertDialog.Builder(this).setTitle("Télécharger ${book.title} ?")
            .setMessage("Le téléchargement sera préparé en arrière-plan. Vous pourrez ensuite l’ajouter depuis Opérations.")
            .setNegativeButton("Annuler", null).setPositiveButton("Télécharger") { _, _ ->
                io.execute {
                    try {
                        NovelJobStore(File(filesDir, "native-operations")).create(book)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                try {
                                    val intent=Intent(this, NovelDownloadService::class.java)
                                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                                } catch (_: Exception) { /* queued operation remains resumable */ }
                                startActivity(Intent(this,OperationsActivity::class.java))
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread { if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage(e.message ?: "Opération impossible.").setPositiveButton("OK",null).show() }
                    }
                }
            }.show()
    }
    override fun onDestroy() { sequence++; io.shutdownNow(); super.onDestroy() }
}
