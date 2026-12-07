package com.epinal.reader

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.LegacyLibrary
import com.epinal.core.NativeBook
import com.epinal.core.NativeLibrary
import java.io.File
import java.util.concurrent.Executors

/** Isolated development app. It does not access another app's private storage. */
class MainActivity : Activity() {
    private val library by lazy { NativeLibrary(File(filesDir, "native-library")) }
    private val io = Executors.newSingleThreadExecutor()
    private var query = ""
    private var content: LinearLayout? = null
    private var busy = false
    companion object { private const val PICK_BOOK = 7101 }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); showLibrary() }
    override fun onResume() { super.onResume(); if (content != null) renderBooks() }
    override fun onDestroy() { io.shutdown(); super.onDestroy() }
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun text(value: String, size: Float, color: Int = 0xff1d2b22.toInt()) = TextView(this).apply { text=value; textSize=size; setTextColor(color) }
    private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; isAllCaps=false; setOnClickListener { action() } }
    private fun message(value: String) { if (!isFinishing && !isDestroyed) Toast.makeText(this,value,Toast.LENGTH_LONG).show() }

    private fun showLibrary() {
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(0xfff7f7f2.toInt()) }
        val head = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(24),dp(20),dp(18)); setBackgroundColor(0xff1d2b22.toInt()) }
        head.addView(text("ÉPINAL · PROTOTYPE KOTLIN",12f,0xffb2c8ad.toInt()))
        head.addView(text("Votre bibliothèque",26f,Color.WHITE))
        head.addView(text("Version expérimentale et incomplète. L’application stable est indépendante.",13f,0xffd6e2d3.toInt()))
        if (packageName == "com.epinal.reader.romanstest") {
            head.addView(text("Mise à jour test : les données Flutter restent en place mais ne sont pas encore toutes utilisables. Ne désinstallez pas l’application.",13f,0xffd6e2d3.toInt()))
        }
        root.addView(head)
        val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(dp(12),dp(6),dp(12),0) }
        actions.addView(button("Importer EPUB") { pickBook() },LinearLayout.LayoutParams(0,dp(50),1f))
        actions.addView(button("Romans en ligne") { startActivity(Intent(this, CatalogActivity::class.java)) },LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(actions)
        root.addView(button("Suivre les opérations") { startActivity(Intent(this, OperationsActivity::class.java)) })
        if (getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).contains("flutter.library.v2") ||
            File(applicationInfo.dataDir,"app_flutter/novel-operations/status.json").isFile) {
            root.addView(button("Préparer la migration Flutter") { startActivity(Intent(this, MigrationActivity::class.java)) })
            if (File(filesDir,"legacy-import/migration.json").isFile) root.addView(button("Voir les copies Flutter") { startActivity(Intent(this, ImportedLegacyActivity::class.java)) })
        }
        val search=EditText(this).apply { hint="Rechercher un livre"; setSingleLine(true); setText(query); setPadding(dp(20),0,dp(20),0) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query=s?.toString().orEmpty(); renderBooks() }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(16)) }
        content=list
        root.addView(ScrollView(this).apply { addView(list) },LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root); renderBooks()
    }
    private fun renderBooks() {
        val list=content ?: return
        list.removeAllViews()
        val all = try { library.books() } catch (_: Exception) { list.addView(text("Bibliothèque illisible : aucun fichier n’a été modifié.",16f)); return }
        val filtered=all.filter { "${it.title} ${it.author}".contains(query,ignoreCase=true) }
        list.addView(text("${filtered.size} livre(s)",12f))
        if (filtered.isEmpty()) {
            val legacy=getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).getString("flutter.library.v2",null)
            val note=if (legacy == null) "Importez un EPUB pour essayer le lecteur. La bibliothèque de la version stable n’est pas partagée avec ce prototype."
            else try { "Index Flutter détecté : ${LegacyLibrary.parse(legacy).size} livre(s), conservés en lecture seule." } catch (_: Exception) { "Index Flutter illisible ; aucune donnée n’a été modifiée." }
            list.addView(text(if (query.isNotBlank()) "Aucun livre trouvé." else note,16f).apply { setPadding(0,dp(30),0,0) })
        }
        filtered.forEach { book ->
            val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(12),dp(14),dp(12)); setBackgroundColor(Color.WHITE); isClickable=true; isFocusable=true; contentDescription="Ouvrir ${book.title}"; setOnClickListener { openBook(book) } }
            card.addView(text(book.title,17f)); card.addView(text(book.author.ifBlank { "Auteur inconnu" },13f,0xff526d55.toInt()))
            card.addView(button("Essayer le lecteur CFI") { startActivity(Intent(this,CfiReaderActivity::class.java).putExtra("bookId",book.id)) })
            list.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        }
    }
    private fun openBook(book: NativeBook) {
        startActivity(Intent(this,ReaderActivity::class.java).putExtra("bookId",book.id))
    }
    private fun pickBook() {
        if (busy) return
        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("application/epub+zip","application/octet-stream"))
        try { @Suppress("DEPRECATION") startActivityForResult(intent,PICK_BOOK) } catch (_: Exception) { message("Impossible d’ouvrir le sélecteur de fichiers.") }
    }
    @Deprecated("Android activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data ?: return
        if (requestCode != PICK_BOOK || resultCode != RESULT_OK || busy) return
        busy=true
        message("Import du livre…")
        io.execute {
            try {
                val result=contentResolver.openInputStream(uri)?.use { library.import(it) } ?: throw IllegalStateException("Fichier inaccessible.")
                runOnUiThread { busy=false; if (!isFinishing && !isDestroyed) { renderBooks(); message("Livre ajouté : ${result.title}") } }
            } catch (e: Exception) { runOnUiThread { busy=false; message("Import impossible : ${e.message ?: "EPUB invalide"}") } }
        }
    }
}
