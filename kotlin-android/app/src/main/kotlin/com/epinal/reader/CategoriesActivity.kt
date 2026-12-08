package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputFilter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.epinal.core.CategorySeed
import com.epinal.core.CategoryState
import com.epinal.core.CategoryStore
import com.epinal.core.FlutterStringList
import com.epinal.core.LegacyImportedIndex
import com.epinal.core.NativeLibrary
import com.epinal.core.TypedPreferences
import java.io.File
import java.util.concurrent.Executors

/** Categories live in a Kotlin overlay; the original Flutter data is untouched. */
class CategoriesActivity:ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private val store by lazy {CategoryStore(File(filesDir,"category-overlay/categories.json"))}
    private var seed:CategorySeed?=null
    private var state:CategoryState?=null
    private var books=emptyList<Pair<String,String>>()
    private var filter:String?=null
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String,f:()->Unit)=Button(this).apply {text=label;isAllCaps=false;setOnClickListener {f()}}
    private fun message(value:String) {if(!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage(value).setPositiveButton("OK",null).show()}
    override fun onCreate(savedInstanceState:Bundle?) {super.onCreate(savedInstanceState);load()}
    private fun load() {
        setContentView(TextView(this).apply {text="Chargement des catégories…";setPadding(dp(20),dp(20),dp(20),dp(20))})
        io.execute {
            try {
                val target=File(filesDir,"legacy-import")
                val snapshot=File(filesDir,"legacy-snapshots/flutter-snapshot-v1")
                val legacy=if(File(target,"migration.json").isFile) LegacyImportedIndex.read(snapshot,target) else emptyList()
                val importedSeed=if(File(target,"migration.json").isFile) {
                    val preferences=TypedPreferences.decode(File(snapshot,"preferences.json").readText(Charsets.UTF_8))
                    val names=FlutterStringList.decode(preferences["flutter.categories.v1"])
                    CategorySeed(names,legacy.associate {"legacy:${it.book.id}" to it.book.categories})
                } else null
                val native=NativeLibrary(File(filesDir,"native-library")).books()
                val entries=legacy.map {"legacy:${it.book.id}" to it.book.title} + native.map {"native:${it.id}" to it.title}
                val loaded=store.state(importedSeed)
                runOnUiThread {if(!isFinishing && !isDestroyed) {seed=importedSeed;books=entries;state=loaded;render()}}
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) setContentView(TextView(this).apply {text="Catégories indisponibles : ${e.message}. Les données originales sont conservées.";setPadding(dp(20),dp(20),dp(20),dp(20))})}}
        }
    }
    private fun mutate(operation:()->CategoryState) {
        try {state=operation();render()} catch(e:Exception) {message("Modification impossible : ${e.message}. Les données originales sont conservées.")}
    }
    private fun editName(previous:String?=null) {
        val field=EditText(this).apply {hint="Nom de catégorie";setText(previous.orEmpty());filters=arrayOf(InputFilter.LengthFilter(40));setSingleLine(true)}
        val dialog=AlertDialog.Builder(this).setTitle(if(previous==null) "Nouvelle catégorie" else "Renommer la catégorie")
            .setView(field).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                val old=previous
                state=if(old==null) store.create(field.text.toString(),seed) else store.rename(old,field.text.toString(),seed)
                if(filter==old && old!=null) filter=field.text.toString().trim().replace(Regex("\\s+")," ")
                dialog.dismiss();render()
            } catch(e:Exception) {field.error=e.message ?: "Nom invalide"}
        }}
        dialog.show()
    }
    private fun manage(name:String) {
        AlertDialog.Builder(this).setTitle(name).setItems(arrayOf("Afficher les livres", "Renommer", "Supprimer")) {_,which->
            when(which) {
                0 -> {filter=name;render()}
                1 -> editName(name)
                2 -> AlertDialog.Builder(this).setTitle("Supprimer la catégorie ?").setMessage("« $name » sera retirée des livres. Les livres restent conservés.")
                    .setNegativeButton("Annuler",null).setPositiveButton("Supprimer") {_,_->mutate {store.delete(name,seed)};if(filter==name) {filter=null;render()}}.show()
            }
        }.setNegativeButton("Annuler",null).show()
    }
    private fun classify(id:String,title:String) {
        val s=state ?: return
        if(s.names.isEmpty()) {message("Créez d’abord une catégorie.");return}
        val selected=s.books[id].orEmpty().toMutableSet()
        val checked=BooleanArray(s.names.size) {s.names[it] in selected}
        AlertDialog.Builder(this).setTitle("Classer : $title")
            .setMultiChoiceItems(s.names.toTypedArray(),checked) {_,i,value->if(value) selected.add(s.names[i]) else selected.remove(s.names[i])}
            .setNegativeButton("Annuler",null).setPositiveButton("Enregistrer") {_,_->mutate {store.classify(id,selected,seed)}}.show()
    }
    private fun render() {
        val s=state ?: return
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(16))}
        root.addView(button("← Bibliothèque") {finish()})
        root.addView(TextView(this).apply {text="Catégories";textSize=24f})
        root.addView(button("Créer une catégorie") {editName()})
        val content=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        content.addView(TextView(this).apply {text="Appuyez sur une catégorie pour filtrer, renommer ou supprimer."})
        for(n in s.names) content.addView(button("$n · ${s.books.count {n in it.value}} livre(s)") {manage(n)})
        if(s.names.isEmpty()) content.addView(TextView(this).apply {text="Aucune catégorie."})
        content.addView(button(if(filter==null) "Tous les livres" else "Filtre : $filter · afficher tous") {filter=null;render()})
        val active=filter
        val filtered=books.filter {active==null || active in s.books[it.first].orEmpty()}
        content.addView(TextView(this).apply {text="${filtered.size} livre(s) · touchez un livre pour le classer";setPadding(0,dp(12),0,dp(8))})
        filtered.take(1000).forEach { (id,title)->
            val labels=s.books[id].orEmpty().joinToString(", ").ifBlank {"Sans catégorie"}
            content.addView(button("$title\n$labels") {classify(id,title)})
        }
        if(filtered.size>1000) content.addView(TextView(this).apply {text="Affichage limité aux 1000 premiers livres."})
        root.addView(ScrollView(this).apply {addView(content)},LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
    }
    override fun onDestroy() {io.shutdown();super.onDestroy()}
}
