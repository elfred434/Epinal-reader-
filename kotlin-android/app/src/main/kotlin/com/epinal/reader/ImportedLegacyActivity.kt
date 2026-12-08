package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.epinal.core.ImportedLegacyEntry
import com.epinal.core.LegacyImportedIndex
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

/** Read-only access to copies; positions and CFI anchors are not restored. */
class ImportedLegacyActivity :ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private lateinit var list:LinearLayout
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String, action:()->Unit)=Button(this).apply { text=label; isAllCaps=false; setOnClickListener { action() } }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(10),dp(16),dp(10)) }
        root.addView(button("← Bibliothèque") { finish() })
        root.addView(TextView(this).apply { text="Copies Flutter · aperçu expérimental";textSize=22f })
        root.addView(TextView(this).apply { text="Les positions CFI ne sont pas restaurées. Les notes sont consultables en texte, sans placement dans le livre. Originaux inchangés." })
        list=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        list.addView(TextView(this).apply {text="Vérification de la copie…"})
        root.addView(ScrollView(this).apply {addView(list)},LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        io.execute {
            try {
                val entries=LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),File(filesDir,"legacy-import"))
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    list.removeAllViews()
                    if (entries.size>200) list.addView(TextView(this).apply {text="Aperçu limité aux 200 premiers livres sur ${entries.size}."})
                    if (entries.isEmpty()) list.addView(TextView(this).apply {text="Aucun livre dans la copie."})
                    entries.take(200).forEach { entry -> addEntry(entry) }
                }
            } catch(e:Exception) { runOnUiThread { if (!isFinishing && !isDestroyed) { list.removeAllViews(); list.addView(TextView(this).apply {text="Copie indisponible : ${e.message}"}) } } }
        }
    }
    private fun addEntry(entry:ImportedLegacyEntry) {
        val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(12),0,dp(12)) }
        card.addView(TextView(this).apply {text=entry.book.title;textSize=18f})
        card.addView(TextView(this).apply {text="${entry.book.author} · ${entry.status}"})
        if (entry.nativeId != null) {
            card.addView(button("Ouvrir la copie") { startActivity(Intent(this,ReaderActivity::class.java).putExtra("legacyId",entry.book.id)) })
            card.addView(button("Essayer le lecteur CFI") { startActivity(Intent(this,CfiReaderActivity::class.java).putExtra("legacyId",entry.book.id)) })
        }
        if (!entry.highlights.isNullOrBlank() || !entry.marks.isNullOrBlank()) card.addView(button("Voir notes et signets enregistrés") { showNotes(entry) })
        list.addView(card)
    }
    private fun showNotes(entry:ImportedLegacyEntry) {
        fun extract(raw:String?, note:Boolean):List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array=JSONArray(raw)
                (0 until minOf(array.length(),100)).map { i ->
                    val value=array.getJSONObject(i)
                    if (note) "${value.optString("text").take(1200)}\nNote : ${value.optString("note").take(1200)}"
                    else value.optString("label", "Signet")
                }
            } catch (_:Exception) { listOf("Données enregistrées mais non lisibles par cet aperçu.") }
        }
        val highlights=extract(entry.highlights,true);val marks=extract(entry.marks,false)
        val text=(marks.map { "Signet : $it" } + highlights.map { "Passage : $it" }).joinToString("\n\n")
        AlertDialog.Builder(this).setTitle("Notes et signets · lecture seule").setMessage(text.ifBlank {"Aucun élément à afficher."}.take(16000))
            .setPositiveButton("Fermer",null).show()
    }
    override fun onDestroy() {io.shutdownNow();super.onDestroy()}
}
