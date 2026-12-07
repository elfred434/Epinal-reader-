package com.epinal.reader

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.epinal.core.NovelApi
import java.util.concurrent.Executors

/** Browsing only: downloading and finalisation are not connected yet. */
class CatalogActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var results: LinearLayout
    private lateinit var search: EditText
    private lateinit var status: TextView
    private var page = 1
    private var query = ""
    private var sequence = 0
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { action() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        root.addView(button("← Bibliothèque") { finish() })
        root.addView(TextView(this).apply { text = "Romans en ligne · aperçu"; textSize = 23f })
        root.addView(TextView(this).apply { text = "Consultation du catalogue uniquement. Téléchargement et intégration pas encore disponibles dans cette interface." })
        search = EditText(this).apply { hint = "Titre ou auteur"; setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(80)) }
        root.addView(search)
        root.addView(button("Rechercher") { query = search.text.toString().trim(); page = 1; load() })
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
        status.text = "Chargement de la page $targetPage…"
        results.removeAllViews()
        io.execute {
            try {
                val books = NovelApi().browse(targetPage, targetQuery)
                runOnUiThread {
                    if (isFinishing || isDestroyed || current != sequence) return@runOnUiThread
                    status.text = "Page $targetPage · ${books.size} résultat(s)"
                    for (book in books) {
                        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(12)) }
                        card.addView(TextView(this).apply { text = book.title; textSize = 18f })
                        card.addView(TextView(this).apply { text = "${book.author.ifBlank { "Auteur inconnu" }} · ${book.chapterCount} chapitre(s)" })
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
    override fun onDestroy() { sequence++; io.shutdownNow(); super.onDestroy() }
}
