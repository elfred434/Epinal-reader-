package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.epinal.core.EditionComparison
import com.epinal.core.EditionResume
import com.epinal.core.EditionStore
import com.epinal.core.EditionUpdates
import com.epinal.core.LegacyImportedIndex
import com.epinal.core.NativeLibrary
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors

/** Review each changed resource before switching a stable book identity to a new immutable edition. */
class EditionUpdateActivity:ThemedActivity() {
    private data class Target(val identity:String,val base:File,val hash:String,val title:String,val prefKey:String,val originalCfi:String?,val originalProgress:Double)
    private val io=Executors.newSingleThreadExecutor()
    private val store by lazy {EditionStore(File(filesDir,"edition-overlays"))}
    private lateinit var status:TextView
    private lateinit var choose:Button
    private lateinit var restore:Button
    private var target:Target?=null
    private var busy=false
    private var candidate:File?=null
    private val pickRequest=7934
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String,f:()->Unit)=Button(this).apply {text=label;isAllCaps=false;setOnClickListener {f()}}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(16))}
        root.addView(button("← Bibliothèque") {finish()})
        root.addView(TextView(this).apply {text="Mettre à jour un livre";textSize=23f})
        root.addView(TextView(this).apply {text="Les anciennes sections doivent garder le même ordre. Chaque modification sera soumise à votre choix ; l’édition précédente est conservée."})
        status=TextView(this).apply {text="Vérification du livre…";setPadding(0,dp(20),0,dp(20))};root.addView(status)
        choose=button("Choisir le nouvel EPUB") {pick()};choose.isEnabled=false;root.addView(choose)
        restore=button("Restaurer l’édition précédente") {confirmRestore()};restore.isEnabled=false;root.addView(restore)
        setContentView(root);loadTarget()
    }
    private fun resolveTarget():Target {
        val legacy=intent.getStringExtra("legacyId");val native=intent.getStringExtra("bookId")
        if((legacy==null)==(native==null)) throw IllegalStateException("Identité de livre invalide.")
        val item=if(legacy!=null) LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),File(filesDir,"legacy-import"))
            .firstOrNull {it.book.id==legacy} ?: throw IllegalStateException("Livre Flutter introuvable.") else null
        val id=if(item!=null) item.nativeId ?: throw IllegalStateException("Copie EPUB indisponible.") else native!!
        val lib=NativeLibrary(if(item!=null) File(filesDir,"legacy-import/native-library") else File(filesDir,"native-library"))
        val book=lib.books().firstOrNull {it.id==id} ?: throw IllegalStateException("Livre introuvable.")
        return Target(if(item!=null) "legacy:${item.book.id}" else "native:$id",lib.file(book),id,item?.book?.title ?: book.title,
            if(item!=null) item.book.id else "native.$id",item?.book?.cfi,item?.book?.progress ?: 0.0)
    }
    private fun loadTarget(message:String?=null) {
        io.execute {
            try {
                val t=resolveTarget();val view=store.current(t.identity,t.base,t.hash)
                runOnUiThread {if(!isFinishing && !isDestroyed) {
                    target=t;choose.isEnabled=view.pendingResume==null;restore.isEnabled=view.hasPrevious && view.pendingResume==null
                    status.text=if(view.pendingResume!=null) "Ouvrez d’abord le livre restauré pour retrouver sa position." else message ?: "Livre : ${t.title}"
                }}
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) status.text="Livre indisponible : ${e.message}. Les données restent intactes."}}
        }
    }
    private fun pick() {
        if(busy || target==null) return
        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("application/epub+zip","application/octet-stream"))
        try {@Suppress("DEPRECATION") startActivityForResult(intent,pickRequest)} catch(e:Exception) {status.text="Sélecteur indisponible : ${e.message}"}
    }
    private fun lockUi(value:Boolean) {busy=value;choose.isEnabled=!value;restore.isEnabled=false}
    @Deprecated("Android activity result")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data;val t=target
        if(requestCode!=pickRequest || resultCode!=RESULT_OK || uri==null || t==null || busy) return
        lockUi(true);status.text="Copie et comparaison de l’EPUB…"
        io.execute {
            val copy=File(cacheDir,"edition-input-${UUID.randomUUID()}.epub")
            try {
                contentResolver.openInputStream(uri)?.use {input -> FileOutputStream(copy).use {out ->
                    val buffer=ByteArray(8192);var size=0L
                    while(true) {val n=input.read(buffer);if(n<0) break;size+=n;if(size>50L*1024*1024) throw IllegalStateException("EPUB supérieur à 50 Mo.");out.write(buffer,0,n)}
                    if(size==0L) throw IllegalStateException("Fichier vide.")
                    out.flush();out.fd.sync()
                }} ?: throw IllegalStateException("Fichier inaccessible.")
                val current=store.current(t.identity,t.base,t.hash)
                if(current.pendingResume!=null) throw IllegalStateException("Ouvrez d’abord le livre restauré.")
                val review=EditionUpdates.compare(current.file,copy)
                runOnUiThread {
                    if(isFinishing || isDestroyed) {copy.delete();return@runOnUiThread}
                    candidate?.delete();candidate=copy;busy=false;choose.isEnabled=true
                    if(review.added.isEmpty() && review.conflicts.isEmpty()) {candidate?.delete();candidate=null;loadTarget("Aucune nouveauté détectée.")}
                    else reviewSummary(t,review)
                }
            } catch(e:Exception) {
                copy.delete();runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;choose.isEnabled=true;loadTarget("Comparaison impossible : ${e.message}. Livre intact.")}}
            }
        }
    }
    private fun cancelReview() {candidate?.delete();candidate=null;loadTarget()}
    private fun reviewSummary(t:Target,review:EditionComparison) {
        val added=review.added.take(30).joinToString("\n") {"• $it"}
        val message="${review.added.size} nouvelle(s) section(s), ${review.conflicts.size} modification(s)."+
            (if(added.isNotEmpty()) "\n\n$added" else "")+(if(review.added.size>30) "\n…" else "")
        AlertDialog.Builder(this).setTitle("Comparer : ${t.title}").setMessage(message)
            .setNegativeButton("Annuler") {_,_->cancelReview()}.setOnCancelListener {cancelReview()}
            .setPositiveButton("Examiner") {_,_->reviewConflict(t,review,0,linkedMapOf())}.show()
    }
    private fun reviewConflict(t:Target,review:EditionComparison,index:Int,choices:MutableMap<String,Boolean>) {
        if(index==review.conflicts.size) {confirmApply(t,review,choices);return}
        val conflict=review.conflicts[index]
        val detail=if(conflict.chapter) "Ancienne version :\n${conflict.oldExcerpt}\n\nNouvelle version :\n${conflict.newExcerpt}" else "Cette ressource a changé : ${conflict.path}"
        AlertDialog.Builder(this).setTitle("Modification ${index+1}/${review.conflicts.size} · ${conflict.title}")
            .setMessage(detail).setCancelable(false)
            .setNeutralButton("Annuler") {_,_->cancelReview()}
            .setNegativeButton("Nouvelle") {_,_->choices[conflict.path]=false;reviewConflict(t,review,index+1,choices)}
            .setPositiveButton("Ancienne") {_,_->choices[conflict.path]=true;reviewConflict(t,review,index+1,choices)}.show()
    }
    private fun resumeFor(t:Target):EditionResume {
        val prefs=getSharedPreferences("experimental-cfi-reader",MODE_PRIVATE)
        val saved=prefs.getString("${t.prefKey}.cfi",null)
        val cfi=if(saved!=null) saved.ifBlank {null} else t.originalCfi
        val progress=prefs.getString("${t.prefKey}.progress",null)?.toDoubleOrNull() ?: t.originalProgress
        return EditionResume(cfi,progress)
    }
    private fun confirmApply(t:Target,review:EditionComparison,choices:Map<String,Boolean>) {
        AlertDialog.Builder(this).setTitle("Appliquer la mise à jour ?")
            .setMessage("Le livre garde son identité et ses notes. Modifier un passage peut déplacer ses ancrages. L’édition précédente et sa position restent disponibles pour restauration.")
            .setNegativeButton("Annuler") {_,_->cancelReview()}.setOnCancelListener {cancelReview()}
            .setPositiveButton("Appliquer") {_,_->
                val incoming=candidate ?: return@setPositiveButton
                lockUi(true);status.text="Construction et vérification de la nouvelle édition…"
                io.execute {
                    try {
                        store.apply(t.identity,t.base,t.hash,incoming,review,choices,resumeFor(t))
                        incoming.delete();candidate=null
                        runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;loadTarget();AlertDialog.Builder(this).setMessage("Édition mise à jour. Rouvrez le livre pour continuer.").setPositiveButton("OK",null).show()}}
                    } catch(e:Exception) {
                        incoming.delete();candidate=null
                        runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;choose.isEnabled=true;loadTarget("Mise à jour impossible : ${e.message}. Livre intact.")}}
                    }
                }
            }.show()
    }
    private fun confirmRestore() {
        val t=target ?: return
        if(busy) return
        AlertDialog.Builder(this).setTitle("Restaurer l’édition précédente ?")
            .setMessage("La position enregistrée avant la mise à jour sera restaurée à la prochaine ouverture. Les notes et les fichiers sont conservés.")
            .setNegativeButton("Annuler",null).setPositiveButton("Restaurer") {_,_->
                lockUi(true);status.text="Vérification de la version précédente…"
                io.execute {
                    try {store.restore(t.identity,t.base,t.hash);runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;loadTarget();AlertDialog.Builder(this).setMessage("Version précédente restaurée. Rouvrez le livre.").setPositiveButton("OK",null).show()}}}
                    catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;choose.isEnabled=true;loadTarget("Restauration impossible : ${e.message}. Fichiers conservés.")}}}
                }
            }.show()
    }
    override fun onDestroy() {if(!busy) candidate?.delete();io.shutdown();super.onDestroy()}
}
