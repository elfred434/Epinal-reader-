package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.epinal.core.LegacyBookImporter
import com.epinal.core.LegacyMigrationPlanner
import com.epinal.core.LegacyOperationRecovery
import com.epinal.core.NovelApi
import com.epinal.core.NovelJobStore
import com.epinal.core.LegacySnapshotExport
import com.epinal.core.LegacySnapshotImport
import com.epinal.core.LegacySnapshot
import com.epinal.core.TypedPreferences
import java.io.File
import java.util.concurrent.Executors

/** Manual development-only preparation; never replaces or deletes Flutter data. */
class MigrationActivity :ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private lateinit var status:TextView
    private lateinit var backup:Button
    private lateinit var inspect:Button
    private lateinit var importButton:Button
    private lateinit var recoverButton:Button
    private lateinit var exportButton:Button
    private lateinit var restoreButton:Button
    private val exportRequest=7314
    private val restoreRequest=7315
    private var busy=false
    private val snapshotParent by lazy { File(filesDir,"legacy-snapshots") }
    private val snapshot by lazy { File(snapshotParent,"flutter-snapshot-v1") }
    private val target by lazy { File(filesDir,"legacy-import") }
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String, action:()->Unit)=Button(this).apply {text=label;isAllCaps=false;setOnClickListener {action()} }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(18),dp(18),dp(18)) }
        root.addView(button("← Bibliothèque") { finish() })
        root.addView(TextView(this).apply { text="Préparation Flutter → Kotlin";textSize=22f })
        root.addView(TextView(this).apply { text="Les copies Flutter sont préparées automatiquement lorsque c’est possible et apparaissent dans la bibliothèque, sans modifier les originaux. Le lecteur expérimental reprend les positions et annotations compatibles ; certains parcours et opérations restent à valider." })
        status=TextView(this).apply { setPadding(0,dp(15),0,dp(15));text="Aucune opération lancée." };root.addView(status)
        backup=button("Créer une copie de sécurité") { confirmSnapshot() };root.addView(backup)
        inspect=button("Vérifier la copie") { inspectSnapshot() };root.addView(inspect)
        exportButton=button("Exporter la copie de sécurité") { exportSnapshot() };root.addView(exportButton)
        restoreButton=button("Restaurer une sauvegarde") { confirmRestore() };root.addView(restoreButton)
        importButton=button("Importer des copies EPUB") { confirmImport() };root.addView(importButton)
        root.addView(button("Voir les copies importées") { startActivity(Intent(this,ImportedLegacyActivity::class.java)) })
        recoverButton=button("Préparer l’opération Flutter") { confirmOperationRecovery() };root.addView(recoverButton)
        root.addView(button("Voir les opérations Kotlin") { startActivity(Intent(this,OperationsActivity::class.java)) })
        setContentView(android.widget.ScrollView(this).apply { addView(root) })
    }
    private fun enable(value:Boolean) { backup.isEnabled=value;inspect.isEnabled=value;importButton.isEnabled=value;recoverButton.isEnabled=value;exportButton.isEnabled=value;restoreButton.isEnabled=value }
    private fun execute(label:String, action:()->String) {
        if (busy) return
        busy=true;enable(false);status.text=label
        io.execute {
            val message=try { action() } catch(e:Exception) { "Opération interrompue : ${e.message ?: "erreur"}. Données originales conservées. Si un export a échoué, le ZIP choisi peut être incomplet." }
            runOnUiThread { busy=false; if (!isFinishing && !isDestroyed) { status.text=message;enable(true) } }
        }
    }
    private fun confirmSnapshot() {
        AlertDialog.Builder(this).setTitle("Copier les données Flutter ?")
            .setMessage("La copie peut demander beaucoup d’espace. Fermez les téléchargements avant de commencer et gardez l’application ouverte. Aucun fichier original n’est effacé. Une copie existante ne sera pas écrasée.")
            .setNegativeButton("Annuler",null).setPositiveButton("Créer") { _, _ ->
                execute("Création et vérification de la copie…") {
                    val prefs=getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE)
                    val source=File(applicationInfo.dataDir,"app_flutter")
                    if (!source.isDirectory) throw IllegalStateException("Dossier Flutter introuvable")
                    // A pending first download can exist before a library index is written.
                    if (!prefs.contains("flutter.library.v2") && !File(source,"novel-operations/status.json").isFile)
                        throw IllegalStateException("Aucune bibliothèque ni opération Flutter dans le stockage de cette application")
                    val data=TypedPreferences.encode(prefs.all)
                    val result=LegacySnapshot.create(source,data,snapshotParent)
                    "Copie vérifiée créée : ${result.name}. Elle ne remplace pas une sauvegarde externe."
                }
            }.show()
    }
    private fun exportSnapshot() {
        if(busy) return
        AlertDialog.Builder(this).setTitle("Exporter la sauvegarde ?")
            .setMessage("Le fichier ZIP contient tous les livres, préférences et annotations copiés : conservez-le dans un lieu privé. L’export peut prendre du temps et beaucoup d’espace.")
            .setNegativeButton("Annuler",null).setPositiveButton("Choisir un emplacement") {_,_->
                val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE,"Epinal-sauvegarde-Flutter.zip")
                try { @Suppress("DEPRECATION") startActivityForResult(intent,exportRequest) }
                catch(e:Exception) {status.text="Impossible d’ouvrir le sélecteur : ${e.message}"}
            }.show()
    }
    private fun confirmRestore() {
        if(busy) return
        AlertDialog.Builder(this).setTitle("Restaurer une sauvegarde ?")
            .setMessage("Le ZIP choisi sera intégralement vérifié avant d’être restauré comme copie de sécurité. Si une copie existe déjà, elle ne sera pas écrasée. Aucune donnée existante n’est modifiée pendant la vérification.")
            .setNegativeButton("Annuler",null).setPositiveButton("Choisir le fichier") {_,_->
                val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("application/zip","application/octet-stream"))
                try { @Suppress("DEPRECATION") startActivityForResult(intent,restoreRequest) }
                catch(e:Exception) {status.text="Impossible d’ouvrir le sélecteur : ${e.message}"}
            }.show()
    }
    @Deprecated("Android activity result")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK) return
        if(requestCode==restoreRequest) {
            val uri=data?.data ?: return
            execute("Restauration et vérification de la sauvegarde…") {
                val input=contentResolver.openInputStream(uri) ?: throw IllegalStateException("Fichier inaccessible")
                LegacySnapshotImport.restore(input,snapshotParent)
                "Sauvegarde restaurée et vérifiée. Les originaux et les données existantes sont inchangés ; une copie déjà présente n’est jamais écrasée."
            }
            return
        }
        if(requestCode!=exportRequest) return
        val uri=data?.data ?: return
        execute("Vérification et export de la copie…") {
            LegacySnapshot.verify(snapshot)
            contentResolver.openOutputStream(uri,"w")?.use { output -> LegacySnapshotExport.write(snapshot,output) }
                ?: throw IllegalStateException("Destination inaccessible")
            "Sauvegarde exportée. Conservez le ZIP en lieu sûr ; les données originales sont inchangées."
        }
    }
    private fun inspectSnapshot() = execute("Vérification et diagnostic de la copie…") {
        val plan=LegacyMigrationPlanner.inspect(snapshot)
        val counts=plan.books.groupingBy { it.status }.eachCount()
        "Copie vérifiée : ${plan.books.size} livre(s). " + counts.entries.joinToString(", ") { "${it.key.name} : ${it.value}" } +
            ". Les positions et annotations restent dans la copie ; le lecteur expérimental peut reprendre les ancrages compatibles."
    }
    private fun confirmImport() {
        AlertDialog.Builder(this).setTitle("Importer les copies EPUB ?")
            .setMessage("L’import expérimental utilise la copie existante, jamais les fichiers originaux. Les livres vont dans un stockage séparé. Les positions et annotations compatibles sont accessibles dans le lecteur expérimental. Gardez l’application ouverte.")
            .setNegativeButton("Annuler",null).setPositiveButton("Importer") { _, _ ->
                execute("Import de copies vérifiées…") {
                    val result=LegacyBookImporter.importCopies(snapshot,target)
                    "Copies importées : ${result.imported} ; en attente : ${result.pending} ; problèmes : ${result.problems}. Copies accessibles depuis la bibliothèque, originaux conservés."
                }
            }.show()
    }
    private fun confirmOperationRecovery() {
        AlertDialog.Builder(this).setTitle("Récupérer l’opération Flutter ?")
            .setMessage("Pour un nouveau roman ou un roman Flutter sans chapitres. Les mises à jour de livres existants restent dans la copie. Une connexion peut être nécessaire pour vérifier les chapitres. Aucun téléchargement ne démarre sans votre action dans Opérations.")
            .setNegativeButton("Annuler",null).setPositiveButton("Préparer") {_,_->
                execute("Vérification et préparation de l’opération…") {
                    if (NovelDownloadService.active.get()) throw IllegalStateException("Un téléchargement Kotlin est en cours")
                    val item=LegacyOperationRecovery.prepare(snapshot,File(filesDir,"native-downloads"),NovelJobStore(File(filesDir,"native-operations")),NovelApi())
                    "Opération préparée : ${item.novel.title}. Ouvrez Opérations Kotlin pour la reprendre ou finaliser le résultat. Les données Flutter restent intactes."
                }
            }.show()
    }
    override fun onDestroy() { io.shutdown();super.onDestroy() }
}
